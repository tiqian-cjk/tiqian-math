package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathGlyphBoundsSource
import org.tiqian.math.font.MeasuredMathRun
import kotlin.math.max

internal fun MathLayoutPass.formulaLineMetrics(box: MathBox, style: MathStyle): MathFormulaLineMetrics {
    val size = fontSize(style)
    val metrics = glyphSource.mathFont.lineMetrics
    val fontAscent = glyphSource.mathFont.scaleDesignUnits(metrics.typoAscender, size).coerceAtLeast(0f)
    val fontDescent = (-glyphSource.mathFont.scaleDesignUnits(metrics.typoDescender, size)).coerceAtLeast(0f)
    val lineGap = glyphSource.mathFont.scaleDesignUnits(metrics.typoLineGap, size).coerceAtLeast(0f)
    val mathLeading = scale(constants.mathLeading, style).coerceAtLeast(0f)
    val inkAscent = (-box.inkBounds.top).coerceAtLeast(0f)
    val inkDescent = box.inkBounds.bottom.coerceAtLeast(0f)
    val hostContentAscent = max(box.ascent, inkAscent)
    val hostContentDescent = max(box.descent, inkDescent)
    return MathFormulaLineMetrics(
        fontAscentPx = fontAscent,
        fontDescentPx = fontDescent,
        fontLineGapPx = lineGap,
        mathLeadingPx = mathLeading,
        inkAscentPx = inkAscent,
        inkDescentPx = inkDescent,
        logicalAscentPx = max(fontAscent + lineGap, hostContentAscent + mathLeading),
        logicalDescentPx = max(fontDescent, hostContentDescent),
    )
}

// Most boxes contain one kind of evidence. Keep the singleton immutable and
// promote it only when a second source appears, preserving first-observation order.
private val singleEvidence = MathTeXCleanBoxEvidence.entries.map { buildSet { add(it) } }

private val completedEvidence = MathTeXCleanBoxEvidence.entries.map { source ->
    buildSet {
        add(source)
        add(MathTeXCleanBoxEvidence.CompletedChildBox)
    }
}

/** The paint sources precede the child evidence, all in first-observation order. */
internal inline fun <T> completedBoxEvidence(
    paint: Set<MathTeXCleanBoxEvidence>,
    children: List<T>,
    evidenceOf: (T) -> Set<MathTeXCleanBoxEvidence>,
): Set<MathTeXCleanBoxEvidence> {
    if (paint.size == 1) {
        val common = completedEvidence[paint.first().ordinal]
        // The order is fixed if no child introduces a third source.
        val uniform = children.all { child ->
            val sources = evidenceOf(child)
            sources === paint || sources === common || common.containsAll(sources)
        }
        if (uniform) return common
    }
    return buildSet {
        addAll(paint)
        for (child in children) addAll(evidenceOf(child))
        add(MathTeXCleanBoxEvidence.CompletedChildBox)
    }
}

private fun Set<MathTeXCleanBoxEvidence>.including(item: MathTeXCleanBoxEvidence): Set<MathTeXCleanBoxEvidence> =
    when {
        isEmpty() -> singleEvidence[item.ordinal]
        item in this -> this
        else -> this + item
    }

private fun MathLayoutPass.outlineMeasurement(placement: MathGlyphPlacement): MeasuredMathRun? {
    if (mathFontForFaceOrNull(placement.faceId) == null) return null
    return measureGlyphOutlineForFace(
        placement.faceId, placement.glyphId, placement.fontSizePx, placement.style, placement.sourceRange,
    )
}

private fun MeasuredMathRun?.cleanBoxEvidence(): MathTeXCleanBoxEvidence =
    if (this == null || boundsSource == MathGlyphBoundsSource.Outline) {
        MathTeXCleanBoxEvidence.GlyphOutline
    } else {
        MathTeXCleanBoxEvidence.FontReportedGlyphBounds
    }

private fun MathGlyphPlacement.withOutlineInk(measured: MeasuredMathRun?): MathGlyphPlacement {
    val local = measured?.glyphs?.singleOrNull()?.inkBounds ?: return this
    val ink = local.positionedAt(x, baselineY, inkBounds)
    return if (ink === inkBounds) this else copy(inkBounds = ink)
}

/**
 * The common single-glyph noad has no rule, host text or nested groups.
 * As in geometryExtents, the absent rule contributes the origin. Keep the painted
 * union independent of the vertical outline projection used by TeX's clean box.
 */
