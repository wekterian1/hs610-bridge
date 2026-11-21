package com.example.hs610bridge

/**
 * Parsed state from a single 12-byte Huion HS610 (UC-Logic) HID report.
 */
data class PenEvent(
    val x: Int = 0,
    val y: Int = 0,
    val pressure: Int = 0,
    val tiltX: Int = 0,
    val tiltY: Int = 0,
    val inRange: Boolean = false,
    val tipDown: Boolean = false,
    val penBtn1: Boolean = false,
    val penBtn2: Boolean = false,
    val auxButtons: Int = 0,
    val ringValue: Int = 0,
)

/**
 * Task 5: 12-byte UC-Logic / Huion HS610 HID report parser.
 *
 * No Android framework types are referenced so the parser can be unit-tested
 * on the JVM.
 */
object Hs610Parser {

    const val MIN_REPORT_LENGTH = 12

    private const val STATUS_MASK = 0xF0
    private const val STATUS_AUX_KEYS = 0xE0
    private const val STATUS_TOUCH_RING = 0xF0

    private const val BIT_IN_RANGE = 0x80
    private const val BIT_TIP_DOWN = 0x01
    private const val BIT_PEN_BTN1 = 0x02
    private const val BIT_PEN_BTN2 = 0x04

    /**
     * Parses a raw UC-Logic/Huion report (e.g. report ID 0x08, 0x07, or 0x0A).
     * Returns null if fewer than [MIN_REPORT_LENGTH] bytes are available.
     */
    fun parse(data: ByteArray, length: Int = data.size): PenEvent? {
        if (length < MIN_REPORT_LENGTH || data.size < length) return null

        val statusByte = data[1].toInt() and 0xFF
        return when (statusByte and STATUS_MASK) {
            STATUS_AUX_KEYS -> {
                val auxButtons = u16(data[4], data[5])
                PenEvent(auxButtons = auxButtons)
            }

            STATUS_TOUCH_RING -> {
                val ringValue = data[5].toInt() and 0xFF
                PenEvent(ringValue = ringValue)
            }

            else -> {
                val x = (data[2].toInt() and 0xFF) or
                    ((data[3].toInt() and 0xFF) shl 8) or
                    ((data[8].toInt() and 0xFF) shl 16)
                val y = u16(data[4], data[5])
                val pressure = u16(data[6], data[7])
                // Byte.toInt() sign-extends 8-bit signed tilt degrees directly.
                val tiltX = data[10].toInt()
                val tiltY = data[11].toInt()

                PenEvent(
                    x = x,
                    y = y,
                    pressure = pressure,
                    tiltX = tiltX,
                    tiltY = tiltY,
                    inRange = (statusByte and BIT_IN_RANGE) != 0,
                    tipDown = (statusByte and BIT_TIP_DOWN) != 0,
                    penBtn1 = (statusByte and BIT_PEN_BTN1) != 0,
                    penBtn2 = (statusByte and BIT_PEN_BTN2) != 0,
                )
            }
        }
    }

    private fun u16(low: Byte, high: Byte): Int =
        (low.toInt() and 0xFF) or ((high.toInt() and 0xFF) shl 8)
}
