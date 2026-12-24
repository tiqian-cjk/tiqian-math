package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathHostTextPlacement
import org.tiqian.math.core.MathHostTextRunId
import org.tiqian.math.core.MathLineSegment
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange

class PlacementTranslationTest {
    private val glyph = MathGlyphPlacement(
        7u, 0f, 0f, 6f, MathRect(0f, -4f, 7f, 0f), 14f, SourceRange(0, 1), MathStyle.Display,
        constructionGroupId = 2,
    )

    @Test
    fun identityTranslationSharesOnlyUnchangedPlacements() {
        assertSame(glyph, glyph.translated(0f, 0f))
        assertEquals(glyph.copy(constructionGroupId = null), glyph.translated(0f, 0f, null))
        assertEquals(glyph.copy(constructionGroupId = 4), glyph.translated(0f, 0f, 4))
        assertEquals(
            glyph.copy(x = -2f, baselineY = 5f, inkBounds = MathRect(-2f, 1f, 5f, 5f)),
            glyph.translated(-2f, 5f),
        )
    }

    @Test
    fun translationPreservesIeeeAdditionForSignedZeroOnBothAxes() {
        val ink = glyph.inkBounds
        for (input in listOf(
            glyph.copy(x = -0f),
            glyph.copy(baselineY = -0f),
            glyph.copy(inkBounds = ink.copy(left = -0f)),
            glyph.copy(inkBounds = ink.copy(top = -0f)),
            glyph.copy(inkBounds = ink.copy(right = -0f)),
            glyph.copy(inkBounds = ink.copy(bottom = -0f)),
        )) {
            for (delta in listOf(0f, -0f)) {
                val expected = input.copy(
                    x = input.x + delta,
                    baselineY = input.baselineY + delta,
                    inkBounds = input.inkBounds.translated(delta, delta),
                )
                assertEquals(expected, input.translated(delta, delta))
            }
        }
    }

    @Test
    fun insetTranslationMatchesBothStepsForInkBaselinesAndStrokes() {
        val ink = MathRect(-0f, -0f, 2.2f, 0.25f)
        val placed = glyph.copy(x = 0.1f, baselineY = -0f, inkBounds = ink)
        val rule = MathRulePlacement(
            0.1f, -0f, 2.2f, 0.25f, glyph.sourceRange,
            lineSegment = MathLineSegment(0.1f, -0f, 2.2f, 0.25f, 0.5f),
        )
        val host = MathHostTextPlacement(
            MathHostTextRunId("a"), 0.1f, -0f, 3f, 2f, 0.5f, ink, glyph.sourceRange, MathFontWeight.Regular,
        )
        for (dx in listOf(-0f, 0.2f, 16_777_216f)) {
            for (dy in listOf(0f, -0f, -2.1f)) {
                for (outer in listOf(0f, 0.3f, 1f, -16_777_216f)) {
                    val offset = InsetTranslation(dx, dy, outer)
                    assertEquals(placed.translated(dx, dy).translated(outer, 0f), offset.glyph(placed))
                    assertEquals(placed.translated(dx, dy, 8).translated(outer, 0f), offset.glyph(placed, 8))
                    assertEquals(rule.translated(dx, dy).translated(outer, 0f), offset.rule(rule))
                    assertEquals(host.translated(dx, dy).translated(outer, 0f), offset.host(host))
                }
            }
        }
    }
}
