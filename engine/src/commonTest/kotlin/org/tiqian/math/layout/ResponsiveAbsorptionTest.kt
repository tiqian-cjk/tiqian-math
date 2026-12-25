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
    fun theFirstLineDoesNotScanAnAlreadyPricedOverflowRunAgain() {
        for (closing in listOf(false, true)) {
            val items = List(470) { i ->
                fragment(i, if (i == 0 || (closing && i == 469)) 5f else 17f)
            }
            val counted = CountingFragments(items)
            val widths = ResponsiveRangeWidths(counted, responsiveBoundaries(items), 10f)
            val run = checkNotNull(widths.overflowRun())
            assertEquals(1, run.start)
            assertTrue(run.cheaperThanSplitting(10f))
            val merged = ResponsiveLineSearch(widths, run)
            val full = ResponsiveLineSearch(widths)
            for (indent in listOf(0f, 14f, 4f)) {
                val reference = full.selectAt(indent)
                counted.reads = 0
                val chosen = merged.selectAt(indent)
                assertEquals(reference.lines(), chosen.lines())
                assertEquals(reference.hasIndentInducedOverflow, chosen.hasIndentInducedOverflow)
                assertEquals(reference.hasInherentOperatorOverflow, chosen.hasInherentOperatorOverflow)
                assertTrue(counted.reads <= items.size, "second pass over the first line: ${counted.reads}")
            }
        }
    }

    @Test
    fun anEarlierFreeBreakWinsAnExactTieWithTheWholeRun() {
        val first = fragment(0, 0f, ink = MathRect(0f, -8f, 10f, 2f))
        val items = listOf(first, fragment(1, 30f), fragment(2, 30f))
        assertMatchesSearch(items, 10f, "zero advance and full ink")
        assertEquals(listOf(0..0, 1..2), select(items, 10f).map { it.range })
    }

    @Test
    fun aCancelledAdvanceDoesNotDisqualifyAnIndependentLaterRun() {
        val empty = MathRect(0f, 0f, 0f, 0f)
        val items = listOf(
            fragment(0, 20f, ink = empty),
            fragment(1, 1e30f, ink = empty).copy(leadingKernPx = -1e30f),
            fragment(2, 20f, ink = empty),
            fragment(3, 3f).copy(leadingKernPx = -1f),
            fragment(4, 15f),
        )
        val widths = ResponsiveRangeWidths(items, responsiveBoundaries(items), 10f)
        assertEquals(2, widths.overflowRun()?.start)
        assertMatchesSearch(items, 10f, "independent later run")
    }

    @Test
    fun signedGapsRequireEachOverflowToPersistUntilTheNextOne() {
        val items = List(631) { index ->
            val wide = index % 3 == 0
            fragment(index, if (wide) 14f else 4f).copy(leadingKernPx = -1f)
        }
        val counted = CountingFragments(items)
        assertEquals(listOf(0..630), select(counted, 10f).map { it.range })
        assertTrue(counted.reads < 14 * items.size, "unexpected fragment reads: ${counted.reads}")
        assertMatchesSearch(items, 10f, "signed gaps with ink")

        val blank = MathRect(0f, 0f, 0f, 0f)
        val retractable = listOf(
            fragment(0, 20f, ink = blank),
            fragment(1, 1e30f, ink = blank).copy(leadingKernPx = -1e30f),
            fragment(2, 15f),
        )
        val widths = ResponsiveRangeWidths(retractable, responsiveBoundaries(retractable), 10f)
        assertEquals(null, widths.overflowRun())
        assertMatchesSearch(retractable, 10f, "retractable logical overflow")
    }

    @Test
    fun gapMeasureConsidersAllRemovableSubrangesWithSignedSteps() {
        val gap = OverflowGapMeasure(0)
        gap.append(0, 100f, 1f, true)
        gap.append(1, 75f, 40f, false) // Discarding this glue saves more than removing the entire gap.
        gap.append(2, 110f, 2f, false)
        gap.append(3, 120f, 20f, true)
        gap.append(4, 200f, 0f, true)
        assertEquals(40.0, gap.widestGap)
    }

    @Test
    fun interleavedSignedGapsMatchTheFullSearchAcrossRoundingBoundaries() {
        val random = Random(22073)
        repeat(240) { trial ->
            val viewport = listOf(0.25f, 5.5f, 91f, 1_000f)[trial % 4]
            val count = random.nextInt(5, 40)
            val near = Float.fromBits((98.75f * viewport).toRawBits() + trial % 9 - 4)
            val items = List(count) { i ->
                val wide = i % 3 == 0
                val glue = if (wide && trial % 4 == 0) near else viewport * random.nextFloat()
                val width = if (wide) viewport * 2f else viewport * 0.5f
                fragment(i, width, glue).copy(
                    leadingKernPx = -viewport * random.nextFloat() / 4f,
                    atomClass = if (i % 2 == 0) MathAtomClass.Binary else MathAtomClass.Relation,
                )
            }
            assertMatchesSearch(items, viewport, "signed gap trial=$trial")
        }
    }

    @Test
    fun expensiveContinuationsAreSharedByAllSplitsOfTheOverflowRun() {
        val items = List(701) { index ->
            fragment(index, if (index % 3 == 0) 30f else 5f)
        }
        val boundaries = responsiveBoundaries(items)
        val widths = ResponsiveRangeWidths(items, boundaries, 10f)
        val run = checkNotNull(widths.overflowRun())
        assertTrue(run.cheaperThanSplitting(10f, continuationCost = 1_000_000f))
        val counted = CountingFragments(items)
        val plan = selectResponsiveLines(counted, boundaries, 10f, 8f, 12f)
        assertEquals(ResponsiveContinuationIndentTier.MaximumCommonFeasibleIndent, plan.indentTier)
        assertEquals(5f, plan.resolvedIndentPx)
        assertEquals(ResponsiveLineSearch(widths).selectAt(5f).lines(), plan.lines)
        assertTrue(counted.reads < 14 * items.size, "unexpected fragment reads: ${counted.reads}")
    }

    @Test
    fun commonTailCostCannotJustifyAnOtherwiseLosingMerge() {
        val random = Random(53441)
        repeat(200) { trial ->
            val viewport = 1f + random.nextFloat() * 50f
            val count = random.nextInt(2, 42)
            val gap = Float.fromBits((99f * viewport).toRawBits() + trial % 7 - 3)
            val items = List(count + 3) { i ->
                val wide = i < count
                fragment(i, if (wide) viewport * 2f else viewport * 0.75f, if (wide && i % 3 == 0) gap else 0f)
            }
            val boundaries = responsiveBoundaries(items)
            val widths = ResponsiveRangeWidths(items, boundaries, viewport)
            val run = checkNotNull(widths.overflowRun())
            val full = ResponsiveLineSearch(widths)
            val bounded = ResponsiveLineSearch(widths, run = run)
            for (indent in listOf(viewport, viewport / 2f, 0f)) {
                assertEquals(full.selectAt(indent).lines(), bounded.selectAt(indent).lines(), "trial=$trial")
            }
        }
    }

    @Test
    fun fittingGapsBetweenInevitableOverflowsNeedOnlyALinearScan() {
        for (length in listOf(891, 892, 894)) {
            val items = List(length) { index ->
                fragment(index, if (index % 4 == 1) 30f else 3f)
            }
            val counted = CountingFragments(items)
            val actual = select(counted, 10f)
            assertTrue(counted.reads < 14 * items.size, "length=$length reads=${counted.reads}")
            val reference = ResponsiveLineSearch(
                ResponsiveRangeWidths(items, responsiveBoundaries(items), 10f),
            ).selectAt(0f).lines()
            assertEquals(reference, actual)
        }
    }

    @Test
    fun gapBoundIncludesDiscardedGlueAndStopsAtAHiddenLeftOverhang() {
        val items = listOf(
            fragment(0, 30f, minimumGlue = 10f),
            fragment(1, 3f, minimumGlue = 2f),
            fragment(2, 4f, minimumGlue = 1f),
            fragment(3, 30f),
        )
        fun run(source: List<MathInlineFragment>) =
            ResponsiveRangeWidths(source, responsiveBoundaries(source), 10f).overflowRun()
        val measured = checkNotNull(run(items))
        assertEquals(0, measured.start)
        assertEquals(80.0, measured.advance)
        assertEquals(20.0, measured.widestGap)
        assertTrue(measured.cheaperThanSplitting(10f))
        val hidden = items.toMutableList()
        hidden[1] = fragment(1, 3f, ink = MathRect(-11f, -5f, 3f, 2f))
        assertEquals(null, run(hidden))
        assertMatchesSearch(hidden, 10f, "intervening left overhang")
    }

    @Test
    fun anExpensiveGapStillAllowsTheOptimalSplit() {
        val items = listOf(fragment(0, 30f, minimumGlue = 1050f), fragment(1, 6f)) +
            List(65) { fragment(it + 2, 30f) }
        val run = checkNotNull(ResponsiveRangeWidths(items, responsiveBoundaries(items), 10f).overflowRun())
        assertEquals(0, run.start)
        assertEquals(1056.0, run.widestGap)
        assertEquals(false, run.cheaperThanSplitting(10f))
        assertMatchesSearch(items, 10f, "large gap before contiguous suffix")
    }

    @Test
    fun separatedOverflowsMatchTheUnprunedStartSetNearTiesAndAtLargeMagnitudes() {
        val random = Random(10149)
        repeat(320) { trial ->
            val viewport = listOf(0.125f, 6f, 17.25f, 19f, 65_000f)[trial % 5]
            val gap = Float.fromBits((viewport * 98.75f).toRawBits() + trial % 5 - 2)
            val count = random.nextInt(3, 43)
            val period = random.nextInt(2, 8)
            val items = List(count) { index ->
                val wide = index % period == 0
                val width = when {
                    trial % 11 == 0 && index == 0 -> 16_777_216f
                    wide -> viewport * (1.1f + random.nextFloat())
                    else -> viewport * 0.25f
                }
                val glue = when {
                    trial % 3 == 0 && wide -> gap
                    trial % 3 == 1 -> viewport * random.nextFloat()
                    else -> 0f
                }
                fragment(index, width, glue).copy(
                    atomClass = if (index % 2 == 0) MathAtomClass.Relation else MathAtomClass.Binary,
                )
            }
            assertMatchesSearch(items, viewport, "gapped trial=$trial")
        }
    }

    @Test
    fun signedRetractionCanLeaveEveryRightInkEdgeOutsideTheViewport() {
        val items = List(900) { index ->
            when {
                index == 0 -> fragment(index, 5f)
                index % 2 == 1 -> fragment(index, 31f)
                else -> fragment(index, 0f).copy(leadingKernPx = -4f, atomClass = MathAtomClass.Ordinary)
            }
        }
        val counted = CountingFragments(items)
        val actual = select(counted, 28f)
        assertEquals(listOf(0..0, 1..items.lastIndex), actual.map { it.range })
        assertTrue(counted.reads < 12 * items.size, "unexpected fragment reads: ${counted.reads}")
        assertMatchesSearch(items, 28f, "right ink after negative kern")
        val overhangs = List(32) { index ->
            if (index == 0) fragment(index, 5f)
            else fragment(index, 27f, ink = MathRect(-5f, -8f, 27f, 2f))
        }
        assertEquals(null, ResponsiveRangeWidths(overhangs, responsiveBoundaries(overhangs), 28f).overflowRun())
        assertMatchesSearch(overhangs, 28f, "left overhang hidden by prefix")
    }

    @Test
    fun signedKernsInsideAnOverwideSuffixDoNotForceAPairwiseSearch() {
        val items = List(1024) { index ->
            if (index == 0) fragment(0, 5f)
            else if (index % 2 == 1) fragment(index, 33f)
            else fragment(index, 0f).copy(atomClass = MathAtomClass.Ordinary, leadingKernPx = -3f)
        }
        val counted = CountingFragments(items)
        val actual = select(counted, 10f)
        assertEquals(listOf(0..0, 1..items.lastIndex), actual.map { it.range })
        assertTrue(counted.reads < 12 * items.size, "unexpected fragment reads: ${counted.reads}")
        assertMatchesSearch(items, 10f, "signed suffix")
    }

    @Test
    fun aSignedRunCanStillEndBeforeAFittingClosingTerm() {
        val items = List(721) { index ->
            when (index) {
                0, 720 -> fragment(index, 5f)
                else -> fragment(index, 31f).copy(leadingKernPx = -1f)
            }
        }
        val counted = CountingFragments(items)
        val lines = select(counted, 10f)
        assertEquals(listOf(0..0, 1..719, 720..720), lines.map { it.range })
        assertTrue(counted.reads < 12 * items.size, "unexpected fragment reads: ${counted.reads}")
        assertMatchesSearch(items, 10f, "signed interior run")
    }

    @Test
    fun signedSegmentsThatCouldHideOverflowStillUseTheFullSearch() {
        val examples = listOf(
            // A negative entry pen can make a nominally oversized segment fit.
            listOf(fragment(0, 5f).copy(leadingKernPx = -30f), fragment(1, 30f), fragment(2, 30f)),
            // A later closing segment can bring the terminal pen back inside the viewport.
            listOf(
                fragment(0, 30f, ink = MathRect(0f, 0f, 0f, 0f)),
                fragment(1, 30f, ink = MathRect(0f, 0f, 0f, 0f)),
                fragment(2, 1e30f, ink = MathRect(0f, 0f, 0f, 0f)).copy(leadingKernPx = -1e30f),
            ),
        )
        for (items in examples) {
            val widths = ResponsiveRangeWidths(items, responsiveBoundaries(items), 10f)
            assertEquals(null, widths.overflowRun())
            assertMatchesSearch(items, 10f, "signed restart")
        }
    }

    @Test
    fun penMagnitudeBoundIncludesIntermediateSumsBeforeCancellation() {
        val items = List(20) { index ->
            if (index % 2 == 0) fragment(index, 1_000_000f, ink = MathRect(0f, 0f, 0f, 0f))
            else fragment(index, 30f).copy(atomClass = MathAtomClass.Ordinary, leadingKernPx = -1_000_000f)
        }
        val widths = ResponsiveRangeWidths(items, responsiveBoundaries(items), 10f)
        val run = checkNotNull(widths.overflowRun())
        assertTrue(run.penBound >= 1_000_000f)
        assertTrue(run.penBound > run.width)
        assertMatchesSearch(items, 10f, "large cancellation")
    }

    @Test
    fun uniformlyOverwideSegmentsCanBeJoinedInLinearReads() {
        for ((width, viewport) in listOf(30f to 9f, 1_000f to 110f)) {
            val items = List(641) { fragment(it, width) }
            val counted = CountingFragments(items)
            val lines = select(counted, viewport)
            assertEquals(listOf(ResponsiveSelectedLine(items.indices, null)), lines)
            // A suffix walk per start visits over 200,000 fragments even before replay.
            assertTrue(counted.reads < 16 * items.size, "width=$width reads=${counted.reads}")
        }
    }

    @Test
    fun aFittingPrefixDoesNotForceASearchFromEveryOverwideSuffix() {
        val items = List(1024) { fragment(it, if (it == 0) 5f else 30f) }
        val counted = CountingFragments(items)
        val actual = select(counted, 10f)
        assertEquals(listOf(0..0, 1..items.lastIndex), actual.map { it.range })
        assertTrue(counted.reads < 12 * items.size, "unexpected fragment reads: ${counted.reads}")
    }

    @Test
    fun shortClosingTermsDoNotRestartTheSearchInsideAnOverflowRun() {
        val items = List(1024) { fragment(it, if (it == 0 || it == 1023) 5f else 30f) }
        val counted = CountingFragments(items)
        val actual = select(counted, 10f)
        assertEquals(listOf(0..0, 1..1022, 1023..1023), actual.map { it.range })
        assertTrue(counted.reads < 12 * items.size, "unexpected fragment reads: ${counted.reads}")
    }

    @Test
    fun theClosingTermStillParticipatesInIndentFallback() {
        val items = List(32) { index -> fragment(index, if (index == 31) 5f else 30f) }
        val boundaries = responsiveBoundaries(items)
        val plan = selectResponsiveLines(
            items, boundaries, 10f, requestedAnchorWithinBlock = 6f, defaultContinuationIndentPx = 0f,
        )
        assertEquals(ResponsiveContinuationIndentTier.DefaultIndent, plan.indentTier)
        assertEquals(listOf(0..30, 31..31), plan.lines.map { it.range })
        // The overhang disappears into the preceding advance. This is no longer a
        // guaranteed logical overflow at the last segment of the run.
        val overhang = items.toMutableList()
        overhang[30] = fragment(30, 2f, ink = MathRect(-11f, -8f, 2f, 2f))
        assertEquals(null, ResponsiveRangeWidths(overhang, boundaries, 10f).overflowRun())
        assertMatchesSearch(overhang, 10f, "ink-only overflow")
    }

    @Test
    fun mixedOverflowTailsMatchTheFullSearchIncludingTiesAndNegativeSteps() {
        val random = Random(4121)
        repeat(240) { trial ->
            val viewport = random.nextInt(5, 120).toFloat()
            val prefix = random.nextInt(1, 12)
            val size = prefix + random.nextInt(2, 45)
            val items = List(size) { index ->
                val tail = index >= prefix
                val width = viewport * (if (tail) 1.5f + random.nextFloat() else random.nextFloat())
                val glue = if (index == prefix && trial % 5 == 0) viewport * 99f else random.nextFloat()
                val overhang = if (trial % 7 == 0 && index == prefix + 1) 150f * viewport else 0f
                fragment(index, width, glue, glue + 0.75f, MathRect(-overhang, -2f, width, 1f)).copy(
                    leadingKernPx = if (trial % 6 == 0 && index == prefix) -viewport else 0f,
                    atomClass = if (index % 4 == 1) MathAtomClass.Binary else MathAtomClass.Relation,
                )
            }
            assertMatchesSearch(items, viewport, "mixed trial=$trial")
            val closing = List(1 + trial % 5) { fragment(size + it, viewport * 0.375f) }
            assertMatchesSearch(items + closing, viewport, "interior trial=$trial")
        }
        for (glue in listOf(989f, 990f, 991f)) {
            assertMatchesSearch(
                listOf(fragment(0, 5f), fragment(1, 30f, minimumGlue = glue), fragment(2, 30f)),
                10f, "mixed glue=$glue",
            )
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

    private class CountingFragments(private val items: List<MathInlineFragment>) : AbstractList<MathInlineFragment>() {
        var reads = 0
        override val size get() = items.size
        override fun get(index: Int): MathInlineFragment {
            reads++
            return items[index]
        }
    }

    private fun assertMatchesSearch(items: List<MathInlineFragment>, viewport: Float, label: String) {
        val boundaries = responsiveBoundaries(items)
        val widths = ResponsiveRangeWidths(items, boundaries, viewport)
        val reference = ResponsiveLineSearch(widths).selectAt(0f).lines()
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
