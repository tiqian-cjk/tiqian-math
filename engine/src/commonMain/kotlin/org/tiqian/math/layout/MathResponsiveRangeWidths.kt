package org.tiqian.math.layout

import org.tiqian.math.core.MathInlineFragment

/**
 * The line selector consumes all ends for one start before moving to the next start. Retain
 * only that row and the minimum widths of indivisible segments shared across indent tiers.
 */
internal class ResponsiveRangeWidths(
    private val fragments: List<MathInlineFragment>,
    private val boundaries: List<ResponsiveBoundary>,
    maxWidthPx: Float,
) {
    private val minimumWidths = FloatArray(boundaries.size)
    private val naturalWidths = FloatArray(boundaries.size)
    private val segmentMinimums = FloatArray(boundaries.lastIndex) { start ->
        // Disjoint adjacent ranges, so this pass visits each fragment just once.
        measureRow(start, lastEnd = start + 1)
        minimumWidths[start + 1]
    }
    private val lastOverflowEnd = segmentMinimums.indexOfLast { it > maxWidthPx + GEOMETRY_EPSILON_PX } + 1

    fun segmentMinimum(start: Int): Float = segmentMinimums[start]

    /** Returns the last end measured. Only start + 1 through that end may be read until the next call. */
    fun measureFrom(start: Int, availableWidth: Float): Int =
        measureRow(start, boundaries.lastIndex, lastOverflowEnd, availableWidth + GEOMETRY_EPSILON_PX)

    fun minimum(end: Int): Float = minimumWidths[end]

    fun natural(end: Int): Float = naturalWidths[end]

    private fun measureRow(
        startBoundary: Int,
        lastEnd: Int,
        requiredEnd: Int = lastEnd,
        fitLimit: Float = Float.POSITIVE_INFINITY,
    ): Int {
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
                minimumWidths[nextBoundary] = visualWidth(minX, minInkLeft, minInkRight, hasInk)
                naturalWidths[nextBoundary] = visualWidth(naturalX, naturalInkLeft, naturalInkRight, hasInk)
                if (nextBoundary == lastEnd) return nextBoundary
                // Negative kern can pull the logical advance back inside the viewport. Only the
                // union of already painted ink is monotone, and a later overwide segment may
                // still absorb this prefix. Round the bound like FloatArray stores on Kotlin/JS.
                if (nextBoundary >= requiredEnd && hasInk) {
                    val inkSpan = minInkRight - minOf(0f, minInkLeft)
                    if (Float.fromBits(inkSpan.toBits()) > fitLimit) return nextBoundary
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
        return maxOf(x, right) - minOf(0f, left)
    }
}
