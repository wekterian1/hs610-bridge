package com.example.hs610bridge

/**
 * Rotation applied to raw tablet space before scaling, clockwise from the
 * HS610's own 0-degree orientation.
 *
 * Must stay in sync with [CoordinateMapper.map]:
 *   DEG_0   (x, y)
 *   DEG_90  (rawMaxY - y, x)
 *   DEG_180 (rawMaxX - x, rawMaxY - y)
 *   DEG_270 (y, rawMaxX - x)
 */
enum class Rotation(val degrees: Int) {
    DEG_0(0),
    DEG_90(90),
    DEG_180(180),
    DEG_270(270),
    ;

    /** 90/270 swap the effective raw width and height. */
    val swapsAxes: Boolean get() = this == DEG_90 || this == DEG_270

    /** Next entry, wrapping 270 back to 0 so one button can cycle all four. */
    fun next(): Rotation = Rotation.entries[(ordinal + 1) % Rotation.entries.size]
}

/**
 * Task 6: raw HS610 tablet space -> Redmi Pad 2 screen pixels.
 *
 * Two independent switches drive the transform; the UI that owns them arrives
 * in Task 8.
 *
 *  * [rotation]: the physical orientation of the tablet (0/90/180/270). Raw
 *    coordinates and the tilt vector are rotated inside *raw* tablet space
 *    before any scaling. For 90/270 the effective raw width and height swap,
 *    which is what makes a sideways tablet agree with the panel.
 *  * [fullArea]: when true the entire panel is used, scaling X and Y
 *    independently. The tablet's active area is 254 x 152.4 mm (1.667) while
 *    the panel is 2560 x 1600 (1.6), so filling the screen stretches by ~4%.
 *    When false the tablet aspect ratio is preserved and the result is centred,
 *    leaving ~32 px unused at the top and bottom.
 *
 * Order is deliberate: rotate, clamp, then scale. Scaling first would clamp
 * against the un-rotated range and push the corners off by one raw unit.
 *
 * No Android types are used, so the mapping is unit-testable on the JVM and is
 * reused unchanged by the Task 7 uinput writer.
 */
