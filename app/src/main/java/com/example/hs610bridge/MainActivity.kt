package com.example.hs610bridge

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Task 4: diagnostic screen for the USB transport. It proves the permission
 * flow, the force-claim and the interrupt-IN stream before any parsing exists.
 *
 * Task 8 replaces this screen with the "180° Rotate" / "Full 16:10 Area"
 * switches and the Shizuku UserService binding.
 */
class MainActivity : Activity(), Hs610UsbReader.Listener {

    private lateinit var reader: Hs610UsbReader
    private lateinit var statusView: TextView
    private lateinit var scrollView: ScrollView
    private var reportCount = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        reader = Hs610UsbReader(this, this)
        setContentView(buildUi())

        val pointerSize = NativeProbe.pointerSizeOrNull()
        append(getString(R.string.status_native, pointerSize?.toString() ?: "unavailable"))

        handleUsbIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUsbIntent(intent)
    }

    override fun onDestroy() {
        // Also unregisters the USB attach/detach receiver.
        reader.release()
        super.onDestroy()
    }

    // --- Hs610UsbReader.Listener (invoked on the reader thread) ------------

    override fun onStatus(message: String) {
        runOnUiThread { append(message) }
    }

    override fun onRawReport(uptimeMillis: Long, data: ByteArray, length: Int) {
        reportCount++
        // ~100 reports/s while the pen moves; redraw every Nth to stay cheap.
        if (reportCount % REPORT_UI_STRIDE != 0) return
        val hex = toHex(data, length)
        runOnUiThread { append("#$reportCount: $hex") }
    }

    // --- internals ---------------------------------------------------------

    private fun handleUsbIntent(intent: Intent?) {
        val device = intent?.usbDeviceExtra()
        if (device != null && Hs610UsbReader.isTarget(device)) {
            append(getString(R.string.status_attach_intent, device.deviceName))
            reader.requestPermissionAndOpen(device)
        } else {
            // Cold start from the launcher: pick up an already plugged tablet.
            // findAndConnect() reports its own failures via onStatus().
            reader.findAndConnect()
        }
    }

    private fun buildUi(): ViewGroup {
        val header = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 20f
        }
        val heading = TextView(this).apply {
            text = getString(R.string.status_heading)
            textSize = 13f
            setPadding(0, 16, 0, 8)
        }
        statusView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        scrollView = ScrollView(this).apply { addView(statusView) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(header)
            addView(heading)
            addView(
                scrollView,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            )
        }
    }

    /** Main-thread only: onStatus()/onRawReport() hop here via runOnUiThread. */
    private fun append(line: String) {
        val lines = statusView.text.split('\n').takeLast(MAX_LINES).toMutableList()
        lines += line
        statusView.text = lines.joinToString("\n")
        scrollView.post { scrollView.fullScroll(ScrollView.FOCUS_DOWN) }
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

    private companion object {
        private const val MAX_LINES = 40
        private const val REPORT_UI_STRIDE = 10
        private const val HEX_DIGITS = "0123456789abcdef"
    }
}
