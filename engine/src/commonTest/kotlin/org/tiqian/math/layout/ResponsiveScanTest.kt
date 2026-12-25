package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import org.tiqian.math.core.*

class ResponsiveScanTest {
    @Test
    fun restartedSegmentsMatchTheFirstCandidateIncludingEmptyInkAndTerminalGlue() {
        val random = kotlin.random.Random(84749)
        repeat(90) { trial ->
            val source = List(70) { index ->
                val empty = (trial + index) % 4 == 0
                val width = when ((index + trial) % 6) {
                    0 -> 0f
                    1 -> 16_777_216f
                    else -> random.nextFloat() * 10f
                }
                val item = fragment(index, width)
                val minimumGlue = random.nextFloat() * 3f - 1f
                val ink = if (empty) MathRect(-2f, 1f, -2f, 1f) else MathRect(-3f, -2f, width + 1f, 0f)
                item.copy(
                    atomClass = if (random.nextBoolean()) MathAtomClass.Binary else MathAtomClass.Ordinary,
                    box = item.box.copy(inkBounds = ink),
                    leadingKernPx = random.nextFloat() * 7f - 4f,
                    trailingItalicCorrectionPx = random.nextFloat(),
                    trailingGlue = MathGlueAdjustment.Zero.copy(
                        minimumPx = minimumGlue,
                        naturalPx = 4f,
                        maximumPx = 6f,
                        shrinkPx = 4f - minimumGlue,
                        stretchPx = 2f,
                    ),
                )
            }
            val edges = responsiveBoundaries(source)
            val widths = ResponsiveRangeWidths(source, edges, 50f)
            for (start in 0 until edges.lastIndex) {
                var first: Float? = null
                widths.forEachFrom(start, 50f) { end, minimum, _ ->
                    if (end == start + 1) first = minimum
                }
                assertEquals(first, widths.segmentMinimum(start), "trial=$trial start=$start")
            }
        }
    }

    @Test
    fun boundaryDiscoveryVisitsEachFragmentOnceIncludingTheFirst() {
        val source = List(160) { fragment(it, 5f) }
        val order = mutableListOf<Int>()
        val items = object : AbstractList<MathInlineFragment>() {
            var reads = 0
            override val size get() = source.size
            override fun get(index: Int): MathInlineFragment {
                order.add(index)
                reads++
                return source[index]
            }
        }
        val boundaries = responsiveBoundaries(items)
        assertEquals(source.indices.toList(), order)
        assertEquals(source.size, items.reads)
        assertEquals((0..source.size).toList(), boundaries.map { it.position })
        order.clear()
        val widths = checkNotNull(responsiveRangeWidths(items, boundaries, 10f))
        assertEquals(source.indices.toList(), order)
        assertEquals(MathContinuationAlignment.None, widths.naturalAnchor.alignment)
        val ordinary = source.map { it.copy(atomClass = MathAtomClass.Ordinary) }
        assertEquals(null, responsiveRangeWidths(ordinary, responsiveBoundaries(ordinary), 10f))
        items.reads = 0
        assertEquals(source.lastIndex, mathBreakpointCount(items, MathLineBreakPolicy.ResponsiveDisplayLeadingOperators))
        assertEquals(source.size, items.reads)
    }

    @Test
    fun rejectedInputsCountEveryLegalBreakInOnePassAndAdmissibleTablesRemainComplete() {
        val source = List(50) { index ->
            val value = fragment(index, 4f)
            if (index % 2 == 0) value.copy(atomClass = MathAtomClass.Ordinary) else value
        }
        val items = object : AbstractList<MathInlineFragment>() {
            var reads = 0
            override val size get() = source.size
            override fun get(index: Int): MathInlineFragment {
                reads++
                return source[index]
            }
        }
        fun discover(limit: Int): Int {
            val result = responsiveBoundaries(items, limit) { count -> return count }
            assertEquals(responsiveBoundaries(source), result)
            return -1
        }
        for (limit in listOf(0, 1, 24)) {
            items.reads = 0
            assertEquals(25, discover(limit))
            assertEquals(source.size, items.reads)
        }
        for (limit in listOf(25, 26)) assertEquals(-1, discover(limit))
        items.reads = 0
        assertEquals(-1, discover(source.lastIndex))
        assertEquals(source.size, items.reads)
    }