internal fun MathLayoutPass.singleGlyphBox(width: Float, glyph: MathGlyphPlacement): MathBox {
    val ink = glyph.inkBounds
    val painted = ink.withEdges(
        minOf(ink.left, 0f), minOf(ink.top, 0f), maxOf(ink.right, 0f), maxOf(ink.bottom, 0f),
    )
    val measured = outlineMeasurement(glyph)
    val local = measured?.glyphs?.singleOrNull()?.inkBounds
    val cleanTop = if (local == null) painted.top else minOf(local.top + glyph.baselineY, 0f)
    val cleanBottom = if (local == null) painted.bottom else maxOf(local.bottom + glyph.baselineY, 0f)
    return MathBox(
        width = width,
        ascent = (-painted.top).coerceAtLeast(0f),
        descent = painted.bottom.coerceAtLeast(0f),
        inkBounds = painted,
        glyphs = listOf(glyph),
        rules = emptyList(),
        range = glyph.sourceRange,
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent = (-cleanTop).coerceAtLeast(0f),
            descent = cleanBottom.coerceAtLeast(0f),
            policy = MathTeXCleanBoxPolicy.GlyphOutlineUnion,
            evidence = singleEvidence[measured.cleanBoxEvidence().ordinal],
        ),
    )
}

/** A radical retains the completed logical metrics even when its painted outlines change. */
internal fun MathLayoutPass.radicalCleanBox(box: MathBox): MathBox {
    val painted = box.glyphs.mapChanged { it.withOutlineInk(outlineMeasurement(it)) }
    return geometryExtents(
        box.width, painted, box.rules, box.range, box.constructionPaintGroups, box.hostTextRuns,
        completedMetrics = box.texCleanBoxMetrics,
    )
}

/** Character nuclei use the actual glyph extents without adding the origin to the ink union. */
internal fun MathLayoutPass.characterOutlineBox(box: MathBox): MathBox {
    var evidence = emptySet<MathTeXCleanBoxEvidence>()
    var left = Float.POSITIVE_INFINITY
    var top = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    var bottom = Float.NEGATIVE_INFINITY
    var advance = Float.NEGATIVE_INFINITY
    val glyphs = box.glyphs.mapChanged { placement ->
        val measured = outlineMeasurement(placement)
        evidence = evidence.including(measured.cleanBoxEvidence())
        val glyph = placement.withOutlineInk(measured)
        val ink = glyph.inkBounds
        left = minOf(left, ink.left)
        top = minOf(top, ink.top)
        right = maxOf(right, ink.right)
        bottom = maxOf(bottom, ink.bottom)
        advance = maxOf(advance, glyph.x + glyph.advance)
        glyph
    }
    val ascent = (-top).coerceAtLeast(0f)
    val descent = bottom.coerceAtLeast(0f)
    return box.copy(
        width = advance,
        ascent = ascent,
        descent = descent,
        inkBounds = MathRect(left, top, right, bottom),
        glyphs = glyphs,
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent, descent, MathTeXCleanBoxPolicy.GlyphOutlineUnion, evidence,
        ),
    )
}

