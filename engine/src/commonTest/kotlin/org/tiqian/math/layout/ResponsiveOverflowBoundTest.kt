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
    fun narrowIndentRejectionDoesNotWalkEverySuffixAtTheTwoLosingIndents() {
        val items = List(650) { fragment(it, 15f) }
        val counted = object : AbstractList<MathInlineFragment>() {
            var reads = 0
            override val size get() = items.size
            override fun get(index: Int): MathInlineFragment {
                reads++
                return items[index]
            }
        }
        val boundaries = responsiveBoundaries(counted)
        val widths = ResponsiveRangeWidths(counted, boundaries, 20f)
        assertTrue(widths.everyFirstBreakOverflows(8f))
        assertTrue(widths.everyFirstBreakOverflows(18f))
        assertEquals(false, widths.everyFirstBreakOverflows(5f))
        counted.reads = 0
        val plan = selectResponsiveLines(counted, boundaries, 20f, 8f, 18f, widths)
        assertEquals(ResponsiveContinuationIndentTier.MaximumCommonFeasibleIndent, plan.indentTier)
        assertEquals(5f, plan.resolvedIndentPx)
        assertEquals(items.size, plan.selection.lineCount)
        assertTrue(counted.reads < 3 * items.size, "unexpected fragment reads: ${counted.reads}")
        assertEquals(ResponsiveLineSearch(widths).selectAt(5f).lines(), plan.lines)
    }

    @Test
    fun anyFeasibleFirstContinuationKeepsItsFullCostSearch() {
        val items = List(8) { fragment(it, 15f) }
        fun forced(source: List<MathInlineFragment>, width: Float, indent: Float): Boolean =
            ResponsiveRangeWidths(source, responsiveBoundaries(source), width).everyFirstBreakOverflows(indent)

        assertEquals(false, forced(items, 120f, 116f)) // The first line can reach the end.
        assertEquals(false, forced(items, 14f, 10f)) // The operator is inherently too wide.
        val alternatives = items.toMutableList()
        alternatives[2] = fragment(2, 4f)
        assertEquals(false, forced(alternatives, 31f, 26f)) // Second break allows a short continuation.

        // A blank advance can be cancelled before a later end, even after the pen exceeds the viewport.
        val empty = MathRect(0f, 0f, 0f, 0f)
        val signed = items.toMutableList()
        signed[1] = signed[1].copy(box = signed[1].box.copy(inkBounds = empty))
        signed[2] = fragment(2, 4f).copy(leadingKernPx = -15f, box = fragment(2, 4f).box.copy(inkBounds = empty))
        assertEquals(false, forced(signed, 20f, 12f))
    }

    @Test
    fun everySkippedIndentWouldHaveFailedTheOrdinarySearch() {
        val random = kotlin.random.Random(79243)
        var skipped = 0
        repeat(300) { trial ->
            val items = List(random.nextInt(2, 24)) { index ->
                val width = if (trial % 4 == 0) 10f else 2f + random.nextFloat() * 16f
                fragment(index, width).copy(
                    leadingKernPx = if (trial % 3 == 0 && index > 0) -random.nextFloat() else 0f,
                    atomClass = if (trial % 5 == 0 && index % 3 == 1) MathAtomClass.Ordinary else MathAtomClass.Binary,
                )
            }
            val target = if (trial % 4 == 0) 15f else 10f + random.nextFloat() * 25f
            val edges = responsiveBoundaries(items)
            if (edges.size == 2) return@repeat
            val widths = ResponsiveRangeWidths(items, edges, target)
            val search = ResponsiveLineSearch(widths)
            val edge = (target + GEOMETRY_EPSILON_PX - widths.segmentMinimum(1)).coerceAtLeast(1f)
            for (indent in listOf(target, target / 2f, edge, Float.fromBits(edge.toRawBits() + 1))) {
                if (widths.everyFirstBreakOverflows(indent)) {
                    skipped++
                    assertTrue(search.selectAt(indent).hasIndentInducedOverflow, "trial=$trial indent=$indent")
                }
            }
        }
        assertTrue(skipped > 100)
    }

    @Test
    fun longIndivisibleTailOfSmallStepsDoesNotRequireAScanForEachStart() {
        val prefix = 26 * 32
        val tail = 2048
        val items = List(prefix + tail) { index ->
            val item = fragment(index, 10f)
            if (index <= prefix) item else item.copy(atomClass = MathAtomClass.Ordinary)
        }
        val counted = object : AbstractList<MathInlineFragment>() {
            var reads = 0
            override val size get() = items.size
            override fun get(index: Int): MathInlineFragment {
                reads++
                return items[index]
            }
        }
        val plan = selectResponsiveLines(
            counted, responsiveBoundaries(counted), maxWidthPx = 260f,
            requestedAnchorWithinBlock = null, defaultContinuationIndentPx = 0f,
        )
        assertEquals(prefix..items.lastIndex, plan.lines.last().range)
        assertEquals(items.indices.toList(), plan.lines.flatMap { it.range })
        // Only the starts within one viewport of the tail should need to enter it.
        assertTrue(counted.reads < 64 * items.size, "unexpected fragment reads: ${counted.reads}")
    }

    @Test
    fun shiftedProbePreservesRoundingAndDropsTheTerminalGlue() {
        val prefix = fragment(0, 10f)
        val overhang = prefix.copy(box = prefix.box.copy(inkBounds = MathRect(0f, -8f, 11f, 2f)))
        val terminal = MathGlueAdjustment.Zero.copy(naturalPx = 50f, minimumPx = 50f, maximumPx = 50f)
        val fragments = listOf(
            overhang, fragment(1, 10.1f),
            fragment(2, 1.3f).copy(atomClass = MathAtomClass.Ordinary, trailingGlue = terminal),
        )
        val expected = candidates(fragments, Float.POSITIVE_INFINITY).getValue(2)
        val cutoff = Float.fromBits(expected.toRawBits() + 1)
        assertEquals(expected, candidates(fragments, cutoff).getValue(2))
    }

    @Test
    fun aTinyStepAfterAHugePenMustNotBeSummedInIsolation() {
        // A 1px step disappears after 2^24 in single precision. Keep JS and JVM
        // accumulation in their respective native order all the way to the boundary.
        val width = 16_777_216f
        val prefix = fragment(0, width)
        val fragments = listOf(
            prefix.copy(box = prefix.box.copy(inkBounds = MathRect(0f, -8f, width + 2f, 2f))),
            fragment(1, width + 2f),
        ) + List(16) { fragment(it + 2, 1f).copy(atomClass = MathAtomClass.Ordinary) }
        val widths = ResponsiveRangeWidths(fragments, responsiveBoundaries(fragments), width)
        var expected = 0f
        widths.forEachFrom(0, Float.POSITIVE_INFINITY) { _, minimum, _ -> expected = minimum }
        val cutoff = Float.fromBits(expected.toRawBits() + 1)
        var lastEnd = 0
        widths.forEachFrom(0, width, canSkipOverflow = { it >= cutoff }) { end, _, _ -> lastEnd = end }
        assertEquals(2, lastEnd)
    }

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
        val search = ResponsiveLineSearch(widths)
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
