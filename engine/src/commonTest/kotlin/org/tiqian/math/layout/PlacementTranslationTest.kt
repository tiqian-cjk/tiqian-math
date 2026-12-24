package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathRect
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
}
