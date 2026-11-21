package com.example.hs610bridge

import android.content.Context
import android.content.res.Configuration
import org.json.JSONObject
import java.util.Locale

/**
 * Persistence and presets for Krita auxiliary express keys (K1–K12), touch ring,
 * pen/tilt behavior, and app language.
 */
object ShortcutConfig {

    enum class RingMode {
        BRUSH_SIZE,
        ZOOM,
    }

    enum class PressureCurve(val gamma: Float) {
        SOFT(0.7f),
        LINEAR(1.0f),
        FIRM(1.4f),
    }

    enum class PenButtonAction {
        NATIVE,
        ERASER_E,
        PICKER_CTRL,
        UNDO_CTRL_Z,
        PAN_SPACE;

        fun toShortcutBinding(): UinputStylus.ShortcutBinding? = when (this) {
            NATIVE -> null
            ERASER_E -> UinputStylus.ShortcutBinding(UinputStylus.KEY_E, label = "Eraser")
            PICKER_CTRL -> UinputStylus.ShortcutBinding(UinputStylus.KEY_LEFTCTRL, label = "Color Picker")
            UNDO_CTRL_Z -> UinputStylus.ShortcutBinding(UinputStylus.KEY_Z, UinputStylus.KEY_LEFTCTRL, label = "Undo")
            PAN_SPACE -> UinputStylus.ShortcutBinding(UinputStylus.KEY_SPACE, label = "Pan")
        }
    }

    data class PenSettings(
        val pressureEnabled: Boolean = true,
        val pressureCurve: PressureCurve = PressureCurve.LINEAR,
        val tiltEnabled: Boolean = true,
        val invertTiltX: Boolean = false,
        val invertTiltY: Boolean = false,
        val penBtn1Action: PenButtonAction = PenButtonAction.NATIVE,
        val penBtn2Action: PenButtonAction = PenButtonAction.NATIVE,
    )

    enum class AppLanguage(val tag: String) {
        TR("tr"),
        EN("en"),
    }

    const val AUX_KEY_COUNT = 12
    private const val PREF_AUX_PREFIX = "aux_key_"
    private const val PREF_RING_MODE = "ring_mode"
    private const val PREF_OVERLAY_ENABLED = "overlay_enabled"
    private const val PREF_PRESSURE_ENABLED = "pen_pressure_enabled"
    private const val PREF_PRESSURE_CURVE = "pen_pressure_curve"
    private const val PREF_TILT_ENABLED = "pen_tilt_enabled"
    private const val PREF_INVERT_TILT_X = "pen_invert_tilt_x"
    private const val PREF_INVERT_TILT_Y = "pen_invert_tilt_y"
    private const val PREF_PEN_BTN1_ACTION = "pen_btn1_action"
    private const val PREF_PEN_BTN2_ACTION = "pen_btn2_action"
    private const val PREF_APP_LANGUAGE = "app_language"

