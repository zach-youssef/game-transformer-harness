package io.github.zoeyyoussef.gth

import kotlin.math.roundToInt

/**
 * The size of Play's `SurfaceView` (docs/android.md, "Display"), from the space it has and
 * the picture the native side shows: a plain function, so the JVM tests cover it.
 */
object SurfaceSize {
    /**
     * In [integer] mode, the picture ([width] x [height] pixels) times the largest whole
     * number that fits both ways (at least 1): the native side posts its buffer at
     * floor(viewWidth / width) times the picture, so the view is exactly that buffer and
     * the compositor never resamples it. Otherwise the full width at [aspect], or the full
     * height when that is too tall (a tate game, a folded screen). Null when there is no
     * space or no picture yet.
     */
    fun of(
        integer: Boolean,
        availableWidth: Int,
        availableHeight: Int,
        width: Int,
        height: Int,
        aspect: Float,
    ): Pair<Int, Int>? {
        if (availableWidth <= 0 || availableHeight <= 0 || width <= 0 || height <= 0) return null
        if (integer) {
            val scale = maxOf(1, minOf(availableWidth / width, availableHeight / height))
            return width * scale to height * scale
        }
        if (!(aspect > 0f) || !aspect.isFinite()) return null
        val fullWidthHeight = (availableWidth / aspect).roundToInt()
        return if (fullWidthHeight <= availableHeight) {
            availableWidth to fullWidthHeight
        } else {
            (availableHeight * aspect).roundToInt() to availableHeight
        }
    }
}
