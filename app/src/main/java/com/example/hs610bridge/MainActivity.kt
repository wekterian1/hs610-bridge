package com.example.hs610bridge

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import rikka.shizuku.Shizuku

/**
 * Task 8 control UI:
 * - Status Card (USB + Shizuku permission/service state + Shizuku permission button)
 * - 4-Way Rotation buttons (0°, 90°, 180°, 270°)
 * - Workspace switches (Full Area, Portrait 10:16 / Landscape 16:10)
 * - Start / Stop ForegroundService button (with API 33+ POST_NOTIFICATIONS check)
 * - SharedPreferences persistence
 * - Collapsible live readout (X / Y / Basınç / Eğim / Tuşlar) and status log
 */
class MainActivity : Activity(), BridgeForegroundService.Listener {

    private lateinit var trBadgeText: TextView
    private lateinit var enBadgeText: TextView
    private lateinit var usbDotText: TextView
    private lateinit var usbStatusText: TextView
    private lateinit var shizukuDotText: TextView
    private lateinit var shizukuStatusText: TextView
    private lateinit var shizukuPermButton: Button
    private lateinit var rotationButtons: List<Button>
    private lateinit var fullAreaSwitch: Switch
    private lateinit var portraitSwitch: Switch
    private lateinit var penTiltToggleButton: Button
    private lateinit var penTiltContainer: LinearLayout
    private lateinit var pressureEnabledSwitch: Switch
    private lateinit var pressureCurveButtons: List<Button>
    private lateinit var tiltEnabledSwitch: Switch
    private lateinit var invertTiltXSwitch: Switch
    private lateinit var invertTiltYSwitch: Switch
    private lateinit var penBtn1Spinner: Spinner
    private lateinit var penBtn2Spinner: Spinner
    private lateinit var overlaySwitch: Switch
    private lateinit var ringModeButton: Button
    private lateinit var shortcutsToggleButton: Button
    private lateinit var shortcutsContainer: LinearLayout
    private lateinit var auxKeyButtons: List<Button>
    private lateinit var startStopButton: Button
    private lateinit var collapsibleToggle: Button
    private lateinit var collapsibleContainer: LinearLayout
    private lateinit var liveReadoutText: TextView
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView

