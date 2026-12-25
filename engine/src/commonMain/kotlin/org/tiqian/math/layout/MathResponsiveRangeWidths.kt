package org.tiqian.math.layout

import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathContinuationAlignment
import org.tiqian.math.core.MathInlineFragment

/** With no interior break, placement alone determines fit. There is no continuation to anchor. */
internal fun responsiveRangeWidths(
    fragments: List<MathInlineFragment>,
    boundaries: List<ResponsiveBoundary>,
    maxWidthPx: Float,
): ResponsiveRangeWidths? =
    if (boundaries.size == 2) null else ResponsiveRangeWidths(fragments, boundaries, maxWidthPx)

/**
 * Stream the ends of a line in order, retaining only the widths of indivisible segments
 * across starts and indent tiers. No candidate placements or pairwise width table are needed.
 */
internal class ResponsiveRangeWidths(
    private val fragments: List<MathInlineFragment>,
    val boundaries: List<ResponsiveBoundary>,
    val maxWidthPx: Float,
) {
    val naturalAnchor: ResponsiveAnchorRequest
    val unbrokenLogicalWidth: Float
    val unbrokenVisualWidth: Float
    private val segmentMinimums = FloatArray(boundaries.lastIndex)
    private val lastOverflowEnd: Int
    private val movesForward: Boolean
    private val overflowRunStart: Int
    private val overflowAdvance: Float
    private val overflowRightFromViewport: Float

    init {
        // Adjacent ranges are disjoint. Collect the bounds while measuring them so every
        // fragment is visited once, even for a formula containing several overwide atoms.
        val anchor = ResponsiveAnchorMeasure()
        var forward = true
        var lastOverflow = 0
        var overflowCount = 0
        var runStart = 0
        var afterLastFittingAdvance = 0
        var smallestAdvance = Float.POSITIVE_INFINITY
        var smallestRight = Float.POSITIVE_INFINITY
        for (start in segmentMinimums.indices) {
            var segmentAdvance = 0f
            var largestStep = 0f
            // Measure a second pen starting at the viewport edge. For a long unbreakable
            // segment made of small glyphs this is much tighter than its largest step.
            // Apply the previous glue first to exclude the segment's terminal glue.
            var shiftedX = maxWidthPx
            var previousGlue = 0f
            measureRow(start, lastEnd = start + 1, observeStep = { index, fragment, advance, pen ->
                segmentAdvance = pen
                anchor.append(index, fragment)
                if (fragment.leadingKernPx < 0f || fragment.trailingGlue.minimumPx < 0f || advance < 0f) {
                    forward = false
                }
                largestStep = maxOf(largestStep, advance)
                shiftedX += previousGlue
                shiftedX += fragment.leadingKernPx
                shiftedX += advance
                previousGlue = fragment.trailingGlue.minimumPx
            }) { _, minimum, _ -> segmentMinimums[start] = minimum }
            // A run segment must still overflow when reached from an earlier line start.
            // Its forward logical advance guarantees this even when its ink overhangs left.
            if (widthPx(segmentAdvance) <= maxWidthPx + GEOMETRY_EPSILON_PX) afterLastFittingAdvance = start + 1
            if (segmentMinimums[start] > maxWidthPx + GEOMETRY_EPSILON_PX) {
                overflowCount++
                lastOverflow = start + 1
                runStart = afterLastFittingAdvance
                smallestAdvance = minOf(smallestAdvance, largestStep)
                smallestRight = minOf(smallestRight, shiftedX)
            }
        }
        naturalAnchor = anchor.request()
        // The anchor pen uses the same grouping of Float additions as final replay.
        // The DP widths round and add glue separately, so they cannot substitute here.
        unbrokenLogicalWidth = anchor.measure.logicalWidth
        unbrokenVisualWidth = anchor.measure.visualWidth
        lastOverflowEnd = lastOverflow
        movesForward = forward
        overflowRunStart = when {
            !forward -> segmentMinimums.size
            // For the entire formula only the first segment of each line has to overflow.
            overflowCount == segmentMinimums.size -> 0
            else -> runStart
        }
        // Every indivisible overflow contains at least this much advance in one step.
        // Adding an entire segment's width would double-count overhang or change rounding.
        overflowAdvance = if (forward && lastOverflow > 0) smallestAdvance else 0f
        overflowRightFromViewport = if (forward && lastOverflow > 0) widthPx(smallestRight) else 0f
    }

    fun segmentMinimum(start: Int): Float = segmentMinimums[start]

    /**
     * Bound every natural subrange starting at or beyond this boundary. The pen may
     * restart at zero before any fragment. Tracking both extrema preserves the bound
     * when a signed kern moves back or an overhanging glyph paints left of the origin.
     */
    fun maximumNaturalSpanFrom(boundary: Int): Float {
        var minX = 0f
        var maxX = 0f
        var left = 0f
        var right = 0f
        for (index in boundaries[boundary].position until fragments.size) {
            val fragment = fragments[index]
            minX = minOf(0f, minX) + fragment.leadingKernPx
            maxX = maxOf(0f, maxX) + fragment.leadingKernPx
            val ink = fragment.box.inkBounds
            left = minOf(left, ink.left + minX)
            right = maxOf(right, ink.right + maxX)
            val advance = fragment.box.width + fragment.trailingItalicCorrectionPx
            minX += advance
            maxX += advance
            right = maxOf(right, maxX)
            minX += fragment.trailingGlue.naturalPx
            maxX += fragment.trailingGlue.naturalPx
        }
        return widthPx(right - left)
    }

    /**
     * Every line touching this run overflows. Its last segment is the final indivisible
     * overflow in the formula. Measure the candidate from zero to that boundary and
     * the run's pen in one walk, excluding the glue just before the run.
     */
    fun overflowRun(): OverflowRun? {
        if (overflowRunStart + 1 >= lastOverflowEnd) return null
        val first = boundaries[overflowRunStart].position
        var prefix = 0f
        var advance = 0f
        var largestGlue = 0f
        measureRow(0, lastOverflowEnd, observeStep = { index, fragment, _, pen ->
            if (index == first - 1) prefix = pen + fragment.trailingGlue.minimumPx
            advance = pen
            largestGlue = maxOf(largestGlue, fragment.trailingGlue.minimumPx)
        }) { end, minimum, natural ->
            if (end == lastOverflowEnd && natural.isFinite()) {
                return OverflowRun(
                    overflowRunStart, end, minimum, advance.toDouble() - prefix, largestGlue, boundaries[end].position,
                )
            }
        }
        return null
    }

    class OverflowRun(
        val start: Int,
        val end: Int,
        val width: Float,
        val advance: Double,
        val largestGlue: Float,
        val fragmentCount: Int,
    )

    /** Only the selector knows when a lower bound on overflow already loses to a visited end. */
    inline fun forEachFrom(
        start: Int,
        availableWidth: Float,
        canSkipOverflow: (lowerBound: Float) -> Boolean = { false },
        visit: (end: Int, minimum: Float, natural: Float) -> Unit,
    ) = measureRow(
        start, boundaries.lastIndex, lastOverflowEnd, availableWidth + GEOMETRY_EPSILON_PX,
        canSkipOverflow, visit = visit,
    )

    private inline fun measureRow(
        startBoundary: Int,
        lastEnd: Int,
        requiredEnd: Int = lastEnd,
        fitLimit: Float = Float.POSITIVE_INFINITY,
        canSkipOverflow: (Float) -> Boolean = { false },
        observeStep: (Int, MathInlineFragment, Float, Float) -> Unit = { _, _, _, _ -> },
        visit: (Int, Float, Float) -> Unit,
    ) {
        var minX = 0f
        var naturalX = 0f
        var minInkLeft = 0f
        var minInkRight = 0f
        var naturalInkLeft = 0f
        var naturalInkRight = 0f
        var hasInk = false
        var nextBoundary = startBoundary + 1
        var nextPosition = boundaries[nextBoundary].position
        for (fragmentIndex in boundaries[startBoundary].position until boundaries[lastEnd].position) {
            val fragment = fragments[fragmentIndex]
            minX += fragment.leadingKernPx
            naturalX += fragment.leadingKernPx
            val ink = fragment.box.inkBounds
            if (!hasInk) {
                minInkLeft = ink.left + minX
                minInkRight = ink.right + minX
                naturalInkLeft = ink.left + naturalX
                naturalInkRight = ink.right + naturalX
                hasInk = ink.width != 0f || ink.height != 0f
            } else {
                minInkLeft = minOf(minInkLeft, ink.left + minX)
                minInkRight = maxOf(minInkRight, ink.right + minX)
                naturalInkLeft = minOf(naturalInkLeft, ink.left + naturalX)
                naturalInkRight = maxOf(naturalInkRight, ink.right + naturalX)
            }
            val advance = fragment.box.width + fragment.trailingItalicCorrectionPx
            minX += advance
            observeStep(fragmentIndex, fragment, advance, minX)
            naturalX += advance
            if (fragmentIndex + 1 == nextPosition) {
                // The range ending here zeroes this fragment's trailing glue, so record before
                // adding it; the walk then continues for the longer ranges.
                val minimum = visualWidth(minX, minInkLeft, minInkRight, hasInk)
                visit(nextBoundary, minimum, visualWidth(naturalX, naturalInkLeft, naturalInkRight, hasInk))
                if (nextBoundary == lastEnd) return
                if (minimum > fitLimit) {
                    // A signed step can bring the logical width back inside the viewport.
                    // The existing ink still gives a lower bound in that case.
                    val bound = when {
                        movesForward -> minimum
                        hasInk -> widthPx(minInkRight - minOf(0f, minInkLeft))
                        else -> 0f
                    }
                    if (bound > fitLimit) {
                        if (nextBoundary >= requiredEnd) return
                        // Any later legal end must absorb an indivisible overflow.
                        var lowerBound = if (overflowAdvance > 0f) {
                            maxOf(bound, widthPx(minX + overflowAdvance))
                        } else {
                            bound
                        }
                        // Adding each step to a larger pen cannot reduce its result.
                        // Use the shifted probe only after reaching its starting point.
                        if (minX >= maxWidthPx) lowerBound = maxOf(lowerBound, overflowRightFromViewport)
                        if (canSkipOverflow(lowerBound)) return
                    }
                }
                nextBoundary += 1
                nextPosition = boundaries[nextBoundary].position
            }
            minX += fragment.trailingGlue.minimumPx
            naturalX += fragment.trailingGlue.naturalPx
        }
        error("responsive boundaries must cover non-empty fragment ranges")
    }

    private fun visualWidth(x: Float, inkLeft: Float, inkRight: Float, hasInk: Boolean): Float {
        val left = if (hasInk) inkLeft else 0f
        val right = if (hasInk) inkRight else 0f
        return widthPx(maxOf(x, right) - minOf(0f, left))
    }

    // Kotlin/JS arithmetic uses doubles. Match the single precision of the DP's FloatArrays
    // at fit, tie and pruning decisions, including the ink lower bound.
    private fun widthPx(value: Float): Float = Float.fromBits(value.toRawBits())
}

