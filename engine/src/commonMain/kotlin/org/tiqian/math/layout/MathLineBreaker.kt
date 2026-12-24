package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathBrokenLayout
import org.tiqian.math.core.MathBrokenLine
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathFormulaLineMetrics
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathLineAdjustmentMode
import org.tiqian.math.core.MathLineBreakPolicy
import org.tiqian.math.core.SourceRange
import org.tiqian.math.core.mathResourceLimitDiagnostic

/**
 * Greedy reference breaker over the public fragment contract.
 *
 * Break selection, adjustment, reported geometry, and rendering placements all use the same
 * resolved glue values. Glue after the last visible fragment is never placed on a line. The
 * formula's captured resource policy is reused, with any rejection reported on the returned
 * [MathBrokenLayout].
 */
fun MathLayoutResult.breakIntoLines(
    maxWidthPx: Float,
    adjustmentMode: MathLineAdjustmentMode = MathLineAdjustmentMode.Fit,
): MathBrokenLayout {
    val diagnostic = breakpointLimitDiagnostic(
        fragments, MathLineBreakPolicy.InlineTrailingOperators, resourceLimits.maximumBreakpointCount,
    ) ?: return breakMathFragments(fragments, lineMetrics, maxWidthPx, adjustmentMode)
    return resourceRejectedUnbrokenLayout(
        fragments = fragments,
        lineMetrics = lineMetrics,
        maxWidthPx = maxWidthPx,
        policy = MathLineBreakPolicy.InlineTrailingOperators,
        diagnostic = diagnostic,
    )
}

/**
 * Responsive display policy for variable-width electronic reading.
 *
 * Unlike the inline contract, binary and relation operators begin continuation lines. Breaks are
 * selected by minimum cost over the legal top-level boundaries at the resolved shared indent,
 * relation boundaries are preferred, and continuation operators align to the painted edge of the
 * first usable relation (or binary operator) on the first line. A punctuation-trailing break
 * starts a new clause rather than an operator continuation, so its line right-aligns to the block
 * right edge (multline final-line convention) instead of taking the operator anchor. The
 * resulting multiline block is centered as a group instead of centering every line independently.
 * Atomic sub-formulas remain indivisible and are reported as overflow rather than split at an
 * invented boundary. The formula's captured resource policy is reused, with any rejection
 * reported on the returned [MathBrokenLayout].
 */
fun MathLayoutResult.breakResponsiveDisplayLines(
    maxWidthPx: Float,
    adjustmentMode: MathLineAdjustmentMode = MathLineAdjustmentMode.Fit,
): MathBrokenLayout = resolveResponsiveDisplayBreak(
    fragments = fragments,
    lineMetrics = lineMetrics,
    maxWidthPx = maxWidthPx,
    adjustmentMode = adjustmentMode,
    defaultContinuationIndentPx = DISPLAY_CONTINUATION_INDENT_EM * fontSizePx,
    displayRowJotPx = DISPLAY_ROW_JOT_EM * fontSizePx,
    resourceLimits = resourceLimits,
).layout

/** Uses the same legal boundaries as the requested breaker, including boundary coalescing. */
internal fun mathBreakpointCount(
    fragments: List<MathInlineFragment>,
    policy: MathLineBreakPolicy,
): Int = when (policy) {
    MathLineBreakPolicy.InlineTrailingOperators -> (0 until fragments.lastIndex).count {
        fragments[it].breakAfter != null
    }
    MathLineBreakPolicy.ResponsiveDisplayLeadingOperators -> {
        var count = 0
        var previous: MathInlineFragment? = null
        for (current in fragments) {
            if (previous != null && responsiveBreakKind(previous, current) != null) count++
            previous = current
        }
        count
    }
}

/** At most one break per adjacent pair. Count exactly only when the limit could be exceeded. */
internal fun breakpointLimitDiagnostic(
    fragments: List<MathInlineFragment>,
    policy: MathLineBreakPolicy,
    limit: Int,
    range: SourceRange? = null,
): MathDiagnostic? {
    if (fragments.lastIndex <= limit) return null
    val count = mathBreakpointCount(fragments, policy)
    if (count <= limit) return null
    return mathResourceLimitDiagnostic(
        code = DiagnosticCode.BreakpointCountLimitExceeded,
        resource = "breakpointCount",
        actual = count,
        limit = limit,
        range = range ?: fragments.first().sourceRange.cover(fragments.last().sourceRange),
    )
}

