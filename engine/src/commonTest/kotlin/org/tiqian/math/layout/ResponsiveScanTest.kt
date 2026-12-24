package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import org.tiqian.math.core.*

class ResponsiveScanTest {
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
            val search = ResponsiveLineSearch(items, boundaries, widths, 10f)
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
