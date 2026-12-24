package org.tiqian.math.layout

import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathBrokenLayout
import org.tiqian.math.core.MathBrokenLine
import org.tiqian.math.core.MathContinuationAlignment
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathFormulaLineMetrics
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathLineAdjustmentMode
import org.tiqian.math.core.MathLineBreakPolicy
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange
import org.tiqian.math.core.invalidResolvedDimensionDiagnostic

internal data class ResponsiveDisplayBreakResolution(
    val layout: MathBrokenLayout,
    /** Fence depth of each continuation line's starting boundary, aligned with lines[1..]. */
    val continuationFenceDepths: List<Int>,
    val indentTier: ResponsiveContinuationIndentTier,
    /** All indent values are relative to the centered multiline block's left edge. */
    val requestedSemanticIndentPx: Float,
    val defaultIndentPx: Float,
    val maximumCommonFeasibleIndentPx: Float,
    val resolvedIndentPx: Float,
)

internal fun resolveResponsiveDisplayBreak(
    fragments: List<MathInlineFragment>,
    lineMetrics: MathFormulaLineMetrics,
    maxWidthPx: Float,
    adjustmentMode: MathLineAdjustmentMode = MathLineAdjustmentMode.Fit,
    defaultContinuationIndentPx: Float,
    resourceLimits: MathResourceLimits,
    displayRowJotPx: Float = 0f,
): ResponsiveDisplayBreakResolution {
    require(maxWidthPx.isFinite() && maxWidthPx > 0f) { "line width must be finite and positive" }
    require(defaultContinuationIndentPx.isFinite() && defaultContinuationIndentPx >= 0f) {
        "default continuation indent must be finite and non-negative"
    }
    require(displayRowJotPx.isFinite() && displayRowJotPx >= 0f) {
        "display row jot must be finite and non-negative"
    }
    if (defaultContinuationIndentPx > resourceLimits.maximumResolvedDimensionPx) {
        val range = fragments.firstOrNull()?.sourceRange
            ?.cover(fragments.last().sourceRange)
            ?: SourceRange.Empty
        return rejectedResponsiveResolution(
            fragments = fragments,
            lineMetrics = lineMetrics,
            maxWidthPx = maxWidthPx,
            defaultIndentPx = 0f,
            diagnostic = invalidResolvedDimensionDiagnostic(
                sourceText = "responsive continuation indent",
                resolvedPx = defaultContinuationIndentPx,
                maximumAbsolutePx = resourceLimits.maximumResolvedDimensionPx,
                range = range,
            ),
        )
    }
    if (fragments.isEmpty()) {
        return ResponsiveDisplayBreakResolution(
            continuationFenceDepths = emptyList(),
            layout = MathBrokenLayout(
                lines = emptyList(),
                width = 0f,
                height = 0f,
                policy = MathLineBreakPolicy.ResponsiveDisplayLeadingOperators,
                targetWidthPx = maxWidthPx,
            ),
            indentTier = ResponsiveContinuationIndentTier.None,
            requestedSemanticIndentPx = 0f,
            defaultIndentPx = defaultContinuationIndentPx,
            maximumCommonFeasibleIndentPx = 0f,
            resolvedIndentPx = 0f,
        )
    }

    breakpointLimitDiagnostic(
        fragments, MathLineBreakPolicy.ResponsiveDisplayLeadingOperators, resourceLimits.maximumBreakpointCount,
    )?.let { diagnostic ->
        return rejectedResponsiveResolution(
            fragments = fragments,
            lineMetrics = lineMetrics,
            maxWidthPx = maxWidthPx,
            defaultIndentPx = defaultContinuationIndentPx,
            diagnostic = diagnostic,
        )
    }
    val boundaries = responsiveBoundaries(fragments)
    val anchorRequest = if (boundaries.size == 2) {
        // A relation or binary operator after the first fragment would itself be a boundary.
        ResponsiveAnchorRequest.None
    } else {
        responsiveContinuationAnchor(fragments)
    }
    val alignment = anchorRequest.alignment
    val requestedAnchorWithinBlock = anchorRequest.anchorPx.coerceAtLeast(0f)
    val plan = selectResponsiveLines(
        fragments = fragments,
        boundaries = boundaries,
        maxWidthPx = maxWidthPx,
        requestedAnchorWithinBlock = requestedAnchorWithinBlock.takeUnless { alignment == MathContinuationAlignment.None },
        defaultContinuationIndentPx = defaultContinuationIndentPx,
    )
    val selected = plan.lines
    val continuationAnchorWithinBlock = plan.resolvedIndentPx

    var top = 0f
    // PaintedAnchorFollowsResolvedFirstLine: Fit may shrink the first line's glue, moving the
    // anchor operator left of its naturally measured position; continuations must align to the
    // operator as painted. Updated from the first line's resolved geometry below; shrink-only,
    // and clamped to the tier anchor, so every tier fit check stays valid.
    var paintedAnchorWithinBlock = continuationAnchorWithinBlock
    val fitter = LineFitter(fragments)
    val lines = selected.mapIndexedTo(ArrayList(selected.size)) { lineIndex, line ->
        val (range, startingBoundary) = line
        val relativeHorizontalOffset = if (lineIndex == 0 || startingBoundary.startsClause()) {
            0f
        } else {
            responsiveContinuationLineOffset(fragments[range.first], paintedAnchorWithinBlock)
        }
        val availableWidth = (maxWidthPx - relativeHorizontalOffset).coerceAtLeast(0f)
        val lineGeometry = fitter.fit(
            range, availableWidth,
            stretch = adjustmentMode == MathLineAdjustmentMode.Justify && lineIndex != selected.lastIndex,
        )
        if (lineIndex == 0 &&
            plan.indentTier == ResponsiveContinuationIndentTier.SemanticOperatorAnchor &&
            anchorRequest.anchorFragmentIndex in range
        ) {
            val anchorPlacement = lineGeometry.placements[anchorRequest.anchorFragmentIndex - range.first]
            paintedAnchorWithinBlock = (
                anchorPlacement.x +
                    fragments[anchorRequest.anchorFragmentIndex].box.inkBounds.left -
                    lineGeometry.visualLeft
                ).coerceIn(0f, continuationAnchorWithinBlock)
        }
        // Include TeX's \jot in non-final descents so frontends restack the same baselines.
        val broken = lineGeometry.brokenLine(
            metrics = lineMetrics,
            top = top,
            maxWidthPx = maxWidthPx,
            extraDescent = if (lineIndex == selected.lastIndex) 0f else displayRowJotPx,
            offset = relativeHorizontalOffset,
            breakKind = startingBoundary?.kind,
            isClause = lineIndex > 0 && startingBoundary.startsClause(),
        )
        top = broken.baselineFromTop + broken.descent
        broken
    }
    val blockOrigin = alignResponsiveLines(lines, maxWidthPx)
    return ResponsiveDisplayBreakResolution(
        continuationFenceDepths = List(selected.lastIndex) { selected[it + 1].startingBoundary?.fenceDepth ?: 0 },
        layout = MathBrokenLayout(
            lines = lines,
            // Sub-epsilon float noise from block centering must not round up into a phantom
            // scrollable pixel: a block that fits reports exactly the viewport width or less.
            width = lines.maxOf { it.horizontalOffsetPx + it.width }
                .let { if (it <= maxWidthPx + GEOMETRY_EPSILON_PX) minOf(it, maxWidthPx) else it },
            height = top,
            policy = MathLineBreakPolicy.ResponsiveDisplayLeadingOperators,
            targetWidthPx = maxWidthPx,
            continuationAlignment = alignment,
            continuationAnchorPx = blockOrigin + paintedAnchorWithinBlock,
        ),
        indentTier = plan.indentTier,
        requestedSemanticIndentPx = requestedAnchorWithinBlock,
        defaultIndentPx = defaultContinuationIndentPx,
        maximumCommonFeasibleIndentPx = plan.maximumCommonFeasibleIndentPx,
        resolvedIndentPx = continuationAnchorWithinBlock,
    )
}

