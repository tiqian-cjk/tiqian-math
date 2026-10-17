package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathAdjustmentPriority
import org.tiqian.math.core.MathBrokenLayout
import org.tiqian.math.core.MathBrokenLine
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathFormulaLineMetrics
import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathLineAdjustmentMode
import org.tiqian.math.core.MathLineBreakPolicy
import org.tiqian.math.core.MathLineFragmentPlacement
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.mathResourceLimitDiagnostic
import org.tiqian.math.layout.MathLayoutPass.Companion.GEOMETRY_EPSILON_PX
import kotlin.math.abs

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
    val breakpointCount = mathBreakpointCount(fragments, MathLineBreakPolicy.InlineTrailingOperators)
    if (breakpointCount <= resourceLimits.maximumBreakpointCount) {
        return breakMathFragments(fragments, lineMetrics, maxWidthPx, adjustmentMode)
    }
    val diagnostic = mathResourceLimitDiagnostic(
        code = DiagnosticCode.BreakpointCountLimitExceeded,
        resource = "breakpointCount",
        actual = breakpointCount,
        limit = resourceLimits.maximumBreakpointCount,
        range = fragments.first().sourceRange.cover(fragments.last().sourceRange),
    )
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
    MathLineBreakPolicy.InlineTrailingOperators -> fragments.internalBreakpointCount { it.breakAfter != null }
    MathLineBreakPolicy.ResponsiveDisplayLeadingOperators -> responsiveBoundaries(fragments).responsiveBreakpointCount()
}

internal fun List<ResponsiveBoundary>.responsiveBreakpointCount(): Int = internalBreakpointCount { it.kind != null }

/** Counts legal internal boundaries while excluding a terminal marker in the last slot. */
internal inline fun <T> List<T>.internalBreakpointCount(isBreakpoint: (T) -> Boolean): Int {
    var count = 0
    for (index in 0 until lastIndex) {
        if (isBreakpoint(this[index])) count += 1
    }
    return count
}

private fun breakMathFragments(
    fragments: List<MathInlineFragment>,
    lineMetrics: MathFormulaLineMetrics,
    maxWidthPx: Float,
    adjustmentMode: MathLineAdjustmentMode = MathLineAdjustmentMode.Fit,
): MathBrokenLayout {
    require(maxWidthPx.isFinite() && maxWidthPx > 0f) { "line width must be finite and positive" }
    if (fragments.isEmpty()) return MathBrokenLayout(emptyList(), 0f, 0f)

    // Legal breaks partition the formula into indivisible segments. A segment that cannot fit
    // is reported as an overflowing line; no synthetic atom-boundary break is invented.
    val segmentEnds = buildList {
        fragments.indices.forEach { index -> if (fragments[index].breakAfter != null) add(index) }
        if (lastOrNull() != fragments.lastIndex) add(fragments.lastIndex)
    }
    val segments = buildList {
        var start = 0
        segmentEnds.forEach { end ->
            add(start..end)
            start = end + 1
        }
    }
    val ranges = mutableListOf<IntRange>()
    var currentStart = segments.first().first
    var currentEnd = segments.first().last
    segments.drop(1).forEach { segment ->
        val candidate = currentStart..segment.last
        val minimumGeometry = geometry(fragments, candidate, internalGlue(fragments, candidate) { it.minimumPx })
        if (minimumGeometry.visualWidth > maxWidthPx + GEOMETRY_EPSILON_PX) {
            ranges += currentStart..currentEnd
            currentStart = segment.first
            currentEnd = segment.last
        } else {
            currentEnd = segment.last
        }
    }
    ranges += currentStart..currentEnd

    var top = 0f
    val lines = ranges.mapIndexed { lineIndex, range ->
        val natural = internalGlue(fragments, range) { it.naturalPx }
        val naturalGeometry = geometry(fragments, range, natural)
        val visualOverhang = naturalGeometry.visualWidth - naturalGeometry.logicalWidth
        val desiredLogicalWidth = (maxWidthPx - visualOverhang).coerceAtLeast(0f)
        val shouldStretch = adjustmentMode == MathLineAdjustmentMode.Justify && lineIndex != ranges.lastIndex
        val targetLogicalWidth = when {
            naturalGeometry.visualWidth > maxWidthPx + GEOMETRY_EPSILON_PX -> desiredLogicalWidth
            shouldStretch -> desiredLogicalWidth
            else -> naturalGeometry.logicalWidth
        }
        val resolved = resolveGlue(fragments, range, natural, naturalGeometry.logicalWidth, targetLogicalWidth)
        val lineGeometry = geometry(fragments, range, resolved)
        val safeMetrics = lineMetrics.forInk(lineGeometry.inkAscent, lineGeometry.inkDescent)
        val baseline = top + safeMetrics.logicalAscentPx
        top = baseline + safeMetrics.logicalDescentPx
        MathBrokenLine(
            fragments = lineGeometry.placements,
            logicalWidth = lineGeometry.logicalWidth,
            inkBounds = lineGeometry.inkBounds,
            visualLeft = lineGeometry.visualLeft,
            visualRight = lineGeometry.visualRight,
            width = lineGeometry.visualWidth,
            inkAscent = lineGeometry.inkAscent,
            inkDescent = lineGeometry.inkDescent,
            ascent = safeMetrics.logicalAscentPx,
            descent = safeMetrics.logicalDescentPx,
            baselineFromTop = baseline,
            unbreakableOverflow = lineGeometry.visualWidth > maxWidthPx + GEOMETRY_EPSILON_PX,
        )
    }
    val height = lines.lastOrNull()?.let { it.baselineFromTop + it.descent } ?: 0f
    return MathBrokenLayout(
        lines = lines,
        width = lines.maxOfOrNull { it.width } ?: 0f,
        height = height,
        policy = MathLineBreakPolicy.InlineTrailingOperators,
        targetWidthPx = maxWidthPx,
    )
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

    // Resource rejection must not enter the ordinary breaker: even an effectively infinite
    // width still makes it probe every growing segment. Build the one retained line directly in
    // one geometry pass instead.
    val range = fragments.indices
    val lineGeometry = geometry(
        fragments = fragments,
        range = range,
        resolvedGlue = internalGlue(fragments, range) { it.naturalPx },
    )
    val safeMetrics = lineMetrics.forInk(lineGeometry.inkAscent, lineGeometry.inkDescent)
    val line = MathBrokenLine(
        fragments = lineGeometry.placements,
        logicalWidth = lineGeometry.logicalWidth,
        inkBounds = lineGeometry.inkBounds,
        visualLeft = lineGeometry.visualLeft,
        visualRight = lineGeometry.visualRight,
        width = lineGeometry.visualWidth,
        inkAscent = lineGeometry.inkAscent,
        inkDescent = lineGeometry.inkDescent,
        ascent = safeMetrics.logicalAscentPx,
        descent = safeMetrics.logicalDescentPx,
        baselineFromTop = safeMetrics.logicalAscentPx,
        unbreakableOverflow = lineGeometry.visualWidth > maxWidthPx + GEOMETRY_EPSILON_PX,
    )
    return MathBrokenLayout(
        lines = listOf(line),
        width = lineGeometry.visualWidth,
        height = line.baselineFromTop + line.descent,
        policy = policy,
        targetWidthPx = maxWidthPx,
        diagnostics = listOf(diagnostic),
    )
}