internal fun MathLayoutPass.geometryExtents(
    width: Float,
    glyphs: List<MathGlyphPlacement>,
    rules: List<MathRulePlacement>,
    range: SourceRange,
    constructionPaintGroups: List<MathConstructionPaintGroup> = emptyList(),
    hostTextRuns: List<MathHostTextPlacement> = emptyList(),
    completedMetrics: MathTeXCleanBoxMetrics? = null,
): MathBox {
    var cleanEvidence = emptySet<MathTeXCleanBoxEvidence>()
    var hasGlyph = false
    var glyphLeft = 0f
    var glyphTop = 0f
    var glyphRight = 0f
    var glyphBottom = 0f
    var cleanGlyphTop = 0f
    var cleanGlyphBottom = 0f
    glyphs.forEach { placement ->
        if (!hasGlyph) {
            glyphLeft = placement.inkBounds.left
            glyphTop = placement.inkBounds.top
            glyphRight = placement.inkBounds.right
            glyphBottom = placement.inkBounds.bottom
        } else {
            glyphLeft = minOf(glyphLeft, placement.inkBounds.left)
            glyphTop = minOf(glyphTop, placement.inkBounds.top)
            glyphRight = maxOf(glyphRight, placement.inkBounds.right)
            glyphBottom = maxOf(glyphBottom, placement.inkBounds.bottom)
        }

        // Completed radicands and table bodies already own their clean metrics.
        // Only the painted union needs recomputing in the parent coordinates.
        if (completedMetrics != null) {
            hasGlyph = true
            return@forEach
        }
        val measured = outlineMeasurement(placement)
        cleanEvidence = cleanEvidence.including(measured.cleanBoxEvidence())
        // The clean box uses only the vertical projections of the local outline.
        val localInk = measured?.glyphs?.singleOrNull()?.inkBounds
        val top = if (localInk != null) localInk.top + placement.baselineY else placement.inkBounds.top
        val bottom = if (localInk != null) localInk.bottom + placement.baselineY else placement.inkBounds.bottom
        if (!hasGlyph) {
            cleanGlyphTop = top
            cleanGlyphBottom = bottom
            hasGlyph = true
        } else {
            cleanGlyphTop = minOf(cleanGlyphTop, top)
            cleanGlyphBottom = maxOf(cleanGlyphBottom, bottom)
        }
    }
    var hasHostText = false
    var hostTextLeft = 0f
    var hostTextTop = 0f
    var hostTextRight = 0f
    var hostTextBottom = 0f
    hostTextRuns.forEach { placement ->
        if (!hasHostText) {
            hostTextLeft = placement.inkBounds.left
            hostTextTop = placement.inkBounds.top
            hostTextRight = placement.inkBounds.right
            hostTextBottom = placement.inkBounds.bottom
            hasHostText = true
        } else {
            hostTextLeft = minOf(hostTextLeft, placement.inkBounds.left)
            hostTextTop = minOf(hostTextTop, placement.inkBounds.top)
            hostTextRight = maxOf(hostTextRight, placement.inkBounds.right)
            hostTextBottom = maxOf(hostTextBottom, placement.inkBounds.bottom)
        }
    }
    if (hostTextRuns.isNotEmpty()) cleanEvidence = cleanEvidence.including(MathTeXCleanBoxEvidence.HostTextRunMetrics)
    var hasRule = false
    var ruleLeft = 0f
    var ruleTop = 0f
    var ruleRight = 0f
    var ruleBottom = 0f
    rules.forEach { rule ->
        if (!hasRule) {
            ruleLeft = rule.left
            ruleTop = rule.top
            ruleRight = rule.right
            ruleBottom = rule.bottom
            hasRule = true
        } else {
            ruleLeft = minOf(ruleLeft, rule.left)
            ruleTop = minOf(ruleTop, rule.top)
            ruleRight = maxOf(ruleRight, rule.right)
            ruleBottom = maxOf(ruleBottom, rule.bottom)
        }
    }
    if (rules.isNotEmpty()) cleanEvidence = cleanEvidence.including(MathTeXCleanBoxEvidence.RuleGeometry)
    if (glyphs.isEmpty() && rules.isEmpty() && hostTextRuns.isEmpty()) {
        cleanEvidence = cleanEvidence.including(MathTeXCleanBoxEvidence.Empty)
    }
    var left = minOf(if (hasGlyph) glyphLeft else 0f, if (hasRule) ruleLeft else 0f)
    var top = minOf(if (hasGlyph) glyphTop else 0f, if (hasRule) ruleTop else 0f)
    var right = maxOf(if (hasGlyph) glyphRight else 0f, if (hasRule) ruleRight else 0f)
    var bottom = maxOf(if (hasGlyph) glyphBottom else 0f, if (hasRule) ruleBottom else 0f)
    var cleanTop = minOf(if (hasGlyph) cleanGlyphTop else 0f, if (hasRule) ruleTop else 0f)
    var cleanBottom = maxOf(if (hasGlyph) cleanGlyphBottom else 0f, if (hasRule) ruleBottom else 0f)
    if (hasHostText) {
        if (hasGlyph || hasRule) {
            left = minOf(left, hostTextLeft)
            top = minOf(top, hostTextTop)
            right = maxOf(right, hostTextRight)
            bottom = maxOf(bottom, hostTextBottom)
            cleanTop = minOf(cleanTop, hostTextTop)
            cleanBottom = maxOf(cleanBottom, hostTextBottom)
        } else {
            left = hostTextLeft
            top = hostTextTop
            right = hostTextRight
            bottom = hostTextBottom
            cleanTop = hostTextTop
            cleanBottom = hostTextBottom
        }
    }
    val ascent = completedMetrics?.ascent ?: (-top).coerceAtLeast(0f)
    val descent = completedMetrics?.descent ?: bottom.coerceAtLeast(0f)
    return MathBox(
        width,
        ascent,
        descent,
        MathRect(left, top, right, bottom),
        glyphs,
        rules,
        range,
        when (constructionPaintGroups.size) {
            0 -> emptyList()
            1 -> listOf(constructionPaintGroups[0])
            else -> constructionPaintGroups.distinctBy { it.id }
        },
        completedMetrics ?: MathTeXCleanBoxMetrics(
            ascent = (-cleanTop).coerceAtLeast(0f),
            descent = cleanBottom.coerceAtLeast(0f),
            policy = MathTeXCleanBoxPolicy.GlyphOutlineUnion,
            evidence = cleanEvidence,
        ),
        hostTextRuns,
    )
}

