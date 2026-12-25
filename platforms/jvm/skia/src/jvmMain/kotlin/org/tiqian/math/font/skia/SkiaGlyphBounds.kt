package org.tiqian.math.font.skia

import org.jetbrains.skia.Rect
import org.tiqian.math.core.MathRect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.ulp

/**
 * Skia's platform paths can round the conversion to em and back to font units differently.
 * Recover integral coordinates within the two conversions' float rounding error. Keep fractional
 * curve extrema, and scale from em only once so compound boxes share identical input metrics.
 */
internal fun Rect.inEm(unitsPerEm: Int): Rect {
    fun coordinate(value: Float): Float {
        val nearest = round(value)
        val units = if (abs(value - nearest) <= 2f * value.ulp) nearest else value
        return units / unitsPerEm
    }
    return Rect.makeLTRB(coordinate(left), coordinate(top), coordinate(right), coordinate(bottom))
}

internal fun Rect.atSize(size: Float): MathRect =
    MathRect(left * size, top * size, right * size, bottom * size)

/**
 * Hinted raster bounds can omit small descenders. Reserve the same antialiasing coverage as
 * Skia's CoreText scaler (round out, then one device pixel), retaining larger native bounds.
 * Only paint measurements include this reserve. TeX construction and clean boxes use [atSize].
 */
internal fun Rect.paintBounds(size: Float, reported: Rect): MathRect = MathRect(
    left = minOf(reported.left, floor(left * size) - 1f),
    top = minOf(reported.top, floor(top * size) - 1f),
    right = maxOf(reported.right, ceil(right * size) + 1f),
    bottom = maxOf(reported.bottom, ceil(bottom * size) + 1f),
)
