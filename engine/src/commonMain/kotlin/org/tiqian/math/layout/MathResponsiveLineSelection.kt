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
    val lines: List<ResponsiveSelectedLine>,
    val indentTier: ResponsiveContinuationIndentTier,
    val resolvedIndentPx: Float,
    val maximumCommonFeasibleIndentPx: Float,
)

internal data class ResponsiveSelectedLine(
    val range: IntRange,
    val startingBoundary: ResponsiveBoundary?,
)

private data class ResponsiveFixedIndentSelection(
    val lines: List<ResponsiveSelectedLine>,
    val hasIndentInducedOverflow: Boolean,
    /** An operator continuation whose indivisible segment cannot fit at any indent. */
    val hasInherentOperatorOverflow: Boolean,
)

internal fun selectResponsiveLines(
    fragments: List<MathInlineFragment>,
    boundaries: List<ResponsiveBoundary>,
    maxWidthPx: Float,
    requestedAnchorWithinBlock: Float?,
    defaultContinuationIndentPx: Float,
): ResponsiveLinePlan {
    // With no interior break, placement alone determines fit and inherent overflow.
    val rangeWidths = if (boundaries.size == 2) null else ResponsiveRangeWidths(fragments, boundaries, maxWidthPx)
    val maximumIndent = if (requestedAnchorWithinBlock == null || rangeWidths == null) {
        0f
    } else {
        maximumFeasibleResponsiveIndent(fragments, boundaries, rangeWidths, maxWidthPx)
    }
    if (rangeWidths == null || canSelectUnbrokenLine(boundaries, rangeWidths, maxWidthPx)) {
        val tier = if (requestedAnchorWithinBlock == null) {
            ResponsiveContinuationIndentTier.None
        } else {
            ResponsiveContinuationIndentTier.SemanticOperatorAnchor
        }
        return ResponsiveLinePlan(
            lines = listOf(ResponsiveSelectedLine(fragments.indices, startingBoundary = null)),
            indentTier = tier,
            resolvedIndentPx = requestedAnchorWithinBlock ?: 0f,
            maximumCommonFeasibleIndentPx = maximumIndent,
        )
    }

    fun selectAt(anchorPx: Float): ResponsiveFixedIndentSelection = selectResponsiveLinesAtIndent(
        fragments = fragments,
        boundaries = boundaries,
        rangeWidths = rangeWidths,
        maxWidthPx = maxWidthPx,
        continuationAnchorWithinBlock = anchorPx,
    )

    // A rejected indent changes available widths. Reoptimize the ranges before replay.
    if (requestedAnchorWithinBlock == null) {
        return ResponsiveLinePlan(selectAt(0f).lines, ResponsiveContinuationIndentTier.None, 0f, 0f)
    }
    val semanticSelection = selectAt(requestedAnchorWithinBlock)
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
            semanticSelection.lines, ResponsiveContinuationIndentTier.SemanticOperatorAnchor,
            requestedAnchorWithinBlock, maximumIndent,
        )
    }
    val defaultSelection = if (defaultContinuationIndentPx == requestedAnchorWithinBlock) {
        semanticSelection
    } else {
        selectAt(defaultContinuationIndentPx)
    }
    if (!defaultSelection.hasIndentInducedOverflow) {
        return ResponsiveLinePlan(
            defaultSelection.lines, ResponsiveContinuationIndentTier.DefaultIndent,
            defaultContinuationIndentPx, maximumIndent,
        )
    }
    val feasibleSelection = when (maximumIndent) {
        requestedAnchorWithinBlock -> semanticSelection
        defaultContinuationIndentPx -> defaultSelection
        else -> selectAt(maximumIndent)
    }
    return ResponsiveLinePlan(
        feasibleSelection.lines, ResponsiveContinuationIndentTier.MaximumCommonFeasibleIndent,
        maximumIndent, maximumIndent,
    )
}

/**
 * A fitting, unbroken formula has zero cost. All continuation costs are non-negative, but
 * the first equally good end wins. Preserve that tie rule when a free break (e.g. before a
 * relation) can finish the first line with no raggedness, even after shrinking its glue.
 */
