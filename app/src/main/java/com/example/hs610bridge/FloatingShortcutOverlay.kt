package com.example.hs610bridge

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Draggable, collapsible floating Krita shortcut touch bar drawn over other apps
 * using [WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY].
 *
 * Uses [WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE] so tapping shortcut buttons
 * never steals window focus from Krita while uinput key events are injected.
 */
class FloatingShortcutOverlay(
    private val context: Context,
    private val onShortcutTap: (UinputStylus.ShortcutBinding) -> Unit,
    private val onRingStep: (Int) -> Unit,
) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: LinearLayout? = null
    private var bodyContainer: LinearLayout? = null
    private var toggleButton: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var expanded: Boolean = true
    private var currentBindings: List<UinputStylus.ShortcutBinding> = emptyList()
    private var currentRingMode: ShortcutConfig.RingMode = ShortcutConfig.RingMode.BRUSH_SIZE

    fun show(
        bindings: List<UinputStylus.ShortcutBinding>,
        ringMode: ShortcutConfig.RingMode,
    ) {
        runOnMain {
            currentBindings = bindings
            currentRingMode = ringMode

            if (!Settings.canDrawOverlays(context)) {
                hideInternal()
                return@runOnMain
            }

            if (rootView != null) {
                rebuildBody()
                return@runOnMain
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(24)
                y = dp(96)
            }

            val root = buildRootView(params)
            val added = runCatching {
                windowManager.addView(root, params)
            }.isSuccess

            if (added) {
                rootView = root
                layoutParams = params
                rebuildBody()
            }
        }
    }

    fun update(
        bindings: List<UinputStylus.ShortcutBinding>,
        ringMode: ShortcutConfig.RingMode,
    ) {
        runOnMain {
            currentBindings = bindings
            currentRingMode = ringMode

            if (!Settings.canDrawOverlays(context)) {
                hideInternal()
                return@runOnMain
            }

            if (rootView == null) {
                show(bindings, ringMode)
            } else {
                rebuildBody()
            }
        }
    }

    fun hide() {
        runOnMain {
            hideInternal()
        }
    }

    private fun hideInternal() {
        val view = rootView ?: return
        runCatching {
            windowManager.removeViewImmediate(view)
        }
        rootView = null
        bodyContainer = null
        toggleButton = null
        layoutParams = null
    }

    private fun buildRootView(params: WindowManager.LayoutParams): LinearLayout {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(COLOR_PANEL_BG, dp(14), strokeColor = COLOR_PANEL_BORDER)
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragHandle = TextView(context).apply {
            text = "☰ Krita"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(6), dp(4), dp(10), dp(4))
            setOnTouchListener(createDragTouchListener(root, params))
        }

        val collapseBtn = TextView(context).apply {
            text = if (expanded) "▾" else "▸"
            gravity = Gravity.CENTER
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = roundedBox(COLOR_BTN_BG, dp(8), strokeColor = COLOR_BTN_BORDER)
            setPadding(dp(10), dp(2), dp(10), dp(2))
            setOnClickListener {
                expanded = !expanded
                text = if (expanded) "▾" else "▸"
                bodyContainer?.visibility = if (expanded) View.VISIBLE else View.GONE
                val currentRoot = rootView
                val currentParams = layoutParams
                if (currentRoot != null && currentParams != null) {
                    runCatching { windowManager.updateViewLayout(currentRoot, currentParams) }
                }
            }
        }
        toggleButton = collapseBtn

        headerRow.addView(
            dragHandle,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        headerRow.addView(
            collapseBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(6)
            },
        )
        root.addView(headerRow)

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (expanded) View.VISIBLE else View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        bodyContainer = body
        root.addView(body)

        return root
    }

    private fun rebuildBody() {
        val body = bodyContainer ?: return
        body.removeAllViews()

        val activeBindings = currentBindings.filter { it.keyCode > 0 }
        if (activeBindings.isNotEmpty()) {
            val screenWidthDp = context.resources.configuration.screenWidthDp
            val columns = if (screenWidthDp in 1..419) {
                4
            } else {
                ((activeBindings.size + 1) / 2).coerceIn(3, 6)
            }

            val rows = activeBindings.chunked(columns)
            rows.forEachIndexed { rowIdx, rowBindings ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                rowBindings.forEachIndexed { colIdx, binding ->
                    val btn = createActionButton(ShortcutConfig.shortLabel(binding)) { view ->
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onShortcutTap(binding)
                    }
                    row.addView(
                        btn,
                        LinearLayout.LayoutParams(
                            0,
                            dp(34),
                            1f,
                        ).apply {
                            if (colIdx > 0) marginStart = dp(4)
                        },
                    )
                }
                // Pad incomplete final row so grid buttons keep uniform width
                repeat(columns - rowBindings.size) {
                    val spacer = View(context)
                    row.addView(
                        spacer,
                        LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            marginStart = dp(4)
                        },
                    )
                }
                body.addView(
                    row,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (rowIdx > 0) topMargin = dp(4)
                    },
                )
            }
        }

        // Ring - / Ring + row for the active RingMode
        val ringRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val ringLabel = TextView(context).apply {
            text = when (currentRingMode) {
                ShortcutConfig.RingMode.BRUSH_SIZE -> "Ring: Size"
                ShortcutConfig.RingMode.ZOOM -> "Ring: Zoom"
            }
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), 0, dp(6), 0)
        }
        val ringMinusBtn = createActionButton("-") { view ->
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onRingStep(-1)
        }
        val ringPlusBtn = createActionButton("+") { view ->
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onRingStep(1)
        }

        ringRow.addView(
            ringLabel,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        ringRow.addView(
            ringMinusBtn,
            LinearLayout.LayoutParams(dp(46), dp(32)).apply {
                marginStart = dp(4)
            },
        )
        ringRow.addView(
            ringPlusBtn,
            LinearLayout.LayoutParams(dp(46), dp(32)).apply {
                marginStart = dp(4)
            },
        )
        body.addView(
            ringRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (activeBindings.isNotEmpty()) topMargin = dp(6)
            },
        )

        val currentRoot = rootView
        val currentParams = layoutParams
        if (currentRoot != null && currentParams != null) {
            runCatching { windowManager.updateViewLayout(currentRoot, currentParams) }
        }
    }

    private fun createActionButton(
        label: String,
        onClick: (View) -> Unit,
    ): Button = Button(context).apply {
        text = label
        isAllCaps = false
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(COLOR_TEXT_PRIMARY)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTypeface(null, Typeface.BOLD)
        background = roundedBox(COLOR_BTN_BG, dp(8), strokeColor = COLOR_BTN_BORDER)
        setPadding(dp(6), dp(2), dp(6), dp(2))
        minWidth = dp(44)
        minimumWidth = dp(44)
        minHeight = 0
        minimumHeight = 0
        setOnClickListener(onClick)
    }

    private fun createDragTouchListener(
        root: View,
        params: WindowManager.LayoutParams,
    ): View.OnTouchListener = object : View.OnTouchListener {
        private var initialX = 0
        private var initialY = 0
        private var initialTouchX = 0f
        private var initialTouchY = 0f

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    params.x = (initialX + (event.rawX - initialTouchX)).toInt().coerceAtLeast(0)
                    params.y = (initialY + (event.rawY - initialTouchY)).toInt().coerceAtLeast(0)
                    runCatching { windowManager.updateViewLayout(root, params) }
                    return true
                }
            }
            return false
        }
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
        (value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private companion object {
        private const val COLOR_PANEL_BG = 0xE61E242E.toInt()
        private const val COLOR_PANEL_BORDER = 0xFF3A4458.toInt()
        private const val COLOR_BTN_BG = 0xFF2B3342.toInt()
        private const val COLOR_BTN_BORDER = 0xFF455168.toInt()
        private const val COLOR_TEXT_PRIMARY = Color.WHITE
        private const val COLOR_TEXT_SECONDARY = 0xFFB8C2D4.toInt()
    }
}
