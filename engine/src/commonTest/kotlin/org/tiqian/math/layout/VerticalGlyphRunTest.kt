package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import org.tiqian.math.core.*
import org.tiqian.math.font.MeasuredMathGlyph

class VerticalGlyphRunTest {
    @Test
    fun inkAndFallbackBoxRetainDifferentCentersOnEitherSideOfTheBaseline() {
        val above = run(-9f, -5f, -3f)
        assertEquals(-9f, above.inkTop)
        assertEquals(-3f, above.inkBottom)
        assertEquals(-9f, above.boxTop)
        assertEquals(0f, above.boxBottom)
        assertEquals(9f, above.boxHeight)

        val below = run(2f, 4f, 7f)
        assertEquals(2f, below.inkTop)
        assertEquals(7f, below.inkBottom)
        assertEquals(0f, below.boxTop)
        assertEquals(7f, below.boxBottom)
        assertEquals(7f, below.boxHeight)
    }

    @Test
    fun usePositionedBoundsRegardlessOfPartOrderAndKeepEmptyRunsAtTheOrigin() {
        val crossing = run(-1f, 2f, 5f)
        assertEquals(-1f, crossing.inkTop)
        assertEquals(5f, crossing.inkBottom)
        assertEquals(6f, crossing.boxHeight)
        val empty = VerticalGlyphRun(3f, emptyList())
        assertEquals(0f, empty.inkTop)
        assertEquals(0f, empty.inkBottom)
        assertEquals(0f, empty.boxHeight)
    }

    private fun run(top: Float, middle: Float, bottom: Float): VerticalGlyphRun {
        fun glyph(start: Float, end: Float) =
            MeasuredMathGlyph(1u, 0f, 3f, MathRect(0f, start, 3f, end))
                .place(SourceRange.Empty, MathStyle.Text, 12f)

        return VerticalGlyphRun(3f, listOf(glyph(middle, bottom), glyph(top, middle)))
    }
}
