package org.tiqian.math.layout

import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathContinuationAlignment
import org.tiqian.math.core.MathInlineFragment
import kotlin.math.abs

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
    private val hasOverflowGaps: Boolean
    private val overflowAdvance: Float
    private val overflowRightFromViewport: Float

    init {
        // Adjacent ranges are disjoint. Collect the bounds while measuring them so every
        // fragment is visited once, even for a formula containing several overwide atoms.
        val anchor = ResponsiveAnchorMeasure()
        var forward = true
        var nonnegativeStarts = true
        var lastOverflow = 0
        var overflowCount = 0
        var runStart = 0
        var firstOverflow = segmentMinimums.size
        var smallestAdvance = Float.POSITIVE_INFINITY
        var smallestRight = Float.POSITIVE_INFINITY
        var index = boundaries.first().position
        for (start in segmentMinimums.indices) {
            // Only the minimum pen restarts here. The natural anchor follows the whole
            // formula in replay order, with no local natural widths or candidate ends.
            var segmentAdvance = 0f
            var inkLeft = 0f
            var inkRight = 0f
            var hasInk = false
            var largestStep = 0f
            var shiftedX = maxWidthPx
            var previousGlue = 0f
            val end = boundaries[start + 1].position
            while (index < end) {
                val fragment = fragments[index]
                anchor.append(index++, fragment)
                val kern = fragment.leadingKernPx
                val advance = fragment.box.width + fragment.trailingItalicCorrectionPx
                // Defer glue until the next fragment so both pens exclude terminal glue.
                segmentAdvance += previousGlue
                segmentAdvance += kern
                val ink = fragment.box.inkBounds
                if (!hasInk) {
                    inkLeft = ink.left + segmentAdvance
                    inkRight = ink.right + segmentAdvance
                    hasInk = ink.width != 0f || ink.height != 0f
                } else {
                    inkLeft = minOf(inkLeft, ink.left + segmentAdvance)
                    inkRight = maxOf(inkRight, ink.right + segmentAdvance)
                }
                segmentAdvance += advance
                // A second pen starting at the viewport gives a tighter lower bound
                // than the largest individual step for a long indivisible segment.
                shiftedX += previousGlue
                shiftedX += kern
                shiftedX += advance
                previousGlue = fragment.trailingGlue.minimumPx
                if (kern < 0f || previousGlue < 0f || advance < 0f) forward = false
                largestStep = maxOf(largestStep, advance)
            }
            val right = maxOf(segmentAdvance, if (hasInk) inkRight else 0f)
            val minimum = visualWidth(right, inkLeft, hasInk)
            segmentMinimums[start] = minimum
            // Adding the same steps to a nonnegative starting pen cannot reduce the
            // right edge. A left overhang, however, can disappear into the prefix.
            if (minimum > maxWidthPx + GEOMETRY_EPSILON_PX) {
                if (lastOverflow != start) runStart = start
                if (widthPx(right) <= maxWidthPx + GEOMETRY_EPSILON_PX) {
                    runStart = start + 1
                    firstOverflow = segmentMinimums.size
                } else {
                    firstOverflow = minOf(firstOverflow, start)
                }
                overflowCount++
                lastOverflow = start + 1
                smallestAdvance = minOf(smallestAdvance, largestStep)
                smallestRight = minOf(smallestRight, shiftedX)
            }
            if (segmentAdvance + previousGlue < 0f) nonnegativeStarts = false
        }
        naturalAnchor = anchor.request()
        // The anchor pen uses the same grouping of Float additions as final replay.
        // The DP widths round and add glue separately, so they cannot substitute here.
        unbrokenLogicalWidth = anchor.measure.logicalWidth
        unbrokenVisualWidth = anchor.measure.visualWidth
        lastOverflowEnd = lastOverflow
        movesForward = forward
        overflowRunStart = when {
            !nonnegativeStarts -> segmentMinimums.size
            // If all edges move forward, the first segment's ink alone may prove overflow.
            forward && overflowCount == segmentMinimums.size -> 0
            else -> firstOverflow
        }
        // If the pen can retreat, prove persistence through these gaps before merging.
        hasOverflowGaps = overflowCount < segmentMinimums.size && overflowRunStart < runStart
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
     * Measure the line reaching the final indivisible overflow. Splitting inside the
     * contiguous tail can save glue. A split between separated overflows can also move
     * every intervening fitting segment onto other lines, so measure those gaps too.
     */
    fun overflowRun(): ResponsiveOverflowRun? {
        if (overflowRunStart + 1 >= lastOverflowEnd) return null
        if (!movesForward && lastOverflowEnd < boundaries.lastIndex &&
            !overflowPersists(lastOverflowEnd - 1, boundaries.lastIndex)
        ) return null
        val start = if (movesForward || !hasOverflowGaps) overflowRunStart else persistentRunStart()
        if (start + 1 >= lastOverflowEnd) return null
        val first = boundaries[start].position
        var prefix = 0f
        var advance = 0f
        var largestGlue = 0f
        var magnitude = 0f
        val gaps = if (hasOverflowGaps) OverflowGapMeasure(start) else null
        var lastGlue = 0f
        measureRow(0, lastOverflowEnd, observeStep = { index, fragment, step, pen ->
            if (!movesForward) {
                // A cancellation can hide a large intermediate pen. Adding magnitudes
                // in the original order bounds every intermediate, even after a restart.
                magnitude += abs(fragment.leadingKernPx)
                magnitude += abs(step)
                magnitude += abs(fragment.trailingGlue.minimumPx)
            }
            if (index == first - 1) prefix = pen + fragment.trailingGlue.minimumPx
            advance = pen
            lastGlue = fragment.trailingGlue.minimumPx
            largestGlue = maxOf(largestGlue, lastGlue)
        }) { end, minimum, natural, _ ->
            gaps?.append(
                end - 1, advance, lastGlue, segmentMinimums[end - 1] > maxWidthPx + GEOMETRY_EPSILON_PX,
            )
            if (end == lastOverflowEnd && natural.isFinite()) {
                if (end < boundaries.lastIndex && natural < maxWidthPx) return null
                return ResponsiveOverflowRun(
                    start, end, minimum, advance.toDouble() - prefix,
                    gaps?.widestGap ?: largestGlue.toDouble(), boundaries[end].position,
                    maxOf(minimum, widthPx(magnitude)),
                )
            }
        }
        return null
    }

    /**
     * The only places where signed steps could conceal a preceding overflow are
     * intervening fitting segments. Scan each gap once, starting at the last overwide
     * segment before it. Keep only the suffix beyond the last possible cancellation.
     */
    private fun persistentRunStart(): Int {
        var result = overflowRunStart
        var previous = result
        for (start in result + 1 until lastOverflowEnd) {
            if (segmentMinimums[start] <= maxWidthPx + GEOMETRY_EPSILON_PX) continue
            if (start > previous + 1 && !overflowPersists(previous, start)) result = start
            previous = start
        }
        return result
    }

    // Restarting at zero bounds every later right edge because legal entry pens are nonnegative.
    private fun overflowPersists(start: Int, end: Int): Boolean {
        measureRow(start, end) { _, _, _, right ->
            if (widthPx(right) <= maxWidthPx + GEOMETRY_EPSILON_PX) return false
        }
        return true
    }

    /**
     * Without inherently overwide segments a non-fitting end cannot absorb a later overflow.
     * Skip an indent only if *every* legal first line forces a rejected second line. A free
     * unbroken end or an unindented clause is enough to require the ordinary cost search.
     */
    fun everyFirstBreakOverflows(anchorPx: Float): Boolean {
        if (lastOverflowEnd != 0) return false
        var found = false
        forEachFrom(0, maxWidthPx) { end, minimum, _ ->
            if (end == 1 || minimum <= maxWidthPx + GEOMETRY_EPSILON_PX) {
                if (end == boundaries.lastIndex || !forcedIndentOverflow(end, anchorPx)) return false
                found = true
            }
        }
        return found
    }

    private fun forcedIndentOverflow(start: Int, anchorPx: Float): Boolean {
        val boundary = boundaries[start]
        if (!boundary.usesAnchor) return false
        val offset = boundary.offsetAt(anchorPx)
        val available = (maxWidthPx - offset).coerceAtLeast(0f)
        val minimum = segmentMinimums[start]
        // Reproduce both comparisons. Subtracting the offset to test a longer line can
        // round differently from adding it back to classify the selected continuation.
        val cannotFit = minimum > available + GEOMETRY_EPSILON_PX
        val exceedsEdge = offset + minimum > maxWidthPx + GEOMETRY_EPSILON_PX
        if (!cannotFit || !exceedsEdge) return false
        if (!movesForward) {
            // A signed kern could pull a longer line back inside the viewport. Only rely
            // on the first end when the width walk itself stops at that segment's ink.
            forEachFrom(start, available) { end, _, _ -> if (end != start + 1) return false }
        }
        return true
    }

    /** Only the selector knows when a lower bound on overflow already loses to a visited end. */
    inline fun forEachFrom(
        start: Int,
        availableWidth: Float,
        lastEnd: Int = boundaries.lastIndex,
        canSkipOverflow: (lowerBound: Float) -> Boolean = { false },
        visit: (end: Int, minimum: Float, natural: Float) -> Unit,
    ) = measureRow(
        start, lastEnd, lastOverflowEnd, availableWidth + GEOMETRY_EPSILON_PX,
        canSkipOverflow,
    ) { end, minimum, natural, _ -> visit(end, minimum, natural) }

    private inline fun measureRow(
        startBoundary: Int,
        lastEnd: Int,
        requiredEnd: Int = lastEnd,
        fitLimit: Float = Float.POSITIVE_INFINITY,
        canSkipOverflow: (Float) -> Boolean = { false },
        observeStep: (Int, MathInlineFragment, Float, Float) -> Unit = { _, _, _, _ -> },
        visit: (Int, Float, Float, Float) -> Unit,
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
                val right = maxOf(minX, if (hasInk) minInkRight else 0f)
                val minimum = visualWidth(right, minInkLeft, hasInk)
                val naturalRight = maxOf(naturalX, if (hasInk) naturalInkRight else 0f)
                visit(nextBoundary, minimum, visualWidth(naturalRight, naturalInkLeft, hasInk), right)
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

    private fun visualWidth(right: Float, inkLeft: Float, hasInk: Boolean): Float =
        widthPx(right - minOf(0f, if (hasInk) inkLeft else 0f))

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
