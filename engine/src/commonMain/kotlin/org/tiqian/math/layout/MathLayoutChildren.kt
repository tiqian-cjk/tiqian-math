package org.tiqian.math.layout

import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathHostTextPlacement
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.core.SourceRange

/** The child's logical metrics stay in its own coordinates until the parent is completed. */
internal class LayoutChild private constructor(
    val box: MathBox,
    val x: Float,
    val baseline: Float,
    private val alreadyPositioned: Boolean,
    private val inset: InsetTranslation?,
) {
    constructor(box: MathBox, x: Float, baseline: Float = 0f, insetX: Float? = null) : this(
        box, x, baseline, false, insetX?.let { InsetTranslation(x, baseline, it) },
    )

    /** Keep existing coordinates, including the sign of zero, for an untranslated nucleus. */
    constructor(box: MathBox) : this(box, 0f, 0f, true, null)

    fun appendPaint(
        glyphs: MutableList<MathGlyphPlacement>,
        rules: MutableList<MathRulePlacement>,
        hosts: MutableList<MathHostTextPlacement>,
    ) {
        if (alreadyPositioned) {
            if (box.glyphs.isNotEmpty()) glyphs.addAll(box.glyphs)
            if (box.rules.isNotEmpty()) rules.addAll(box.rules)
            if (box.hostTextRuns.isNotEmpty()) hosts.addAll(box.hostTextRuns)
        } else if (inset != null) {
            box.glyphs.mapTo(glyphs) { inset.glyph(it) }
            if (box.rules.isNotEmpty()) box.rules.mapTo(rules, inset::rule)
            if (box.hostTextRuns.isNotEmpty()) box.hostTextRuns.mapTo(hosts, inset::host)
        } else {
            box.glyphs.mapTo(glyphs) { it.translated(x, baseline) }
            if (box.rules.isNotEmpty()) box.rules.mapTo(rules) { it.translated(x, baseline) }
            if (box.hostTextRuns.isNotEmpty()) box.hostTextRuns.mapTo(hosts) { it.translated(x, baseline) }
        }
    }
}

/** Complete the parent from the positioned logical and clean metrics of its children. */
internal fun MathLayoutPass.composeChildren(
    width: Float,
    range: SourceRange,
    children: List<LayoutChild>,
    trailingRules: List<MathRulePlacement> = emptyList(),
): MathBox = children.placeChildren(trailingRules) { glyphs, rules, hosts ->
    geometryExtentsPreservingLogicalChildren(
        width, glyphs, rules, range, children,
        hostTextRuns = hosts,
        boxOf = { it.box },
        baselineOf = { it.baseline },
    )
}

/** Place directly into the final lists. Each noad retains its own logical completion policy. */
internal inline fun List<LayoutChild>.placeChildren(
    trailingRules: List<MathRulePlacement> = emptyList(),
    complete: (List<MathGlyphPlacement>, List<MathRulePlacement>, List<MathHostTextPlacement>) -> MathBox,
): MathBox {
    var glyphCount = 0
    var ruleCount = trailingRules.size
    var hostCount = 0
    for (child in this) {
        glyphCount += child.box.glyphs.size
        ruleCount += child.box.rules.size
        hostCount += child.box.hostTextRuns.size
    }
    val glyphs = ArrayList<MathGlyphPlacement>(glyphCount)
    val rules = ArrayList<MathRulePlacement>(ruleCount)
    val hosts = ArrayList<MathHostTextPlacement>(hostCount)
    for (child in this) {
        child.appendPaint(glyphs, rules, hosts)
    }
    if (trailingRules.isNotEmpty()) rules.addAll(trailingRules)
    return complete(glyphs, rules, hosts)
}
