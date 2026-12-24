package org.tiqian.math.layout

import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathBreakKind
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
        maximumFeasibleResponsiveIndent(fragments, boundaries, rangeWidths, maxWidthPx)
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
        fragments, boundaries, rangeWidths, maxWidthPx, lastStart,
        interiorRun = run?.takeIf { it.end < boundaries.lastIndex },
    )

    // A rejected indent changes available widths. Reoptimize the ranges before replay.
    if (requestedAnchorWithinBlock == null) {
        return ResponsiveLinePlan(search.selectAt(0f), ResponsiveContinuationIndentTier.None, 0f, 0f)
    }
    val semanticSelection = search.selectAt(requestedAnchorWithinBlock)
    // OverflowingContinuationFallsBackToDefaultIndent: when a selected operator continuation
    // cannot fit at any indent, a deep semantic anchor only wastes viewport on a line that is
    // clipped and scrolled anyway — and per-line yielding would break the shared painted-edge
    // alignment of its sibling continuations. The whole block falls back to the 2em default
    // (and reoptimizes there) unless the anchor is already within it.
    val semanticAnchorUsable = !semanticSelection.hasIndentInducedOverflow &&
        !(semanticSelection.hasInherentOperatorOverflow &&
            requestedAnchorWithinBlock > defaultContinuationIndentPx + GEOMETRY_EPSILON_PX)
    if (semanticAnchorUsable) {
        return ResponsiveLinePlan(
            semanticSelection, ResponsiveContinuationIndentTier.SemanticOperatorAnchor,
            requestedAnchorWithinBlock, maximumIndent,
        )
    }
    val defaultSelection = if (defaultContinuationIndentPx == requestedAnchorWithinBlock) {
        semanticSelection
    } else {
        search.selectAt(defaultContinuationIndentPx)
    }
    if (!defaultSelection.hasIndentInducedOverflow) {
        return ResponsiveLinePlan(
            defaultSelection, ResponsiveContinuationIndentTier.DefaultIndent,
            defaultContinuationIndentPx, maximumIndent,
        )
    }
    val feasibleSelection = when (maximumIndent) {
        requestedAnchorWithinBlock -> semanticSelection
        defaultContinuationIndentPx -> defaultSelection
        else -> search.selectAt(maximumIndent)
    }
    return ResponsiveLinePlan(
        feasibleSelection, ResponsiveContinuationIndentTier.MaximumCommonFeasibleIndent,
        maximumIndent, maximumIndent,
    )
}

/** Largest shared anchor that still fits every avoidably-overflowing indivisible continuation. */
private fun maximumFeasibleResponsiveIndent(
    fragments: List<MathInlineFragment>,
    boundaries: List<ResponsiveBoundary>,
    rangeWidths: ResponsiveRangeWidths,
    maxWidthPx: Float,
): Float {
    var maximumIndent = Float.POSITIVE_INFINITY
    for (index in 1 until boundaries.lastIndex) {
        val boundary = boundaries[index]
        // Clauses align to the right edge. An intrinsically overwide segment cannot be
        // repaired by moving the other continuations to the left. Neither constrains indent.
        if (boundary.startsClause()) continue
        val minimumWidth = rangeWidths.segmentMinimum(index)
        if (minimumWidth > maxWidthPx + GEOMETRY_EPSILON_PX) continue
        val inkLeft = responsiveContinuationOperatorInkFromVisualLeft(fragments[boundary.position])
        maximumIndent = minOf(maximumIndent, (maxWidthPx - minimumWidth + inkLeft).coerceAtLeast(0f))
    }
    return if (maximumIndent == Float.POSITIVE_INFINITY) 0f else maximumIndent
}

internal data class ResponsiveBoundary(
    val position: Int,
    val kind: MathBreakKind?,
    /** Unclosed Opening fences left of this boundary; deeper boundaries cost more to break. */
    val fenceDepth: Int = 0,
)

/** A leading operator takes precedence over a preceding punctuation break at the same edge. */
internal fun responsiveBreakKind(previous: MathInlineFragment, current: MathInlineFragment): MathBreakKind? =
    when (current.atomClass) {
        MathAtomClass.Relation -> MathBreakKind.RelationLeading
        MathAtomClass.Binary -> MathBreakKind.BinaryOperatorLeading
        else -> previous.breakAfter?.kind?.takeIf { it == MathBreakKind.PunctuationTrailing }
    }

internal fun responsiveBoundaries(fragments: List<MathInlineFragment>): List<ResponsiveBoundary> = buildList {
    add(ResponsiveBoundary(0, null))
    // Plain parentheses do not group in TeX, so their interior operators are top-level fragments.
    // FenceDepthScaledBreakPenalty tracks how many Opening fences are unclosed at each boundary;
    // breaking inside a fence leaves it dangling open at the line end, so such boundaries only
    // win when every same-or-shallower alternative is markedly worse.
    var fenceDepth = 0
    var previous: MathInlineFragment? = null
    for (position in fragments.indices) {
        val current = fragments[position]
        val left = previous
        previous = current
        if (left == null) continue
        when (left.atomClass) {
            MathAtomClass.Opening -> fenceDepth += 1
            MathAtomClass.Closing -> fenceDepth = (fenceDepth - 1).coerceAtLeast(0)
            else -> Unit
        }
        val kind = responsiveBreakKind(left, current)
        if (kind != null) add(ResponsiveBoundary(position, kind, fenceDepth))
    }
    add(ResponsiveBoundary(fragments.size, null))
}

/**
 * Visual-line origin needed to put the first painted operator edge on [continuationAnchorPx].
 * Logical side bearings remain intact; they are not discarded from measurement or replay.
 */
internal fun responsiveContinuationLineOffset(
    firstFragment: MathInlineFragment,
    continuationAnchorPx: Float,
): Float {
    val firstInkFromVisualLineLeft = responsiveContinuationOperatorInkFromVisualLeft(firstFragment)
    return (continuationAnchorPx - firstInkFromVisualLineLeft).coerceAtLeast(0f)
}

private fun responsiveContinuationOperatorInkFromVisualLeft(
    firstFragment: MathInlineFragment,
): Float {
    val firstInkLeft = firstFragment.leadingKernPx + firstFragment.box.inkBounds.left
    return firstInkLeft - minOf(0f, firstInkLeft)
}

/**
 * A depth-0 punctuation-trailing break starts a new clause (e.g. a domain condition after a
 * comma), not an operator continuation, so its line follows ClauseContinuationRightAligned
 * placement. A comma inside a fence separates function arguments — never a clause.
 */
internal fun ResponsiveBoundary?.startsClause(): Boolean =
    this != null && kind == MathBreakKind.PunctuationTrailing && fenceDepth == 0
