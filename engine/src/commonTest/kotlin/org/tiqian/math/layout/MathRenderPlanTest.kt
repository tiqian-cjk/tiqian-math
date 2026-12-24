package org.tiqian.math.layout

import org.tiqian.math.core.MathAdjustmentPriority
import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathBrokenLayout
import org.tiqian.math.core.MathBrokenLine
import org.tiqian.math.core.MathEquationTagPlacement
import org.tiqian.math.core.MathEquationTagReplay
import org.tiqian.math.core.MathFormulaLineMetrics
import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathGlueKind
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathLineBreakPolicy
import org.tiqian.math.core.MathLineFragmentPlacement
import org.tiqian.math.core.MathMode
import org.tiqian.math.core.MathPinnedClauseReplay
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.MathTaggedDisplayReplay
import org.tiqian.math.core.SourceRange
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MathRenderPlanTest {
    @Test
    fun unbrokenFragmentCenteringAndInsetPreserveBaselineAndVisualOverhang() {
        val box = sampleBox(width = 30f, ascent = 14f, descent = 4f, inkLeft = -2f, inkRight = 33f)
        val result = sampleResult(box = box, fragments = listOf(sampleFragment(0, box, leadingKernPx = 1f)))

        val unbroken = MathRenderPlan.unbroken(result, minimumLineHeightPx = 30f)
        assertNear(35f, unbroken.width)
        assertNear(30f, unbroken.height)
        assertNear(21f, unbroken.firstBaseline)
        assertNear(2f, unbroken.boxes.single().x)

        val centered = unbroken.centeredIn(55f)
        assertNear(55f, centered.width)
        assertNear(12f, centered.boxes.single().x)
        assertEquals(centered, centered.centeredIn(20f))

        val inset = unbroken.insetHorizontally(4f)
        assertNear(43f, inset.width)
        assertNear(6f, inset.boxes.single().x)

        val singleFragment = MathRenderPlan.fragment(result, fragmentIndex = 0, minimumLineHeightPx = 30f)
        assertNear(35f, singleFragment.width)
        assertNear(2f, singleFragment.boxes.single().x)
    }

    @Test
    fun fragmentRangeInkTightAndLogicalHandleNegativeLeadingKernConsistently() {
        val firstBox = sampleBox(width = 12f, ascent = 10f, descent = 2f, inkLeft = 0f, inkRight = 12f)
        val secondBox = sampleBox(width = 10f, ascent = 12f, descent = 3f, inkLeft = -1f, inkRight = 10f)
        val glue = MathGlueAdjustment(
            kind = MathGlueKind.Medium,
            naturalPx = 4f,
            minimumPx = 2f,
            maximumPx = 6f,
            shrinkPx = 2f,
            stretchPx = 2f,
            priority = MathAdjustmentPriority.BinaryOperator,
        )
        val fragments = listOf(
            sampleFragment(0, firstBox, leadingKernPx = -2f, trailingGlue = glue),
            sampleFragment(1, secondBox, leadingKernPx = -3f),
        )
        val result = sampleResult(box = firstBox, fragments = fragments)

        val inkTight = MathRenderPlan.fragmentRangeInkTight(result, 0..1, leadingPx = 1.5f)
        assertNear(13.5f, inkTight.firstBaseline)
        assertNear(18f, inkTight.height)
        assertNear(23f, inkTight.width)
        assertNear(0f, inkTight.boxes[0].x)
        assertNear(13f, inkTight.boxes[1].x)

        val logical = MathRenderPlan.fragmentRangeLogical(result, 0..1, leadingPx = 1.5f)
        assertNear(21f, logical.width)
        assertNear(-2f, logical.boxes[0].x)
        assertNear(11f, logical.boxes[1].x)
    }

    @Test
    fun logicalSubrangesMatchInkPlacementAndKeepTrailingAdvancesExactly() {
        val box = sampleBox(width = 5.125f, ascent = 8f, descent = 3f, inkLeft = -2.75f)
        val fragments = List(31) { i ->
            sampleFragment(i, box, leadingKernPx = (i % 5 - 2) * 0.17f).copy(trailingItalicCorrectionPx = 0.013f)
        }
        val result = sampleResult(box, fragments)
        for (range in listOf(1..1, 2..6, 3..30)) {
            val ink = MathRenderPlan.fragmentRangeInkTight(result, range, 0.5f)
            val logical = MathRenderPlan.fragmentRangeLogical(result, range, 0.5f)
            val shift = fragments[range.first].leadingKernPx - ink.boxes.first().x
            val advance = range.sumOf { index ->
                val f = fragments[index]
                (f.leadingKernPx + f.box.width + f.trailingAdvancePx).toDouble()
            }.toFloat()
            assertEquals(ink.copy(width = advance, boxes = ink.boxes.map { it.copy(x = it.x + shift) }), logical)
        }
    }

    @Test
    fun singleLogicalFragmentKeepsPositiveZeroAdvanceAndRejectsInfinitePositions() {
        val box = sampleBox(width = -0f, ascent = 8f, descent = 3f)
        val fragment = sampleFragment(0, box, -0f, MathGlueAdjustment.Zero.copy(naturalPx = -0f))
            .copy(trailingItalicCorrectionPx = -0f)
        val result = sampleResult(box, listOf(fragment))
        assertEquals(0f.toBits(), MathRenderPlan.fragmentRangeLogical(result, 0..0, 0f).width.toBits())
        val invalid = result.copy(fragments = listOf(fragment.copy(leadingKernPx = Float.POSITIVE_INFINITY)))
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.fragmentRangeLogical(invalid, 0..0, 0f) }
    }

    @Test
    fun brokenWithPinnedClausesSplitsScrollingRowsFromPinnedDisplayClauses() {
        val mainBox = sampleBox(width = 80f, ascent = 14f, descent = 4f)
        val clauseBox = sampleBox(width = 24f, ascent = 10f, descent = 2f)
        val result = sampleResult(
            box = mainBox,
            fragments = listOf(
                sampleFragment(0, mainBox),
                sampleFragment(1, clauseBox),
            ),
            mode = MathMode.Display,
        )
        val broken = MathBrokenLayout(
            lines = listOf(
                MathBrokenLine(
                    fragments = listOf(MathLineFragmentPlacement(0, x = 0f, resolvedTrailingAdvancePx = 0f)),
                    logicalWidth = 80f,
                    inkBounds = MathRect(0f, -14f, 80f, 4f),
                    visualLeft = 0f,
                    visualRight = 80f,
                    width = 80f,
                    inkAscent = 14f,
                    inkDescent = 4f,
                    ascent = 14f,
                    descent = 4f,
                    baselineFromTop = 14f,
                    unbreakableOverflow = true,
                    horizontalOffsetPx = 0f,
                ),
                MathBrokenLine(
                    fragments = listOf(MathLineFragmentPlacement(1, x = 0f, resolvedTrailingAdvancePx = 0f)),
                    logicalWidth = 24f,
                    inkBounds = MathRect(0f, -10f, 24f, 2f),
                    visualLeft = 0f,
                    visualRight = 24f,
                    width = 24f,
                    inkAscent = 10f,
                    inkDescent = 2f,
                    ascent = 10f,
                    descent = 2f,
                    baselineFromTop = 10f,
                    unbreakableOverflow = false,
                    horizontalOffsetPx = 36f,
                    isClause = true,
                    pinned = true,
                ),
            ),
            width = 80f,
            height = 30f,
            policy = MathLineBreakPolicy.ResponsiveDisplayLeadingOperators,
            targetWidthPx = 60f,
        )

        val (scrolling, pinned) = MathRenderPlan.brokenWithPinnedClauses(
            result = result,
            broken = broken,
            minimumLineHeightPx = 40f,
            containerWidthPx = 60f,
        )
        val pinnedPlan = assertNotNull(pinned)
        assertNear(80f, scrolling.width)
        assertNear(40f, scrolling.height)
        assertEquals(1, scrolling.boxes.size)
        assertEquals(1, pinnedPlan.boxes.size)
        assertNear(36f, pinnedPlan.boxes.single().x)
        assertNear(33f, pinnedPlan.boxes.single().baselineFromTop)
    }

    @Test
    fun taggedDisplaySeparatesBodyTagsAndPinnedClausesWithHorizontalInset() {
        val body = sampleBox(width = 120f, ascent = 16f, descent = 6f)
        val tag = sampleBox(width = 18f, ascent = 12f, descent = 3f)
        val clause = sampleBox(width = 22f, ascent = 11f, descent = 2f)
        val replay = MathTaggedDisplayReplay(
            body = body,
            bodyLogicalX = 0f,
            viewportWidthPx = 100f,
            tags = listOf(
                MathEquationTagReplay(
                    box = tag,
                    sourceRange = SourceRange(0, 1),
                    logicalX = 82f,
                    baselineY = 20f,
                    placement = MathEquationTagPlacement.ShiftedBelowRight,
                ),
            ),
            pinnedClauses = listOf(
                MathPinnedClauseReplay(
                    box = clause,
                    sourceRange = SourceRange(0, 1),
                    logicalX = 56f,
                    baselineY = 18f,
                ),
            ),
        )
        val result = sampleResult(
            box = body,
            fragments = listOf(sampleFragment(0, body)),
            mode = MathMode.Display,
            taggedDisplayReplay = replay,
        )

        val plans = MathRenderPlan.taggedDisplay(result, horizontalInsetPx = 8f)
        assertNear(136f, plans.body.width)
        assertNear(116f, plans.overlayWidthPx)
        assertNear(90f, plans.tags.boxes.single().x)
        val pinned = assertNotNull(plans.pinnedClauses)
        assertNear(64f, pinned.boxes.single().x)
    }

    @Test
    fun densityScaledLatexDimensionsScaleUnsetDefaultsAndPreserveExplicitOverrides() {
        val base = MathLayoutOptions(fboxSeparationPx = 12f)
        val scaled = base.withDensityScaledLatexDimensions(densityScale = 2f)
        val expectedPointPx = 96f / 72.27f * 2f

        assertNear(12f, assertNotNull(scaled.fboxSeparationPx))
        assertNear(0.4f * expectedPointPx, assertNotNull(scaled.fboxRuleThicknessPx))
        assertNear(0.4f * expectedPointPx, assertNotNull(scaled.arrayRuleThicknessPx))
        assertNear(0.4f * expectedPointPx, assertNotNull(scaled.cancelLineThicknessPx))
        assertNear(expectedPointPx, assertNotNull(scaled.cancelPicturePointPx))

        val untouched = MathLayoutOptions()
        assertNull(untouched.fboxSeparationPx)
        assertFailsWith<IllegalArgumentException> { untouched.withDensityScaledLatexDimensions(0f) }
        assertFailsWith<IllegalArgumentException> { untouched.withDensityScaledLatexDimensions(Float.NaN) }
    }

    @Test
    fun publicFactoriesRejectEmptyOutOfBoundsAndNonFiniteInputs() {
        val box = sampleBox(width = 16f, ascent = 10f, descent = 2f)
        val result = sampleResult(box = box, fragments = listOf(sampleFragment(0, box)))
        val plan = MathRenderPlan.unbroken(result)

        assertFailsWith<IllegalArgumentException> { MathRenderPlan.fragment(result, -1) }
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.fragment(result, 1) }
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.fragmentInkTight(result, 1, 1f) }
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.fragmentRangeInkTight(result, IntRange.EMPTY, 1f) }
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.fragmentRangeLogical(result, IntRange.EMPTY, 1f) }
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.fragmentRangeInkTight(result, 0..1, 1f) }
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.unbrokenInkTight(result, -0.1f) }
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.unbrokenInkTight(result, Float.NaN) }
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.unbroken(result, minimumLineHeightPx = -1f) }
        assertFailsWith<IllegalArgumentException> { plan.centeredIn(-1f) }
        assertFailsWith<IllegalArgumentException> { plan.insetHorizontally(-1f) }
        assertFailsWith<IllegalArgumentException> { MathRenderPlan.taggedDisplay(result, horizontalInsetPx = -1f) }
        assertFailsWith<IllegalStateException> { MathRenderPlan.taggedDisplay(result) }
    }

    @Test
    fun measurementAndReplayMatchBitForBitAcrossMixedFragmentRanges() {
        val fragments = List(17) { index ->
            val box = sampleBox(
                width = 1.3f * (index % 5),
                ascent = 1.1f * index,
                descent = 0.17f * (index % 4),
                inkLeft = -(index % 3).toFloat(),
                inkRight = 3.7f * (index % 5),
            )
            sampleFragment(index, box, (index % 7 - 3) * 1.4f)
                .copy(trailingItalicCorrectionPx = index * 0.017f)
        }
        val result = sampleResult(fragments.first().box, fragments)
        fun compare(plan: MathRenderPlan, measured: MathRenderMetrics) {
            assertEquals(plan.width.toRawBits(), measured.width.toRawBits())
            assertEquals(plan.height.toRawBits(), measured.height.toRawBits())
            assertEquals(plan.firstBaseline.toRawBits(), measured.firstBaseline.toRawBits())
        }
        for (leading in listOf(0f, 0.53f)) {
            compare(
                MathRenderPlan.unbrokenInkTight(result, leading),
                MathRenderPlan.measureUnbrokenInkTight(result, leading),
            )
            for (from in fragments.indices) {
                compare(
                    MathRenderPlan.fragmentInkTight(result, from, leading),
                    MathRenderPlan.measureFragmentInkTight(result, from, leading),
                )
                for (to in from..fragments.lastIndex) {
                    compare(
                        MathRenderPlan.fragmentRangeInkTight(result, from..to, leading),
                        MathRenderPlan.measureFragmentRangeInkTight(result, from..to, leading),
                    )
                    compare(
                        MathRenderPlan.fragmentRangeLogical(result, from..to, leading),
                        MathRenderPlan.measureFragmentRangeLogical(result, from..to, leading),
                    )
                }
            }
        }
    }

    @Test
    fun measurementVisitsOnlyRequestedFragmentsOnce() {
        val box = sampleBox(1f, 4f, 2f)
        val range = 8..2048
        val fragments = object : AbstractList<MathInlineFragment>() {
            override val size = 4096
            var reads = 0
            override fun get(index: Int): MathInlineFragment {
                assertEquals(range.first + reads++, index)
                return sampleFragment(index, box, 0f)
            }
        }
        val result = sampleResult(box, fragments)
        assertEquals(
            MathRenderMetrics(2041f, 7f, 4.5f),
            MathRenderPlan.measureFragmentRangeInkTight(result, range, 0.5f),
        )
        assertEquals(2041, fragments.reads)
        fragments.reads = 0
        assertEquals(
            MathRenderMetrics(2041f, 7f, 4.5f),
            MathRenderPlan.measureFragmentRangeLogical(result, range, 0.5f),
        )
        assertEquals(2041, fragments.reads)
    }

    @Test
    fun measurementRejectsTheSameInvalidPositionBeforeInvalidDimensionsAsReplay() {
        val box = sampleBox(0f, 5f, 1f)
        val fragments = listOf(
            sampleFragment(0, box, 0f),
            sampleFragment(1, box, -Float.MAX_VALUE),
            // On JS, adding two finite Float.MAX_VALUEs can stay finite. Force the next
            // origin and the range width to be invalid on every backend.
            sampleFragment(2, box.copy(width = Float.POSITIVE_INFINITY), Float.MAX_VALUE),
            sampleFragment(3, box, 0f),
        )
        val result = sampleResult(box, fragments)
        fun compare(plan: () -> MathRenderPlan, measured: () -> MathRenderMetrics) {
            val expected = assertFailsWith<IllegalArgumentException> { plan() }
            val actual = assertFailsWith<IllegalArgumentException> { measured() }
            assertEquals(expected.message, actual.message)
        }
        for (range in listOf(fragments.indices, IntRange.EMPTY, 0..4)) {
            compare(
                { MathRenderPlan.fragmentRangeInkTight(result, range, 1f) },
                { MathRenderPlan.measureFragmentRangeInkTight(result, range, 1f) },
            )
            compare(
                { MathRenderPlan.fragmentRangeLogical(result, range, 1f) },
                { MathRenderPlan.measureFragmentRangeLogical(result, range, 1f) },
            )
        }
        compare(
            { MathRenderPlan.fragmentInkTight(result, -1, Float.NaN) },
            { MathRenderPlan.measureFragmentInkTight(result, -1, Float.NaN) },
        )
        compare(
            { MathRenderPlan.unbrokenInkTight(result, Float.POSITIVE_INFINITY) },
            { MathRenderPlan.measureUnbrokenInkTight(result, Float.POSITIVE_INFINITY) },
        )
    }

    private fun sampleBox(
        width: Float,
        ascent: Float,
        descent: Float,
        inkLeft: Float = 0f,
        inkRight: Float = width,
    ): MathBox = MathBox(
        width = width,
        ascent = ascent,
        descent = descent,
        inkBounds = MathRect(inkLeft, -ascent, inkRight, descent),
        glyphs = emptyList(),
        rules = emptyList(),
        range = SourceRange(0, 1),
    )

    private fun sampleFragment(
        index: Int,
        box: MathBox,
        leadingKernPx: Float = 0f,
        trailingGlue: MathGlueAdjustment = MathGlueAdjustment.Zero,
    ): MathInlineFragment = MathInlineFragment(
        index = index,
        sourceRange = SourceRange(index, index + 1),
        atomClass = MathAtomClass.Ordinary,
        box = box,
        leadingKernPx = leadingKernPx,
        trailingItalicCorrectionPx = 0f,
        trailingGlue = trailingGlue,
        breakAfter = null,
    )

    private fun sampleResult(
        box: MathBox,
        fragments: List<MathInlineFragment>,
        mode: MathMode = MathMode.Inline,
        taggedDisplayReplay: MathTaggedDisplayReplay? = null,
    ): MathLayoutResult = MathLayoutResult(
        source = "x",
        mode = mode,
        initialStyle = if (mode == MathMode.Display) MathStyle.Display else MathStyle.Text,
        box = box,
        fragments = fragments,
        breakOpportunities = emptyList(),
        diagnostics = emptyList(),
        lineMetrics = MathFormulaLineMetrics(
            fontAscentPx = 18f,
            fontDescentPx = 6f,
            fontLineGapPx = 0f,
            mathLeadingPx = 2f,
            inkAscentPx = box.ascent,
            inkDescentPx = box.descent,
            logicalAscentPx = maxOf(18f, box.ascent + 2f),
            logicalDescentPx = maxOf(6f, box.descent),
        ),
        decisions = emptyList(),
        debugDumpRenderer = { "test" },
        taggedDisplayReplay = taggedDisplayReplay,
        fontSizePx = 24f,
        resourceLimits = MathResourceLimits.Default,
    )

    private fun assertNear(expected: Float, actual: Float) {
        assertTrue(abs(expected - actual) <= 1e-4f, "expected $expected, got $actual")
    }
}