internal fun internalGlue(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    selector: (org.tiqian.math.core.MathGlueAdjustment) -> Float,
): List<Float> =
    range.map { fragmentIndex ->
        if (fragmentIndex == range.last) 0f else selector(fragments[fragmentIndex].trailingGlue)
    }

internal fun geometry(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    resolvedGlue: List<Float>,
): LineGeometry {
    var x = 0f
    var inkLeft = 0f
    var inkTop = 0f
    var inkRight = 0f
    var inkBottom = 0f
    var hasInk = false
    val placements = range.mapIndexed { localIndex, fragmentIndex ->
        val fragment = fragments[fragmentIndex]
        x += fragment.leadingKernPx
        val placement = MathLineFragmentPlacement(fragmentIndex, x, resolvedGlue[localIndex])
        val translated = fragment.box.inkBounds.translated(x, 0f)
        if (!hasInk) {
            inkLeft = translated.left
            inkTop = translated.top
            inkRight = translated.right
            inkBottom = translated.bottom
            hasInk = translated.width != 0f || translated.height != 0f
        } else {
            inkLeft = minOf(inkLeft, translated.left)
            inkTop = minOf(inkTop, translated.top)
            inkRight = maxOf(inkRight, translated.right)
            inkBottom = maxOf(inkBottom, translated.bottom)
        }
        x += fragment.box.width + fragment.trailingItalicCorrectionPx + resolvedGlue[localIndex]
        placement
    }
    val ink = if (hasInk) MathRect(inkLeft, inkTop, inkRight, inkBottom) else MathRect(0f, 0f, 0f, 0f)
    val visualLeft = minOf(0f, ink.left)
    val visualRight = maxOf(x, ink.right)
    return LineGeometry(
        placements,
        x,
        ink,
        visualLeft,
        visualRight,
        visualRight - visualLeft,
        (-ink.top).coerceAtLeast(0f),
        ink.bottom.coerceAtLeast(0f),
    )
}

internal fun resolveGlue(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    natural: List<Float>,
    naturalLogicalWidth: Float,
    targetLogicalWidth: Float,
): List<Float> {
    val resolved = natural.toMutableList()
    var remaining = targetLogicalWidth - naturalLogicalWidth
    if (abs(remaining) <= GEOMETRY_EPSILON_PX) return resolved

    MathAdjustmentPriority.entries.sortedBy { it.order }.forEach { priority ->
        if (priority == MathAdjustmentPriority.None || abs(remaining) <= GEOMETRY_EPSILON_PX) return@forEach
        val eligible = range.mapIndexedNotNull { localIndex, fragmentIndex ->
            if (fragmentIndex == range.last) return@mapIndexedNotNull null
            val glue = fragments[fragmentIndex].trailingGlue
            if (glue.priority == priority) localIndex to glue else null
        }.toMutableList()
        while (eligible.isNotEmpty() && abs(remaining) > GEOMETRY_EPSILON_PX) {
            val share = remaining / eligible.size
            val exhausted = mutableListOf<Pair<Int, org.tiqian.math.core.MathGlueAdjustment>>()
            eligible.forEach { (index, glue) ->
                val capacity = if (remaining > 0f) glue.maximumPx - resolved[index] else resolved[index] - glue.minimumPx
                val applied = if (remaining > 0f) minOf(share, capacity) else maxOf(share, -capacity)
                resolved[index] += applied
                remaining -= applied
                if (capacity - abs(applied) <= GEOMETRY_EPSILON_PX) exhausted += index to glue
            }
            eligible.removeAll(exhausted.toSet())
        }
    }
    return resolved
}

internal data class LineGeometry(
    val placements: List<MathLineFragmentPlacement>,
    val logicalWidth: Float,
    val inkBounds: MathRect,
    val visualLeft: Float,
    val visualRight: Float,
    val visualWidth: Float,
    val inkAscent: Float,
    val inkDescent: Float,
)
