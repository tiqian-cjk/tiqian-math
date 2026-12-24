package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathPaintColor
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange

class LayoutChildPaintTest {
    @Test
    fun inheritanceOnlyCopiesUncoloredPlacementsAndLeavesSharedChildrenUntouched() {
        val range = SourceRange(0, 1)
        val red = MathPaintColor(255, 0, 0)
        val blue = MathPaintColor(0, 0, 255)
        val ink = MathRect(0f, -3f, 2f, 1f)
        val glyph = MathGlyphPlacement(1u, -0f, -0f, 2f, ink, 12f, range, MathStyle.Text)
        val rule = MathRulePlacement(0f, -1f, 2f, 0f, range, paintColor = red)
        val protected = glyph.copy(paintColor = red)
        val box = MathBox(2f, 3f, 1f, ink, listOf(protected, glyph, protected), listOf(rule), range)

        val tinted = box.withInheritedPaintColor(blue)
        assertSame(protected, tinted.glyphs.first())
        assertSame(protected, tinted.glyphs.last())
        assertSame(box.rules, tinted.rules)
        assertEquals(glyph.copy(paintColor = blue), tinted.glyphs[1])
        assertNull(box.glyphs[1].paintColor)
        assertSame(tinted, tinted.withInheritedPaintColor(red))
    }

    @Test
    fun translatingAConstructionSetsOnlyItsOwnGroupAndPreservesSourceGeometry() {
        val range = SourceRange(1, 3)
        val ink = MathRect(-1f, -3f, 3f, 1f)
        val glyph = MathGlyphPlacement(2u, -0f, -0f, 2f, ink, 12f, range, MathStyle.Text)
        val sign = glyph.translated(0f, 0f, constructionGroupId = 6)
        assertEquals(0f.toRawBits(), sign.x.toRawBits())
        assertEquals(0f.toRawBits(), sign.baselineY.toRawBits())
        assertEquals(sign.copy(x = 2f, baselineY = -1f, inkBounds = MathRect(1f, -4f, 5f, 0f)), sign.translated(2f, -1f))
        assertEquals(6, sign.constructionGroupId)
        assertNull(glyph.constructionGroupId)
        assertEquals((-0f).toRawBits(), glyph.baselineY.toRawBits())
    }
}
