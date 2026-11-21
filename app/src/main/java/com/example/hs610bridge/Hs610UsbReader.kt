package com.example.hs610bridge

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlin.math.max

/**
 * Task 4: raw byte transport for the Huion HS610 (UC-Logic, 256c:0064 and
 * 256c:006d -- both product IDs are in the wild).
 *
 * Only the plumbing lives here -- discovery, runtime permission, force-claim
 * and interrupt-IN reads. The report layout is Hs610Parser's job (task 5) and
 * scaling belongs to CoordinateMapper (task 6).
 *
 * Threading: [Listener] callbacks are delivered on the reader thread, so UI
 * code must hop to the main thread itself. [close]/[release] may be called
 * from any thread but block for at most [THREAD_JOIN_MS].
 */
class Hs610UsbReader(
    context: Context,
    private val listener: Listener? = null,
) {

    interface Listener {
        /** Human readable status; also written to Logcat under [TAG]. */
        fun onStatus(message: String)

        /** One raw interrupt-IN report. [data] is already trimmed to [length]. */
        fun onRawReport(uptimeMillis: Long, data: ByteArray, length: Int)
    }

    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager

    private var connection: UsbDeviceConnection? = null
    private var usbInterface: UsbInterface? = null
    private var endpoint: UsbEndpoint? = null

    @Volatile
    private var running = false
    private var readThread: Thread? = null
    private var receiverRegistered = false

    private val permissionIntent: PendingIntent = PendingIntent.getBroadcast(
        appContext,
        0,
        Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName),
        permissionIntentFlags(),
    )

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val device = intent.usbDeviceExtra()
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    // Braces keep every branch Unit. With `else -> open(device)`
                    // this `when` infers Any and leans on Kotlin's implicit
                    // coercion to Unit one level up, which some analyzers reject.
                    when {
                        device == null -> status("permission result without device extra")
                        !granted -> status("USB permission denied for ${describe(device)}")
                        else -> {
                            openDevice(device)
                        }
                    }
                }

                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val device = intent.usbDeviceExtra()
                    if (device != null && isTarget(device)) {
                        status("HS610 attached, requesting permission")
                        requestPermissionAndOpen(device)
                    }
                }

                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = intent.usbDeviceExtra()
                    if (device != null && isTarget(device)) {
                        status("HS610 detached, stopping reader")
                        close()
                    }
                }
            }
        }
    }

    init {
        registerUsbReceiver()
    }

    // --- public API --------------------------------------------------------

    /** Scans for a plugged-in tablet (cold start / relaunch). */
    fun findAndConnect(): Boolean {
        val device = usbManager.deviceList.values.firstOrNull { isTarget(it) }
        if (device == null) {
            status("no $VID_HEX:$PID_HEX device in UsbManager.deviceList")
            return false
        }
        return requestPermissionAndOpen(device)
    }

    /** Opens [device] right away if permitted, otherwise asks the user. */
    fun requestPermissionAndOpen(device: UsbDevice): Boolean {
        if (!isTarget(device)) {
            status("ignoring non-target device ${describe(device)}")
            return false
        }
        if (usbManager.hasPermission(device)) {
            return openDevice(device)
        }
        status("requesting USB permission for ${describe(device)}")
        usbManager.requestPermission(device, permissionIntent)
        return false
    }

    /**
     * Claims the interface and starts streaming raw reports.
     *
     * Named openDevice() instead of open(): `open` is a Kotlin soft keyword, so
     * a call site like `open(device)` makes several static analyzers parse the
     * token as a modifier. Same code, no parse ambiguity.
     */
    fun openDevice(device: UsbDevice): Boolean {
        close()

        val intf = findReportInterface(device)
        if (intf == null) {
            status("no interrupt-IN interface on ${describe(device)}")
            return false
        }
        val ep = findInterruptIn(intf)
        if (ep == null) {
            // Unreachable after findReportInterface(), kept for clarity.
            status("no interrupt-IN endpoint on interface ${intf.id}")
            return false
        }

        val conn = usbManager.openDevice(device)
        if (conn == null) {
            status("openDevice() returned null; permission missing?")
            return false
        }

        // force = true detaches the in-kernel usbhid driver. Without it the
        // interface stays busy and reads return nothing, while the kernel keeps
        // moving the mouse cursor with the pen.
        if (!conn.claimInterface(intf, true)) {
            status("claimInterface(${intf.id}, force=true) failed")
            runCatching { conn.close() }
            return false
        }

        initUcLogic(conn)

        connection = conn
        usbInterface = intf
        endpoint = ep
        status(
            "claimed interface ${intf.id}, endpoint 0x%02x, maxPacketSize=%d"
                .format(ep.address, ep.maxPacketSize)
        )
        startReading(conn, ep)
        return true
    }

    /** Stops the reader and releases the USB connection (receiver stays). */
    fun close() {
        running = false
        val thread = readThread
        readThread = null
        if (thread != null) {
            try {
                thread.join(THREAD_JOIN_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (thread.isAlive) {
                Log.w(TAG, "reader thread still alive after ${THREAD_JOIN_MS}ms")
            }
        }

        val conn = connection
        val intf = usbInterface
        connection = null
        usbInterface = null
        endpoint = null
        if (conn != null) {
            if (intf != null) {
                runCatching { conn.releaseInterface(intf) }
            }
            runCatching { conn.close() }
        }
    }

    /** [close] plus unregistering the USB receiver. Call from onDestroy(). */
    fun release() {
        close()
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(usbReceiver) }
            receiverRegistered = false
        }
    }

    // --- reading -----------------------------------------------------------

    private fun startReading(conn: UsbDeviceConnection, ep: UsbEndpoint) {
        val bufferSize = max(ep.maxPacketSize, MIN_BUFFER_SIZE)
        running = true
        val thread = Thread({
            val buffer = ByteArray(bufferSize)
            var emptyStreak = 0
            while (running) {
                val n = try {
                    // bulkTransfer() is the synchronous path for interrupt
                    // endpoints too: the framework builds the same usb_request.
                    conn.bulkTransfer(ep, buffer, buffer.size, READ_TIMEOUT_MS)
                } catch (t: Throwable) {
                    Log.w(TAG, "bulkTransfer threw", t)
                    -1
                }
                if (!running) break

                if (n > 0) {
                    emptyStreak = 0
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(TAG, "raw[$n] ${toHex(buffer, n)}")
                    }
                    listener?.onRawReport(SystemClock.elapsedRealtime(), buffer, n)
                } else {
                    // -1 means timeout or error; timeouts are expected while the
                    // pen is idle, so only a sustained streak is worth a report.
                    emptyStreak++
                    if (emptyStreak == EMPTY_STREAK_LIMIT) {
                        Log.w(TAG, "$emptyStreak consecutive empty transfers")
                        listener?.onStatus("$emptyStreak consecutive empty transfers (pen idle or device gone)")
                    }
                }
            }
            Log.d(TAG, "reader thread exiting")
        }, "hs610-usb-read").apply { isDaemon = true }

        readThread = thread
        thread.start()
    }

    // --- device/endpoint discovery ----------------------------------------

    private fun findReportInterface(device: UsbDevice): UsbInterface? {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (findInterruptIn(intf) != null) return intf
        }
        return null
    }

    private fun findInterruptIn(intf: UsbInterface): UsbEndpoint? {
        var best: UsbEndpoint? = null
        for (i in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_INT &&
                ep.direction == UsbConstants.USB_DIR_IN
            ) {
                if (best == null || ep.maxPacketSize > best.maxPacketSize) {
                    best = ep
                }
            }
        }
        return best
    }

    // --- helpers -----------------------------------------------------------

    /**
     * UC-Logic / Huion firmware stays in legacy mouse mode until the host
     * reads string descriptors 0xC8, 0x64, and 0xC9. Failures are logged but
     * do not abort openDevice().
     */
    private fun initUcLogic(conn: UsbDeviceConnection) {
        val requestType = UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_STANDARD
        for (descIndex in UC_LOGIC_DESC_INDICES) {
            val buffer = ByteArray(DESCRIPTOR_BUF_SIZE)
            val value = (USB_DT_STRING shl 8) or descIndex
            val n = conn.controlTransfer(
                requestType,
                USB_REQ_GET_DESCRIPTOR,
                value,
                USB_LANG_EN_US,
                buffer,
                buffer.size,
                CONTROL_TIMEOUT_MS,
            )
            status("UC-Logic string desc 0x%02x -> %d".format(descIndex, n))
        }
    }

    private fun registerUsbReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Our permission action is app-private (setPackage above); the USB
            // attach/detach broadcasts come from the system, which
            // NOT_EXPORTED receivers still accept.
            appContext.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(usbReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun permissionIntentFlags(): Int {
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // API 31+ rejects implicit mutability; the system fills in
            // EXTRA_DEVICE and EXTRA_PERMISSION_GRANTED before delivery.
            flags = flags or PendingIntent.FLAG_MUTABLE
        }
        return flags
    }

    private fun status(message: String) {
        Log.i(TAG, message)
        listener?.onStatus(message)
    }

    private fun toHex(data: ByteArray, length: Int): String {
        val sb = StringBuilder(length * 3)
        for (i in 0 until length) {
            if (i > 0) sb.append(' ')
            val value = data[i].toInt() and 0xFF
            sb.append(HEX_DIGITS[value ushr 4]).append(HEX_DIGITS[value and 0x0F])
        }
        return sb.toString()
    }

    companion object {
        private const val TAG = "Hs610UsbReader"

        /** UC-Logic / Huion, 9580 decimal. */
        const val VENDOR_ID = 0x256C

        /**
         * 0x0064 (100) is the retail Huion Tablet_HS610; 0x006d (109) is the
         * other firmware/board revision. Accepting both costs nothing and
         * avoids "device not found" with a perfectly valid tablet.
         */
        val PRODUCT_IDS: Set<Int> = setOf(0x0064, 0x006D)

        private const val VID_HEX = "256c"
        private const val PID_HEX = "0064/006d"
        private const val ACTION_USB_PERMISSION =
            "com.example.hs610bridge.action.USB_PERMISSION"
        private const val READ_TIMEOUT_MS = 200
        private const val MIN_BUFFER_SIZE = 64
        private const val EMPTY_STREAK_LIMIT = 25
        private const val THREAD_JOIN_MS = 500L
        private const val HEX_DIGITS = "0123456789abcdef"

        private const val USB_REQ_GET_DESCRIPTOR = 0x06
        private const val USB_DT_STRING = 0x03
        private const val USB_LANG_EN_US = 0x0409
        private const val DESCRIPTOR_BUF_SIZE = 256
        private const val CONTROL_TIMEOUT_MS = 1000
        private val UC_LOGIC_DESC_INDICES = intArrayOf(0xC8, 0x64, 0xC9)

        fun isTarget(device: UsbDevice): Boolean =
            device.vendorId == VENDOR_ID && device.productId in PRODUCT_IDS

        private fun describe(device: UsbDevice): String =
            "%04x:%04x %s".format(device.vendorId, device.productId, device.deviceName)
    }
}

/**
 * API 33 split getParcelableExtra(); keeping one helper avoids an AndroidX
 * dependency just for IntentCompat.
 */
@Suppress("DEPRECATION")
internal fun Intent.usbDeviceExtra(): UsbDevice? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    } else {
        getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }
