package org.tiqian.math.layout

import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathConstructionOutlinePolicy
import org.tiqian.math.core.MathConstructionPaintGroup
import org.tiqian.math.core.MathConstructionPaintKind
import org.tiqian.math.core.MathConstructionShapeKind
import org.tiqian.math.core.MathEquationTagPlacement
import org.tiqian.math.core.MathEquationTagReplay
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathPaintColor
import org.tiqian.math.core.MathPaintLayer
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.MathRulePaintRole
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.MathTaggedDisplayReplay
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * AuthorColorAdaptation: every author paint color is offered to the adapter exactly once with the
 * role and the effective backdrop beneath it, background fills resolve before the content they
 * cover, and theme-inherited content is stamped only when the adapter changes it on an author
 * background.
 */
class MathAuthorColorAdaptationTest {
    private data class Call(val authorArgb: Int, val role: MathAuthorColorRole, val backdropArgb: Int)

    @Test
    fun rolesAndBackdropsFollowPaintGeometry() {
        val calls = mutableListOf<Call>()
        val adapter = MathAuthorColorAdapter { author, role, backdrop ->
            calls += Call(author, role, backdrop)
            author xor 0x00_10_00_00
        }
        val fill = MathRulePlacement(
            left = 0f, top = -10f, right = 100f, bottom = 5f,
            sourceRange = SourceRange(0, 1),
            paintColor = MathPaintColor(200, 0, 0),
            paintLayer = MathPaintLayer.Background,
            paintRole = MathRulePaintRole.BackgroundFill,
        )
        val border = fill.copy(
            paintLayer = MathPaintLayer.Foreground,
            paintRole = MathRulePaintRole.Border,
            paintColor = MathPaintColor(0, 0, 200),
        )
        val coveredAuthorGlyph = glyph(x = 10f, paint = MathPaintColor(0, 200, 0))
        val coveredThemeGlyph = glyph(x = 40f, paint = null)
        val outsideGlyph = glyph(x = 300f, paint = MathPaintColor(90, 90, 90))
        val box = MathBox(
            width = 400f, ascent = 10f, descent = 5f,
            inkBounds = MathRect(0f, -10f, 400f, 5f),
            glyphs = listOf(coveredAuthorGlyph, coveredThemeGlyph, outsideGlyph),
            rules = listOf(fill, border),
            range = SourceRange(0, 1),
        )
        val result = layoutResultOf(box).adaptAuthorColors(
            adapter,
            backdropArgb = 0xFF101010.toInt(),
            formulaArgb = 0xFFEEEEEE.toInt(),
        )

        val adaptedFillArgb = MathPaintColor(200, 0, 0).argb xor 0x00_10_00_00
        assertEquals(
            listOf(
                Call(MathPaintColor(200, 0, 0).argb, MathAuthorColorRole.AuthorBackground, 0xFF101010.toInt()),
                Call(MathPaintColor(0, 0, 200).argb, MathAuthorColorRole.Border, adaptedFillArgb),
                Call(MathPaintColor(0, 200, 0).argb, MathAuthorColorRole.ForegroundOnAuthorBackground, adaptedFillArgb),
                Call(0xFFEEEEEE.toInt(), MathAuthorColorRole.InheritedOnAuthorBackground, adaptedFillArgb),
                Call(MathPaintColor(90, 90, 90).argb, MathAuthorColorRole.Foreground, 0xFF101010.toInt()),
            ),
            calls,
        )
        val adapted = result.box
        assertEquals(adaptedFillArgb, adapted.rules[0].paintColor?.argb)
        // Theme-inherited glyph on the fill was stamped because the adapter changed it.
        assertEquals(0xFFEEEEEE.toInt() xor 0x00_10_00_00, adapted.glyphs[1].paintColor?.argb)
        // Theme-inherited content outside any author background keeps inherit semantics.
        assertEquals(MathPaintColor(90, 90, 90).argb xor 0x00_10_00_00, adapted.glyphs[2].paintColor?.argb)
    }

    @Test
    fun identityAdapterLeavesThemeInheritedContentUnstamped() {
        val adapter = MathAuthorColorAdapter { author, _, _ -> author }
        val fill = MathRulePlacement(
            left = 0f, top = -10f, right = 100f, bottom = 5f,
            sourceRange = SourceRange(0, 1),
            paintColor = MathPaintColor(200, 0, 0),
            paintLayer = MathPaintLayer.Background,
            paintRole = MathRulePaintRole.BackgroundFill,
        )
        val box = MathBox(
            width = 100f, ascent = 10f, descent = 5f,
            inkBounds = MathRect(0f, -10f, 100f, 5f),
            glyphs = listOf(glyph(x = 40f, paint = null)),
            rules = listOf(fill),
            range = SourceRange(0, 1),
        )
        val result = layoutResultOf(box).adaptAuthorColors(
            adapter,
            backdropArgb = 0xFFFFFFFF.toInt(),
            formulaArgb = 0xFF000000.toInt(),
        )
        assertNull(result.box.glyphs.single().paintColor)
    }

    @Test
    fun nestedFillsResolveAgainstTheFillBeneathThem() {
        val calls = mutableListOf<Call>()
        val adapter = MathAuthorColorAdapter { author, role, backdrop ->
            calls += Call(author, role, backdrop)
            author xor 0x00_00_10_00
        }
        val outer = MathRulePlacement(
            left = 0f, top = -10f, right = 200f, bottom = 5f,
            sourceRange = SourceRange(0, 1),
            paintColor = MathPaintColor(10, 20, 30),
            paintLayer = MathPaintLayer.Background,
            paintRole = MathRulePaintRole.BackgroundFill,
        )
        val inner = outer.copy(left = 50f, right = 150f, paintColor = MathPaintColor(40, 50, 60))
        val box = MathBox(
            width = 200f, ascent = 10f, descent = 5f,
            inkBounds = MathRect(0f, -10f, 200f, 5f),
            glyphs = listOf(glyph(x = 95f, paint = MathPaintColor(1, 2, 3))),
            rules = listOf(outer, inner),
            range = SourceRange(0, 1),
        )
        layoutResultOf(box).adaptAuthorColors(adapter, backdropArgb = 0xFF222222.toInt(), formulaArgb = -1)

        val adaptedOuter = MathPaintColor(10, 20, 30).argb xor 0x00_00_10_00
        val adaptedInner = MathPaintColor(40, 50, 60).argb xor 0x00_00_10_00
        assertEquals(0xFF222222.toInt(), calls[0].backdropArgb)
        assertEquals(adaptedOuter, calls[1].backdropArgb)
        assertEquals(Call(MathPaintColor(1, 2, 3).argb, MathAuthorColorRole.ForegroundOnAuthorBackground, adaptedInner), calls[2])
    }

    @Test
    fun constructionGroupCoveringUsesInkUnionNotBaselines() {
        // Radical shapes place glyph baselines at the outline bottom, below the fill; covering
        // must follow the painted ink union so one visual unit never splits across two backdrops.
        val calls = mutableListOf<Call>()
        val adapter = MathAuthorColorAdapter { author, role, backdrop ->
            calls += Call(author, role, backdrop)
            author
        }
        val fill = MathRulePlacement(
            left = 0f, top = -20f, right = 100f, bottom = 5f,
            sourceRange = SourceRange(0, 1),
            paintColor = MathPaintColor(60, 60, 0),
            paintLayer = MathPaintLayer.Background,
            paintRole = MathRulePaintRole.BackgroundFill,
        )
        val radicalGlyph = glyph(x = 10f, paint = null).copy(
            constructionGroupId = 7,
            // Baseline below the fill; ink extends far above it, its union center inside the fill.
            baselineY = 20f,
            inkBounds = MathRect(0f, -48f, 10f, 0f),
        )
        val box = MathBox(
            width = 100f, ascent = 20f, descent = 35f,
            inkBounds = MathRect(0f, -20f, 100f, 35f),
            glyphs = listOf(radicalGlyph),
            rules = listOf(fill),
            range = SourceRange(0, 1),
            constructionPaintGroups = listOf(
                MathConstructionPaintGroup(
                    id = 7,
                    kind = org.tiqian.math.core.MathConstructionPaintKind.Radical,
                    shapeKind = org.tiqian.math.core.MathConstructionShapeKind.Variant,
                    sourceRange = SourceRange(0, 1),
                    outlinePolicy = org.tiqian.math.core.MathConstructionOutlinePolicy.RequireOutlineUnion,
                ),
            ),
        )
        layoutResultOf(box).adaptAuthorColors(adapter, backdropArgb = 0xFF101010.toInt(), formulaArgb = 0xFFEEEEEE.toInt())

        val groupCalls = calls.filter { it.role != MathAuthorColorRole.AuthorBackground }
        assertEquals(
            listOf(Call(0xFFEEEEEE.toInt(), MathAuthorColorRole.InheritedOnAuthorBackground, MathPaintColor(60, 60, 0).argb)),
            groupCalls,
            "radical construction must adapt against the fill it visually sits on: $calls",
        )
    }

