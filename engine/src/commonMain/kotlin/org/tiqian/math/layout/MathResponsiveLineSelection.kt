package org.tiqian.math.layout

import org.tiqian.math.core.MathInlineFragment

internal enum class ResponsiveContinuationIndentTier {
    None,
    SemanticOperatorAnchor,
    DefaultIndent,
    MaximumCommonFeasibleIndent,
}

internal data class ResponsiveLinePlan(
    val selection: ResponsiveLineSelection,
    val indentTier: ResponsiveContinuationIndentTier,
    val resolvedIndentPx: Float,
    val maximumCommonFeasibleIndentPx: Float,
)

/** Keep only the chosen path. Pass its inclusive endpoints directly to each consumer. */
internal class ResponsiveLineSelection(
    private val boundaries: List<ResponsiveBoundary>,
    private val nextBoundary: IntArray? = null,
    val lineCount: Int = 1,
    val hasIndentInducedOverflow: Boolean = false,
    val hasInherentOperatorOverflow: Boolean = false,
) {
    inline fun <reified T> mapLines(
        transform: (line: Int, first: Int, last: Int, boundary: ResponsiveBoundary?) -> T,
    ): Array<T> {
        var index = 0
        return Array(lineCount) { line ->
            val start = boundaries[index]
            val next = nextBoundary?.get(index) ?: boundaries.lastIndex
            index = next
            transform(line, start.position, boundaries[next].position - 1, start.takeUnless { line == 0 })
        }
    }
}

internal fun selectResponsiveLines(
    fragments: List<MathInlineFragment>,
    boundaries: List<ResponsiveBoundary>,
    maxWidthPx: Float,
    requestedAnchorWithinBlock: Float?,
    defaultContinuationIndentPx: Float,
    rangeWidths: ResponsiveRangeWidths? = responsiveRangeWidths(fragments, boundaries, maxWidthPx),
): ResponsiveLinePlan {
    val maximumIndent = if (requestedAnchorWithinBlock == null || rangeWidths == null) {
        0f
    } else {
        rangeWidths.maximumFeasibleIndent()
    }
    val run = rangeWidths?.overflowRun()
    val lastStart = if (run != null && run.end == boundaries.lastIndex && run.cheaperThanSplitting(maxWidthPx)) {
        run.start
    } else {
        boundaries.lastIndex - 1
    }
    if (rangeWidths == null || lastStart == 0 ||
        (run == null && canSelectUnbrokenLine(boundaries, rangeWidths, maxWidthPx, requestedAnchorWithinBlock ?: 0f))
    ) {
        val tier = if (requestedAnchorWithinBlock == null) {
            ResponsiveContinuationIndentTier.None
        } else {
            ResponsiveContinuationIndentTier.SemanticOperatorAnchor
        }
        return ResponsiveLinePlan(
            selection = ResponsiveLineSelection(boundaries),
            indentTier = tier,
            resolvedIndentPx = requestedAnchorWithinBlock ?: 0f,
            maximumCommonFeasibleIndentPx = maximumIndent,
        )
    }

    val search = ResponsiveLineSearch(
        rangeWidths, lastStart,
        interiorRun = run?.takeIf { it.end < boundaries.lastIndex },
    )

    // A rejected indent changes available widths. Reoptimize the ranges before replay.
    if (requestedAnchorWithinBlock == null) {
        return ResponsiveLinePlan(search.selectAt(0f), ResponsiveContinuationIndentTier.None, 0f, 0f)
    }
    fun tryIndent(indent: Float): ResponsiveLineSelection? =
        if (indent > maximumIndent && rangeWidths.everyFirstBreakOverflows(indent)) null else search.selectAt(indent)

    val semanticSelection = tryIndent(requestedAnchorWithinBlock)
    // OverflowingContinuationFallsBackToDefaultIndent: when a selected operator continuation
    // cannot fit at any indent, a deep semantic anchor only wastes viewport on a line that is
    // clipped and scrolled anyway — and per-line yielding would break the shared painted-edge
    // alignment of its sibling continuations. The whole block falls back to the 2em default
    // (and reoptimizes there) unless the anchor is already within it.
    if (semanticSelection != null && !semanticSelection.hasIndentInducedOverflow &&
        !(semanticSelection.hasInherentOperatorOverflow &&
            requestedAnchorWithinBlock > defaultContinuationIndentPx + GEOMETRY_EPSILON_PX)
    ) {
        return ResponsiveLinePlan(
            semanticSelection, ResponsiveContinuationIndentTier.SemanticOperatorAnchor,
            requestedAnchorWithinBlock, maximumIndent,
        )
    }
    val defaultSelection = if (defaultContinuationIndentPx == requestedAnchorWithinBlock) {
        semanticSelection
    } else {
        tryIndent(defaultContinuationIndentPx)
    }
    if (defaultSelection != null && !defaultSelection.hasIndentInducedOverflow) {
        return ResponsiveLinePlan(
            defaultSelection, ResponsiveContinuationIndentTier.DefaultIndent,
            defaultContinuationIndentPx, maximumIndent,
        )
    }
    val feasibleSelection = when (maximumIndent) {
        requestedAnchorWithinBlock -> semanticSelection
        defaultContinuationIndentPx -> defaultSelection
        else -> null
    } ?: search.selectAt(maximumIndent)
    return ResponsiveLinePlan(
        feasibleSelection, ResponsiveContinuationIndentTier.MaximumCommonFeasibleIndent,
        maximumIndent, maximumIndent,
    )
}

/** Largest shared anchor that still fits every avoidably-overflowing indivisible continuation. */
private fun ResponsiveRangeWidths.maximumFeasibleIndent(): Float {
    var maximumIndent = Float.POSITIVE_INFINITY
    for (index in 1 until boundaries.lastIndex) {
        val boundary = boundaries[index]
        // Clauses align to the right edge. An intrinsically overwide segment cannot be
        // repaired by moving the other continuations to the left. Neither constrains indent.
        if (!boundary.usesAnchor) continue
        val minimumWidth = segmentMinimum(index)
        if (minimumWidth > maxWidthPx + GEOMETRY_EPSILON_PX) continue
        val inkLeft = boundary.inkFromVisualLeft
        maximumIndent = minOf(maximumIndent, (maxWidthPx - minimumWidth + inkLeft).coerceAtLeast(0f))
    }
    return if (maximumIndent == Float.POSITIVE_INFINITY) 0f else maximumIndent
}
