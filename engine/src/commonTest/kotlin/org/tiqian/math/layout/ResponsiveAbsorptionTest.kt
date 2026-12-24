package org.tiqian.math.layout

import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.SourceRange
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResponsiveAbsorptionTest {
    @Test
    fun uniformlyOverwideSegmentsCanBeJoinedInLinearReads() {
        for ((width, viewport) in listOf(30f to 9f, 1_000f to 110f)) {
            val items = List(641) { fragment(it, width) }
            val counted = object : AbstractList<MathInlineFragment>() {
                var reads = 0
                override val size get() = items.size
                override fun get(index: Int): MathInlineFragment {
                    reads++
                    return items[index]
                }
            }
            val lines = select(counted, viewport)
            assertEquals(listOf(ResponsiveSelectedLine(items.indices, null)), lines)
            // A suffix walk per start visits over 200,000 fragments even before replay.
            assertTrue(counted.reads < 16 * items.size, "width=$width reads=${counted.reads}")
        }
    }

    @Test
    fun discardedGlueCanPayForSplittingAndAnExactTieKeepsTheEarlierEnd() {
        fun ranges(glue: Float, count: Int = 2) = select(
            List(count) { fragment(it, 30f, minimumGlue = if (it == count - 1) 0f else glue) },
            viewport = 10f,
        ).map { it.range }

        // A relation break is free. Two 30px lines cost 2 * 1,020,000, exactly
        // the cost of one 1050px line with 990px of internal glue at this viewport.
        assertEquals(listOf(0..1), ranges(989f))
        assertEquals(listOf(0..0, 1..1), ranges(990f))
        assertEquals(listOf(0..0, 1..1), ranges(991f))
        assertEquals(listOf(0..0, 1..1, 2..2), ranges(10_000f, count = 3))
    }

    @Test
    fun selectionMatchesTheFullSearchForOverhangsFractionalStepsAndReversals() {
        val random = Random(6823)
        val viewports = listOf(0.5f, 9f, 10.1f, 31.25f, 110f)
        repeat(200) { trial ->
            val viewport = viewports[trial % viewports.size]
            val count = random.nextInt(3, 18)
            val reverseAt = if (trial % 4 == 0) random.nextInt(1, count) else -1
            val items = List(count) { index ->
                val width = when (trial % 3) {
                    0 -> viewport + random.nextInt(1, 500) / 10f
                    1 -> random.nextInt(0, 10) / 3f
                    else -> random.nextInt(0, 65_001) / 7f
                }
                val overhang = if (trial % 3 == 1) viewport else 0f
                val glue = when (random.nextInt(8)) {
                    0 -> viewport * 99f
                    1 -> viewport * 120f
                    else -> random.nextInt(0, 20) / 10f
                }
                fragment(
                    index, width,
                    minimumGlue = glue,
                    naturalGlue = glue + random.nextInt(0, 10) / 3f,
                    ink = MathRect(
                        -overhang - random.nextInt(0, 30) / 7f, -8f,
                        width + random.nextInt(0, 30) / 7f, 2f,
                    ),
                ).copy(
                    atomClass = when {
                        index == 1 -> MathAtomClass.Relation
                        random.nextInt(3) == 0 -> MathAtomClass.Ordinary
                        random.nextBoolean() -> MathAtomClass.Binary
                        else -> MathAtomClass.Relation
                    },
                    leadingKernPx = if (index == reverseAt) -2f * viewport else random.nextInt(0, 20) / 10f,
                    trailingItalicCorrectionPx = random.nextInt(0, 9) / 7f,
                )
            }
            assertMatchesSearch(items, viewport, "trial=$trial")
        }
        // At this scale accumulated rounding can erode the cost of one extra break.
        assertMatchesSearch(List(641) { fragment(it, 65_000f) }, 9f, "large advances")
    }

    private fun assertMatchesSearch(items: List<MathInlineFragment>, viewport: Float, label: String) {
        val boundaries = responsiveBoundaries(items)
        val widths = ResponsiveRangeWidths(items, boundaries, viewport)
        val reference = ResponsiveLineSearch(items, boundaries, widths, viewport).selectAt(0f).lines()
        assertEquals(reference, select(items, viewport), label)
    }

    private fun select(items: List<MathInlineFragment>, viewport: Float) = selectResponsiveLines(
        items, responsiveBoundaries(items), viewport,
        requestedAnchorWithinBlock = null, defaultContinuationIndentPx = 0f,
    ).lines

    private fun fragment(
        index: Int,
        width: Float,
        minimumGlue: Float = 0f,
        naturalGlue: Float = minimumGlue,
        ink: MathRect = MathRect(0f, -8f, width, 2f),
    ): MathInlineFragment {
        val range = SourceRange(index, index + 1)
        return MathInlineFragment(
            index, range, MathAtomClass.Relation,
            MathBox(width, 8f, 2f, ink, emptyList(), emptyList(), range),
            leadingKernPx = 0f,
            trailingItalicCorrectionPx = 0f,
            trailingGlue = MathGlueAdjustment.Zero.copy(
                minimumPx = minimumGlue, naturalPx = naturalGlue, maximumPx = naturalGlue,
                shrinkPx = naturalGlue - minimumGlue,
            ),
            breakAfter = null,
        )
    }
}
