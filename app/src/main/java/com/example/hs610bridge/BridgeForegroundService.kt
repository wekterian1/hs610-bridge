package com.example.hs610bridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Task 8: Foreground service (connectedDevice) bridging raw HS610 USB reports
 * through [Hs610Parser] and [CoordinateMapper] into the Shizuku-launched uinput daemon.
 */
class BridgeForegroundService : Service() {

    data class LiveSnapshot(
        val x: Int = 0,
        val y: Int = 0,
        val pressure: Int = 0,
        val tiltX: Int = 0,
        val tiltY: Int = 0,
        val auxButtons: Int = 0,
        val ringValue: Int = 0,
        val mappedX: Float = 0f,
        val mappedY: Float = 0f,
        val inRange: Boolean = false,
        val tipDown: Boolean = false,
        val btn1: Boolean = false,
        val btn2: Boolean = false,
    )

    interface Listener {
        fun onBridgeStateChanged()
        fun onLogLine(line: String)
        fun onLiveSnapshot(snapshot: LiveSnapshot)
    }

    private val mapper = CoordinateMapper()
    @Volatile
    private var portraitMode = false
    @Volatile
    private var auxBindings: List<UinputStylus.ShortcutBinding> = UinputStylus.DEFAULT_KRITA_AUX_BINDINGS
    @Volatile
    private var ringMode: ShortcutConfig.RingMode = ShortcutConfig.RingMode.BRUSH_SIZE
    @Volatile
    private var penSettings: ShortcutConfig.PenSettings = ShortcutConfig.PenSettings()

    private var usbReader: Hs610UsbReader? = null
    private var floatingOverlay: FloatingShortcutOverlay? = null

    private val daemonLock = Any()
    @Volatile
    private var daemonProcess: Process? = null
    @Volatile
    private var daemonOut: OutputStream? = null
    private val binaryFrame = ByteArray(FRAME_SIZE)
    @Volatile
    private var daemonStarting = false
    @Volatile
    private var lastOpenWidth = 0
    @Volatile
    private var lastOpenHeight = 0

    private var hasLastStylusFrame = false
    private var lastStylusX = 0
    private var lastStylusY = 0
    private var lastStylusPressure = 0
    private var lastStylusTiltX = 0
    private var lastStylusTiltY = 0
    private var lastStylusInRange = false
    private var lastStylusTipDown = false
    private var lastStylusBtn1 = false
    private var lastStylusBtn2 = false

