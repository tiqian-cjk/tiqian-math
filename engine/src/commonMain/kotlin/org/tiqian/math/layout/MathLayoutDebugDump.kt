package org.tiqian.math.layout

import org.tiqian.math.core.*

internal data class MathLayoutDebugDumpMetadata(
    val unitsPerEm: Int,
    val axisHeight: Int,
    val fractionRuleThickness: Int,
    val scriptPercentScaleDown: Int,
    val scriptScriptPercentScaleDown: Int,
)

/**
 * Value-based so two independently produced, otherwise identical layout results retain the
 * equality semantics they had when [MathLayoutResult.debugDump] was an eager String.
 */
internal data class DefaultMathLayoutDebugDumpRenderer(
    val metadata: MathLayoutDebugDumpMetadata,
) : MathLayoutDebugDumpRenderer {
    override fun render(result: MathLayoutResult): String =
        buildMathLayoutDebugDump(result, metadata)
}

/**
 * Approximate the repeated record sizes before writing. Count decision fields,
 * since a construction describes many more values than an ordinary boundary.
 * These are allocation hints only. No record or field is truncated.
 */
private fun MathLayoutResult.debugDumpCapacity(): Int {
    val fields = decisions.sumOf { it.details.size.toLong() }
    val estimate = source.length + 32L * fields + 64L * decisions.size +
        320L * box.glyphs.size + 160L * fragments.size + 96L * breakOpportunities.size
    return estimate.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

private fun buildMathLayoutDebugDump(
    result: MathLayoutResult,
    metadata: MathLayoutDebugDumpMetadata,
): String = buildString(result.debugDumpCapacity()) {
    append("source=").append(result.source).appendLine()
    appendLine("mode=${result.mode} style=${result.initialStyle} upm=${metadata.unitsPerEm}")
    appendLine(
        "math axis=${metadata.axisHeight} rule=${metadata.fractionRuleThickness} " +
            "script=${metadata.scriptPercentScaleDown}/${metadata.scriptScriptPercentScaleDown}",
    )
    val box = result.box
    appendLine(
        "box advance=${box.width} ink=${box.inkBounds.left},${box.inkBounds.top}," +
            "${box.inkBounds.right},${box.inkBounds.bottom} visual=${box.visualLeft}..${box.visualRight}",
    )
    result.taggedDisplayReplay?.let { replay ->
        appendLine(
            "taggedDisplay viewport=${replay.viewportWidthPx} bodyX=${replay.bodyLogicalX} " +
                "bodyVisual=${replay.body.visualLeft}..${replay.body.visualRight}",
        )
        replay.tags.forEachIndexed { index, tag ->
            appendLine(
                "equationTagReplay[$index] range=${tag.sourceRange.start}..${tag.sourceRange.endExclusive} " +
                    "placement=${tag.placement} x=${tag.logicalX} baseline=${tag.baselineY} " +
                    "visual=${tag.box.visualLeft}..${tag.box.visualRight}",
            )
        }
    }
    val lineMetrics = result.lineMetrics
    appendLine(
        "line font=${lineMetrics.fontAscentPx}/${lineMetrics.fontDescentPx}/${lineMetrics.fontLineGapPx} " +
            "mathLeading=${lineMetrics.mathLeadingPx} ink=${lineMetrics.inkAscentPx}/${lineMetrics.inkDescentPx} " +
            "logical=${lineMetrics.logicalAscentPx}/${lineMetrics.logicalDescentPx}",
    )
    result.decisions.forEach { decision ->
        append("decision ").append(decision.name)
        appendRange(decision.range)
        append(' ')
        var first = true
        for ((key, value) in decision.details) {
            if (!first) append(' ')
            append(key).append('=').append(value)
            first = false
        }
        appendLine()
    }
    box.glyphs.forEachIndexed { index, glyph ->
        append("glyph[").append(index).append("] id=").append(glyph.glyphId.toInt())
        appendRange(glyph.sourceRange)
        append(" style=").append(glyph.style).append(" size=").append(glyph.fontSizePx)
        append(" x=").append(glyph.x).append(" baseline=").append(glyph.baselineY)
        append(" face=").append(glyph.faceId).append(" class=").append(glyph.fontClass)
        append(" weight=").append(glyph.requestedWeight).append("->").append(glyph.resolvedWeight)
        append(" mathFallback=").append(glyph.fallbackReason)
        append(" hostDecision=").append(glyph.hostTextDecision)
        appendInk(glyph.inkBounds)
        append(" constructionGroup=").append(glyph.constructionGroupId).appendLine()
    }
    box.hostTextRuns.forEachIndexed { index, run ->
        append("hostText[").append(index).append("] id=").append(run.runId)
        appendRange(run.sourceRange)
        append(" x=").append(run.x).append(" baseline=").append(run.baselineY).append(" advance=").append(run.width)
        append(" logical=").append(run.ascent).append('/').append(run.descent)
        append(" weight=").append(run.requestedWeight)
        appendInk(run.inkBounds)
        appendLine()
    }
    box.rules.forEachIndexed { index, rule ->
        append("rule[").append(index).append("] ").append(rule.left).append(',').append(rule.top)
            .append(',').append(rule.right).append(',').append(rule.bottom)
        append(" layer=").append(rule.paintLayer).append(" role=").append(rule.paintRole)
        append(" color=").append(rule.paintColor).append(" constructionGroup=").append(rule.constructionGroupId)
        rule.lineSegment?.let { append(" line=").append(it) }
        appendLine()
    }
    box.constructionPaintGroups.forEach { group ->
        append("constructionPaintGroup[").append(group.id).append("] kind=").append(group.kind)
        append(" shape=").append(group.shapeKind).append(" face=").append(group.faceId)
        appendRange(group.sourceRange)
        append(" outlinePolicy=").append(group.outlinePolicy).appendLine()
    }
    result.fragments.forEach { fragment ->
        append("fragment[").append(fragment.index).append(']')
        appendRange(fragment.sourceRange)
        val ink = fragment.box.inkBounds
        append(" advance=").append(fragment.box.width).append(" ink=").append(ink.left).append("..").append(ink.right)
        append(" leadingKern=").append(fragment.leadingKernPx)
        append(" italicCorrection=").append(fragment.trailingItalicCorrectionPx)
        val glue = fragment.trailingGlue
        append(" glue=").append(glue.kind).append('/').append(glue.naturalPx)
            .append('/').append(glue.minimumPx).append('/').append(glue.maximumPx)
            .append('/').append(glue.priority).appendLine()
    }
    result.breakOpportunities.forEach { opportunity ->
        append("break after=").append(opportunity.afterFragmentIndex).append(" offset=").append(opportunity.sourceOffset)
        append(" kind=").append(opportunity.kind).append(" priority=").append(opportunity.priority)
        append(" discard=").append(opportunity.discardedTrailingGlue.naturalPx).appendLine()
    }
    result.diagnostics.forEach { diagnostic ->
        append("diagnostic ").append(diagnostic.severity).append('/').append(diagnostic.code)
        appendRange(diagnostic.range)
        appendLine()
    }
}

private fun StringBuilder.appendRange(range: SourceRange) {
    append(" range=").append(range.start).append("..").append(range.endExclusive)
}

private fun StringBuilder.appendInk(ink: MathRect) {
    append(" ink=").append(ink.left).append(',').append(ink.top)
        .append(',').append(ink.right).append(',').append(ink.bottom)
}
