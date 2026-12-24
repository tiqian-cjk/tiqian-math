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
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathLineAdjustmentMode
import org.tiqian.math.core.MathMode
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InlineLineBreakTest {
    @Test
    fun everyFragmentIsProbedAtMostTwiceEvenWithDenseBreaks() {
        val items = List(1024) { fragment(it, breakAfter = true) }
        for (width in listOf(1f, 50f, 20_000f)) {
            val reads = IntArray(items.size)
            val counted = object : AbstractList<MathInlineFragment>() {
                override val size get() = items.size
                override fun get(index: Int): MathInlineFragment {
                    reads[index]++
                    return items[index]
                }
            }
            val ranges = inlineLineRanges(counted, width)
            assertEquals(items.indices.toList(), ranges.flatMap { it.toList() })
            assertTrue(reads.all { it in 1..2 })
        }
    }

    @Test
    fun incrementalProbesMatchGreedyRemeasurementAtSegmentBoundaries() {
        val random = Random(153)
        repeat(100) {
            val items = List(35) { index ->
                val width = random.nextFloat() * 20f
                val ink = if (random.nextBoolean()) MathRect(0f, 0f, 0f, 0f)
                    else MathRect(-3f, -8f, width + 4f, 2f)
                val item = fragment(index, breakAfter = random.nextBoolean())
                item.copy(
                    box = item.box.copy(width = width, inkBounds = ink),
                    leadingKernPx = random.nextFloat() * 10f - 6f,
                    trailingItalicCorrectionPx = random.nextFloat(),
                )
            }
            val width = random.nextFloat() * 200f + 1f
            // Rebuild the entire candidate at each legal break, as a reference for the scan.
            val expected = mutableListOf<IntRange>()
            var start = 0
            var previous = -1
            for (end in items.indices) {
                if (items[end].breakAfter == null && end != items.lastIndex) continue
                val range = start..end
                val glue = internalGlue(items, range) { it.minimumPx }
                if (previous >= start && geometry(items, range, glue).visualWidth > width + GEOMETRY_EPSILON_PX) {
                    expected += start..previous
                    start = previous + 1
                }
                previous = end
            }
            expected += start..items.lastIndex
            assertEquals(expected, inlineLineRanges(items, width))
        }
    }

    @Test
    fun inlineReplayUsesFreshOriginsAndDiscardsEveryTerminalGlue() {
        val items = List(6) { index ->
            val item = fragment(index, breakAfter = index % 2 == 1)
            if (index == 2) item.copy(leadingKernPx = -2f) else item
        }
        val layout = MathLayoutResult(
            source = "abcdef",
            mode = MathMode.Inline,
            initialStyle = MathStyle.Text,
            box = items.first().box,
            fragments = items,
            breakOpportunities = items.mapNotNull { it.breakAfter },
            diagnostics = emptyList(),
            lineMetrics = MathFormulaLineMetrics(8f, 2f, 0f, 0f, 8f, 2f, 8f, 2f),
            decisions = emptyList(),
            debugDumpRenderer = { "" },
            fontSizePx = 20f,
            resourceLimits = MathResourceLimits.Default,
        )
        val broken = layout.breakIntoLines(25f, MathLineAdjustmentMode.Justify)
        assertEquals(25f, broken.width)
        assertEquals(30f, broken.height)
        assertEquals(listOf(8f, 18f, 28f), broken.lines.map { it.baselineFromTop })
        assertEquals(listOf(0f, -2f, 0f), broken.lines.map { it.fragments.first().x })
        assertEquals(listOf(5f, 5f, 4f), broken.lines.map { it.fragments.first().resolvedTrailingAdvancePx })
        assertTrue(broken.lines.all { it.fragments.last().resolvedTrailingAdvancePx == 0f })
        assertEquals(items.indices.toList(), broken.lines.flatMap { line -> line.fragments.map { it.fragmentIndex } })
    }

    @Test
    fun glueIsRedistributedInPriorityOrderAndNeverAppliedToTheFinalFragment() {
        val items = listOf(
            fragment(0, glue = glue(3f, 5f)),
            fragment(1, glue = glue(0f, 9f)),
            fragment(2, glue = glue(0f, 9f, MathAdjustmentPriority.BinaryOperator)),
            fragment(3),
        )
        // Natural width is 52. The first glue exhausts its capacity before the second.
        fun advances(width: Float) = adjustedLineGeometry(items, items.indices, width, stretch = true)
            .placements.map { it.resolvedTrailingAdvancePx }

        assertEquals(listOf(3f, 1f, 4f, 0f), advances(48f))
        assertEquals(listOf(3f, 0f, 2f, 0f), advances(45f))
        assertEquals(listOf(5f, 7f, 4f, 0f), advances(56f))
        assertEquals(listOf(5f, 9f, 6f, 0f), advances(60f))
    }

    private fun glue(
        minimum: Float,
        maximum: Float,
        priority: MathAdjustmentPriority = MathAdjustmentPriority.Relation,
    ) = MathGlueAdjustment(MathGlueKind.Thick, 4f, minimum, maximum, 4f - minimum, maximum - 4f, priority)

    private fun fragment(
        index: Int,
        breakAfter: Boolean = false,
        glue: MathGlueAdjustment = glue(2f, 6f),
    ): MathInlineFragment {
        val range = SourceRange(index, index + 1)
        return MathInlineFragment(
            index, range, MathAtomClass.Binary,
            MathBox(10f, 8f, 2f, MathRect(0f, -8f, 10f, 2f), emptyList(), emptyList(), range),
            leadingKernPx = 0f,
            trailingItalicCorrectionPx = 0f,
            trailingGlue = glue,
            breakAfter = if (breakAfter) MathBreakOpportunity(
                index, index + 1, MathBreakKind.BinaryOperatorTrailing, glue, glue.priority,
            ) else null,
        )
    }
}