    private var lastAuxMask = 0
    private var lastPenBtn1 = false
    private var lastPenBtn2 = false
    private var lastRingValue = 0
    private var lastRingUptimeMs = 0L
    private var reportCount = 0
    private var unparsedCount = 0
    private var nullServiceCount = 0
    private var emitErrCount = 0

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        startDaemonIfReady()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        stopDaemon()
        updateShizukuStatus("Shizuku binder dead")
    }

    private val usbListener = object : Hs610UsbReader.Listener {
        override fun onStatus(message: String) {
            usbStatus = message
            notifyLog(message)
            notifyStateChanged()
        }

        override fun onRawReport(uptimeMillis: Long, data: ByteArray, length: Int) {
            handleRawReport(uptimeMillis, data, length)
        }
    }

    override fun onCreate() {
        super.onCreate()
        loadPrefsConfig()
        loadShortcutsConfig()
        ensureNotificationChannel()
        startForegroundCompat()

        isRunning = true
        usbStatus = "USB initializing..."
        shizukuStatus = "Shizuku checking..."
        notifyStateChanged()

        usbReader = Hs610UsbReader(this, usbListener).also {
            it.findAndConnect()
        }

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        startDaemonIfReady()
        syncFloatingOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_UPDATE_CONFIG -> {
                applyConfigFromIntent(intent)
            }

            ACTION_RELOAD_SHORTCUTS -> {
                loadShortcutsConfig()
                syncFloatingOverlay()
                notifyLog("Shortcuts reloaded (ring=${ringMode.name}, overlay=${ShortcutConfig.loadOverlayEnabled(this)})")
            }

            else -> {
                if (intent != null && intent.hasExtra(EXTRA_ROTATION)) {
                    applyConfigFromIntent(intent)
                }
                startForegroundCompat()
                startDaemonIfReady()
                usbReader?.findAndConnect()
                syncFloatingOverlay()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        floatingOverlay?.hide()
        floatingOverlay = null

        usbReader?.release()
        usbReader = null

        stopDaemon()

        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)

        usbStatus = "Stopped"
        shizukuStatus = "Disconnected"
        notifyStateChanged()
        super.onDestroy()
    }

    private fun loadPrefsConfig() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rotOrdinal = prefs.getInt(PREF_ROTATION, Rotation.DEG_0.ordinal)
            .coerceIn(0, Rotation.entries.lastIndex)
        mapper.rotation = Rotation.entries[rotOrdinal]
        mapper.fullArea = prefs.getBoolean(PREF_FULL_AREA, true)
        portraitMode = prefs.getBoolean(PREF_PORTRAIT, false)
    }

    private fun loadShortcutsConfig() {
        auxBindings = ShortcutConfig.loadAuxBindings(this)
        ringMode = ShortcutConfig.loadRingMode(this)
        penSettings = ShortcutConfig.loadPenSettings(this)
    }

    private fun syncFloatingOverlay() {
        if (ShortcutConfig.loadOverlayEnabled(this) && Settings.canDrawOverlays(this)) {
            val existing = floatingOverlay
            if (existing == null) {
                val created = FloatingShortcutOverlay(
                    context = this,
                    onShortcutTap = { binding -> emitShortcutTap(binding) },
                    onRingStep = { delta -> emitRing(delta) },
                )
                floatingOverlay = created
                created.show(auxBindings, ringMode)
            } else {
                existing.update(auxBindings, ringMode)
            }
        } else {
            floatingOverlay?.hide()
        }
    }

    private fun applyConfigFromIntent(intent: Intent) {
        if (intent.hasExtra(EXTRA_ROTATION)) {
            val ordinal = intent.getIntExtra(EXTRA_ROTATION, mapper.rotation.ordinal)
                .coerceIn(0, Rotation.entries.lastIndex)
            mapper.rotation = Rotation.entries[ordinal]
        }
        if (intent.hasExtra(EXTRA_FULL_AREA)) {
            mapper.fullArea = intent.getBooleanExtra(EXTRA_FULL_AREA, mapper.fullArea)
        }
        if (intent.hasExtra(EXTRA_PORTRAIT)) {
            val newPortrait = intent.getBooleanExtra(EXTRA_PORTRAIT, portraitMode)
            if (newPortrait != portraitMode) {
                portraitMode = newPortrait
                reopenUinputForCurrentArea()
            }
        }
        notifyLog(
            "Config updated: rot=${mapper.rotation.degrees}°, " +
                "full=${mapper.fullArea}, portrait=$portraitMode"
        )
    }

    private fun currentArea(): CoordinateMapper.Area =
        if (portraitMode) {
            CoordinateMapper.REDMI_PAD_2_PORTRAIT
        } else {
            CoordinateMapper.REDMI_PAD_2_LANDSCAPE
        }

    private fun startDaemonIfReady() {
        if (!Shizuku.pingBinder()) {
            updateShizukuStatus("Shizuku not running")
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            updateShizukuStatus("Shizuku permission required")
            return
        }
        synchronized(daemonLock) {
            if (daemonProcess != null || daemonStarting) {
                return
            }
            daemonStarting = true
        }

        val bin = File(applicationInfo.nativeLibraryDir, DAEMON_BINARY_NAME)
        if (!bin.exists()) {
            synchronized(daemonLock) {
                daemonStarting = false
            }
            updateShizukuStatus("Missing native daemon: ${bin.absolutePath} (run scripts/build-native.sh in Termux)")
            return
        }

        val area = currentArea()
        val maxX = area.screenWidth - 1
        val maxY = area.screenHeight - 1
        val shizukuVer = runCatching { Shizuku.getVersion() }.getOrDefault(-1)
        val shizukuUid = runCatching { Shizuku.getUid() }.getOrDefault(-1)
        updateShizukuStatus("Starting uinput daemon (v$shizukuVer, uid=$shizukuUid)...")

        try {
            val cmd = arrayOf(bin.absolutePath, maxX.toString(), maxY.toString(), "--bin")
            val process = Shizuku::class.java
                .getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java,
                )
                .apply { isAccessible = true }
                .invoke(null, cmd, null, null) as Process
            val out = process.outputStream
            synchronized(daemonLock) {
                daemonProcess = process
                daemonOut = out
                daemonStarting = false
                lastAuxMask = 0
                lastPenBtn1 = false
                lastPenBtn2 = false
                hasLastStylusFrame = false
                lastOpenWidth = maxX
                lastOpenHeight = maxY
            }
            spawnReaderThreads(process)
        } catch (t: Throwable) {
            synchronized(daemonLock) {
                daemonProcess = null
                daemonOut = null
                daemonStarting = false
                hasLastStylusFrame = false
            }
            updateShizukuStatus("Shizuku newProcess failed: ${t.javaClass.simpleName}: ${t.message}")
            Log.w(TAG, "Shizuku.newProcess failed", t)
        }
    }

    private fun spawnReaderThreads(process: Process) {
        Thread({
            try {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.startsWith("READY")) {
                            val area = currentArea()
                            updateShizukuStatus("Connected (uinput ${area.screenWidth}x${area.screenHeight})")
                        } else if (line.startsWith("ERR")) {
                            updateShizukuStatus("uinput daemon $line")
                        } else if (line.isNotBlank()) {
                            notifyLog("daemon stdout: $line")
                        }
                    }
                }
            } catch (t: Throwable) {
                if (isRunning) {
                    notifyLog("daemon stdout reader error: ${t.message}")
                }
            } finally {
                val wasCurrent = synchronized(daemonLock) {
                    if (daemonProcess === process) {
                        daemonProcess = null
                        daemonOut = null
                        lastAuxMask = 0
                        lastPenBtn1 = false
                        lastPenBtn2 = false
                        hasLastStylusFrame = false
                        true
                    } else {
                        false
                    }
                }
                if (wasCurrent && isRunning) {
                    updateShizukuStatus("uinput daemon exited")
                }
            }
        }, "uinput-daemon-stdout").start()

        Thread({
            try {
                BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isNotBlank()) {
                            notifyLog("daemon stderr: $line")
                        }
                    }
                }
            } catch (t: Throwable) {
                if (isRunning) {
                    notifyLog("daemon stderr reader error: ${t.message}")
                }
            }
        }, "uinput-daemon-stderr").start()
    }

    private fun reopenUinputForCurrentArea() {
        val area = currentArea()
        val maxX = area.screenWidth - 1
        val maxY = area.screenHeight - 1
        if (lastOpenWidth == maxX && lastOpenHeight == maxY && shizukuStatus.startsWith("Connected")) {
            return
        }
        synchronized(daemonLock) {
            val out = daemonOut ?: return
            try {
                writeBinaryResizeLocked(out, maxX, maxY)
                out.flush()
                lastOpenWidth = maxX
                lastOpenHeight = maxY
                lastAuxMask = 0
                lastPenBtn1 = false
                lastPenBtn2 = false
                hasLastStylusFrame = false
            } catch (t: Throwable) {
                updateShizukuStatus("daemon resize error: ${t.message}")
            }
        }
    }

    private fun stopDaemon() {
        val process: Process?
        val out: OutputStream?
        synchronized(daemonLock) {
            process = daemonProcess
            out = daemonOut
            daemonProcess = null
            daemonOut = null
            daemonStarting = false
            lastAuxMask = 0
            lastPenBtn1 = false
            lastPenBtn2 = false
            hasLastStylusFrame = false
        }
        if (out != null) {
            runCatching {
                val quitFrame = ByteArray(FRAME_SIZE)
                quitFrame[0] = CMD_QUIT
                out.write(quitFrame, 0, FRAME_SIZE)
                out.flush()
                out.close()
            }
        }
        if (process != null) {
            runCatching { process.destroy() }
        }
    }

    private fun putLe16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putLe32(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeBinaryKeyLocked(out: OutputStream, keyCode: Int, down: Boolean) {
        binaryFrame.fill(0, 0, FRAME_SIZE)
        binaryFrame[0] = CMD_KEY
        binaryFrame[1] = if (down) 1 else 0
        putLe16(binaryFrame, 2, keyCode)
        out.write(binaryFrame, 0, FRAME_SIZE)
    }

    private fun writeBinaryResizeLocked(out: OutputStream, maxX: Int, maxY: Int) {
        binaryFrame.fill(0, 0, FRAME_SIZE)
        binaryFrame[0] = CMD_RESIZE
        putLe32(binaryFrame, 8, maxX)
        putLe32(binaryFrame, 12, maxY)
        out.write(binaryFrame, 0, FRAME_SIZE)
    }

    private fun writeBinaryStylusLocked(
        out: OutputStream,
        x: Int,
        y: Int,
        pressure: Int,
        tiltX: Int,
        tiltY: Int,
        inRange: Boolean,
        tipDown: Boolean,
        btn1: Boolean,
        btn2: Boolean,
    ) {
        binaryFrame[0] = CMD_STYLUS
        var flags = 0
        if (inRange) flags = flags or 0x01
        if (tipDown) flags = flags or 0x02
        if (btn1) flags = flags or 0x04
        if (btn2) flags = flags or 0x08
        binaryFrame[1] = flags.toByte()
        putLe16(binaryFrame, 2, tiltX)
        putLe16(binaryFrame, 4, tiltY)
        putLe16(binaryFrame, 6, pressure)
        putLe32(binaryFrame, 8, x)
        putLe32(binaryFrame, 12, y)
        binaryFrame[16] = 0
        binaryFrame[17] = 0
        binaryFrame[18] = 0
        binaryFrame[19] = 0
        out.write(binaryFrame, 0, FRAME_SIZE)
        out.flush()
    }

    private fun writeBindingStateLocked(
        out: OutputStream,
        binding: UinputStylus.ShortcutBinding,
        pressed: Boolean,
    ) {
        if (binding.keyCode <= 0) return
        if (pressed) {
            binding.modifier1?.takeIf { it > 0 }?.let { writeBinaryKeyLocked(out, it, true) }
            binding.modifier2?.takeIf { it > 0 }?.let { writeBinaryKeyLocked(out, it, true) }
            binding.modifier3?.takeIf { it > 0 }?.let { writeBinaryKeyLocked(out, it, true) }
            writeBinaryKeyLocked(out, binding.keyCode, true)
        } else {
            writeBinaryKeyLocked(out, binding.keyCode, false)
            binding.modifier3?.takeIf { it > 0 }?.let { writeBinaryKeyLocked(out, it, false) }
            binding.modifier2?.takeIf { it > 0 }?.let { writeBinaryKeyLocked(out, it, false) }
            binding.modifier1?.takeIf { it > 0 }?.let { writeBinaryKeyLocked(out, it, false) }
        }
    }

    private fun emitAuxButtons(auxMask: Int) {
        synchronized(daemonLock) {
            val out = daemonOut ?: return
            val changed = auxMask xor lastAuxMask
            if (changed == 0) return

            val bindings = auxBindings
            try {
                for (bit in bindings.indices) {
                    val bitMask = 1 shl bit
                    if ((changed and bitMask) == 0) continue

                    val binding = bindings[bit]
                    if (binding.keyCode <= 0) continue

                    val pressed = (auxMask and bitMask) != 0
                    writeBindingStateLocked(out, binding, pressed)
                }
                out.flush()
                lastAuxMask = auxMask
            } catch (t: Throwable) {
                val ec = ++emitErrCount
                if (ec == 1 || ec % 50 == 0) {
                    notifyLog("emitAuxButtons exception: ${t.message}")
                }
            }
        }
    }

    fun emitShortcutTap(binding: UinputStylus.ShortcutBinding) {
        if (binding.keyCode <= 0) return
        synchronized(daemonLock) {
            val out = daemonOut ?: run {
                notifyLog("Shortcut tap ignored: uinput daemon not connected")
                return
            }
            try {
                writeBindingStateLocked(out, binding, true)
                writeBindingStateLocked(out, binding, false)
                out.flush()
            } catch (t: Throwable) {
                val ec = ++emitErrCount
                if (ec == 1 || ec % 50 == 0) {
                    notifyLog("emitShortcutTap exception: ${t.message}")
                }
            }
        }
    }

    private fun emitRing(delta: Int) {
        if (delta == 0) return
        val steps = abs(delta).coerceAtMost(MAX_RING_STEPS)
        val currentRingMode = ringMode
        synchronized(daemonLock) {
            val out = daemonOut ?: return
            try {
                when (currentRingMode) {
                    ShortcutConfig.RingMode.BRUSH_SIZE -> {
                        val keyCode = if (delta > 0) UinputStylus.KEY_RIGHTBRACE else UinputStylus.KEY_LEFTBRACE
                        for (i in 0 until steps) {
                            writeBinaryKeyLocked(out, keyCode, true)
                            writeBinaryKeyLocked(out, keyCode, false)
                        }
                    }

                    ShortcutConfig.RingMode.ZOOM -> {
                        val keyCode = if (delta > 0) UinputStylus.KEY_EQUAL else UinputStylus.KEY_MINUS
                        writeBinaryKeyLocked(out, UinputStylus.KEY_LEFTCTRL, true)
                        for (i in 0 until steps) {
                            writeBinaryKeyLocked(out, keyCode, true)
                            writeBinaryKeyLocked(out, keyCode, false)
                        }
                        writeBinaryKeyLocked(out, UinputStylus.KEY_LEFTCTRL, false)
                    }
                }
                out.flush()
            } catch (t: Throwable) {
                val ec = ++emitErrCount
                if (ec == 1 || ec % 50 == 0) {
                    notifyLog("emitRing exception: ${t.message}")
                }
            }
        }
    }

    private fun handleRawReport(uptimeMillis: Long, data: ByteArray, length: Int) {
        val event = Hs610Parser.parse(data, length)
        if (event == null) {
            val uc = ++unparsedCount
            if (uc == 1 || uc % 25 == 0) {
                notifyLog("Unparsed USB[$length]: ${formatHex(data, length.coerceAtMost(16))}")
            }
            return
        }
        val statusNibble = data[1].toInt() and STATUS_MASK
        val area = currentArea()

        when (statusNibble) {
            STATUS_AUX_KEYS -> {
                emitAuxButtons(event.auxButtons)
                val snap = LiveSnapshot(
                    auxButtons = event.auxButtons,
                    mappedX = latestSnapshot.mappedX,
                    mappedY = latestSnapshot.mappedY,
                )
                latestSnapshot = snap
                notifySnapshot(snap)
            }

            STATUS_TOUCH_RING -> {
                var delta = 0
                if (event.ringValue != 0) {
                    if (lastRingValue in 1..RING_MAX && (uptimeMillis - lastRingUptimeMs) <= RING_RESET_MS) {
                        delta = event.ringValue - lastRingValue
                        if (delta > RING_HALF) delta -= RING_MAX
                        else if (delta < -RING_HALF) delta += RING_MAX
                    }
                    lastRingValue = event.ringValue
                    lastRingUptimeMs = uptimeMillis

                    if (delta != 0) {
                        emitRing(delta)
                    }
                }
                val snap = LiveSnapshot(
                    ringValue = event.ringValue,
                    mappedX = latestSnapshot.mappedX,
                    mappedY = latestSnapshot.mappedY,
                )
                latestSnapshot = snap
                notifySnapshot(snap)
            }

            else -> {
                val mapped = mapper.mapToPixels(
                    event.x,
                    event.y,
                    event.tiltX.toFloat(),
                    event.tiltY.toFloat(),
                    area,
                )
                val px = mapped.x.roundToInt().coerceIn(0, area.screenWidth - 1)
                val py = mapped.y.roundToInt().coerceIn(0, area.screenHeight - 1)
                val tx = mapped.tiltX.roundToInt()
                val ty = mapped.tiltY.roundToInt()

                val settings = penSettings
                val outPressure = if (!settings.pressureEnabled) {
                    if (event.tipDown) 4096 else 0
                } else if (event.pressure > 0) {
                    ((event.pressure / 8191.0).pow(settings.pressureCurve.gamma.toDouble()) * 8191.0)
                        .roundToInt()
                        .coerceIn(0, 8191)
                } else {
                    0
                }
                val outTiltX = if (!settings.tiltEnabled) {
                    0
                } else {
                    (if (settings.invertTiltX) -tx else tx).coerceIn(-60, 60)
                }
                val outTiltY = if (!settings.tiltEnabled) {
                    0
                } else {
                    (if (settings.invertTiltY) -ty else ty).coerceIn(-60, 60)
                }

                val btn1Binding = settings.penBtn1Action.toShortcutBinding()
                val btn2Binding = settings.penBtn2Action.toShortcutBinding()
                val nativeBtn1 = if (btn1Binding == null) event.penBtn1 else false
                val nativeBtn2 = if (btn2Binding == null) event.penBtn2 else false

                var emitRes: Int? = null
                synchronized(daemonLock) {
                    val out = daemonOut
                    if (out == null) {
                        val nc = ++nullServiceCount
                        if (nc == 1 || nc % 50 == 0) {
                            notifyLog("Pen dropped (#$nc): Shizuku daemon null ($shizukuStatus)")
                        }
                    } else {
                        try {
                            var wroteKey = false
                            if (btn1Binding != null) {
                                if (event.penBtn1 != lastPenBtn1) {
                                    writeBindingStateLocked(out, btn1Binding, event.penBtn1)
                                    lastPenBtn1 = event.penBtn1
                                    wroteKey = true
                                }
                            } else {
                                lastPenBtn1 = false
                            }
                            if (btn2Binding != null) {
                                if (event.penBtn2 != lastPenBtn2) {
                                    writeBindingStateLocked(out, btn2Binding, event.penBtn2)
                                    lastPenBtn2 = event.penBtn2
                                    wroteKey = true
                                }
                            } else {
                                lastPenBtn2 = false
                            }

                            val isDuplicate = hasLastStylusFrame &&
                                px == lastStylusX &&
                                py == lastStylusY &&
                                outPressure == lastStylusPressure &&
                                outTiltX == lastStylusTiltX &&
                                outTiltY == lastStylusTiltY &&
                                event.inRange == lastStylusInRange &&
                                nativeBtn1 == lastStylusBtn1 &&
                                nativeBtn2 == lastStylusBtn2 &&
                                event.tipDown == lastStylusTipDown

                            if (!isDuplicate) {
                                writeBinaryStylusLocked(
                                    out,
                                    px,
                                    py,
                                    outPressure,
                                    outTiltX,
                                    outTiltY,
                                    event.inRange,
                                    event.tipDown,
                                    nativeBtn1,
                                    nativeBtn2,
                                )
                                hasLastStylusFrame = true
                                lastStylusX = px
                                lastStylusY = py
                                lastStylusPressure = outPressure
                                lastStylusTiltX = outTiltX
                                lastStylusTiltY = outTiltY
                                lastStylusInRange = event.inRange
                                lastStylusTipDown = event.tipDown
                                lastStylusBtn1 = nativeBtn1
                                lastStylusBtn2 = nativeBtn2
                            } else if (wroteKey) {
                                out.flush()
                            }
                            emitRes = 0
                        } catch (t: Throwable) {
                            val ec = ++emitErrCount
                            if (ec == 1 || ec % 50 == 0) {
                                notifyLog("emitStylus exception: ${t.message}")
                            }
                        }
                    }
                }

                val count = ++reportCount
                if (count == 1 || (listener != null && count % 50 == 0)) {
                    notifyLog(
                        "Pen #$count: raw=(${event.x},${event.y}) p=$outPressure -> px=($px,$py) emit=${emitRes ?: "null"}"
                    )
                }
                if (listener != null && (count % SNAPSHOT_STRIDE == 0 || !event.inRange)) {
                    val snap = LiveSnapshot(
                        x = event.x,
                        y = event.y,
                        pressure = outPressure,
                        tiltX = outTiltX,
                        tiltY = outTiltY,
                        mappedX = mapped.x,
                        mappedY = mapped.y,
                        inRange = event.inRange,
                        tipDown = event.tipDown,
                        btn1 = event.penBtn1,
                        btn2 = event.penBtn2,
                    )
                    latestSnapshot = snap
                    notifySnapshot(snap)
                }
            }
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundCompat() {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, BridgeForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    null,
                    getString(R.string.btn_stop),
                    stopPendingIntent,
                ).build()
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateShizukuStatus(status: String) {
        shizukuStatus = status
        notifyLog(status)
        notifyStateChanged()
    }

    private fun notifyStateChanged() {
        listener?.onBridgeStateChanged()
    }

    private fun notifyLog(line: String) {
        Log.i(TAG, line)
        synchronized(logLock) {
            if (recentLogs.size >= MAX_LOG_HISTORY) {
                recentLogs.removeFirst()
            }
            recentLogs.addLast(line)
        }
        listener?.onLogLine(line)
    }

    private fun formatHex(data: ByteArray, length: Int): String {
        val sb = StringBuilder(length * 3)
        for (i in 0 until length) {
            if (i > 0) sb.append(' ')
            val v = data[i].toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    private fun notifySnapshot(snapshot: LiveSnapshot) {
        listener?.onLiveSnapshot(snapshot)
    }

    companion object {
        private const val TAG = "BridgeFgService"
        private const val CHANNEL_ID = "hs610_bridge_channel"
        private const val NOTIF_ID = 1001
        private const val DAEMON_BINARY_NAME = "libhs610_uinputd.so"

        private const val STATUS_MASK = 0xF0
        private const val STATUS_AUX_KEYS = 0xE0
        private const val STATUS_TOUCH_RING = 0xF0

        private const val RING_MAX = 12
        private const val RING_HALF = 6
        private const val RING_RESET_MS = 400L
        private const val MAX_RING_STEPS = 4
        private const val SNAPSHOT_STRIDE = 12

        private const val FRAME_SIZE = 20
        private const val CMD_STYLUS: Byte = 'S'.code.toByte()
        private const val CMD_KEY: Byte = 'K'.code.toByte()
        private const val CMD_RESIZE: Byte = 'R'.code.toByte()
        private const val CMD_QUIT: Byte = 'Q'.code.toByte()

        const val ACTION_START = "com.example.hs610bridge.action.START_BRIDGE"
        const val ACTION_STOP = "com.example.hs610bridge.action.STOP_BRIDGE"
        const val ACTION_UPDATE_CONFIG = "com.example.hs610bridge.action.UPDATE_CONFIG"
        const val ACTION_RELOAD_SHORTCUTS = "com.example.hs610bridge.action.RELOAD_SHORTCUTS"

        const val EXTRA_ROTATION = "extra_rotation"
        const val EXTRA_FULL_AREA = "extra_full_area"
        const val EXTRA_PORTRAIT = "extra_portrait"

        const val PREFS_NAME = "hs610_prefs"
        const val PREF_ROTATION = "rotation"
        const val PREF_FULL_AREA = "full_area"
        const val PREF_PORTRAIT = "portrait"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var usbStatus: String = "Idle"
            private set

        @Volatile
        var shizukuStatus: String = "Not bound"
            private set

        @Volatile
        var latestSnapshot: LiveSnapshot = LiveSnapshot()
            private set

        @Volatile
        var listener: Listener? = null

        private const val MAX_LOG_HISTORY = 60
        private val logLock = Any()
        private val recentLogs = ArrayDeque<String>()

        fun getRecentLogs(): List<String> = synchronized(logLock) { recentLogs.toList() }

        fun start(context: Context, rotation: Rotation, fullArea: Boolean, portrait: Boolean) {
            val intent = Intent(context, BridgeForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ROTATION, rotation.ordinal)
                putExtra(EXTRA_FULL_AREA, fullArea)
                putExtra(EXTRA_PORTRAIT, portrait)
            }
            context.startForegroundService(intent)
        }

        fun updateConfig(context: Context, rotation: Rotation, fullArea: Boolean, portrait: Boolean) {
            if (!isRunning) return
            val intent = Intent(context, BridgeForegroundService::class.java).apply {
                action = ACTION_UPDATE_CONFIG
                putExtra(EXTRA_ROTATION, rotation.ordinal)
                putExtra(EXTRA_FULL_AREA, fullArea)
                putExtra(EXTRA_PORTRAIT, portrait)
            }
            context.startService(intent)
        }

        fun reloadShortcuts(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, BridgeForegroundService::class.java).apply {
                action = ACTION_RELOAD_SHORTCUTS
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BridgeForegroundService::class.java))
        }
    }
}