class CoordinateMapper(
    rotation: Rotation = Rotation.DEG_0,
    fullArea: Boolean = true,
) {

    /** Settings are swapped from the UI thread and read from the USB thread. */
    @Volatile
    var rotation: Rotation = rotation

    @Volatile
    var fullArea: Boolean = fullArea

    /**
     * @property rawMaxX largest X the parser can emit, inclusive.
     * @property rawMaxY largest Y the parser can emit, inclusive.
     * @property screenWidth target width in pixels, exclusive upper bound.
     * @property screenHeight target height in pixels, exclusive upper bound.
     */
    data class Area(
        val rawMaxX: Int,
        val rawMaxY: Int,
        val screenWidth: Int,
        val screenHeight: Int,
    ) {
        init {
            require(rawMaxX > 0 && rawMaxY > 0) { "raw bounds must be positive" }
            require(screenWidth > 0 && screenHeight > 0) { "screen bounds must be positive" }
        }
    }

    /** Mapped position in target pixels plus the (possibly mirrored) tilt. */
    data class Mapped(
        val x: Float,
        val y: Float,
        val tiltX: Float,
        val tiltY: Float,
    )

    fun map(x: Int, y: Int, tiltX: Float, tiltY: Float, area: Area): Mapped {
        // 1. Rotate in raw tablet space. The tilt vector follows the same
        //    linear map as the position; rotating it independently would make
        //    the brush lean the wrong way.
        var rawX = x
        var rawY = y
        var tiltRotX = tiltX
        var tiltRotY = tiltY
        when (rotation) {
            Rotation.DEG_0 -> Unit
            Rotation.DEG_90 -> {
                rawX = area.rawMaxY - y
                rawY = x
                tiltRotX = -tiltY
                tiltRotY = tiltX
            }
            Rotation.DEG_180 -> {
                rawX = area.rawMaxX - x
                rawY = area.rawMaxY - y
                tiltRotX = -tiltX
                tiltRotY = -tiltY
            }
            Rotation.DEG_270 -> {
                rawX = y
                rawY = area.rawMaxX - x
                tiltRotX = tiltY
                tiltRotY = -tiltX
            }
        }

        // 2. Effective raw bounds: after a 90/270 rotation the bounding box has
        //    swapped maxima, so every scale below must divide by the swapped pair.
        val effMaxX = if (rotation.swapsAxes) area.rawMaxY else area.rawMaxX
        val effMaxY = if (rotation.swapsAxes) area.rawMaxX else area.rawMaxY

        // The tablet can emit a stray unit past the corner while the pen is
        // pressed hard; clamping keeps the pointer on screen in every mode.
        val clampedX = rawX.coerceIn(0, effMaxX).toFloat()
        val clampedY = rawY.coerceIn(0, effMaxY).toFloat()

        // 3. Scale to the target panel.
        val scaleX = area.screenWidth / effMaxX.toFloat()
        val scaleY = area.screenHeight / effMaxY.toFloat()

        if (fullArea) {
            return Mapped(clampedX * scaleX, clampedY * scaleY, tiltRotX, tiltRotY)
        }

        // Preserve aspect ratio: one uniform scale plus centring offsets.
        val scale = if (scaleX < scaleY) scaleX else scaleY
        val offsetX = (area.screenWidth - effMaxX * scale) / 2f
        val offsetY = (area.screenHeight - effMaxY * scale) / 2f
        return Mapped(
            offsetX + clampedX * scale,
            offsetY + clampedY * scale,
            tiltRotX,
            tiltRotY,
        )
    }

    /** Convenience for the Task 7 writer, which needs integer ABS_X/ABS_Y. */
    fun mapToPixels(x: Int, y: Int, tiltX: Float, tiltY: Float, area: Area): Mapped =
        map(x, y, tiltX, tiltY, area).let {
            Mapped(
                it.x.coerceIn(0f, (area.screenWidth - 1).toFloat()),
                it.y.coerceIn(0f, (area.screenHeight - 1).toFloat()),
                it.tiltX,
                it.tiltY,
            )
        }

    /**
     * Largest X the mapper can emit for [area] under the current [rotation].
     * For 90/270 this is the tablet's raw Y maximum, because the axes swap.
     */
    fun effectiveRawMaxX(area: Area): Int =
        if (rotation.swapsAxes) area.rawMaxY else area.rawMaxX

    /** Mirror of [effectiveRawMaxX] for the Y axis. */
    fun effectiveRawMaxY(area: Area): Int =
        if (rotation.swapsAxes) area.rawMaxX else area.rawMaxY

    companion object {
        /**
         * HS610 active area is 254 x 152.4 mm and UC-Logic reports 200 units per
         * mm, giving 50800 x 30480. Verify against Task 5's corner readings: push
         * the pen into the top-left and bottom-right corners and compare the
         * logged raw maxima before trusting these defaults.
         */
        const val HS610_RAW_MAX_X = 50_800
        const val HS610_RAW_MAX_Y = 30_480

        /** Redmi Pad 2 panel, 16:10 in its natural (landscape) orientation. */
        const val REDMI_PAD_2_WIDTH = 2_560
        const val REDMI_PAD_2_HEIGHT = 1_600

        /** 2560 x 1600, the panel's natural orientation. */
        val REDMI_PAD_2_LANDSCAPE: Area = Area(
            rawMaxX = HS610_RAW_MAX_X,
            rawMaxY = HS610_RAW_MAX_Y,
            screenWidth = REDMI_PAD_2_WIDTH,
            screenHeight = REDMI_PAD_2_HEIGHT,
        )

        /** 1600 x 2560, the same panel held upright. */
        val REDMI_PAD_2_PORTRAIT: Area = Area(
            rawMaxX = HS610_RAW_MAX_X,
            rawMaxY = HS610_RAW_MAX_Y,
            screenWidth = REDMI_PAD_2_HEIGHT,
            screenHeight = REDMI_PAD_2_WIDTH,
        )
    }
}