/*
 * The anchor is measured on the unbroken line, before breaks are chosen. This is safe without a
 * post-break reconciliation: any anchor whose continuation cannot fit at its offset is rejected
 * by the indent-induced-overflow check, and an anchor beyond the first line's own end implies the
 * anchored continuations extend the block past that edge themselves, so the shared painted-edge
 * alignment they establish remains visually meaningful.
 */
internal data class ResponsiveAnchorRequest(
    val alignment: MathContinuationAlignment,
    val anchorPx: Float,
    val anchorFragmentIndex: Int,
) {
    companion object {
        val None = ResponsiveAnchorRequest(MathContinuationAlignment.None, 0f, -1)
    }
}

private class ResponsiveAnchorMeasure {
    val measure = LineMeasure()
    private var relationIndex = -1
    private var relationLeft = 0f
    private var binaryIndex = -1
    private var binaryLeft = 0f

    fun append(index: Int, fragment: MathInlineFragment) {
        val x = measure.appendWidth(fragment, fragment.trailingGlue.naturalPx)
        if (fragment.atomClass == MathAtomClass.Relation && relationIndex == -1) {
            relationIndex = index
            relationLeft = x + fragment.box.inkBounds.left
        }
        if (fragment.atomClass == MathAtomClass.Binary && binaryIndex == -1) {
            binaryIndex = index
            binaryLeft = x + fragment.box.inkBounds.left
        }
    }

    fun request(): ResponsiveAnchorRequest {
        // The final left edge includes later overhangs, even after the first operator.
        val relationAnchor = relationLeft - measure.visualLeft
        if (relationIndex > 0 && relationAnchor >= 0f) {
            return ResponsiveAnchorRequest(MathContinuationAlignment.FirstRelation, relationAnchor, relationIndex)
        }
        val binaryAnchor = binaryLeft - measure.visualLeft
        if (binaryIndex > 0 && binaryAnchor >= 0f) {
            return ResponsiveAnchorRequest(MathContinuationAlignment.FirstBinaryOperator, binaryAnchor, binaryIndex)
        }
        return ResponsiveAnchorRequest.None
    }
}
