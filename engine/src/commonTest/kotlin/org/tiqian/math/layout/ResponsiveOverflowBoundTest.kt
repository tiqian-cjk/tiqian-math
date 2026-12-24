package org.tiqian.math.layout

import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResponsiveOverflowBoundTest {
    @Test
    fun veryWideTailDoesNotForceEveryStartToScanTheWholeSuffix() {
        val items = List(1024) { fragment(it, if (it == 1023) 65_000f else 10f) }
        val fragments = object : AbstractList<MathInlineFragment>() {
            var reads = 0
            override val size get() = items.size
            override fun get(index: Int): MathInlineFragment {
                reads++
                return items[index]
            }
        }
        val plan = selectResponsiveLines(
            fragments, responsiveBoundaries(fragments), maxWidthPx = 260f,
            requestedAnchorWithinBlock = null, defaultContinuationIndentPx = 0f,
        )
        assertEquals(1023..1023, plan.lines.last().range)
        assertEquals(items.indices.toList(), plan.lines.flatMap { it.range })
        // Only 26 of the small fragments fit. A bound using just the prefix ink would
        // visit all 524,800 candidates because every suffix has to pay for the huge tail.
        assertTrue(fragments.reads < 64 * items.size, "unexpected fragment reads: ${fragments.reads}")
    }

    @Test
    fun invisibleAdvancesCanStopAtOverflowOnlyWhenTheyCannotShrink() {
        val items = List(128) { index ->
            val item = fragment(index, 6f)
            item.copy(box = item.box.copy(inkBounds = MathRect(0f, 0f, 0f, 0f)))
        }
        assertEquals(listOf(1, 2), candidates(items, Float.POSITIVE_INFINITY).keys.toList())
        val retracting = items.take(2) + items[2].copy(leadingKernPx = -9f)
        assertEquals(9f, candidates(retracting, Float.POSITIVE_INFINITY)[3])
    }

    @Test
    fun laterIndentSearchKeepsTheEarlierWinningPathAvailable() {
        val items = List(8) { fragment(it, 5f) }
        val boundaries = responsiveBoundaries(items)
        val widths = ResponsiveRangeWidths(items, boundaries, maxWidthPx = 20f)
        val search = ResponsiveLineSearch(items, boundaries, widths, maxWidthPx = 20f)
        val unindented = search.selectAt(0f)
        val deep = search.selectAt(18f)
        assertTrue(deep.hasIndentInducedOverflow)
        assertEquals(listOf(0..3, 4..7), unindented.lines().map { it.range })
        assertEquals(unindented.lines(), search.selectAt(0f).lines())
    }

    @Test
    fun negativeStepsKeepAnAbsorbingEndReachable() {
        val first = fragment(0, 6f)
        val second = fragment(1, 6f)
        val tail = fragment(2, 100f)
        val glue = MathGlueAdjustment.Zero.copy(minimumPx = -10f, naturalPx = -10f, maximumPx = -10f)
        val cases = listOf(
            listOf(first, second, tail.copy(leadingKernPx = -10f)),
            listOf(first, second.copy(trailingGlue = glue), tail),
            listOf(first, second, fragment(2, 1f).copy(trailingItalicCorrectionPx = -11f), fragment(3, 100f)),
        )
        for (fragments in cases) {
            // At x=12 the ink already overflows, but the tail starts at x=2.
            // Adding its advance to 12 would incorrectly prune the 102px candidate.
            assertEquals(102f, candidates(fragments, cutoff = 105f)[fragments.size])
        }
    }

    @Test
    fun earlierOverwideSegmentMayCostLessThanTheTail() {
        val fragments = listOf(fragment(0, 6f), fragment(1, 6f), fragment(2, 20f), fragment(3, 100f))
        assertEquals(32f, candidates(fragments, cutoff = 33f)[3])
    }

    @Test
    fun leftOverhangIsNotAnAdditiveAdvance() {
        val tail = fragment(2, 15f)
        val overhang = tail.copy(box = tail.box.copy(inkBounds = MathRect(-8f, -8f, 15f, 2f)))
        val fragments = listOf(fragment(0, 6f), fragment(1, 6f), overhang)
        // The isolated tail measures 23px, but its left overhang lies inside the prefix.
        assertEquals(27f, candidates(fragments, cutoff = 28f)[3])
    }

    @Test
    fun roundingAnIsolatedSegmentCanOverstateTheJoinedWidth() {
        val fragments = listOf(
            fragment(0, 6f), fragment(1, 6f), fragment(2, 10.1f),
            fragment(3, 1.3f).copy(atomClass = MathAtomClass.Ordinary),
        )
        // In single precision, 12 + (10.1 + 1.3) rounds one ULP above (12 + 10.1) + 1.3.
        val expectedBits = 23.4f.toRawBits()
        val cutoff = Float.fromBits(expectedBits + 1)
        assertEquals(expectedBits, candidates(fragments, cutoff)[3]?.toRawBits())
    }

    private fun candidates(fragments: List<MathInlineFragment>, cutoff: Float): Map<Int, Float> {
        val widths = ResponsiveRangeWidths(fragments, responsiveBoundaries(fragments), maxWidthPx = 10f)
        return buildMap {
            widths.forEachFrom(0, availableWidth = 10f, canSkipOverflow = { it >= cutoff }) { end, minimum, _ ->
                put(end, minimum)
            }
        }
    }

    private fun fragment(index: Int, width: Float): MathInlineFragment {
        val range = SourceRange(index, index + 1)
        return MathInlineFragment(
            index, range, MathAtomClass.Binary,
            MathBox(width, 8f, 2f, MathRect(0f, -8f, width, 2f), emptyList(), emptyList(), range),
            leadingKernPx = 0f,
            trailingItalicCorrectionPx = 0f,
            trailingGlue = MathGlueAdjustment.Zero,
            breakAfter = null,
        )
    }
}
