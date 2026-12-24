package org.tiqian.math.layout

import org.tiqian.math.core.MathInlineFragment

/**
 * Stream the ends of a line in order, retaining only the widths of indivisible segments
 * across starts and indent tiers. No candidate placements or pairwise width table are needed.
 */
internal class ResponsiveRangeWidths(
    private val fragments: List<MathInlineFragment>,
    private val boundaries: List<ResponsiveBoundary>,
    maxWidthPx: Float,
) {
    private val segmentMinimums = FloatArray(boundaries.lastIndex) { start ->
        // Adjacent ranges are disjoint. This pass visits each fragment once.
        var width = 0f
        measureRow(start, lastEnd = start + 1) { _, minimum, _ -> width = minimum }
        width
    }
    private val lastOverflowEnd = segmentMinimums.indexOfLast { it > maxWidthPx + GEOMETRY_EPSILON_PX } + 1

    fun segmentMinimum(start: Int): Float = segmentMinimums[start]

    /** Only the selector knows when a lower bound on overflow already loses to a visited end. */
    inline fun forEachFrom(
        start: Int,
        availableWidth: Float,
        canSkipOverflow: (inkWidth: Float) -> Boolean = { false },
        visit: (end: Int, minimum: Float, natural: Float) -> Unit,
    ) = measureRow(
        start, boundaries.lastIndex, lastOverflowEnd, availableWidth + GEOMETRY_EPSILON_PX,
        canSkipOverflow, visit,
    )

    private inline fun measureRow(
        startBoundary: Int,
        lastEnd: Int,
        requiredEnd: Int = lastEnd,
        fitLimit: Float = Float.POSITIVE_INFINITY,
        canSkipOverflow: (Float) -> Boolean = { false },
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
            naturalX += advance
            if (fragmentIndex + 1 == boundaries[nextBoundary].position) {
                // The range ending here zeroes this fragment's trailing glue, so record before
                // adding it; the walk then continues for the longer ranges.
                visit(
                    nextBoundary,
                    visualWidth(minX, minInkLeft, minInkRight, hasInk),
                    visualWidth(naturalX, naturalInkLeft, naturalInkRight, hasInk),
                )
                if (nextBoundary == lastEnd) return
                // A negative kern can pull the logical advance back inside the viewport.
                // The span of already painted ink, however, can never shrink.
                if (hasInk) {
                    val bound = widthPx(minInkRight - minOf(0f, minInkLeft))
                    if (bound > fitLimit && (nextBoundary >= requiredEnd || canSkipOverflow(bound))) return
                }
                nextBoundary += 1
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
    private fun widthPx(value: Float): Float = Float.fromBits(value.toBits())
}