    private var currentLanguage: ShortcutConfig.AppLanguage = ShortcutConfig.AppLanguage.EN
    private var currentRotation: Rotation = Rotation.DEG_0
    private var fullArea: Boolean = true
    private var portraitMode: Boolean = false
    private var penSettings: ShortcutConfig.PenSettings = ShortcutConfig.PenSettings()
    private var auxBindings: List<UinputStylus.ShortcutBinding> = UinputStylus.DEFAULT_KRITA_AUX_BINDINGS
    private var ringMode: ShortcutConfig.RingMode = ShortcutConfig.RingMode.BRUSH_SIZE
    private var overlayEnabled: Boolean = false
    private var pendingOverlayPermission: Boolean = false
    private var updatingOverlaySwitch: Boolean = false
    private var updatingPenViews: Boolean = false
    private var penTiltExpanded: Boolean = true
    private var shortcutsExpanded: Boolean = false
    private var readoutExpanded: Boolean = true
    private var pendingStartAfterNotifPrompt: Boolean = false

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_REQ_CODE) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            appendLog(
                getString(
                    R.string.log_shizuku_perm_result,
                    getString(if (granted) R.string.perm_granted else R.string.perm_denied),
                )
            )
            refreshStatusCard()
            if (granted && BridgeForegroundService.isRunning) {
                BridgeForegroundService.start(this, currentRotation, fullArea, portraitMode)
            }
        }
    }

    private val shizukuBinderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { refreshStatusCard() }
    }

    private val shizukuBinderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { refreshStatusCard() }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ShortcutConfig.wrapLocale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadPrefs()
        setContentView(buildUi())

        Shizuku.addRequestPermissionResultListener(shizukuPermListener)
        Shizuku.addBinderReceivedListenerSticky(shizukuBinderReceivedListener)
        Shizuku.addBinderDeadListener(shizukuBinderDeadListener)

        val pointerSize = NativeProbe.pointerSizeOrNull()
        appendLog(
            getString(
                R.string.status_native,
                pointerSize?.toString() ?: getString(R.string.status_native_unavailable),
            )
        )
        handleUsbIntent(intent)
        refreshUi()
    }

    override fun onStart() {
        super.onStart()
        BridgeForegroundService.listener = this
        val history = BridgeForegroundService.getRecentLogs()
        if (history.isNotEmpty() && logText.text.isNullOrEmpty()) {
            logText.text = history.joinToString("\n")
            logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        if (pendingOverlayPermission) {
            pendingOverlayPermission = false
            if (Settings.canDrawOverlays(this)) {
                overlayEnabled = true
                ShortcutConfig.saveOverlayEnabled(this, true)
                appendLog(getString(R.string.log_overlay_perm_granted))
                BridgeForegroundService.reloadShortcuts(this)
            } else {
                overlayEnabled = false
                ShortcutConfig.saveOverlayEnabled(this, false)
                appendLog(getString(R.string.log_overlay_perm_denied))
            }
            refreshShortcutViews()
        }
    }

    override fun onStop() {
        if (BridgeForegroundService.listener === this) {
            BridgeForegroundService.listener = null
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUsbIntent(intent)
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermListener)
        Shizuku.removeBinderReceivedListener(shizukuBinderReceivedListener)
        Shizuku.removeBinderDeadListener(shizukuBinderDeadListener)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == NOTIF_PERM_REQ_CODE && pendingStartAfterNotifPrompt) {
            pendingStartAfterNotifPrompt = false
            startBridgeService()
        }
    }

    // --- BridgeForegroundService.Listener ----------------------------------

    override fun onBridgeStateChanged() {
        runOnUiThread { refreshUi() }
    }

    override fun onLogLine(line: String) {
        runOnUiThread { appendLog(line) }
    }

    override fun onLiveSnapshot(snapshot: BridgeForegroundService.LiveSnapshot) {
        runOnUiThread {
            if (readoutExpanded) {
                renderSnapshot(snapshot)
            }
        }
    }

    // --- State & Persistence -----------------------------------------------

    private fun loadPrefs() {
        val prefs = getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
        val rotOrdinal = prefs.getInt(BridgeForegroundService.PREF_ROTATION, Rotation.DEG_0.ordinal)
            .coerceIn(0, Rotation.entries.lastIndex)
        currentLanguage = ShortcutConfig.loadLanguage(this)
        currentRotation = Rotation.entries[rotOrdinal]
        fullArea = prefs.getBoolean(BridgeForegroundService.PREF_FULL_AREA, true)
        portraitMode = prefs.getBoolean(BridgeForegroundService.PREF_PORTRAIT, false)
        penSettings = ShortcutConfig.loadPenSettings(this)
        auxBindings = ShortcutConfig.loadAuxBindings(this)
        ringMode = ShortcutConfig.loadRingMode(this)
        overlayEnabled = ShortcutConfig.loadOverlayEnabled(this)
    }

    private fun toggleLanguage() {
        val next = if (currentLanguage == ShortcutConfig.AppLanguage.TR) {
            ShortcutConfig.AppLanguage.EN
        } else {
            ShortcutConfig.AppLanguage.TR
        }
        ShortcutConfig.saveLanguage(this, next)
        recreate()
    }

    private fun onPenSettingsChanged() {
        ShortcutConfig.savePenSettings(this, penSettings)
        refreshPenTiltViews()
        BridgeForegroundService.reloadShortcuts(this)
    }

    private fun savePrefs() {
        getSharedPreferences(BridgeForegroundService.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(BridgeForegroundService.PREF_ROTATION, currentRotation.ordinal)
            .putBoolean(BridgeForegroundService.PREF_FULL_AREA, fullArea)
            .putBoolean(BridgeForegroundService.PREF_PORTRAIT, portraitMode)
            .apply()
    }

    private fun onConfigChanged() {
        savePrefs()
        updateRotationButtons()
        BridgeForegroundService.updateConfig(this, currentRotation, fullArea, portraitMode)
    }

    @Suppress("DEPRECATION")
    private fun handleUsbIntent(intent: Intent?) {
        val device = if (intent == null) {
            null
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
        if (device != null && Hs610UsbReader.isTarget(device)) {
            appendLog(getString(R.string.status_attach_intent, device.deviceName))
        }
    }

    private fun onStartStopClicked() {
        if (BridgeForegroundService.isRunning) {
            BridgeForegroundService.stop(this)
            refreshUi()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingStartAfterNotifPrompt = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIF_PERM_REQ_CODE)
            return
        }
        startBridgeService()
    }

    private fun startBridgeService() {
        BridgeForegroundService.start(this, currentRotation, fullArea, portraitMode)
        refreshUi()
    }

    private fun refreshUi() {
        refreshLanguagePill()
        refreshStatusCard()
        updateRotationButtons()
        refreshPenTiltViews()
        refreshShortcutViews()
        startStopButton.text = getString(
            if (BridgeForegroundService.isRunning) R.string.btn_stop else R.string.btn_start
        )
        startStopButton.background = roundedBox(
            if (BridgeForegroundService.isRunning) COLOR_DANGER else COLOR_ACCENT,
            dp(12),
        )
        if (readoutExpanded) {
            renderSnapshot(BridgeForegroundService.latestSnapshot)
        }
    }

    private fun refreshLanguagePill() {
        val isTr = currentLanguage == ShortcutConfig.AppLanguage.TR
        trBadgeText.background = if (isTr) roundedBox(COLOR_ACCENT, dp(14)) else null
        trBadgeText.setTextColor(if (isTr) Color.WHITE else COLOR_TEXT_SECONDARY)
        trBadgeText.setTypeface(null, if (isTr) Typeface.BOLD else Typeface.NORMAL)

        enBadgeText.background = if (!isTr) roundedBox(COLOR_ACCENT, dp(14)) else null
        enBadgeText.setTextColor(if (!isTr) Color.WHITE else COLOR_TEXT_SECONDARY)
        enBadgeText.setTypeface(null, if (!isTr) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun refreshPenTiltViews() {
        updatingPenViews = true
        pressureEnabledSwitch.isChecked = penSettings.pressureEnabled
        tiltEnabledSwitch.isChecked = penSettings.tiltEnabled
        invertTiltXSwitch.isChecked = penSettings.invertTiltX
        invertTiltYSwitch.isChecked = penSettings.invertTiltY
        invertTiltXSwitch.isEnabled = penSettings.tiltEnabled
        invertTiltYSwitch.isEnabled = penSettings.tiltEnabled
        invertTiltXSwitch.alpha = if (penSettings.tiltEnabled) 1f else 0.45f
        invertTiltYSwitch.alpha = if (penSettings.tiltEnabled) 1f else 0.45f

        ShortcutConfig.PressureCurve.entries.forEachIndexed { index, curve ->
            val btn = pressureCurveButtons[index]
            val active = curve == penSettings.pressureCurve
            btn.isEnabled = penSettings.pressureEnabled
            btn.alpha = if (penSettings.pressureEnabled) 1f else 0.45f
            btn.background = roundedBox(
                if (active) COLOR_ACCENT else COLOR_SURFACE_ALT,
                dp(8),
                strokeColor = if (active) COLOR_ACCENT else COLOR_BORDER,
            )
            btn.setTextColor(if (active) Color.WHITE else COLOR_TEXT_PRIMARY)
            btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        }

        if (penBtn1Spinner.selectedItemPosition != penSettings.penBtn1Action.ordinal) {
            penBtn1Spinner.setSelection(penSettings.penBtn1Action.ordinal)
        }
        if (penBtn2Spinner.selectedItemPosition != penSettings.penBtn2Action.ordinal) {
            penBtn2Spinner.setSelection(penSettings.penBtn2Action.ordinal)
        }
        updatingPenViews = false
    }

    private fun refreshShortcutViews() {
        val effectiveOverlay = overlayEnabled && Settings.canDrawOverlays(this)
        updatingOverlaySwitch = true
        overlaySwitch.isChecked = effectiveOverlay
        updatingOverlaySwitch = false

        ringModeButton.text = getString(
            when (ringMode) {
                ShortcutConfig.RingMode.BRUSH_SIZE -> R.string.ring_mode_brush
                ShortcutConfig.RingMode.ZOOM -> R.string.ring_mode_zoom
            }
        )
        auxKeyButtons.forEachIndexed { index, button ->
            val binding = auxBindings.getOrNull(index) ?: UinputStylus.DEFAULT_KRITA_AUX_BINDINGS[index]
            button.text = "K${index + 1}: ${ShortcutConfig.formatBinding(binding)}"
        }
    }

    private fun showShortcutEditorDialog(index: Int) {
        val current = auxBindings.getOrNull(index) ?: UinputStylus.DEFAULT_KRITA_AUX_BINDINGS[index]

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        val presetLabel = TextView(this).apply {
            text = getString(R.string.shortcut_preset_label)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_TEXT_SECONDARY)
        }
        content.addView(presetLabel)

        val presetItems = listOf(getString(R.string.shortcut_preset_prompt)) +
            ShortcutConfig.KRITA_PRESETS.map { ShortcutConfig.formatBinding(it) }
        val presetSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                presetItems,
            )
        }
        content.addView(
            presetSpinner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(12)
            },
        )

        val customLabel = TextView(this).apply {
            text = getString(R.string.shortcut_custom_label)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_TEXT_SECONDARY)
        }
        content.addView(customLabel)

        val modRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(6))
        }
        val ctrlCheck = CheckBox(this).apply { text = "Ctrl" }
        val shiftCheck = CheckBox(this).apply { text = "Shift" }
        val altCheck = CheckBox(this).apply { text = "Alt" }
        modRow.addView(ctrlCheck, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        modRow.addView(shiftCheck, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        modRow.addView(altCheck, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(modRow)

        val keyChoices = ShortcutConfig.ALL_KEY_CHOICES
        val keySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                keyChoices.map { it.second },
            )
        }
        content.addView(keySpinner)

        var activeLabel = current.label
        var programmaticUpdate = false

        fun applyBindingToControls(binding: UinputStylus.ShortcutBinding) {
            programmaticUpdate = true
            val mods = setOfNotNull(binding.modifier1, binding.modifier2, binding.modifier3)
            ctrlCheck.isChecked = UinputStylus.KEY_LEFTCTRL in mods
            shiftCheck.isChecked = UinputStylus.KEY_LEFTSHIFT in mods
            altCheck.isChecked = UinputStylus.KEY_LEFTALT in mods
            val keyPos = keyChoices.indexOfFirst { it.first == binding.keyCode }.let {
                if (it >= 0) it else 0
            }
            keySpinner.setSelection(keyPos)
            activeLabel = binding.label
            programmaticUpdate = false
        }

        applyBindingToControls(current)

        val clearLabelOnCustomChange = {
            if (!programmaticUpdate) {
                activeLabel = ""
            }
        }
        ctrlCheck.setOnCheckedChangeListener { _, _ -> clearLabelOnCustomChange() }
        shiftCheck.setOnCheckedChangeListener { _, _ -> clearLabelOnCustomChange() }
        altCheck.setOnCheckedChangeListener { _, _ -> clearLabelOnCustomChange() }
        keySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                clearLabelOnCustomChange()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        presetSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position > 0) {
                    val preset = ShortcutConfig.KRITA_PRESETS[position - 1]
                    applyBindingToControls(preset)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        val dialogScroll = ScrollView(this).apply {
            addView(content)
        }

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.shortcut_dialog_title, index + 1))
            .setView(dialogScroll)
            .setPositiveButton(R.string.shortcut_save) { _, _ ->
                val selectedKeyCode = keyChoices.getOrNull(keySpinner.selectedItemPosition)?.first ?: 0
                val mods = buildList {
                    if (selectedKeyCode > 0) {
                        if (ctrlCheck.isChecked) add(UinputStylus.KEY_LEFTCTRL)
                        if (shiftCheck.isChecked) add(UinputStylus.KEY_LEFTSHIFT)
                        if (altCheck.isChecked) add(UinputStylus.KEY_LEFTALT)
                    }
                }
                val newBinding = UinputStylus.ShortcutBinding(
                    keyCode = selectedKeyCode,
                    modifier1 = mods.getOrNull(0),
                    modifier2 = mods.getOrNull(1),
                    label = if (selectedKeyCode <= 0) "Devre Dışı" else activeLabel,
                    modifier3 = mods.getOrNull(2),
                )
                ShortcutConfig.saveAuxBinding(this, index, newBinding)
                auxBindings = ShortcutConfig.loadAuxBindings(this)
                refreshShortcutViews()
                BridgeForegroundService.reloadShortcuts(this)
            }
            .setNegativeButton(R.string.shortcut_cancel, null)
            .show()
    }

    private fun refreshStatusCard() {
        val usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        val tablet = usbManager.deviceList.values.firstOrNull { Hs610UsbReader.isTarget(it) }
        val usbText = if (BridgeForegroundService.isRunning) {
            BridgeForegroundService.usbStatus
        } else if (tablet != null) {
            getString(R.string.status_usb_attached_fmt, tablet.vendorId, tablet.productId)
        } else {
            getString(R.string.status_usb_waiting)
        }
        val usbColor = when {
            tablet != null -> COLOR_SUCCESS
            BridgeForegroundService.isRunning -> COLOR_WARN
            else -> COLOR_TEXT_MUTED
        }
        usbDotText.setTextColor(usbColor)
        usbStatusText.text = getString(R.string.status_usb_fmt, usbText)

        val binderAlive = Shizuku.pingBinder()
        val hasPerm = binderAlive &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        val shizukuText = when {
            !binderAlive -> getString(R.string.status_shizuku_not_running)
            !hasPerm -> getString(R.string.status_shizuku_perm_required)
            BridgeForegroundService.isRunning -> BridgeForegroundService.shizukuStatus
            else -> getString(R.string.status_shizuku_ready)
        }
        val shizukuColor = when {
            !binderAlive -> COLOR_DANGER
            !hasPerm -> COLOR_WARN
            BridgeForegroundService.isRunning &&
                !BridgeForegroundService.shizukuStatus.startsWith("Connected") -> COLOR_WARN
            else -> COLOR_SUCCESS
        }
        shizukuDotText.setTextColor(shizukuColor)
        shizukuStatusText.text = getString(R.string.status_shizuku_fmt, shizukuText)
        shizukuPermButton.visibility = if (binderAlive && !hasPerm) View.VISIBLE else View.GONE
    }

    private fun updateRotationButtons() {
        Rotation.entries.forEachIndexed { index, rot ->
            val btn = rotationButtons[index]
            val active = rot == currentRotation
            btn.background = roundedBox(
                if (active) COLOR_ACCENT else COLOR_SURFACE_ALT,
                dp(8),
                strokeColor = if (active) COLOR_ACCENT else COLOR_BORDER,
            )
            btn.setTextColor(if (active) Color.WHITE else COLOR_TEXT_PRIMARY)
            btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun renderSnapshot(snap: BridgeForegroundService.LiveSnapshot) {
        val penFlags = buildString {
            append(if (snap.inRange) "R" else "-")
            append(if (snap.tipDown) "T" else "-")
            append(if (snap.btn1) "1" else "-")
            append(if (snap.btn2) "2" else "-")
        }
        liveReadoutText.text = getString(
            R.string.live_readout_fmt,
            snap.x,
            snap.mappedX,
            snap.y,
            snap.mappedY,
            snap.pressure,
            snap.tiltX,
            snap.tiltY,
            penFlags,
            snap.auxButtons,
            snap.ringValue,
        )
    }

    // --- UI Builder --------------------------------------------------------

    private fun buildUi(): ViewGroup {
        val outerScroll = ScrollView(this).apply {
            setBackgroundColor(COLOR_BG)
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        outerScroll.addView(
            root,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        // Header bar: Title + Subtitle + TR/EN pill switcher
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(14))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_TEXT_PRIMARY)
        }
        val subtitle = TextView(this).apply {
            text = getString(R.string.app_subtitle)
            textSize = 13f
            setTextColor(COLOR_TEXT_SECONDARY)
        }
        titleCol.addView(title)
        titleCol.addView(subtitle)
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val langPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox(COLOR_SURFACE, dp(18), strokeColor = COLOR_BORDER)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            setOnClickListener { toggleLanguage() }
        }
        trBadgeText = TextView(this).apply {
            text = getString(R.string.lang_switch_tr)
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        enBadgeText = TextView(this).apply {
            text = getString(R.string.lang_switch_en)
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        langPill.addView(trBadgeText)
        langPill.addView(enBadgeText)
        headerRow.addView(langPill)
        root.addView(headerRow)

        // 1. Status Card
        val statusCard = cardContainer().apply {
            addView(sectionHeading(getString(R.string.status_card_title)))

            val usbRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(3))
            }
            usbDotText = statusDot()
            usbStatusText = TextView(this@MainActivity).apply {
                textSize = 14f
                setTextColor(COLOR_TEXT_PRIMARY)
            }
            usbRow.addView(usbDotText)
            usbRow.addView(usbStatusText)

            val shizukuRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(4))
            }
            shizukuDotText = statusDot()
            shizukuStatusText = TextView(this@MainActivity).apply {
                textSize = 14f
                setTextColor(COLOR_TEXT_PRIMARY)
            }
            shizukuRow.addView(shizukuDotText)
            shizukuRow.addView(shizukuStatusText)

            shizukuPermButton = Button(this@MainActivity).apply {
                text = getString(R.string.btn_grant_shizuku)
                isAllCaps = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = roundedBox(COLOR_WARN, dp(10))
                setPadding(dp(14), dp(8), dp(14), dp(8))
                visibility = View.GONE
                setOnClickListener {
                    if (Shizuku.pingBinder()) {
                        Shizuku.requestPermission(SHIZUKU_REQ_CODE)
                    } else {
                        appendLog(getString(R.string.log_shizuku_unavailable))
                    }
                }
            }
            addView(usbRow)
            addView(shizukuRow)
            addView(
                shizukuPermButton,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6) },
            )
        }
        root.addView(statusCard, cardLayoutParams())

        // 2. 4-Way Rotation
        val rotationCard = cardContainer().apply {
            addView(sectionHeading(getString(R.string.rotation_title)))
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            val labels = listOf(R.string.rot_0, R.string.rot_90, R.string.rot_180, R.string.rot_270)
            rotationButtons = Rotation.entries.mapIndexed { idx, rot ->
                Button(this@MainActivity).apply {
                    text = getString(labels[idx])
                    isAllCaps = false
                    setOnClickListener {
                        currentRotation = rot
                        onConfigChanged()
                    }
                    val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(6)
                    }
                    row.addView(this, lp)
                }
            }
            addView(row)
        }
        root.addView(rotationCard, cardLayoutParams())

        // 3. Workspace
        val workspaceCard = cardContainer().apply {
            addView(sectionHeading(getString(R.string.workspace_title)))
            fullAreaSwitch = Switch(this@MainActivity).apply {
                text = getString(R.string.mapping_full_area)
                isChecked = fullArea
                setTextColor(COLOR_TEXT_PRIMARY)
                setPadding(0, dp(8), 0, dp(6))
                setOnCheckedChangeListener { _, checked ->
                    fullArea = checked
                    onConfigChanged()
                }
            }
            portraitSwitch = Switch(this@MainActivity).apply {
                text = getString(R.string.mapping_portrait)
                isChecked = portraitMode
                setTextColor(COLOR_TEXT_PRIMARY)
                setPadding(0, dp(6), 0, dp(4))
                setOnCheckedChangeListener { _, checked ->
                    portraitMode = checked
                    onConfigChanged()
                }
            }
            addView(fullAreaSwitch)
            addView(portraitSwitch)
        }
        root.addView(workspaceCard, cardLayoutParams())

        // 3b. Pen & Tilt Card
        val penTiltCard = cardContainer().apply {
            val headerRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            headerRow.addView(
                sectionHeading(getString(R.string.pen_tilt_title)),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            penTiltToggleButton = Button(this@MainActivity).apply {
                text = getString(
                    if (penTiltExpanded) R.string.pen_tilt_hide else R.string.pen_tilt_show
                )
                textSize = 12f
                isAllCaps = false
                setTextColor(COLOR_TEXT_PRIMARY)
                background = roundedBox(COLOR_SURFACE_ALT, dp(8), strokeColor = COLOR_BORDER)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                minimumHeight = 0
                minHeight = 0
                setOnClickListener {
                    penTiltExpanded = !penTiltExpanded
                    penTiltContainer.visibility = if (penTiltExpanded) View.VISIBLE else View.GONE
                    text = getString(
                        if (penTiltExpanded) R.string.pen_tilt_hide else R.string.pen_tilt_show
                    )
                }
            }
            headerRow.addView(penTiltToggleButton)
            addView(headerRow)

            penTiltContainer = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (penTiltExpanded) View.VISIBLE else View.GONE
                setPadding(0, dp(8), 0, 0)
            }

            pressureEnabledSwitch = Switch(this@MainActivity).apply {
                text = getString(R.string.pen_pressure_enabled)
                isChecked = penSettings.pressureEnabled
                setTextColor(COLOR_TEXT_PRIMARY)
                setPadding(0, dp(4), 0, dp(6))
                setOnCheckedChangeListener { _, checked ->
                    if (updatingPenViews) return@setOnCheckedChangeListener
                    penSettings = penSettings.copy(pressureEnabled = checked)
                    onPenSettingsChanged()
                }
            }
            penTiltContainer.addView(pressureEnabledSwitch)

            val curveLabel = TextView(this@MainActivity).apply {
                text = getString(R.string.pen_pressure_curve_label)
                textSize = 12f
                setTextColor(COLOR_TEXT_SECONDARY)
                setPadding(0, dp(2), 0, dp(4))
            }
            penTiltContainer.addView(curveLabel)

            val curveRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val curveLabels = listOf(
                R.string.pen_curve_soft,
                R.string.pen_curve_linear,
                R.string.pen_curve_firm,
            )
            pressureCurveButtons = ShortcutConfig.PressureCurve.entries.mapIndexed { idx, curve ->
                Button(this@MainActivity).apply {
                    text = getString(curveLabels[idx])
                    textSize = 13f
                    isAllCaps = false
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    setOnClickListener {
                        if (updatingPenViews) return@setOnClickListener
                        penSettings = penSettings.copy(pressureCurve = curve)
                        onPenSettingsChanged()
                    }
                    val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(6)
                    }
                    curveRow.addView(this, lp)
                }
            }
            penTiltContainer.addView(
                curveRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8) },
            )

            tiltEnabledSwitch = Switch(this@MainActivity).apply {
                text = getString(R.string.pen_tilt_enabled)
                isChecked = penSettings.tiltEnabled
                setTextColor(COLOR_TEXT_PRIMARY)
                setPadding(0, dp(6), 0, dp(4))
                setOnCheckedChangeListener { _, checked ->
                    if (updatingPenViews) return@setOnCheckedChangeListener
                    penSettings = penSettings.copy(tiltEnabled = checked)
                    onPenSettingsChanged()
                }
            }
            penTiltContainer.addView(tiltEnabledSwitch)

            val invertRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(2), 0, dp(8))
            }
            invertTiltXSwitch = Switch(this@MainActivity).apply {
                text = getString(R.string.pen_invert_tilt_x)
                textSize = 13f
                isChecked = penSettings.invertTiltX
                setTextColor(COLOR_TEXT_PRIMARY)
                setOnCheckedChangeListener { _, checked ->
                    if (updatingPenViews) return@setOnCheckedChangeListener
                    penSettings = penSettings.copy(invertTiltX = checked)
                    onPenSettingsChanged()
                }
            }
            invertTiltYSwitch = Switch(this@MainActivity).apply {
                text = getString(R.string.pen_invert_tilt_y)
                textSize = 13f
                isChecked = penSettings.invertTiltY
                setTextColor(COLOR_TEXT_PRIMARY)
                setOnCheckedChangeListener { _, checked ->
                    if (updatingPenViews) return@setOnCheckedChangeListener
                    penSettings = penSettings.copy(invertTiltY = checked)
                    onPenSettingsChanged()
                }
            }
            invertRow.addView(invertTiltXSwitch, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            invertRow.addView(
                invertTiltYSwitch,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(8)
                },
            )
            penTiltContainer.addView(invertRow)

            val penActionLabels = listOf(
                getString(R.string.pen_action_native),
                getString(R.string.pen_action_eraser),
                getString(R.string.pen_action_picker),
                getString(R.string.pen_action_undo),
                getString(R.string.pen_action_pan),
            )
            penBtn1Spinner = buildPenButtonRow(
                penTiltContainer,
                getString(R.string.pen_btn1_label),
                penActionLabels,
                penSettings.penBtn1Action.ordinal,
            ) { action ->
                penSettings = penSettings.copy(penBtn1Action = action)
                onPenSettingsChanged()
            }
            penBtn2Spinner = buildPenButtonRow(
                penTiltContainer,
                getString(R.string.pen_btn2_label),
                penActionLabels,
                penSettings.penBtn2Action.ordinal,
            ) { action ->
                penSettings = penSettings.copy(penBtn2Action = action)
                onPenSettingsChanged()
            }

            addView(penTiltContainer)
        }
        root.addView(penTiltCard, cardLayoutParams())

        // 3c. Krita Shortcuts Card
        val shortcutsCard = cardContainer().apply {
            addView(sectionHeading(getString(R.string.shortcuts_title)))

            overlaySwitch = Switch(this@MainActivity).apply {
                text = getString(R.string.overlay_switch_label)
                isChecked = overlayEnabled && Settings.canDrawOverlays(this@MainActivity)
                setTextColor(COLOR_TEXT_PRIMARY)
                setPadding(0, dp(8), 0, dp(4))
                setOnCheckedChangeListener { _, checked ->
                    if (updatingOverlaySwitch) return@setOnCheckedChangeListener
                    if (checked) {
                        if (!Settings.canDrawOverlays(this@MainActivity)) {
                            overlayEnabled = false
                            ShortcutConfig.saveOverlayEnabled(this@MainActivity, false)
                            pendingOverlayPermission = true
                            updatingOverlaySwitch = true
                            isChecked = false
                            updatingOverlaySwitch = false
                            appendLog(getString(R.string.log_overlay_perm_req))
                            val permIntent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName"),
                            )
                            runCatching { startActivity(permIntent) }.onFailure { err ->
                                pendingOverlayPermission = false
                                appendLog(getString(R.string.log_overlay_settings_err, err.message ?: ""))
                            }
                        } else {
                            overlayEnabled = true
                            ShortcutConfig.saveOverlayEnabled(this@MainActivity, true)
                            BridgeForegroundService.reloadShortcuts(this@MainActivity)
                        }
                    } else {
                        overlayEnabled = false
                        pendingOverlayPermission = false
                        ShortcutConfig.saveOverlayEnabled(this@MainActivity, false)
                        BridgeForegroundService.reloadShortcuts(this@MainActivity)
                    }
                }
            }
            addView(overlaySwitch)

            ringModeButton = Button(this@MainActivity).apply {
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(COLOR_TEXT_PRIMARY)
                background = roundedBox(COLOR_SURFACE_ALT, dp(8), strokeColor = COLOR_BORDER)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener {
                    ringMode = if (ringMode == ShortcutConfig.RingMode.BRUSH_SIZE) {
                        ShortcutConfig.RingMode.ZOOM
                    } else {
                        ShortcutConfig.RingMode.BRUSH_SIZE
                    }
                    ShortcutConfig.saveRingMode(this@MainActivity, ringMode)
                    refreshShortcutViews()
                    BridgeForegroundService.reloadShortcuts(this@MainActivity)
                }
            }
            addView(
                ringModeButton,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(8)
                },
            )

            val controlsRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            shortcutsToggleButton = Button(this@MainActivity).apply {
                text = getString(
                    if (shortcutsExpanded) R.string.shortcuts_edit_hide else R.string.shortcuts_edit_show
                )
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(COLOR_TEXT_PRIMARY)
                background = roundedBox(COLOR_SURFACE_ALT, dp(8), strokeColor = COLOR_BORDER)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener {
                    shortcutsExpanded = !shortcutsExpanded
                    shortcutsContainer.visibility = if (shortcutsExpanded) View.VISIBLE else View.GONE
                    text = getString(
                        if (shortcutsExpanded) R.string.shortcuts_edit_hide else R.string.shortcuts_edit_show
                    )
                }
            }
            val resetShortcutsButton = Button(this@MainActivity).apply {
                text = getString(R.string.shortcuts_reset)
                isAllCaps = false
                setTextColor(COLOR_TEXT_PRIMARY)
                background = roundedBox(COLOR_SURFACE_ALT, dp(8), strokeColor = COLOR_BORDER)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener {
                    ShortcutConfig.resetDefaults(this@MainActivity)
                    auxBindings = ShortcutConfig.loadAuxBindings(this@MainActivity)
                    ringMode = ShortcutConfig.loadRingMode(this@MainActivity)
                    refreshShortcutViews()
                    BridgeForegroundService.reloadShortcuts(this@MainActivity)
                }
            }
            controlsRow.addView(
                shortcutsToggleButton,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            controlsRow.addView(
                resetShortcutsButton,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = dp(8)
                },
            )
            addView(controlsRow)

            shortcutsContainer = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (shortcutsExpanded) View.VISIBLE else View.GONE
                setPadding(0, dp(8), 0, 0)
            }
            auxKeyButtons = (0 until ShortcutConfig.AUX_KEY_COUNT).map { index ->
                Button(this@MainActivity).apply {
                    isAllCaps = false
                    textSize = 13f
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setTextColor(COLOR_TEXT_PRIMARY)
                    background = roundedBox(COLOR_SURFACE_ALT, dp(8), strokeColor = COLOR_BORDER)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    setOnClickListener { showShortcutEditorDialog(index) }
                }.also { btn ->
                    shortcutsContainer.addView(
                        btn,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            if (index > 0) topMargin = dp(6)
                        },
                    )
                }
            }
            addView(shortcutsContainer)
        }
        root.addView(shortcutsCard, cardLayoutParams())

        // 4. Start / Stop Button
        startStopButton = Button(this).apply {
            text = getString(R.string.btn_start)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            isAllCaps = false
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { onStartStopClicked() }
        }
        root.addView(
            startStopButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(10)
            }
        )

        // 5. Collapsible Live Readout + Raw Log
        collapsibleToggle = Button(this).apply {
            text = getString(
                if (readoutExpanded) R.string.collapsible_hide else R.string.collapsible_show
            )
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(COLOR_TEXT_PRIMARY)
            background = roundedBox(COLOR_SURFACE_ALT, dp(8), strokeColor = COLOR_BORDER)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener {
                readoutExpanded = !readoutExpanded
                collapsibleContainer.visibility = if (readoutExpanded) View.VISIBLE else View.GONE
                text = getString(
                    if (readoutExpanded) R.string.collapsible_hide else R.string.collapsible_show
                )
                if (readoutExpanded) {
                    renderSnapshot(BridgeForegroundService.latestSnapshot)
                }
            }
        }
        root.addView(collapsibleToggle)

        liveReadoutText = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextIsSelectable(true)
            setPadding(0, dp(6), 0, dp(8))
        }
        logText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextIsSelectable(true)
        }
        logScroll = ScrollView(this).apply {
            isNestedScrollingEnabled = true
            addView(logText)
        }
        collapsibleContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (readoutExpanded) View.VISIBLE else View.GONE
            background = roundedBox(COLOR_SURFACE, dp(8), strokeColor = COLOR_BORDER)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(liveReadoutText)
            addView(
                logScroll,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160)),
            )
        }
        root.addView(
            collapsibleContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(6)
            }
        )

        return outerScroll
    }

    private fun buildPenButtonRow(
        parent: LinearLayout,
        labelText: String,
        actionLabels: List<String>,
        initialPosition: Int,
        onSelected: (ShortcutConfig.PenButtonAction) -> Unit,
    ): Spinner {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(2))
        }
        val label = TextView(this).apply {
            text = labelText
            textSize = 13f
            setTextColor(COLOR_TEXT_PRIMARY)
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                actionLabels,
            )
            setSelection(initialPosition)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parentView: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (updatingPenViews) return
                    val action = ShortcutConfig.PenButtonAction.entries.getOrNull(position) ?: return
                    onSelected(action)
                }

                override fun onNothingSelected(parentView: AdapterView<*>?) = Unit
            }
        }
        row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(spinner, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f))
        parent.addView(row)
        return spinner
    }

    private fun statusDot(): TextView = TextView(this).apply {
        text = "●"
        textSize = 12f
        setTextColor(COLOR_TEXT_MUTED)
        setPadding(0, 0, dp(8), 0)
    }

    private fun cardContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBox(COLOR_SURFACE, dp(14), strokeColor = COLOR_BORDER)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun cardLayoutParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = dp(12)
        }

    private fun sectionHeading(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        setTypeface(null, Typeface.BOLD)
        setTextColor(COLOR_TEXT_SECONDARY)
    }

    private fun roundedBox(
        fillColor: Int,
        radiusPx: Int,
        strokeColor: Int? = null,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx.toFloat()
        setColor(fillColor)
        if (strokeColor != null) {
            setStroke(dp(1), strokeColor)
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private fun appendLog(line: String) {
        val lines = logText.text.split('\n')
            .filter { it.isNotEmpty() }
            .takeLast(MAX_LOG_LINES)
            .toMutableList()
        lines += line
        logText.text = lines.joinToString("\n")
        logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private companion object {
        private const val SHIZUKU_REQ_CODE = 100
        private const val NOTIF_PERM_REQ_CODE = 101
        private const val MAX_LOG_LINES = 40

        private const val COLOR_BG = 0xFFF4F6F9.toInt()
        private const val COLOR_SURFACE = 0xFFFFFFFF.toInt()
        private const val COLOR_SURFACE_ALT = 0xFFE9EEF5.toInt()
        private const val COLOR_BORDER = 0xFFD0D7E2.toInt()
        private const val COLOR_ACCENT = 0xFF1F6FEB.toInt()
        private const val COLOR_SUCCESS = 0xFF16A34A.toInt()
        private const val COLOR_WARN = 0xFFD97706.toInt()
        private const val COLOR_DANGER = 0xFFDC2626.toInt()
        private const val COLOR_TEXT_PRIMARY = 0xFF111827.toInt()
        private const val COLOR_TEXT_SECONDARY = 0xFF4B5563.toInt()
        private const val COLOR_TEXT_MUTED = 0xFF9CA3AF.toInt()
    }
}