/** Finish the private line list in place before publishing the immutable line values. */
private fun alignResponsiveLines(lines: MutableList<MathBrokenLine>, maxWidthPx: Float): Float {
    val hasClauses = lines.any { it.isClause }
    if (hasClauses) {
        // ClauseContinuationRightAligned: align punctuation continuations to the other lines'
        // right edge, bounded by the viewport. Wider clauses stay flush left.
        val rightEdge = lines.maxOf { if (it.isClause) 0f else it.horizontalOffsetPx + it.width }
            .coerceAtMost(maxWidthPx)
        for (index in lines.indices) {
            val line = lines[index]
            if (line.isClause) lines[index] = line.atOffset((rightEdge - line.width).coerceAtLeast(0f), maxWidthPx)
        }
    }
    val width = lines.maxOf { it.horizontalOffsetPx + it.width }
    val origin = ((maxWidthPx - width) / 2f).coerceAtLeast(0f)
    if (origin > 0f) {
        for (index in lines.indices) {
            val line = lines[index]
            lines[index] = line.atOffset(line.horizontalOffsetPx + origin, maxWidthPx)
        }
    }
    // PinnedClauseLikeTag: fitting clauses pin to the viewport when a sibling must scroll.
    if (hasClauses && lines.any { it.unbreakableOverflow }) {
        for (index in lines.indices) {
            val line = lines[index]
            if (line.isClause && !line.unbreakableOverflow) lines[index] = line.copy(pinned = true)
        }
    }
    return origin
}

