package org.tiqian.math.layout

import org.tiqian.math.core.MathAdjustmentPriority
import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathGlueKind
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.SourceRange
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LineFitterTest {
    @Test
    fun zeroCapacityStillCountsInTheFirstShareAtTheStoppingThreshold() {
        val fixed = glue(4f, 4f, 4f, MathAdjustmentPriority.Relation)
        val flexible = glue(4f, 0f, 9f, MathAdjustmentPriority.Relation)
        val items = List(4) { fragment(it, if (it == 0) fixed else flexible) }
        val line = adjustedLineGeometry(items, items.indices, 52.03f, stretch = true)
        // One share remains undistributed, but that share is already below the stop threshold.
        val expected = Float.fromBits((4f + (52.03f - 52f) / 3f).toBits())
        assertEquals(listOf(4f, expected, expected, 0f), line.placements.map { it.resolvedTrailingAdvancePx })
    }

    @Test
    fun unbrokenFitStillPlacesTheLineInOnePass() {
        val items = List(200) { fragment(it, MathGlueAdjustment.Zero) }
        var reads = 0
        val counted = object : AbstractList<MathInlineFragment>() {
            override val size get() = items.size
            override fun get(index: Int): MathInlineFragment {
                reads++
                return items[index]
            }
        }
        val line = LineFitter(counted).fit(items.indices, 2500f, stretch = false)
        assertEquals(items.size, reads)
        assertEquals(2000f, line.visualWidth)
    }

    @Test
    fun indivisibleOverflowReplaysOnceAndIgnoresTerminalGlue() {
        val flexible = glue(4f, 0f, 8f, MathAdjustmentPriority.Relation)
        val items = List(1200) { index ->
            fragment(index, if (index == 1199) flexible else MathGlueAdjustment.Zero)
                .copy(leadingKernPx = if (index == 20) -3f else 0f)
        }
        var reads = 0
        val counted = object : AbstractList<MathInlineFragment>() {
            override val size get() = items.size
            override fun get(index: Int): MathInlineFragment {
                reads++
                return items[index]
            }
        }
        val line = LineFitter(counted).fit(items.indices, 110f, stretch = false)
        assertEquals(items.size, reads)
        assertEquals(11997f, line.visualWidth)
        assertEquals(geometry(items, items.indices), line)

        val shrinkable = listOf(fragment(0, flexible), fragment(1, flexible))
        val shrunk = LineFitter(shrinkable).fit(shrinkable.indices, 21f, stretch = false)
        assertEquals(21f, shrunk.visualWidth)
        assertEquals(1f, shrunk.placements.first().resolvedTrailingAdvancePx)
    }

    @Test
    fun switchingBetweenOverhangingEmptyAndOrdinaryLinesClearsOnlyScratchState() {
        val ordinary = fragment(0, MathGlueAdjustment.Zero)
        val overhang = ordinary.copy(box = ordinary.box.copy(inkBounds = MathRect(-4f, -25f, 30f, 9f)))
        val blank = fragment(1, MathGlueAdjustment.Zero).let {
            it.copy(box = it.box.copy(inkBounds = MathRect(0f, 0f, 0f, 0f)), leadingKernPx = -2f)
        }
        val items = listOf(overhang, blank, fragment(2, MathGlueAdjustment.Zero))
        val fitter = LineFitter(items)
        val first = fitter.fit(0..0, 10f, stretch = false)
        val second = fitter.fit(1..1, 10f, stretch = false)
        val empty = fitter.fit(IntRange.EMPTY, 10f, stretch = false)
        val last = fitter.fit(2..2, 10f, stretch = false)

        assertEquals(MathRect(-4f, -25f, 30f, 9f), first.inkBounds)
        assertEquals(34f, first.visualWidth)
        assertEquals(-2f, second.placements.single().x)
        assertEquals(8f, second.visualWidth)
        assertEquals(MathRect(0f, 0f, 0f, 0f), second.inkBounds)
        assertEquals(0f, empty.logicalWidth)
        assertEquals(0f, empty.visualWidth)
        assertEquals(emptyList(), empty.placements)
        assertEquals(ordinary.box.inkBounds, last.inkBounds)
        assertEquals(0f, last.placements.single().x)
    }

    @Test
    fun measuredUnbrokenLineMatchesFreshReplayIncludingRoundingAndDiscardedGlue() {
        val fixed = glue(0.125f, 0.125f, 0.125f, MathAdjustmentPriority.None)
        val adjustable = glue(0.6f, 0f, 2f, MathAdjustmentPriority.Relation)
        val huge = glue(120f, 0f, 240f, MathAdjustmentPriority.Punctuation)
        for (size in listOf(2, 5, 37, 129)) for (space in listOf(MathGlueAdjustment.Zero, fixed, adjustable)) {
            val items = List(size) { index ->
                val original = fragment(index, if (index == size - 1) huge else space)
                val ink = when (index % 5) {
                    0 -> MathRect(1f, 0f, 1f, 0f)
                    1 -> MathRect(-13.3f, -7f, 8f, 3f)
                    else -> MathRect(-0.2f, -8f, 12.8f, 2f)
                }
                original.copy(
                    atomClass = MathAtomClass.Relation,
                    box = original.box.copy(width = 7.1f, inkBounds = ink),
                    leadingKernPx = if (index % 3 == 0) -0.25f else 1.001f,
                    trailingItalicCorrectionPx = 0.2f,
                )
            }
            val fitter = LineFitter(items)
            val natural = geometry(items, items.indices)
            val widths = ResponsiveRangeWidths(items, responsiveBoundaries(items), 100f)
            assertEquals(natural.logicalWidth, widths.unbrokenLogicalWidth)
            assertEquals(natural.visualWidth, widths.unbrokenVisualWidth)
            for (target in listOf(1f, natural.visualWidth - 0.3f, natural.visualWidth, natural.visualWidth + 5f)) {
                val expected = referenceFit(items, items.indices, target, stretch = false)
                val actual = fitter.fitMeasuredUnbroken(target, widths.unbrokenLogicalWidth, widths.unbrokenVisualWidth)
                assertEquals(expected, actual)
            }
        }
    }

    @Test
    fun reusedBuffersMatchFreshNaturalReplayAndOrderedGlueRounds() {
        val random = Random(802)
        val items = List(80) { index ->
            val natural = random.nextFloat() * 6f
            val minimum = if (random.nextBoolean()) natural else 0f
            val priority = MathAdjustmentPriority.entries.random(random)
            val item = fragment(index, glue(natural, minimum, natural + random.nextFloat() * 4f, priority))
            val ink = if (index % 5 == 0) MathRect(0f, 0f, 0f, 0f) else MathRect(-3f, -8f, 12f, 1f)
            item.copy(
                box = item.box.copy(inkBounds = ink),
                leadingKernPx = random.nextFloat() * 5f - 3f,
                trailingItalicCorrectionPx = random.nextFloat(),
            )
        }
        val fitter = LineFitter(items)
        val ranges = listOf(2..6, 50..73, 76..79, 0..0, items.indices, 79..79, 17..19)
        val expected = mutableListOf<LineGeometry>()
        val actual = mutableListOf<LineGeometry>()
        for (range in ranges) {
            val full = geometry(items, range)
            val probe = LineMeasure()
            for (index in range) {
                val glue = if (index == range.last) 0f else items[index].trailingGlue.naturalPx
                assertEquals(full.placements[index - range.first].x, probe.appendWidth(items[index], glue))
            }
            assertEquals(full.logicalWidth, probe.logicalWidth)
            assertEquals(full.visualLeft, probe.visualLeft)
            assertEquals(full.visualWidth, probe.visualWidth)
            assertEquals(full, probe.replay(items, range.first, range.last))
            val width = full.visualWidth
            for (target in listOf(width, width + 0.01f, width + 7.25f, width - 5.1f, 1f)) {
                for (stretch in listOf(false, true)) {
                    expected += referenceFit(items, range, target, stretch)
                    actual += fitter.fit(range, target, stretch)
                }
            }
        }
        // Check after all calls, including the final short range after the largest buffer.
        expected.forEachIndexed { index, line -> assertEquals(line, actual[index], "case $index") }
    }

    private fun referenceFit(
        items: List<MathInlineFragment>,
        range: IntRange,
        target: Float,
        stretch: Boolean,
    ): LineGeometry {
        val natural = geometry(items, range)
        if (!stretch && natural.visualWidth <= target + GEOMETRY_EPSILON_PX) return natural
        val overhang = natural.visualWidth - natural.logicalWidth
        var remaining = (target - overhang).coerceAtLeast(0f) - natural.logicalWidth
        if (abs(remaining) <= GEOMETRY_EPSILON_PX || range.first == range.last) return natural
        val resolved = internalGlue(items, range) { it.naturalPx }
        for (priority in MathAdjustmentPriority.entries.sortedBy { it.order }) {
            if (priority == MathAdjustmentPriority.None) continue
            var active = (0 until resolved.lastIndex).filter { items[range.first + it].trailingGlue.priority == priority }
            while (active.isNotEmpty() && abs(remaining) > GEOMETRY_EPSILON_PX) {
                val share = remaining / active.size
                active = active.filter { index ->
                    val glue = items[range.first + index].trailingGlue
                    val capacity = if (remaining > 0f) glue.maximumPx - resolved[index] else resolved[index] - glue.minimumPx
                    val applied = if (remaining > 0f) minOf(share, capacity) else maxOf(share, -capacity)
                    resolved[index] += applied
                    remaining -= applied
                    capacity - abs(applied) > GEOMETRY_EPSILON_PX
                }
            }
        }
        return geometry(items, range, resolved)
    }

    private fun glue(natural: Float, minimum: Float, maximum: Float, priority: MathAdjustmentPriority) =
        MathGlueAdjustment(MathGlueKind.Thick, natural, minimum, maximum, natural - minimum, maximum - natural, priority)

    private fun fragment(index: Int, glue: MathGlueAdjustment): MathInlineFragment {
        val range = SourceRange(index, index + 1)
        return MathInlineFragment(
            index, range, MathAtomClass.Ordinary,
            MathBox(10f, 8f, 2f, MathRect(0f, -8f, 10f, 2f), emptyList(), emptyList(), range),
            leadingKernPx = 0f,
            trailingItalicCorrectionPx = 0f,
            trailingGlue = glue,
            breakAfter = null,
        )
    }
}
