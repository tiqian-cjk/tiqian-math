package org.tiqian.math.layout

import org.tiqian.math.core.*
import kotlin.math.max

/** The degree is positioned relative to the completed logical box B, never to painted ink. */
internal class RadicalDegreePlacement(
    degree: MathBox,
    kernBefore: Float,
    kernAfter: Float,
    val raiseReference: Float,
    raisePercent: Int,
) {
    val horizontal = resolveRadicalDegreeHorizontalPlacement(degree.width, kernBefore, kernAfter)
    val raise = raiseReference * raisePercent / 100f
    val child = LayoutChild(degree, horizontal.degreeX, -raise)
}

/**
 * Paint the sign, radicand, bar and optional degree in replay order. An indexed root
 * needs the height and depth of B, but never a second copy of its placements.
 */
internal fun MathLayoutPass.placeRadical(
    sign: VerticalGlyphRun,
    signBaseline: Float,
    radicand: MathBox,
    bar: MathRulePlacement,
    group: MathConstructionPaintGroup,
    bodyAscent: Float,
    bodyDescent: Float,
    index: RadicalDegreePlacement?,
    range: SourceRange,
): MathBox {
    val inset = index?.horizontal?.radicalX
    val degree = index?.child
    val radicandX = sign.width + 0f
    val signY = signBaseline + 0f
    val bodyWidth = radicandX + radicand.width
    val glyphs = ArrayList<MathGlyphPlacement>(
        sign.glyphs.size + radicand.glyphs.size + (degree?.box?.glyphs?.size ?: 0),
    )
    val rules = ArrayList<MathRulePlacement>(radicand.rules.size + 1 + (degree?.box?.rules?.size ?: 0))
    val hosts = ArrayList<MathHostTextPlacement>(
        radicand.hostTextRuns.size + (degree?.box?.hostTextRuns?.size ?: 0),
    )
    val groups = ArrayList<MathConstructionPaintGroup>(
        1 + radicand.constructionPaintGroups.size + (degree?.box?.constructionPaintGroups?.size ?: 0),
    )
    if (inset == null) {
        sign.glyphs.mapTo(glyphs) { it.translated(0f, signY, group.id) }
    } else {
        val offset = InsetTranslation(0f, signY, inset)
        sign.glyphs.mapTo(glyphs) { offset.glyph(it, group.id) }
    }
    groups.add(group)
    LayoutChild(radicand, radicandX, insetX = inset).appendPaint(glyphs, rules, hosts)
    groups.addAll(radicand.constructionPaintGroups)
    rules.add(bar)
    if (degree != null) {
        degree.appendPaint(glyphs, rules, hosts)
        groups.addAll(degree.box.constructionPaintGroups)
    }

    val painted = geometryExtents(
        width = if (inset == null) bodyWidth else inset + bodyWidth,
        glyphs = glyphs,
        rules = rules,
        range = range,
        constructionPaintGroups = groups,
        hostTextRuns = hosts,
    )
    // The logical and clean extents of the degree need not agree.
    fun ascent(height: Float) = if (degree == null) bodyAscent else max(bodyAscent, height - degree.baseline)
    fun descent(depth: Float) = if (degree == null) bodyDescent else max(bodyDescent + 0f, depth + degree.baseline)
    val evidence = buildSet {
        addAll(painted.texCleanBoxMetrics.evidence)
        add(MathTeXCleanBoxEvidence.CompletedChildBox)
        if (degree != null) addAll(degree.box.texCleanBoxMetrics.evidence)
    }
    return painted.copy(
        ascent = ascent(degree?.box?.ascent ?: 0f),
        descent = descent(degree?.box?.descent ?: 0f),
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent = ascent(degree?.box?.texCleanBoxMetrics?.ascent ?: 0f),
            descent = descent(degree?.box?.texCleanBoxMetrics?.descent ?: 0f),
            policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
            evidence = evidence,
        ),
    )
}