/**
 * Compose visual bounds come from glyph/rule ink, while recursive TeX layout must retain
 * logical box extents such as RadicalExtraAscender even when no ink occupies that reserve.
 */
internal fun MathLayoutPass.geometryExtentsPreservingLogicalChildren(
    width: Float,
    glyphs: List<MathGlyphPlacement>,
    rules: List<MathRulePlacement>,
    range: SourceRange,
    children: List<Pair<MathBox, Float>>,
    constructionPaintGroups: List<MathConstructionPaintGroup> = emptyList(),
    hostTextRuns: List<MathHostTextPlacement> = emptyList(),
): MathBox = geometryExtentsPreservingLogicalChildren(
    width, glyphs, rules, range, children, constructionPaintGroups, hostTextRuns,
    boxOf = { it.first },
    baselineOf = { it.second },
)

/** Consume positioned children directly, including flat lists with an implicit zero baseline. */
internal inline fun <T> MathLayoutPass.geometryExtentsPreservingLogicalChildren(
    width: Float,
    glyphs: List<MathGlyphPlacement>,
    rules: List<MathRulePlacement>,
    range: SourceRange,
    children: List<T>,
    constructionPaintGroups: List<MathConstructionPaintGroup> = emptyList(),
    hostTextRuns: List<MathHostTextPlacement> = emptyList(),
    boxOf: (T) -> MathBox,
    baselineOf: (T) -> Float,
): MathBox {
    // geometryExtents deduplicates groups in first-occurrence order.
    var paintGroups: ArrayList<MathConstructionPaintGroup>? = null
    var logicalAscent = Float.NEGATIVE_INFINITY
    var logicalDescent = Float.NEGATIVE_INFINITY
    var cleanAscent = Float.NEGATIVE_INFINITY
    var cleanDescent = Float.NEGATIVE_INFINITY
    for (child in children) {
        val box = boxOf(child)
        val baselineY = baselineOf(child)
        if (box.constructionPaintGroups.isNotEmpty()) {
            val groups = paintGroups ?: ArrayList(constructionPaintGroups).also { paintGroups = it }
            groups.addAll(box.constructionPaintGroups)
        }
        logicalAscent = maxOf(logicalAscent, box.ascent - baselineY)
        logicalDescent = maxOf(logicalDescent, box.descent + baselineY)
        cleanAscent = maxOf(cleanAscent, box.texCleanBoxMetrics.ascent - baselineY)
        cleanDescent = maxOf(cleanDescent, box.texCleanBoxMetrics.descent + baselineY)
    }
    val inkBox = geometryExtents(width, glyphs, rules, range, paintGroups ?: constructionPaintGroups, hostTextRuns)
    // Children are the completed TeX box list. Flattened paint must not supersede the
    // child's clean-box metric; side scripts now place these same child boxes directly.
    return inkBox.copy(
        // TeX box height/depth come from the positioned child box list. Painted ink may
        // overhang that box and remains available through inkBounds/visual extents; it must
        // not silently become recursive noad reserve or host line-height reserve.
        ascent = logicalAscent.coerceAtLeast(0f),
        descent = logicalDescent.coerceAtLeast(0f),
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent = if (children.isEmpty()) inkBox.texCleanBoxMetrics.ascent else cleanAscent.coerceAtLeast(0f),
            descent = if (children.isEmpty()) inkBox.texCleanBoxMetrics.descent else cleanDescent.coerceAtLeast(0f),
            policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
            evidence = completedBoxEvidence(inkBox.texCleanBoxMetrics.evidence, children) {
                boxOf(it).texCleanBoxMetrics.evidence
            },
        ),
    )
}

private val emptyInk = MathRect(0f, 0f, 0f, 0f)
private val emptyMetrics = MathTeXCleanBoxPolicy.entries.map { policy ->
    MathTeXCleanBoxMetrics(0f, 0f, policy, singleEvidence[MathTeXCleanBoxEvidence.Empty.ordinal])
}

internal fun emptyBox(
    range: SourceRange,
    width: Float = 0f,
    policy: MathTeXCleanBoxPolicy = MathTeXCleanBoxPolicy.GlyphOutlineUnion,
): MathBox = MathBox(
    width, 0f, 0f, emptyInk, emptyList(), emptyList(), range,
    texCleanBoxMetrics = emptyMetrics[policy.ordinal],
)