    @Test
    fun unchangedEvidenceIsSharedAndTagsAreAdaptedIndependently() {
        val range = SourceRange(0, 1)
        val plain = MathBox(
            width = 10f, ascent = 8f, descent = 2f, inkBounds = MathRect(0f, -8f, 10f, 2f),
            glyphs = listOf(glyph(0f, null)), rules = emptyList(), range = range,
        )
        val red = MathPaintColor(255, 0, 0)
        val tag = MathEquationTagReplay(
            plain.copy(glyphs = listOf(glyph(0f, red))), range, 12f, 0f, MathEquationTagPlacement.SameLineRight,
        )
        val replay = MathTaggedDisplayReplay(plain, 0f, 22f, listOf(tag))
        val result = layoutResultOf(plain).copy(taggedDisplayReplay = replay)
        assertSame(result, result.adaptAuthorColors({ color, _, _ -> color }, 0, -1))

        val adapted = result.adaptAuthorColors({ color, _, _ -> color xor 0xFF }, 0, -1)
        assertSame(plain, adapted.box)
        val updated = checkNotNull(adapted.taggedDisplayReplay)
        assertSame(plain, updated.body)
        assertEquals(red.argb xor 0xFF, updated.tags.single().box.glyphs.single().paintColor?.argb)
        assertEquals(red, tag.box.glyphs.single().paintColor)
    }

    @Test
    fun separatedFillsRespectGapsAndTouchingFillsUseLastPaintedEdge() {
        fun fill(left: Float, right: Float, red: Int) = MathRulePlacement(
            left = left, top = -10f, right = right, bottom = 0f, sourceRange = SourceRange(0, 1),
            paintColor = MathPaintColor(red, 0, 0), paintLayer = MathPaintLayer.Background,
        )
        val rules = listOf(fill(0f, 10f, 1), fill(20f, 30f, 2), fill(40f, 50f, 3))
        val box = MathBox(
            width = 60f, ascent = 10f, descent = 5f, inkBounds = MathRect(0f, -10f, 60f, 5f),
            glyphs = listOf(10f, 15f, 20f, 30f, 50f).map { glyph(it - 5f, null) } +
                glyph(20f, null).copy(baselineY = 20f),
            rules = rules, range = SourceRange(0, 1),
        )
        val adapter = MathAuthorColorAdapter { color, role, backdrop ->
            if (role == MathAuthorColorRole.InheritedOnAuthorBackground) backdrop else color
        }
        fun coveredBy(box: MathBox) = layoutResultOf(box).adaptAuthorColors(adapter, 0, -1)
            .box.glyphs.map { it.paintColor?.red }
        assertEquals(listOf(1, null, 2, 2, 3, null), coveredBy(box))
        assertEquals(listOf(1, null, 2, 4, 3, null), coveredBy(box.copy(rules = rules + fill(30f, 35f, 4))))
        assertEquals(listOf(1, null, 2, 4, 3, null), coveredBy(box.copy(rules = rules.take(2) + fill(30f, 35f, 4) + rules.last())))
    }

    @Test
    fun groupsReadPlacementsOnceForIndexingAndIncludeBothGlyphsAndRules() {
        val count = 64
        var reads = 0
        val glyphs = object : AbstractList<MathGlyphPlacement>() {
            override val size = count
            override fun get(index: Int): MathGlyphPlacement {
                reads++
                return glyph(index * 40f, null).copy(constructionGroupId = index)
            }
        }
        val groups = List(count) {
            MathConstructionPaintGroup(
                id = it,
                kind = MathConstructionPaintKind.Radical,
                shapeKind = MathConstructionShapeKind.Variant,
                sourceRange = SourceRange(0, 1),
                outlinePolicy = MathConstructionOutlinePolicy.RequireOutlineUnion,
            )
        }
        val rules = List(count) {
            val x = it * 40f
            MathRulePlacement(
                left = x + 10f, top = -8f, right = x + 30f, bottom = -7f,
                sourceRange = SourceRange(0, 1), constructionGroupId = it,
            )
        }
        // The first outline is centered at 15, outside both the glyph and overbar centers.
        val fill = MathRulePlacement(
            left = 14f, top = -10f, right = 16f, bottom = 0f, sourceRange = SourceRange(0, 1),
            paintColor = MathPaintColor(1, 2, 3), paintLayer = MathPaintLayer.Background,
        )
        val box = MathBox(
            width = count * 40f, ascent = 10f, descent = 5f, inkBounds = MathRect(0f, -10f, count * 40f, 5f),
            glyphs = glyphs, rules = rules + fill, range = SourceRange(0, 1), constructionPaintGroups = groups,
        )
        val result = layoutResultOf(box).adaptAuthorColors(
            { color, role, backdrop -> if (role == MathAuthorColorRole.InheritedOnAuthorBackground) backdrop else color },
            0, -1,
        )
        assertTrue(reads <= 3 * count, "Expected a bounded number of passes, got $reads reads")
        assertEquals(fill.paintColor, result.box.constructionPaintGroups.first().paintColor)
        assertTrue(result.box.constructionPaintGroups.drop(1).all { it.paintColor == null })
    }

