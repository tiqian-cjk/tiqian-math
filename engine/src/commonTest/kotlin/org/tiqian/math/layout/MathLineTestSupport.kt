package org.tiqian.math.layout

import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathInlineFragment

/** Range-based adapters for the reference line calculations in common tests. */
internal inline fun internalGlue(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    selector: (MathGlueAdjustment) -> Float,
): FloatArray = FloatArray(range.last - range.first + 1) { offset ->
    val index = range.first + offset
    if (index == range.last) 0f else selector(fragments[index].trailingGlue)
}

internal fun LineFitter.fit(range: IntRange, availableWidth: Float, stretch: Boolean): LineGeometry =
    fit(range.first, range.last, availableWidth, stretch)

internal fun adjustedLineGeometry(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    availableWidth: Float,
    stretch: Boolean,
): LineGeometry = LineFitter(fragments).fit(range, availableWidth, stretch)
