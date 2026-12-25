package org.tiqian.math.layout

import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathBreakKind
import org.tiqian.math.core.MathBreakOpportunity
import org.tiqian.math.core.MathExplicitSpace
import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathGroup
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathList

/**
 * WholeFormulaGroupTransparentForBreaking: an author (or exporter) wrapping the entire formula in
 * braces creates one Ord atom, which would leave the responsive breaker with no legal boundary at
 * all. A group whose scope already spans the whole list changes nothing but style scoping, so it
 * is unwrapped before layout and the top-level boundaries are restored. Delimited fields
 * (\left...\right) are real atoms and are never unwrapped.
 */
internal fun unwrapWholeFormulaGroups(root: MathList): MathList {
    var current = root
    while (true) {
        val single = current.children.singleOrNull() as? MathGroup ?: return current
        current = single.body
    }
}

internal fun MathLayoutPass.inlineFragments(
    horizontal: HorizontalLayout,
): List<MathInlineFragment> {
    val items = horizontal.items
    val result = ArrayList<MathInlineFragment>(items.size)
    var index = 0
    while (index < items.size) {
        val item = items[index++]
        val breakKind = when (item.atomClass) {
            MathAtomClass.Punctuation -> MathBreakKind.PunctuationTrailing
            MathAtomClass.Binary -> MathBreakKind.BinaryOperatorTrailing
            MathAtomClass.Relation -> MathBreakKind.RelationTrailing
            else -> null
        }
        var range = item.node.range
        var trailingGlue = items.getOrNull(index)?.glueBefore ?: MathGlueAdjustment.Zero
        // Positive spaces following a break belong to that boundary. Keep signed kerns
        // as separate placements and fold the full run before creating the fragment.
        if (breakKind != null) {
            while (index < items.size) {
                val candidate = items[index]
                val space = candidate.node as? MathExplicitSpace ?: break
                if (space.mu <= 0f) break
                index++
                val advance = candidate.laid.box.width
                val after = items.getOrNull(index)?.glueBefore ?: MathGlueAdjustment.Zero
                trailingGlue = trailingGlue.withExplicitSpace(advance, after)
                decisionLog.record("OperatorTrailingExplicitGlue", space.range, capacity = 3) {
                    putDetail("ownerSourceStart", range.start)
                    putDetail("explicitAdvancePx", advance)
                    putDetail("discardedAtBreak", true)
                }
                range = range.cover(space.range)
            }
        }
        val opportunity = breakKind?.let {
            MathBreakOpportunity(
                afterFragmentIndex = result.size,
                sourceOffset = range.endExclusive,
                kind = it,
                discardedTrailingGlue = trailingGlue,
                priority = adjustmentPriority(item.atomClass, null),
            )
        }
        result += MathInlineFragment(
            index = result.size,
            sourceRange = range,
            atomClass = item.atomClass,
            box = item.laid.box,
            leadingKernPx = item.leadingKernPx,
            trailingItalicCorrectionPx = item.trailingItalicCorrectionPx,
            trailingGlue = trailingGlue,
            breakAfter = opportunity,
        )
    }
    return result
}

/** Keep the first nonzero glue's kind and priority, adding each advance in source order. */
private fun MathGlueAdjustment.withExplicitSpace(advance: Float, after: MathGlueAdjustment): MathGlueAdjustment {
    val natural = naturalPx + advance + after.naturalPx
    val minimum = minimumPx + advance + after.minimumPx
    val maximum = maximumPx + advance + after.maximumPx
    return (if (this == MathGlueAdjustment.Zero) after else this).copy(
        naturalPx = natural,
        minimumPx = minimum,
        maximumPx = maximum,
        shrinkPx = natural - minimum,
        stretchPx = maximum - natural,
    )
}