    @Test
    fun interleavedRulesUseAdaptedFillsOnceAndKeepUnchangedPlacements() {
        val outer = MathRulePlacement(
            0f, -10f, 100f, 5f, SourceRange(0, 1),
            paintColor = MathPaintColor(1, 2, 3),
            paintLayer = MathPaintLayer.Background,
            paintRole = MathRulePaintRole.BackgroundFill,
        )
        val inner = outer.copy(left = 20f, right = 60f, paintColor = MathPaintColor(4, 5, 6))
        val border = inner.copy(
            paintLayer = MathPaintLayer.Foreground,
            paintRole = MathRulePaintRole.Border,
            paintColor = MathPaintColor(7, 8, 9),
        )
        val implicit = border.copy(paintColor = null)
        val rules = listOf(implicit, border, outer, implicit, inner)
        val result = layoutResultOf(
            MathBox(100f, 10f, 5f, MathRect(0f, -10f, 100f, 5f), emptyList(), rules, SourceRange(0, 1)),
        )
        assertSame(result, result.adaptAuthorColors({ color, _, _ -> color }, 0, -1))

        val calls = mutableListOf<Call>()
        val adapted = result.adaptAuthorColors({ color, role, backdrop ->
            calls += Call(color, role, backdrop)
            color xor 0xff
        }, 0, -1).box.rules
        val outerArgb = checkNotNull(outer.paintColor).argb
        val innerArgb = checkNotNull(inner.paintColor).argb
        val borderArgb = checkNotNull(border.paintColor).argb
        assertEquals(
            listOf(
                Call(outerArgb, MathAuthorColorRole.AuthorBackground, 0),
                Call(innerArgb, MathAuthorColorRole.AuthorBackground, outerArgb xor 0xff),
                Call(borderArgb, MathAuthorColorRole.Border, innerArgb xor 0xff),
            ),
            calls,
        )
        assertSame(implicit, adapted[0])
        assertSame(implicit, adapted[3])
        assertEquals(borderArgb xor 0xff, adapted[1].paintColor?.argb)
        assertEquals(outerArgb xor 0xff, adapted[2].paintColor?.argb)
        assertEquals(innerArgb xor 0xff, adapted[4].paintColor?.argb)
        assertSame(rules, result.box.rules)
    }

    @Test
    fun unchangedPaintPreservesLazyRulesThatCreateFreshPlacementsOnEachRead() {
        val rules = object : AbstractList<MathRulePlacement>() {
            override val size = 2
            override fun get(index: Int) = MathRulePlacement(
                0f, -8f, 10f, 2f, SourceRange(0, 1),
                paintColor = MathPaintColor(index, 2, 3),
                paintLayer = if (index == 0) MathPaintLayer.Foreground else MathPaintLayer.Background,
            )
        }
        val source = layoutResultOf(
            MathBox(10f, 8f, 2f, MathRect(0f, -8f, 10f, 2f), emptyList(), rules, SourceRange(0, 1)),
        )
        val calls = mutableListOf<Call>()
        val adapted = source.adaptAuthorColors({ color, role, backdrop ->
            calls += Call(color, role, backdrop)
            color
        }, 0, -1)
        assertSame(source, adapted)
        assertSame(rules, adapted.box.rules)
        val fill = MathPaintColor(1, 2, 3).argb
        assertEquals(
            listOf(
                Call(fill, MathAuthorColorRole.AuthorBackground, 0),
                Call(MathPaintColor(0, 2, 3).argb, MathAuthorColorRole.ForegroundOnAuthorBackground, fill),
            ),
            calls,
        )
    }

    private fun glyph(x: Float, paint: MathPaintColor?) = MathGlyphPlacement(
        glyphId = 1u,
        x = x,
        baselineY = 0f,
        advance = 10f,
        inkBounds = MathRect(0f, -8f, 10f, 0f),
        fontSizePx = 20f,
        sourceRange = SourceRange(0, 1),
        style = MathStyle.Display,
        paintColor = paint,
    )

    private fun layoutResultOf(box: MathBox) = org.tiqian.math.core.MathLayoutResult(
        source = "x",
        mode = org.tiqian.math.core.MathMode.Display,
        initialStyle = MathStyle.Display,
        box = box,
        fragments = emptyList(),
        breakOpportunities = emptyList(),
        diagnostics = emptyList(),
        lineMetrics = org.tiqian.math.core.MathFormulaLineMetrics(
            fontAscentPx = 10f,
            fontDescentPx = 5f,
            fontLineGapPx = 0f,
            mathLeadingPx = 0f,
            inkAscentPx = 10f,
            inkDescentPx = 5f,
            logicalAscentPx = 10f,
            logicalDescentPx = 5f,
        ),
        decisions = emptyList(),
        debugDumpRenderer = { "" },
        fontSizePx = 20f,
        resourceLimits = MathResourceLimits.Default,
    )
}
