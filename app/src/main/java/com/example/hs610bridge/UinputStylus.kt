package com.example.hs610bridge

/**
 * Task 7: JNI wrapper for the /dev/uinput virtual stylus and Krita shortcut keyboard.
 *
 * Uses the same guarded System.loadLibrary("hs610_bridge") pattern as [NativeProbe]
 * so missing or not-yet-rebuilt native symbols never crash the app.
 */
object UinputStylus {

    // Linux input-event-codes.h keycodes (must match bits enabled in uinput_daemon.c / uinput_stylus.c)
    const val KEY_ESC = 1
    const val KEY_1 = 2
    const val KEY_2 = 3
    const val KEY_3 = 4
    const val KEY_4 = 5
    const val KEY_5 = 6
    const val KEY_6 = 7
    const val KEY_7 = 8
    const val KEY_8 = 9
    const val KEY_9 = 10
    const val KEY_0 = 11
    const val KEY_MINUS = 12
    const val KEY_EQUAL = 13
    const val KEY_TAB = 15
    const val KEY_E = 18
    const val KEY_R = 19
    const val KEY_T = 20
    const val KEY_Y = 21
    const val KEY_I = 23
    const val KEY_O = 24
    const val KEY_LEFTBRACE = 26
    const val KEY_RIGHTBRACE = 27
    const val KEY_ENTER = 28
    const val KEY_LEFTCTRL = 29
    const val KEY_S = 31
    const val KEY_D = 32
    const val KEY_F = 33
    const val KEY_G = 34
    const val KEY_K = 37
    const val KEY_L = 38
    const val KEY_LEFTSHIFT = 42
    const val KEY_Z = 44
    const val KEY_X = 45
    const val KEY_C = 46
    const val KEY_V = 47
    const val KEY_B = 48
    const val KEY_M = 50
    const val KEY_LEFTALT = 56
    const val KEY_SPACE = 57
    const val KEY_F1 = 59
    const val KEY_F2 = 60
    const val KEY_F3 = 61
    const val KEY_F4 = 62
    const val KEY_F5 = 63
    const val KEY_F6 = 64
    const val KEY_F7 = 65
    const val KEY_F8 = 66
    const val KEY_F9 = 67
    const val KEY_F10 = 68
    const val KEY_F11 = 87
    const val KEY_F12 = 88
    const val KEY_DELETE = 111

    const val ERR_NATIVE_UNAVAILABLE = -38 // -ENOSYS

    data class ShortcutBinding(
        val keyCode: Int,
        val modifier1: Int? = null,
        val modifier2: Int? = null,
        val label: String = "",
        val modifier3: Int? = null,
    )

    /**
     * Default Krita shortcut mapping for the Huion HS610's 12 auxiliary express keys (bits 0..11).
     */
    val DEFAULT_KRITA_AUX_BINDINGS: List<ShortcutBinding> = listOf(
        ShortcutBinding(keyCode = KEY_Z, modifier1 = KEY_LEFTCTRL, label = "Undo"),
        ShortcutBinding(keyCode = KEY_Z, modifier1 = KEY_LEFTCTRL, modifier2 = KEY_LEFTSHIFT, label = "Redo"),
        ShortcutBinding(keyCode = KEY_B, label = "Brush"),
        ShortcutBinding(keyCode = KEY_E, label = "Eraser"),
        ShortcutBinding(keyCode = KEY_LEFTBRACE, label = "Brush Size -"),
        ShortcutBinding(keyCode = KEY_RIGHTBRACE, label = "Brush Size +"),
        ShortcutBinding(keyCode = KEY_SPACE, label = "Pan"),
        ShortcutBinding(keyCode = KEY_LEFTCTRL, label = "Color Picker"),
        ShortcutBinding(keyCode = KEY_M, label = "Mirror"),
        ShortcutBinding(keyCode = KEY_DELETE, label = "Clear"),
        ShortcutBinding(keyCode = KEY_TAB, label = "Canvas Only"),
        ShortcutBinding(keyCode = KEY_EQUAL, modifier1 = KEY_LEFTCTRL, label = "Zoom In"),
    )

    @Volatile
    private var loaded = false

