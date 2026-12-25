package org.tiqian.math.layout

internal class ResponsiveOverflowRun(
    val start: Int,
    val end: Int,
    val width: Float,
    val advance: Double,
    val widestGap: Double,
    val fragmentCount: Int,
    val penBound: Float,
)

/**
 * Subtract pen positions from the same unbroken walk, including the glue after the
 * left overflow and excluding the first step of the next one. With forward motion no
 * subset of that gap can remove more advance than the entire gap.
 */
internal class OverflowGapMeasure(private val start: Int) {
    private var pen = 0f
    private var lastOverflowPen = 0f
    var widestGap = 0.0
        private set

    fun append(index: Int, advance: Float, glue: Float, overflows: Boolean) {
        if (index >= start && overflows) {
            if (index > start) widestGap = maxOf(widestGap, pen.toDouble() - lastOverflowPen)
            lastOverflowPen = advance
        }
        pen = advance + glue
    }
}

/**
 * Each line with a guaranteed overflow pays P + W * (width / viewport - 1). For k such
 * lines, at most k-1 gaps can disappear from their combined advance. A gap can contain
 * discarded glue and any number of shorter lines. Ignore earlier prefixes, ink, raggedness
 * and break penalties on the split side. If each extra split still increases this lower
 * bound, beating the two-line bound suffices. Ties always go to the full search.
 */
internal fun ResponsiveOverflowRun.cheaperThanSplitting(
    viewport: Float,
    breakPenalty: Float = 0f,
    continuationCost: Float = 0f,
): Boolean {
    // The unindented first line reaches the end of the run with zero raggedness.
    // Charge the continuation only to this candidate, in the same order as fillCosts.
    val whole = responsiveOverflowCost(width, viewport) + breakPenalty + continuationCost
    if (!whole.isFinite() || !advance.isFinite() || !penBound.isFinite()) return false
    val weight = RESPONSIVE_OVERFLOW_EXCESS_WEIGHT.toDouble()
    val price = weight / viewport
    val widthStep = floatSpacing(penBound)
    val costStep = floatSpacing(whole)

    // Each pen adds at most a kern, advance and glue per fragment. Bound the
    // intermediate sums too, even when a signed step reduces the final advance.
    val minimumAdvance = advance - 2.0 * (3.0 * fragmentCount) * widthStep
    // A competing path can only win if every suffix costs at most 'whole'.
    // Allow a full float step for storing width, subtraction, division, product,
    // adding the flat penalty and adding the suffix. JS also stores costs as floats.
    val lossPerLine = 2.0 * widthStep * price + floatSpacing(penBound / viewport) * weight + 3.0 * costStep
    val fixed = RESPONSIVE_UNBREAKABLE_OVERFLOW_PENALTY - weight - lossPerLine
    if (fixed <= widestGap * price) return false
    val splitLowerBound = 2.0 * fixed + (minimumAdvance - widestGap) * price
    return splitLowerBound > whole + costStep
}

/** Spacing above a nonnegative single-precision value, including on JS. */
private fun floatSpacing(value: Float): Double {
    val bits = value.toRawBits()
    return Float.fromBits(bits + 1).toDouble() - Float.fromBits(bits)
}

// The flat penalty makes any overflow a last resort. Excess grows monotonically with width,
// so the same function also bounds the cost of every extension of an overwide ink span.
internal fun responsiveOverflowCost(width: Float, maxWidthPx: Float): Float =
    RESPONSIVE_UNBREAKABLE_OVERFLOW_PENALTY + RESPONSIVE_OVERFLOW_EXCESS_WEIGHT * ((width - maxWidthPx) / maxWidthPx)

private const val RESPONSIVE_UNBREAKABLE_OVERFLOW_PENALTY = 1_000_000f
private const val RESPONSIVE_OVERFLOW_EXCESS_WEIGHT = 10_000f
