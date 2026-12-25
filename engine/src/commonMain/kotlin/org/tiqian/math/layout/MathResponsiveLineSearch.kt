package org.tiqian.math.layout

/** One search per display block. The scratch arrays never escape the current layout call. */
internal class ResponsiveLineSearch(
    private val rangeWidths: ResponsiveRangeWidths,
    private val lastStart: Int = rangeWidths.boundaries.lastIndex - 1,
    private val interiorRun: ResponsiveRangeWidths.OverflowRun? = null,
) {
    private val boundaries = rangeWidths.boundaries
    private val maxWidthPx = rangeWidths.maxWidthPx
    private val costs = FloatArray(boundaries.size)
    // A selected continuation needs only its overflow reason, not a retained width.
    private val overflow = ByteArray(lastStart + 1)

    fun selectAt(anchorPx: Float): ResponsiveLineSelection {
        val nextBoundary = IntArray(lastStart + 1)
        val last = boundaries.lastIndex
        val run = interiorRun
        if (run == null) {
            if (lastStart + 1 < last) costs.fill(Float.POSITIVE_INFINITY, lastStart + 1, last)
            fillCosts(0, lastStart, anchorPx, nextBoundary)
        } else {
            // No later segment can absorb the overflow. Price the continuation at this
            // indent before deciding whether a split inside the run could ever win.
            fillCosts(run.end, lastStart, anchorPx, nextBoundary)
            val penalty = boundaries[run.end].penalty
            val skip = run.cheaperThanSplitting(maxWidthPx, penalty, costs[run.end])
            if (skip) costs.fill(Float.POSITIVE_INFINITY, run.start + 1, run.end)
            fillCosts(0, if (skip) run.start else run.end - 1, anchorPx, nextBoundary)
        }

        // Check only continuations on the winning path. Rejected indent tiers never
        // allocate a list of lines or fragment ranges.
        var hasIndentInducedOverflow = false
        var hasInherentOperatorOverflow = false
        var lineCount = 1
        var index = nextBoundary[0]
        while (index < boundaries.lastIndex) {
            lineCount++
            when (overflow[index]) {
                INHERENT_OVERFLOW -> hasInherentOperatorOverflow = true
                INDENT_OVERFLOW -> hasIndentInducedOverflow = true
            }
            index = nextBoundary[index]
        }
        return ResponsiveLineSelection(
            boundaries, nextBoundary, lineCount, hasIndentInducedOverflow, hasInherentOperatorOverflow,
        )
    }

    private fun fillCosts(first: Int, lastStart: Int, anchorPx: Float, nextBoundary: IntArray) {
        val last = boundaries.lastIndex
        for (from in lastStart downTo first) {
            var bestCost = Float.POSITIVE_INFINITY
            var bestEnd = from + 1
            val boundary = boundaries[from]
            val lineOffset = boundary.offsetAt(anchorPx)
            val availableWidth = (maxWidthPx - lineOffset).coerceAtLeast(0f)
            var selectedMinimum = rangeWidths.segmentMinimum(from)
            rangeWidths.forEachFrom(
                from,
                availableWidth,
                // Once even the cheapest possible overflow cannot improve this start, later
                // absorption candidates lose too. Equal costs retain the earlier end.
                canSkipOverflow = { lowerBound ->
                    responsiveOverflowCost(lowerBound, maxWidthPx) >= bestCost
                },
            ) { end, minimumWidth, naturalWidth ->
                val fits = minimumWidth <= availableWidth + GEOMETRY_EPSILON_PX
                val isSingleIndivisibleSegment = end == from + 1
                // An overwide final segment may absorb the preceding fragments to avoid a
                // worse break inside a fence. Keep looking past other non-fitting ends.
                if (!fits && !isSingleIndivisibleSegment) {
                    val tailOverflows = rangeWidths.segmentMinimum(end - 1) > maxWidthPx + GEOMETRY_EPSILON_PX
                    if (!tailOverflows) return@forEachFrom
                }

                val isFinal = end == last
                val weight = when {
                    !isFinal -> RESPONSIVE_RAGGEDNESS_WEIGHT
                    boundary.position > 0 -> RESPONSIVE_FINAL_LINE_RAGGEDNESS_WEIGHT
                    else -> 0f
                }
                val raggedness = responsiveRaggedness(availableWidth, naturalWidth, weight)
                val overflowCost = if (fits) 0f else responsiveOverflowCost(minimumWidth, maxWidthPx)
                // Keep the original left-to-right addition order, including at equal-cost breaks.
                val candidate = raggedness + overflowCost + boundaries[end].penalty + costs[end]
                if (candidate < bestCost) {
                    // JS evaluates as Double. Round each new minimum just as storing it in costs would.
                    bestCost = Float.fromBits(candidate.toRawBits())
                    bestEnd = end
                    selectedMinimum = minimumWidth
                }
            }
            costs[from] = bestCost
            nextBoundary[from] = bestEnd
            // Reuse the exact offset used for fitting. Testing offset + minimum is
            // intentional: subtracting the offset from the limit can round differently.
            overflow[from] = when {
                !boundary.usesAnchor -> NO_OVERFLOW
                selectedMinimum > maxWidthPx + GEOMETRY_EPSILON_PX -> INHERENT_OVERFLOW
                lineOffset + selectedMinimum > maxWidthPx + GEOMETRY_EPSILON_PX -> INDENT_OVERFLOW
                else -> NO_OVERFLOW
            }
        }
    }
}