    val KRITA_PRESETS: List<UinputStylus.ShortcutBinding> = listOf(
        UinputStylus.ShortcutBinding(UinputStylus.KEY_Z, UinputStylus.KEY_LEFTCTRL, label = "Undo"),
        UinputStylus.ShortcutBinding(
            UinputStylus.KEY_Z,
            UinputStylus.KEY_LEFTCTRL,
            UinputStylus.KEY_LEFTSHIFT,
            label = "Redo",
        ),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_B, label = "Brush"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_E, label = "Eraser"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_LEFTBRACE, label = "Brush Size -"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_RIGHTBRACE, label = "Brush Size +"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_SPACE, label = "Pan"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_LEFTCTRL, label = "Color Picker"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_M, label = "Mirror"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_DELETE, label = "Clear"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_TAB, label = "Canvas Only"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_EQUAL, UinputStylus.KEY_LEFTCTRL, label = "Zoom In"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_MINUS, UinputStylus.KEY_LEFTCTRL, label = "Zoom Out"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_T, UinputStylus.KEY_LEFTCTRL, label = "Transform"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_L, label = "Freehand Select"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_F, label = "Fill"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_G, label = "Gradient"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_T, label = "Move"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_X, label = "Swap FG/BG"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_D, label = "Default Colors"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_I, label = "Opacity -"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_O, label = "Opacity +"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_5, label = "Reset Rotation"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_S, UinputStylus.KEY_LEFTCTRL, label = "Save"),
        UinputStylus.ShortcutBinding(UinputStylus.KEY_ESC, label = "Esc"),
        UinputStylus.ShortcutBinding(0, label = "Devre Dışı"),
    )

    val ALL_KEY_CHOICES: List<Pair<Int, String>> = listOf(
        0 to "Devre Dışı",
        UinputStylus.KEY_B to "B",
        UinputStylus.KEY_C to "C",
        UinputStylus.KEY_D to "D",
        UinputStylus.KEY_E to "E",
        UinputStylus.KEY_F to "F",
        UinputStylus.KEY_G to "G",
        UinputStylus.KEY_I to "I",
        UinputStylus.KEY_K to "K",
        UinputStylus.KEY_L to "L",
        UinputStylus.KEY_M to "M",
        UinputStylus.KEY_O to "O",
        UinputStylus.KEY_R to "R",
        UinputStylus.KEY_S to "S",
        UinputStylus.KEY_T to "T",
        UinputStylus.KEY_V to "V",
        UinputStylus.KEY_X to "X",
        UinputStylus.KEY_Y to "Y",
        UinputStylus.KEY_Z to "Z",
        UinputStylus.KEY_0 to "0",
        UinputStylus.KEY_1 to "1",
        UinputStylus.KEY_2 to "2",
        UinputStylus.KEY_3 to "3",
        UinputStylus.KEY_4 to "4",
        UinputStylus.KEY_5 to "5",
        UinputStylus.KEY_6 to "6",
        UinputStylus.KEY_7 to "7",
        UinputStylus.KEY_8 to "8",
        UinputStylus.KEY_9 to "9",
        UinputStylus.KEY_LEFTBRACE to "[",
        UinputStylus.KEY_RIGHTBRACE to "]",
        UinputStylus.KEY_MINUS to "-",
        UinputStylus.KEY_EQUAL to "=",
        UinputStylus.KEY_SPACE to "Space",
        UinputStylus.KEY_TAB to "Tab",
        UinputStylus.KEY_ENTER to "Enter",
        UinputStylus.KEY_ESC to "Esc",
        UinputStylus.KEY_DELETE to "Del",
        UinputStylus.KEY_F1 to "F1",
        UinputStylus.KEY_F2 to "F2",
        UinputStylus.KEY_F3 to "F3",
        UinputStylus.KEY_F4 to "F4",
        UinputStylus.KEY_F5 to "F5",
        UinputStylus.KEY_F6 to "F6",
        UinputStylus.KEY_F7 to "F7",
        UinputStylus.KEY_F8 to "F8",
        UinputStylus.KEY_F9 to "F9",
        UinputStylus.KEY_F10 to "F10",
        UinputStylus.KEY_F11 to "F11",
        UinputStylus.KEY_F12 to "F12",
        UinputStylus.KEY_LEFTCTRL to "Ctrl",
        UinputStylus.KEY_LEFTSHIFT to "Shift",
        UinputStylus.KEY_LEFTALT to "Alt",
    )

    private val KEY_NAMES: Map<Int, String> = ALL_KEY_CHOICES.toMap()

    fun loadAuxBindings(context: Context): List<UinputStylus.ShortcutBinding> {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        val defaults = UinputStylus.DEFAULT_KRITA_AUX_BINDINGS
        return List(AUX_KEY_COUNT) { index ->
            val raw = prefs.getString("$PREF_AUX_PREFIX$index", null)
            deserializeBinding(raw) ?: defaults[index]
        }
    }

    fun saveAuxBinding(context: Context, index: Int, binding: UinputStylus.ShortcutBinding) {
        if (index !in 0 until AUX_KEY_COUNT) return
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString("$PREF_AUX_PREFIX$index", serializeBinding(binding))
            .apply()
    }

    fun resetDefaults(context: Context) {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for (i in 0 until AUX_KEY_COUNT) {
            editor.remove("$PREF_AUX_PREFIX$i")
        }
        editor.remove(PREF_RING_MODE)
        editor.apply()
    }

    fun loadRingMode(context: Context): RingMode {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        val ordinal = prefs.getInt(PREF_RING_MODE, RingMode.BRUSH_SIZE.ordinal)
            .coerceIn(0, RingMode.entries.lastIndex)
        return RingMode.entries[ordinal]
    }

    fun saveRingMode(context: Context, mode: RingMode) {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(PREF_RING_MODE, mode.ordinal).apply()
    }

    fun loadOverlayEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(PREF_OVERLAY_ENABLED, false)
    }

    fun saveOverlayEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(PREF_OVERLAY_ENABLED, enabled).apply()
    }

    fun loadPenSettings(context: Context): PenSettings {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        val curveOrdinal = prefs.getInt(PREF_PRESSURE_CURVE, PressureCurve.LINEAR.ordinal)
            .coerceIn(0, PressureCurve.entries.lastIndex)
        val btn1Ordinal = prefs.getInt(PREF_PEN_BTN1_ACTION, PenButtonAction.NATIVE.ordinal)
            .coerceIn(0, PenButtonAction.entries.lastIndex)
        val btn2Ordinal = prefs.getInt(PREF_PEN_BTN2_ACTION, PenButtonAction.NATIVE.ordinal)
            .coerceIn(0, PenButtonAction.entries.lastIndex)
        return PenSettings(
            pressureEnabled = prefs.getBoolean(PREF_PRESSURE_ENABLED, true),
            pressureCurve = PressureCurve.entries[curveOrdinal],
            tiltEnabled = prefs.getBoolean(PREF_TILT_ENABLED, true),
            invertTiltX = prefs.getBoolean(PREF_INVERT_TILT_X, false),
            invertTiltY = prefs.getBoolean(PREF_INVERT_TILT_Y, false),
            penBtn1Action = PenButtonAction.entries[btn1Ordinal],
            penBtn2Action = PenButtonAction.entries[btn2Ordinal],
        )
    }

    fun savePenSettings(context: Context, settings: PenSettings) {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(PREF_PRESSURE_ENABLED, settings.pressureEnabled)
            .putInt(PREF_PRESSURE_CURVE, settings.pressureCurve.ordinal)
            .putBoolean(PREF_TILT_ENABLED, settings.tiltEnabled)
            .putBoolean(PREF_INVERT_TILT_X, settings.invertTiltX)
            .putBoolean(PREF_INVERT_TILT_Y, settings.invertTiltY)
            .putInt(PREF_PEN_BTN1_ACTION, settings.penBtn1Action.ordinal)
            .putInt(PREF_PEN_BTN2_ACTION, settings.penBtn2Action.ordinal)
            .apply()
    }

    fun loadLanguage(context: Context): AppLanguage {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        val tag = prefs.getString(PREF_APP_LANGUAGE, null)
        return when (tag) {
            AppLanguage.TR.tag -> AppLanguage.TR
            AppLanguage.EN.tag -> AppLanguage.EN
            else -> if (Locale.getDefault().language == "tr") AppLanguage.TR else AppLanguage.EN
        }
    }

    fun saveLanguage(context: Context, lang: AppLanguage) {
        val prefs = context.getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(PREF_APP_LANGUAGE, lang.tag).apply()
    }

    fun wrapLocale(base: Context): Context {
        val config = Configuration(base.resources.configuration).apply {
            setLocale(Locale(loadLanguage(base).tag))
        }
        return base.createConfigurationContext(config)
    }

    fun shortLabel(binding: UinputStylus.ShortcutBinding): String {
        if (binding.keyCode <= 0) return ""
        return when (binding.label) {
            "Brush Size -" -> "Size-"
            "Brush Size +" -> "Size+"
            "Color Picker" -> "Pick"
            "Canvas Only" -> "Canvas"
            "Zoom In" -> "Zoom+"
            "Zoom Out" -> "Zoom-"
            "Freehand Select" -> "Select"
            "Swap FG/BG" -> "Swap"
            "Default Colors" -> "DefClr"
            "Opacity -" -> "Opac-"
            "Opacity +" -> "Opac+"
            "Reset Rotation" -> "Rot0"
            else -> binding.label.ifEmpty { keyName(binding.keyCode) }
        }
    }

    fun formatBinding(binding: UinputStylus.ShortcutBinding): String {
        if (binding.keyCode <= 0) {
            return "Devre Dışı"
        }
        val parts = ArrayList<String>(4)
        binding.modifier1?.takeIf { it > 0 }?.let { parts += keyName(it) }
        binding.modifier2?.takeIf { it > 0 }?.let { parts += keyName(it) }
        binding.modifier3?.takeIf { it > 0 }?.let { parts += keyName(it) }
        parts += keyName(binding.keyCode)

        val combo = parts.joinToString("+")
        return if (binding.label.isNotBlank() && binding.label != combo) {
            "$combo (${binding.label})"
        } else {
            combo
        }
    }

    fun keyName(keyCode: Int): String = KEY_NAMES[keyCode] ?: "Key#$keyCode"

    private fun serializeBinding(binding: UinputStylus.ShortcutBinding): String =
        JSONObject().apply {
            put("k", binding.keyCode)
            put("m1", binding.modifier1 ?: 0)
            put("m2", binding.modifier2 ?: 0)
            put("m3", binding.modifier3 ?: 0)
            put("l", binding.label)
        }.toString()

    private fun deserializeBinding(raw: String?): UinputStylus.ShortcutBinding? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val keyCode = obj.getInt("k")
            val mod1 = obj.optInt("m1", 0).takeIf { it > 0 }
            val mod2 = obj.optInt("m2", 0).takeIf { it > 0 }
            val mod3 = obj.optInt("m3", 0).takeIf { it > 0 }
            val label = obj.optString("l", "")
            UinputStylus.ShortcutBinding(
                keyCode = keyCode,
                modifier1 = mod1,
                modifier2 = mod2,
                label = label,
                modifier3 = mod3,
            )
        }.getOrNull()
    }
}
