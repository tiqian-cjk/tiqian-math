package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathGlyphBoundsSource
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

private fun Set<MathTeXCleanBoxEvidence>.including(item: MathTeXCleanBoxEvidence): Set<MathTeXCleanBoxEvidence> =
    when {
        isEmpty() -> singleEvidence[item.ordinal]
        item in this -> this
        else -> this + item
    }

internal fun MathLayoutPass.geometryExtents(
    width: Float,
    glyphs: List<MathGlyphPlacement>,
    rules: List<MathRulePlacement>,
    range: SourceRange,
    constructionPaintGroups: List<MathConstructionPaintGroup> = emptyList(),
    hostTextRuns: List<MathHostTextPlacement> = emptyList(),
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

        val measured = if (mathFontForFaceOrNull(placement.faceId) == null) null else {
            measureGlyphOutlineForFace(
                placement.faceId,
                placement.glyphId,
                placement.fontSizePx,
                placement.style,
                placement.sourceRange,
            )
        }
        val evidence = if (measured == null || measured.boundsSource == MathGlyphBoundsSource.Outline) {
            MathTeXCleanBoxEvidence.GlyphOutline
        } else {
            MathTeXCleanBoxEvidence.FontReportedGlyphBounds
        }
        cleanEvidence = cleanEvidence.including(evidence)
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
    val ascent = (-top).coerceAtLeast(0f)
    val descent = bottom.coerceAtLeast(0f)
    return MathBox(
        width,
        ascent,
        descent,
        MathRect(left, top, right, bottom),
        glyphs,
        rules,
        range,
        if (constructionPaintGroups.isEmpty()) emptyList() else constructionPaintGroups.distinctBy { it.id },
        MathTeXCleanBoxMetrics(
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
    val paintGroups = ArrayList<MathConstructionPaintGroup>(constructionPaintGroups.size)
    if (constructionPaintGroups.isNotEmpty()) paintGroups.addAll(constructionPaintGroups)
    var logicalAscent = Float.NEGATIVE_INFINITY
    var logicalDescent = Float.NEGATIVE_INFINITY
    var cleanAscent = Float.NEGATIVE_INFINITY
    var cleanDescent = Float.NEGATIVE_INFINITY
    for (child in children) {
        val box = boxOf(child)
        val baselineY = baselineOf(child)
        if (box.constructionPaintGroups.isNotEmpty()) paintGroups.addAll(box.constructionPaintGroups)
        logicalAscent = maxOf(logicalAscent, box.ascent - baselineY)
        logicalDescent = maxOf(logicalDescent, box.descent + baselineY)
        cleanAscent = maxOf(cleanAscent, box.texCleanBoxMetrics.ascent - baselineY)
        cleanDescent = maxOf(cleanDescent, box.texCleanBoxMetrics.descent + baselineY)
    }
    val inkBox = geometryExtents(width, glyphs, rules, range, paintGroups, hostTextRuns)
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
            evidence = buildSet {
                addAll(inkBox.texCleanBoxMetrics.evidence)
                for (child in children) addAll(boxOf(child).texCleanBoxMetrics.evidence)
                add(MathTeXCleanBoxEvidence.CompletedChildBox)
            },
        ),
    )
}

internal fun MathLayoutPass.emptyBox(range: SourceRange): MathBox = MathBox(
    0f,
    0f,
    0f,
    MathRect(0f, 0f, 0f, 0f),
    emptyList(),
    emptyList(),
    range,
    texCleanBoxMetrics = MathTeXCleanBoxMetrics(
        0f,
        0f,
        MathTeXCleanBoxPolicy.GlyphOutlineUnion,
        setOf(MathTeXCleanBoxEvidence.Empty),
    ),
)
