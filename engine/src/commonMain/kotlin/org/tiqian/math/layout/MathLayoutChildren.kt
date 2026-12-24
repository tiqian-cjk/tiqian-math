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
    val alreadyPositioned: Boolean,
) {
    constructor(box: MathBox, x: Float, baseline: Float = 0f) : this(box, x, baseline, false)

    /** Keep existing coordinates, including the sign of zero, for an untranslated nucleus. */
    constructor(box: MathBox) : this(box, 0f, 0f, true)
}

/** Place directly into the parent lists, without copying intermediate boxes or concatenating lists. */
internal fun MathLayoutPass.composeChildren(
    width: Float,
    range: SourceRange,
    children: List<LayoutChild>,
    trailingRules: List<MathRulePlacement> = emptyList(),
): MathBox {
    var glyphCount = 0
    var ruleCount = trailingRules.size
    var hostCount = 0
    for (child in children) {
        glyphCount += child.box.glyphs.size
        ruleCount += child.box.rules.size
        hostCount += child.box.hostTextRuns.size
    }
    val glyphs = ArrayList<MathGlyphPlacement>(glyphCount)
    val rules = ArrayList<MathRulePlacement>(ruleCount)
    val hosts = ArrayList<MathHostTextPlacement>(hostCount)
    for (child in children) {
        val box = child.box
        if (child.alreadyPositioned) {
            if (box.glyphs.isNotEmpty()) glyphs.addAll(box.glyphs)
            if (box.rules.isNotEmpty()) rules.addAll(box.rules)
            if (box.hostTextRuns.isNotEmpty()) hosts.addAll(box.hostTextRuns)
        } else {
            box.glyphs.mapTo(glyphs) { it.translated(child.x, child.baseline) }
            if (box.rules.isNotEmpty()) box.rules.mapTo(rules) { it.translated(child.x, child.baseline) }
            if (box.hostTextRuns.isNotEmpty()) box.hostTextRuns.mapTo(hosts) { it.translated(child.x, child.baseline) }
        }
    }
    if (trailingRules.isNotEmpty()) rules.addAll(trailingRules)
    return geometryExtentsPreservingLogicalChildren(
        width, glyphs, rules, range, children,
        hostTextRuns = hosts,
        boxOf = { it.box },
        baselineOf = { it.baseline },
    )
}
