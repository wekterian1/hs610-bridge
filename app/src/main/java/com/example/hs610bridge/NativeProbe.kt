package com.example.hs610bridge

/**
 * Guarded probe so the packaged .so never crashes the app when it is absent
 * (e.g. before scripts/build-native.sh has been run).
 */
object NativeProbe {

    @Volatile
    private var loaded = false

    fun pointerSizeOrNull(): Int? {
        return try {
            if (!loaded) {
                System.loadLibrary("hs610_bridge")
                loaded = true
            }
            pointerSize()
        } catch (t: Throwable) {
            null
        }
    }

    private external fun pointerSize(): Int
}