private fun MathBrokenLine.atOffset(offset: Float, maxWidthPx: Float): MathBrokenLine = copy(
    horizontalOffsetPx = offset,
    unbreakableOverflow = offset + width > maxWidthPx + GEOMETRY_EPSILON_PX,
)

private fun rejectedResponsiveResolution(
    fragments: List<MathInlineFragment>,
    lineMetrics: MathFormulaLineMetrics,
    maxWidthPx: Float,
    defaultIndentPx: Float,
    diagnostic: MathDiagnostic,
): ResponsiveDisplayBreakResolution {
    val fallback = resourceRejectedUnbrokenLayout(
        fragments = fragments,
        lineMetrics = lineMetrics,
        policy = MathLineBreakPolicy.ResponsiveDisplayLeadingOperators,
        maxWidthPx = maxWidthPx,
        diagnostic = diagnostic,
    )
    return ResponsiveDisplayBreakResolution(
        layout = fallback,
        continuationFenceDepths = emptyList(),
        indentTier = ResponsiveContinuationIndentTier.None,
        requestedSemanticIndentPx = 0f,
        defaultIndentPx = defaultIndentPx,
        maximumCommonFeasibleIndentPx = 0f,
        resolvedIndentPx = 0f,
    )
}

internal fun responsiveLineSourceRanges(
    fragments: List<MathInlineFragment>,
    broken: MathBrokenLayout,
): String = broken.lines.joinToString(";") { line ->
    val first = fragments[line.fragments.first().fragmentIndex].sourceRange.start
    val last = fragments[line.fragments.last().fragmentIndex].sourceRange.endExclusive
    "$first..$last"
}

internal fun responsiveContinuationBreakKinds(broken: MathBrokenLayout): String =
    broken.lines.drop(1).joinToString(",") { checkNotNull(it.breakKind).name }

/*
 * The anchor is measured on the unbroken line, before breaks are chosen. This is safe without a
 * post-break reconciliation: any anchor whose continuation cannot fit at its offset is rejected
 * by the indent-induced-overflow check, and an anchor beyond the first line's own end implies the
 * anchored continuations extend the block past that edge themselves, so the shared painted-edge
 * alignment they establish remains visually meaningful.
 */
private data class ResponsiveAnchorRequest(
    val alignment: MathContinuationAlignment,
    val anchorPx: Float,
    val anchorFragmentIndex: Int,
) {
    companion object {
        val None = ResponsiveAnchorRequest(MathContinuationAlignment.None, 0f, -1)
    }
}

private fun responsiveContinuationAnchor(
    fragments: List<MathInlineFragment>,
): ResponsiveAnchorRequest {
    // Only the two candidate ink origins and the full line's visual left edge are needed.
    val measure = LineMeasure()
    var relationIndex = -1
    var relationLeft = 0f
    var binaryIndex = -1
    var binaryLeft = 0f
    for (index in fragments.indices) {
        val fragment = fragments[index]
        val x = measure.append(fragment, fragment.trailingGlue.naturalPx)
        if (fragment.atomClass == MathAtomClass.Relation && relationIndex == -1) {
            relationIndex = index
            relationLeft = x + fragment.box.inkBounds.left
        }
        if (fragment.atomClass == MathAtomClass.Binary && binaryIndex == -1) {
            binaryIndex = index
            binaryLeft = x + fragment.box.inkBounds.left
        }
    }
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

// DisplayRowJot: TeX opens display rows up by \jot (3pt at 10pt) beyond the ink-driven metrics;
// without it, a fraction denominator sits directly on the next row's bracket top.
internal const val DISPLAY_ROW_JOT_EM = 0.3f

// DisplayTextStyleTwoEm: single source for the default responsive continuation indent, shared by
// the public breaker entry point and the engine's soft-wrap paths.
internal const val DISPLAY_CONTINUATION_INDENT_EM = 2f
internal const val DISPLAY_CONTINUATION_INDENT_POLICY = "DisplayTextStyleTwoEm"