    @Test
    fun measuredBearingsAndPenaltiesAreReusedAtEveryIndent() {
        fun operator(index: Int, left: Float) = fragment(index, 8f).let {
            it.copy(
                atomClass = MathAtomClass.Binary,
                leadingKernPx = -1.5f,
                box = it.box.copy(inkBounds = MathRect(left, -2f, 8f, 1f)),
            )
        }
        fun comma(index: Int) = fragment(index, 3f).copy(
            atomClass = MathAtomClass.Punctuation,
            breakAfter = MathBreakOpportunity(
                index, index + 1, MathBreakKind.PunctuationTrailing,
                MathGlueAdjustment.Zero, MathAdjustmentPriority.Punctuation,
            ),
        )
        val items = listOf(
            fragment(0, 4f).copy(atomClass = MathAtomClass.Opening),
            operator(1, 4f),
            comma(2),
            fragment(3, 2f).copy(atomClass = MathAtomClass.Closing),
            operator(4, -3f),
            comma(5),
            fragment(6, 3f).copy(atomClass = MathAtomClass.Ordinary),
        )
        val edges = responsiveBoundaries(items)
        assertEquals(listOf(0, 1, 3, 4, 6, 7), edges.map { it.position })
        assertEquals(listOf(0f, 10040f, 10200f, 40f, 20f, 0f), edges.map { it.penalty })
        assertEquals(listOf(0f, 0f, 1f, 1f, 0f, 0f), edges.map { it.offsetAt(1f) })
        assertEquals(listOf(0f, 4.5f, 7f, 7f, 0f, 0f), edges.map { it.offsetAt(7f) })
    }

    @Test
    fun firstRelationAtZeroCannotDisplaceABinaryAnchorAndLaterInkCanMoveTheLeftEdge() {
        val items = listOf(
            fragment(0, 5f),
            fragment(1, 4f).copy(atomClass = MathAtomClass.Binary),
            fragment(2, 3f),
            fragment(3, 2f).let { f ->
                f.copy(box = f.box.copy(inkBounds = MathRect(-16f, -2f, 2f, 1f)))
            },
        )
        val resolution = resolveResponsiveDisplayBreak(
            items, MathFormulaLineMetrics(5f, 2f, 0f, 0f, 2f, 1f, 5f, 2f),
            maxWidthPx = 100f,
            defaultContinuationIndentPx = 10f,
            resourceLimits = MathResourceLimits.Default,
        )
        assertEquals(MathContinuationAlignment.FirstBinaryOperator, resolution.layout.continuationAlignment)
        // The binary ink starts at x=5 and the last glyph reaches left to x=-4.
        assertEquals(9f, resolution.requestedSemanticIndentPx)
    }

    @Test
    fun overflowReasonsFollowOnlyWinningContinuationsAndResetBetweenAnchors() {
        for (sizes in listOf(listOf(5, 9, 11, 6), listOf(5, 6, 7, 8, 9), listOf(5, 9, 2, 23, 2))) {
            val items = sizes.mapIndexed { index, width -> fragment(index, width.toFloat()) }
            val boundaries = responsiveBoundaries(items)
            val widths = ResponsiveRangeWidths(items, boundaries, 10f)
            val search = ResponsiveLineSearch(widths)
            for (anchor in listOf(0f, 9f, 3f, 1f, 0f)) {
                val result = search.selectAt(anchor)
                val advances = result.lines().drop(1).map { line -> line.range.sumOf { sizes[it] } }
                assertEquals(advances.any { it > 10 }, result.hasInherentOperatorOverflow)
                assertEquals(advances.any { it <= 10 && it + anchor > 10f }, result.hasIndentInducedOverflow)
            }
        }
    }

    private fun fragment(index: Int, width: Float): MathInlineFragment {
        val range = SourceRange(index, index + 1)
        return MathInlineFragment(
            index, range, MathAtomClass.Relation,
            MathBox(width, 2f, 1f, MathRect(0f, -2f, width, 1f), emptyList(), emptyList(), range),
            0f, 0f, MathGlueAdjustment.Zero, null,
        )
    }
}
