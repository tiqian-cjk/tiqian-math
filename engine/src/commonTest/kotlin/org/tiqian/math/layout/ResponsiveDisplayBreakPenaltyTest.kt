package org.tiqian.math.layout

import org.tiqian.math.core.MathAdjustmentPriority
import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathBreakKind
import org.tiqian.math.core.MathBreakOpportunity
import org.tiqian.math.core.MathFormulaLineMetrics
import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathGlueKind
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResponsiveDisplayBreakPenaltyTest {
    /**
     * "A , B + C" where "A ,|B + C" and "A , B|+ C" are a raggedness near-tie (7.3 cost apart),
     * so the boundary penalties decide. A top-level punctuation break separates complete
     * sub-formulas and must beat tearing the second term apart at its binary operator; a
     * punctuation penalty above the binary penalty flips this fixture to the binary break.
     */
    @Test
    fun prefersTopLevelPunctuationBreakOverTearingATermAtABinaryOperator() {
        val fragments = listOf(
            fragment(index = 0, width = 58f, atomClass = MathAtomClass.Ordinary),
            fragment(index = 1, width = 10f, atomClass = MathAtomClass.Punctuation, punctuationBreakAfter = true),
            fragment(index = 2, width = 29f, atomClass = MathAtomClass.Ordinary),
            fragment(index = 3, width = 10f, atomClass = MathAtomClass.Binary),
            fragment(index = 4, width = 153f, atomClass = MathAtomClass.Ordinary),
        )

        val resolution = resolveResponsiveDisplayBreak(
            fragments = fragments,
            lineMetrics = lineMetrics,
            maxWidthPx = 200f,
            defaultContinuationIndentPx = 0f,
            resourceLimits = MathResourceLimits.Default,
        )

        val layout = resolution.layout
        assertEquals(
            listOf(0..1, 2..4),
            layout.lines.map { line ->
                line.fragments.first().fragmentIndex..line.fragments.last().fragmentIndex
            },
            "expected the break after the top-level comma, not before the binary operator",
        )
        assertEquals(
            MathBreakKind.PunctuationTrailing,
            layout.lines[1].breakKind,
        )
        assertTrue(layout.lines.none { it.unbreakableOverflow })
    }

    @Test
    fun negativeKernCanBringAnOverwideLogicalAdvanceBackInsideTheLine() {
        val middle = fragment(1, 8f, MathAtomClass.Binary)
        val fragments = listOf(
            fragment(0, 5f, MathAtomClass.Ordinary),
            middle.copy(box = middle.box.copy(inkBounds = MathRect(0f, -8f, 1f, 2f))),
            fragment(2, 2f, MathAtomClass.Binary).copy(leadingKernPx = -5f),
        )
        // Advances end at 5, 13, 10. The middle fragment only paints through x = 6.
        val result = resolveResponsiveDisplayBreak(
            fragments, lineMetrics, maxWidthPx = 10f, defaultContinuationIndentPx = 0f,
            resourceLimits = MathResourceLimits.Default,
        )
        assertEquals(10f, result.layout.lines.single().width)
    }

    @Test
    fun inkOverflowDoesNotHideALaterIndivisibleOverflowCandidate() {
        val fragments = listOf(6f, 6f, 2f, 14f, 2f).mapIndexed { index, width ->
            fragment(index, width, MathAtomClass.Binary)
        }
        val widths = ResponsiveRangeWidths(fragments, responsiveBoundaries(fragments), maxWidthPx = 10f)
        // Even though the ink spans 12px after two fragments, a line ending at the 14px
        // atom can still absorb the preceding fragments. The last 2px atom cannot do so.
        val ends = mutableListOf<Int>()
        widths.forEachFrom(0, availableWidth = 10f) { end, minimum, _ ->
            ends += end
            if (end == 4) assertEquals(28f, minimum)
        }
        assertEquals(listOf(1, 2, 3, 4), ends)
    }

    @Test
    fun fittingFormulaRetainsAnEarlierZeroCostRelationBreak() {
        // The second fragment backs up to x=7. Both the single line and the two exact-fit
        // lines have zero cost. The original ascending end scan picks the relation break.
        val fragments = listOf(
            fragment(0, 10f, MathAtomClass.Ordinary),
            fragment(1, 3f, MathAtomClass.Relation).copy(leadingKernPx = -3f),
        )
        val result = resolveResponsiveDisplayBreak(
            fragments, lineMetrics, maxWidthPx = 10f, defaultContinuationIndentPx = 0f,
            resourceLimits = MathResourceLimits.Default,
        )
        assertEquals(listOf(0, 1), result.layout.lines.map { it.fragments.first().fragmentIndex })
        assertEquals(7f, result.resolvedIndentPx)
        assertEquals(MathBreakKind.RelationLeading, result.layout.lines.last().breakKind)
    }

    @Test
    fun wideViewportNeedsOnlyLinearWorkAndPreservesAnchorEvidence() {
        val items = List(1024) { fragment(it, 10f, if (it == 0) MathAtomClass.Ordinary else MathAtomClass.Relation) }
        val fragments = CountingFragments(items)
        val result = resolveResponsiveDisplayBreak(
            fragments, lineMetrics, maxWidthPx = 12_000f, defaultContinuationIndentPx = 20f,
            resourceLimits = MathResourceLimits.Default,
        )
        assertEquals(items.size, result.layout.lines.single().fragments.size)
        assertEquals(ResponsiveContinuationIndentTier.SemanticOperatorAnchor, result.indentTier)
        assertEquals(10f, result.resolvedIndentPx)
        assertEquals(11_990f, result.maximumCommonFeasibleIndentPx)
        assertTrue(fragments.reads < 16 * items.size, "unexpected fragment reads: ${fragments.reads}")
    }

    @Test
    fun aDistantOverwideTailDoesNotForceScanningEverySuffix() {
        val items = List(1024) { fragment(it, if (it == 1023) 900f else 10f, MathAtomClass.Binary) }
        val fragments = CountingFragments(items)
        val result = resolveResponsiveDisplayBreak(
            fragments, lineMetrics, maxWidthPx = 260f, defaultContinuationIndentPx = 0f,
            resourceLimits = MathResourceLimits.Default,
        )
        assertEquals(items.size, result.layout.lines.sumOf { it.fragments.size })
        assertEquals(1, result.layout.lines.count { it.unbreakableOverflow })
        assertTrue(result.layout.lines.last().unbreakableOverflow)
        assertTrue(fragments.reads < 160 * items.size, "unexpected fragment reads: ${fragments.reads}")
    }

    @Test
    fun narrowViewportDoesNotScanAllSuffixesOfADenseFormula() {
        val items = List(1024) { fragment(it, 10f, MathAtomClass.Binary) }
        val fragments = CountingFragments(items)
        val result = resolveResponsiveDisplayBreak(
            fragments, lineMetrics, maxWidthPx = 260f, defaultContinuationIndentPx = 0f,
            resourceLimits = MathResourceLimits.Default,
        )
        assertEquals(items.size, result.layout.lines.sumOf { it.fragments.size })
        assertTrue(result.layout.lines.none { it.unbreakableOverflow })
        // One row sees at most 26 fitting fragments and the first overflow. Allow ample
        // headroom for boundary discovery, the segment pass, anchor calculation and replay.
        assertTrue(fragments.reads < 64 * items.size, "unexpected fragment reads: ${fragments.reads}")
    }

    @Test
    fun aShrinkableDenseFormulaWithNoZeroCostContinuationNeedsOnlyLinearWork() {
        val glue = MathGlueAdjustment(
            MathGlueKind.Thin, 2f, 0f, 2f, 2f, 0f, MathAdjustmentPriority.Relation,
        )
        val items = List(1024) { index ->
            val atom = if (index == 0) MathAtomClass.Ordinary else MathAtomClass.Relation
            fragment(index, 10f, atom).copy(trailingGlue = glue)
        }
        val fragments = CountingFragments(items)
        val result = resolveResponsiveDisplayBreak(
            fragments, lineMetrics, maxWidthPx = 11_000f, defaultContinuationIndentPx = 20f,
            resourceLimits = MathResourceLimits.Default,
        )
        val line = result.layout.lines.single()
        assertEquals(items.size, line.fragments.size)
        assertTrue(line.fragments.first().resolvedTrailingAdvancePx < glue.naturalPx)
        // The natural prefix fills the viewport at many free relation breaks, but
        // even the longest remaining suffix leaves positive raggedness.
        assertTrue(fragments.reads < 20 * items.size, "unexpected fragment reads: ${fragments.reads}")
    }

    @Test
    fun anEmptyFormulaKeepsNoLinesAndNoAnchor() {
        val result = resolveResponsiveDisplayBreak(
            emptyList(), lineMetrics, maxWidthPx = 10f, defaultContinuationIndentPx = 20f,
            resourceLimits = MathResourceLimits.Default,
        )
        assertTrue(result.layout.lines.isEmpty())
        assertEquals(ResponsiveContinuationIndentTier.None, result.indentTier)
        assertTrue(result.continuationFenceDepths.isEmpty())
    }

    private class CountingFragments(private val items: List<MathInlineFragment>) : AbstractList<MathInlineFragment>() {
        var reads = 0
            private set
        override val size get() = items.size

        override fun get(index: Int): MathInlineFragment {
            reads++
            return items[index]
        }
    }

    private fun fragment(
        index: Int,
        width: Float,
        atomClass: MathAtomClass,
        punctuationBreakAfter: Boolean = false,
    ): MathInlineFragment = MathInlineFragment(
        index = index,
        sourceRange = SourceRange(index, index + 1),
        atomClass = atomClass,
        box = MathBox(
            width = width,
            ascent = 8f,
            descent = 2f,
            inkBounds = MathRect(0f, -8f, width, 2f),
            glyphs = emptyList(),
            rules = emptyList(),
            range = SourceRange(index, index + 1),
        ),
        leadingKernPx = 0f,
        trailingItalicCorrectionPx = 0f,
        trailingGlue = MathGlueAdjustment.Zero,
        breakAfter = if (punctuationBreakAfter) {
            MathBreakOpportunity(
                afterFragmentIndex = index,
                sourceOffset = index + 1,
                kind = MathBreakKind.PunctuationTrailing,
                discardedTrailingGlue = MathGlueAdjustment.Zero,
                priority = MathAdjustmentPriority.Punctuation,
            )
        } else {
            null
        },
    )

    private val lineMetrics = MathFormulaLineMetrics(
        fontAscentPx = 8f,
        fontDescentPx = 2f,
        fontLineGapPx = 0f,
        mathLeadingPx = 0f,
        inkAscentPx = 8f,
        inkDescentPx = 2f,
        logicalAscentPx = 8f,
        logicalDescentPx = 2f,
    )
}
