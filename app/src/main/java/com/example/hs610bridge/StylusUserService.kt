package com.example.hs610bridge

import kotlin.math.abs
import kotlin.system.exitProcess

/**
 * Task 8: Shizuku UserService running with shell/root privileges to create and
 * feed the /dev/uinput virtual stylus and Krita shortcut keyboard.
 */
class StylusUserService : IStylusService.Stub() {

    override fun open(maxX: Int, maxY: Int): Int =
        UinputStylus.open(maxX, maxY)

    override fun emitStylus(
        x: Int,
        y: Int,
        pressure: Int,
        tiltX: Int,
        tiltY: Int,
        inRange: Boolean,
        tipDown: Boolean,
        btn1: Boolean,
        btn2: Boolean,
    ): Int = UinputStylus.emitStylus(
        x = x,
        y = y,
        pressure = pressure,
        tiltX = tiltX,
        tiltY = tiltY,
        inRange = inRange,
        tipDown = tipDown,
        btn1 = btn1,
        btn2 = btn2,
    )

    override fun emitAuxButtons(mask: Int): Int {
        UinputStylus.emitAuxButtons(mask)
        return 0
    }

    override fun emitRing(delta: Int): Int {
        if (delta == 0) return 0
        val steps = abs(delta).coerceAtMost(MAX_RING_STEPS)
        val keyCode = if (delta > 0) UinputStylus.KEY_RIGHTBRACE else UinputStylus.KEY_LEFTBRACE
        for (i in 0 until steps) {
            val res = UinputStylus.sendShortcut(null, keyCode)
            if (res < 0) return res
        }
        return 0
    }

    override fun close() {
        UinputStylus.close()
    }

    override fun destroy() {
        UinputStylus.close()
        exitProcess(0)
    }

    companion object {
        private const val MAX_RING_STEPS = 4
    }
}