    @Volatile
    private var lastAuxMask = 0

    private fun ensureLoaded(): Boolean {
        if (loaded) return true
        return try {
            System.loadLibrary("hs610_bridge")
            loaded = true
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun open(maxX: Int, maxY: Int): Int {
        if (!ensureLoaded()) return ERR_NATIVE_UNAVAILABLE
        lastAuxMask = 0
        return try {
            nativeOpen(maxX, maxY)
        } catch (_: Throwable) {
            ERR_NATIVE_UNAVAILABLE
        }
    }

    fun emitStylus(
        x: Int,
        y: Int,
        pressure: Int,
        tiltX: Int,
        tiltY: Int,
        inRange: Boolean,
        tipDown: Boolean,
        btn1: Boolean,
        btn2: Boolean,
    ): Int {
        if (!ensureLoaded()) return ERR_NATIVE_UNAVAILABLE
        return try {
            nativeEmitStylus(x, y, pressure, tiltX, tiltY, inRange, tipDown, btn1, btn2)
        } catch (_: Throwable) {
            ERR_NATIVE_UNAVAILABLE
        }
    }

    fun emitKey(keyCode: Int, down: Boolean): Int {
        if (!ensureLoaded()) return ERR_NATIVE_UNAVAILABLE
        return try {
            nativeEmitKey(keyCode, down)
        } catch (_: Throwable) {
            ERR_NATIVE_UNAVAILABLE
        }
    }

    fun sendShortcut(modifierKeyCode: Int?, keyCode: Int): Int {
        return sendShortcut(modifierKeyCode, null, keyCode)
    }

    fun sendShortcut(modifier1: Int?, modifier2: Int?, keyCode: Int): Int {
        if (modifier1 != null) {
            val r = emitKey(modifier1, true)
            if (r < 0) return r
        }
        if (modifier2 != null) {
            val r = emitKey(modifier2, true)
            if (r < 0) {
                if (modifier1 != null) emitKey(modifier1, false)
                return r
            }
        }
        val pressRes = emitKey(keyCode, true)
        val releaseKeyRes = emitKey(keyCode, false)
        if (modifier2 != null) emitKey(modifier2, false)
        if (modifier1 != null) emitKey(modifier1, false)
        return if (pressRes < 0) pressRes else releaseKeyRes
    }

    fun emitAuxButtons(auxMask: Int) {
        val changed = auxMask xor lastAuxMask
        if (changed == 0) return

        val count = DEFAULT_KRITA_AUX_BINDINGS.size
        for (bit in 0 until count) {
            val bitMask = 1 shl bit
            if ((changed and bitMask) == 0) continue

            val binding = DEFAULT_KRITA_AUX_BINDINGS[bit]
            val pressed = (auxMask and bitMask) != 0
            emitBindingState(binding, pressed)
        }
        lastAuxMask = auxMask
    }

    private fun emitBindingState(binding: ShortcutBinding, down: Boolean) {
        if (binding.keyCode <= 0) return
        if (down) {
            binding.modifier1?.let { emitKey(it, true) }
            binding.modifier2?.let { emitKey(it, true) }
            binding.modifier3?.let { emitKey(it, true) }
            emitKey(binding.keyCode, true)
        } else {
            emitKey(binding.keyCode, false)
            binding.modifier3?.let { emitKey(it, false) }
            binding.modifier2?.let { emitKey(it, false) }
            binding.modifier1?.let { emitKey(it, false) }
        }
    }

    fun close() {
        lastAuxMask = 0
        if (!ensureLoaded()) return
        try {
            nativeClose()
        } catch (_: Throwable) {
            // Ignore when native library does not yet export Task 7 symbols.
        }
    }

    private external fun nativeOpen(maxX: Int, maxY: Int): Int

    private external fun nativeEmitStylus(
        x: Int,
        y: Int,
        pressure: Int,
        tiltX: Int,
        tiltY: Int,
        inRange: Boolean,
        tipDown: Boolean,
        btn1: Boolean,
        btn2: Boolean,
    ): Int

    private external fun nativeEmitKey(keyCode: Int, down: Boolean): Int

    private external fun nativeClose()
}