private const val NO_OVERFLOW: Byte = 0
private const val INHERENT_OVERFLOW: Byte = 1
private const val INDENT_OVERFLOW: Byte = 2

/**
 * Each line touching the run pays P + W * (width / viewport - 1). For k such lines their
 * widths sum to at least the run pen advance minus k-1 discarded glues,
 * apart from rounding. Ignore any earlier prefix, ink, raggedness and break penalties on
 * the split side only. If each extra break still increases this lower bound,
 * it is enough to beat the two-line bound. A tie always goes to the search.
 */
internal fun ResponsiveRangeWidths.OverflowRun.cheaperThanSplitting(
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
    if (fixed <= largestGlue * price) return false
    val splitLowerBound = 2.0 * fixed + (minimumAdvance - largestGlue) * price
    return splitLowerBound > whole + costStep
}

/** Spacing above a nonnegative single-precision value, including on JS. */
private fun floatSpacing(value: Float): Double {
    val bits = value.toRawBits()
    return Float.fromBits(bits + 1).toDouble() - Float.fromBits(bits)
}

/**
 * A fitting, unbroken formula has zero cost. All continuation costs are non-negative, but
 * the first equally good end wins. Preserve that tie rule when a free break (e.g. before a
 * relation) can finish the first line with no raggedness, even after shrinking its glue.
 */
internal fun canSelectUnbrokenLine(
    boundaries: List<ResponsiveBoundary>,
    widths: ResponsiveRangeWidths,
    maxWidthPx: Float,
    anchorPx: Float,
): Boolean {
    val last = boundaries.lastIndex
    var firstPossibleTie = -1
    widths.forEachFrom(0, maxWidthPx, canSkipOverflow = { true }) { end, minimum, natural ->
        if (end == last) {
            val fits = minimum <= maxWidthPx + GEOMETRY_EPSILON_PX && natural.isFinite()
            return fits && (firstPossibleTie < 0 ||
                widths.continuationsHavePositiveCost(firstPossibleTie, maxWidthPx, anchorPx))
        }
        if (firstPossibleTie < 0 && boundaries[end].penalty == 0f &&
            responsiveRaggedness(maxWidthPx, natural, RESPONSIVE_RAGGEDNESS_WEIGHT) == 0f
        ) firstPossibleTie = end
    }
    return false
}

/**
 * A free first break still loses if every continuation leaves positive raggedness.
 * Use the smallest available width for the numerator and the largest for the
 * denominator. Exact and rounded ties must go through the full search.
 */
private fun ResponsiveRangeWidths.continuationsHavePositiveCost(
    firstPossibleTie: Int,
    maxWidthPx: Float,
    anchorPx: Float,
): Boolean {
    val narrowest = maxWidthPx - anchorPx.coerceAtLeast(0f)
    if (narrowest <= GEOMETRY_EPSILON_PX) return false
    val widest = maximumNaturalSpanFrom(firstPossibleTie)
    val ratio = (narrowest - widest).coerceAtLeast(0f) / maxWidthPx
    val cost = ratio * ratio * RESPONSIVE_RAGGEDNESS_WEIGHT
    // JS evaluates the expression in double precision but the cost table stores Float.
    return Float.fromBits(cost.toRawBits()) > 0f
}

// The flat penalty makes any overflow a last resort. Excess grows monotonically with width,
// so the same function also bounds the cost of every extension of an overwide ink span.
private fun responsiveOverflowCost(width: Float, maxWidthPx: Float): Float =
    RESPONSIVE_UNBREAKABLE_OVERFLOW_PENALTY + RESPONSIVE_OVERFLOW_EXCESS_WEIGHT * ((width - maxWidthPx) / maxWidthPx)

private fun responsiveRaggedness(availableWidth: Float, naturalWidth: Float, weight: Float): Float {
    if (availableWidth <= GEOMETRY_EPSILON_PX) return 0f
    val ratio = (availableWidth - naturalWidth).coerceAtLeast(0f) / availableWidth
    return ratio * ratio * weight
}

private const val RESPONSIVE_RAGGEDNESS_WEIGHT = 1_000f
private const val RESPONSIVE_FINAL_LINE_RAGGEDNESS_WEIGHT = 5_000f

private const val RESPONSIVE_UNBREAKABLE_OVERFLOW_PENALTY = 1_000_000f
private const val RESPONSIVE_OVERFLOW_EXCESS_WEIGHT = 10_000f
