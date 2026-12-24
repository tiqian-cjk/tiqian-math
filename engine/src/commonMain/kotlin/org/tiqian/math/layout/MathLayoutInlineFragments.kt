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
    horizontal: MathLayoutPass.HorizontalLayout,
): List<MathInlineFragment> {
    val result = ArrayList<MathInlineFragment>(horizontal.items.size)
    horizontal.items.forEachIndexed { itemIndex, item ->
        val trailingGlue = horizontal.items.getOrNull(itemIndex + 1)?.glueBefore ?: MathGlueAdjustment.Zero
        // OperatorTrailingExplicitGlue: a positive TeX space following a break belongs to
        // that boundary. Preserve its advance unless the break is taken. Signed kerns
        // remain fixed placements. Fold before assigning the next fragment's final index.
        val space = item.node as? MathExplicitSpace
        val previous = result.lastOrNull()
        if (space != null && space.mu > 0f && previous?.breakAfter != null) {
            val before = previous.trailingGlue
            val advance = item.laid.box.width
            val natural = before.naturalPx + advance + trailingGlue.naturalPx
            val minimum = before.minimumPx + advance + trailingGlue.minimumPx
            val maximum = before.maximumPx + advance + trailingGlue.maximumPx
            val glue = (if (before == MathGlueAdjustment.Zero) trailingGlue else before).copy(
                naturalPx = natural, minimumPx = minimum, maximumPx = maximum,
                shrinkPx = natural - minimum, stretchPx = maximum - natural,
            )
            val range = previous.sourceRange.cover(space.range)
            result[result.lastIndex] = previous.copy(
                sourceRange = range,
                trailingGlue = glue,
                breakAfter = previous.breakAfter.copy(
                    sourceOffset = range.endExclusive, discardedTrailingGlue = glue,
                ),
            )
            decision("OperatorTrailingExplicitGlue", space.range,
                "ownerSourceStart" to previous.sourceRange.start,
                "explicitAdvancePx" to advance,
                "discardedAtBreak" to true,
            )
            return@forEachIndexed
        }

        val breakKind = when (item.atomClass) {
            MathAtomClass.Punctuation -> MathBreakKind.PunctuationTrailing
            MathAtomClass.Binary -> MathBreakKind.BinaryOperatorTrailing
            MathAtomClass.Relation -> MathBreakKind.RelationTrailing
            else -> null
        }
        val opportunity = breakKind?.let {
            MathBreakOpportunity(
                afterFragmentIndex = result.size,
                sourceOffset = item.node.range.endExclusive,
                kind = it,
                discardedTrailingGlue = trailingGlue,
                priority = adjustmentPriority(item.atomClass, null),
            )
        }
        result += MathInlineFragment(
            index = result.size,
            sourceRange = item.node.range,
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