private fun canSelectUnbrokenLine(
    boundaries: List<ResponsiveBoundary>,
    widths: ResponsiveRangeWidths,
    maxWidthPx: Float,
): Boolean {
    val last = boundaries.lastIndex
    widths.forEachFrom(0, maxWidthPx, canSkipOverflow = { true }) { end, minimum, natural ->
        if (end == last) return minimum <= maxWidthPx + GEOMETRY_EPSILON_PX && natural.isFinite()
        if (responsiveBreakPenalty(boundaries[end]) == 0f &&
            responsiveRaggedness(maxWidthPx, natural, RESPONSIVE_RAGGEDNESS_WEIGHT) == 0f
        ) return false
    }
    return false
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

private fun selectResponsiveLinesAtIndent(
    fragments: List<MathInlineFragment>,
    boundaries: List<ResponsiveBoundary>,
    rangeWidths: ResponsiveRangeWidths,
    maxWidthPx: Float,
    continuationAnchorWithinBlock: Float,
): ResponsiveFixedIndentSelection {
    val costs = FloatArray(boundaries.size) { Float.POSITIVE_INFINITY }
    val nextBoundary = IntArray(boundaries.size) { -1 }
    val selectedMinimum = FloatArray(boundaries.size)
    costs[boundaries.lastIndex] = 0f

    for (startBoundaryIndex in boundaries.lastIndex - 1 downTo 0) {
        val start = boundaries[startBoundaryIndex].position
        // Clause lines right-align later and never consume the operator anchor, so they measure
        // against the full width here.
        val lineOffset = if (start == 0 || boundaries[startBoundaryIndex].startsClause()) {
            0f
        } else {
            responsiveContinuationLineOffset(fragments[start], continuationAnchorWithinBlock)
        }
        val availableWidth = (maxWidthPx - lineOffset).coerceAtLeast(0f)
        selectedMinimum[startBoundaryIndex] = rangeWidths.segmentMinimum(startBoundaryIndex)
        rangeWidths.forEachFrom(
            startBoundaryIndex,
            availableWidth,
            // Once even the cheapest possible overflow cannot improve this start, later
            // absorption candidates lose too. Equal costs retain the earlier end.
            canSkipOverflow = { inkWidth ->
                responsiveOverflowCost(inkWidth, maxWidthPx) >= costs[startBoundaryIndex]
            },
        ) { endBoundaryIndex, minimumWidth, naturalWidth ->
            val fits = minimumWidth <= availableWidth + GEOMETRY_EPSILON_PX
            val isSingleIndivisibleSegment = endBoundaryIndex == startBoundaryIndex + 1
            // OverflowLineAbsorbsLeadingDebris: when the candidate's final segment cannot fit at
            // any indent, an overflow line is unavoidable — the line may then start at a cleaner
            // shallower boundary and absorb the segments before the overwide atom, instead of
            // being forced to begin exactly at the (often fenced) boundary that precedes it.
            // Skip (not break) other non-fitting candidates: a later end whose final segment
            // overflows is still a legal absorption target even after a fitting-tail candidate.
            val finalSegmentOverflows = rangeWidths.segmentMinimum(endBoundaryIndex - 1) >
                maxWidthPx + GEOMETRY_EPSILON_PX
            if (!fits && !isSingleIndivisibleSegment && !finalSegmentOverflows) return@forEachFrom

            val isFinal = endBoundaryIndex == boundaries.lastIndex
            val weight = when {
                !isFinal -> RESPONSIVE_RAGGEDNESS_WEIGHT
                start > 0 -> RESPONSIVE_FINAL_LINE_RAGGEDNESS_WEIGHT
                else -> 0f
            }
            val raggedness = responsiveRaggedness(availableWidth, naturalWidth, weight)
            val overflowCost = if (fits) 0f else responsiveOverflowCost(minimumWidth, maxWidthPx)
            val boundaryPenalty = if (isFinal) 0f else responsiveBreakPenalty(boundaries[endBoundaryIndex])
            val candidate = raggedness + overflowCost + boundaryPenalty + costs[endBoundaryIndex]
            if (candidate < costs[startBoundaryIndex]) {
                costs[startBoundaryIndex] = candidate
                nextBoundary[startBoundaryIndex] = endBoundaryIndex
                selectedMinimum[startBoundaryIndex] = minimumWidth
            }
        }
    }

    val selected = mutableListOf<ResponsiveSelectedLine>()
    var hasIndentInducedOverflow = false
    var hasInherentOperatorOverflow = false
    var boundaryIndex = 0
    while (boundaryIndex < boundaries.lastIndex) {
        val next = nextBoundary[boundaryIndex].takeIf { it > boundaryIndex } ?: boundaryIndex + 1
        val start = boundaries[boundaryIndex]
        selected += ResponsiveSelectedLine(
            range = start.position until boundaries[next].position,
            startingBoundary = start.takeUnless { boundaryIndex == 0 },
        )
        if (boundaryIndex > 0 && !start.startsClause()) {
            val minimumWidth = selectedMinimum[boundaryIndex]
            if (minimumWidth > maxWidthPx + GEOMETRY_EPSILON_PX) {
                hasInherentOperatorOverflow = true
            } else {
                val offset = responsiveContinuationLineOffset(fragments[start.position], continuationAnchorWithinBlock)
                if (offset + minimumWidth > maxWidthPx + GEOMETRY_EPSILON_PX) hasIndentInducedOverflow = true
            }
        }
        boundaryIndex = next
    }
    return ResponsiveFixedIndentSelection(selected, hasIndentInducedOverflow, hasInherentOperatorOverflow)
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
    for (position in 1 until fragments.size) {
        val current = fragments[position]
        val previous = fragments[position - 1]
        when (previous.atomClass) {
            MathAtomClass.Opening -> fenceDepth += 1
            MathAtomClass.Closing -> fenceDepth = (fenceDepth - 1).coerceAtLeast(0)
            else -> Unit
        }
        val kind = responsiveBreakKind(previous, current)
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

private fun responsiveBreakPenalty(boundary: ResponsiveBoundary): Float {
    val base = when (boundary.kind) {
        MathBreakKind.RelationLeading -> RESPONSIVE_RELATION_BREAK_PENALTY
        MathBreakKind.BinaryOperatorLeading -> RESPONSIVE_BINARY_BREAK_PENALTY
        // FencedArgumentComma: inside a fence a comma separates function arguments — the worst
        // legal break at its depth, unlike a top-level clause comma which is the cheapest.
        MathBreakKind.PunctuationTrailing -> if (boundary.fenceDepth > 0) {
            RESPONSIVE_FENCED_ARGUMENT_COMMA_PENALTY
        } else {
            RESPONSIVE_PUNCTUATION_BREAK_PENALTY
        }
        else -> error("responsive boundaries never produce break kind ${boundary.kind}")
    }
    return base + boundary.fenceDepth * RESPONSIVE_FENCE_DEPTH_PENALTY
}

private const val RESPONSIVE_RAGGEDNESS_WEIGHT = 1_000f
private const val RESPONSIVE_FINAL_LINE_RAGGEDNESS_WEIGHT = 5_000f
// Relation breaks read best; a top-level punctuation break separates complete sub-formulas and
// must stay cheaper than tearing a term apart at a binary operator.
private const val RESPONSIVE_RELATION_BREAK_PENALTY = 0f
private const val RESPONSIVE_PUNCTUATION_BREAK_PENALTY = 20f
private const val RESPONSIVE_BINARY_BREAK_PENALTY = 40f
private const val RESPONSIVE_FENCED_ARGUMENT_COMMA_PENALTY = 200f

// FenceDepthScaledBreakPenalty: each unclosed fence at a boundary adds this much. The value sits
// above any realistic raggedness differential (lines cost at most ~1000, the final line 5000), so
// a fenced break can never be bought by better line balance — splitting a function's argument
// list to fill lines is worse than any number of short depth-0 lines. It stays far below the
// overflow penalty, so fenced breaks remain the last legal resort before clipping, and depth
// levels keep their order.
private const val RESPONSIVE_FENCE_DEPTH_PENALTY = 10_000f

private const val RESPONSIVE_UNBREAKABLE_OVERFLOW_PENALTY = 1_000_000f
private const val RESPONSIVE_OVERFLOW_EXCESS_WEIGHT = 10_000f