private fun breakMathFragments(
    fragments: List<MathInlineFragment>,
    lineMetrics: MathFormulaLineMetrics,
    maxWidthPx: Float,
    adjustmentMode: MathLineAdjustmentMode = MathLineAdjustmentMode.Fit,
): MathBrokenLayout {
    require(maxWidthPx.isFinite() && maxWidthPx > 0f) { "line width must be finite and positive" }
    if (fragments.isEmpty()) return MathBrokenLayout(emptyList(), 0f, 0f)

    var top = 0f
    val fitter = LineFitter(fragments)
    val lines = ArrayList<MathBrokenLine>()
    var width = Float.NEGATIVE_INFINITY
    forEachInlineLineRange(fragments, maxWidthPx) { first, last ->
        val geometry = fitter.fit(
            first, last, maxWidthPx,
            stretch = adjustmentMode == MathLineAdjustmentMode.Justify && last != fragments.lastIndex,
        )
        val line = geometry.brokenLine(lineMetrics, top, maxWidthPx)
        top = line.baselineFromTop + line.descent
        width = maxOf(width, line.width)
        lines += line
    }
    return MathBrokenLayout(
        lines = lines,
        width = width,
        height = top,
        policy = MathLineBreakPolicy.InlineTrailingOperators,
        targetWidthPx = maxWidthPx,
    )
}

internal fun inlineLineRanges(fragments: List<MathInlineFragment>, maxWidthPx: Float): List<IntRange> = buildList {
    forEachInlineLineRange(fragments, maxWidthPx) { first, last -> add(first..last) }
}

/**
 * Test only complete segments. On overflow, start again at the last legal break so the
 * rejected segment keeps its kern and loses the preceding glue. Each fragment is probed
 * at most twice. A single indivisible segment always stays intact, even if it overflows.
 */
private inline fun forEachInlineLineRange(
    fragments: List<MathInlineFragment>,
    maxWidthPx: Float,
    emit: (first: Int, last: Int) -> Unit,
) {
    var start = 0
    var lastBreak = -1
    val measure = LineMeasure()
    var index = 0
    while (index < fragments.size) {
        val fragment = fragments[index]
        measure.append(fragment, fragment.trailingGlue.minimumPx)
        if (fragment.breakAfter != null || index == fragments.lastIndex) {
            if (lastBreak >= start && measure.visualWidth > maxWidthPx + GEOMETRY_EPSILON_PX) {
                emit(start, lastBreak)
                start = lastBreak + 1
                index = start
                measure.reset()
                continue
            }
            lastBreak = index
        }
        index++
    }
    if (start < fragments.size) emit(start, fragments.lastIndex)
}

internal fun resourceRejectedUnbrokenLayout(
    fragments: List<MathInlineFragment>,
    lineMetrics: MathFormulaLineMetrics,
    maxWidthPx: Float,
    policy: MathLineBreakPolicy,
    diagnostic: MathDiagnostic,
): MathBrokenLayout {
    require(maxWidthPx.isFinite() && maxWidthPx > 0f) { "line width must be finite and positive" }
    if (fragments.isEmpty()) {
        return MathBrokenLayout(
            lines = emptyList(),
            width = 0f,
            height = 0f,
            policy = policy,
            targetWidthPx = maxWidthPx,
            diagnostics = listOf(diagnostic),
        )
    }

    // Rejected input keeps its natural geometry without running either break policy.
    val line = geometry(fragments, fragments.indices).brokenLine(lineMetrics, 0f, maxWidthPx)
    return MathBrokenLayout(
        lines = listOf(line),
        width = line.width,
        height = line.baselineFromTop + line.descent,
        policy = policy,
        targetWidthPx = maxWidthPx,
        diagnostics = listOf(diagnostic),
    )
}
