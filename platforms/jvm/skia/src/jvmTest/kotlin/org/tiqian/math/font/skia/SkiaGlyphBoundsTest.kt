package org.tiqian.math.font.skia

import org.jetbrains.skia.Rect
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.MathGlyphBoundsSource
import org.tiqian.math.font.stix.StixTwoMath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkiaGlyphBoundsTest {
    @Test
    fun designCoordinatesRetainFractionalExtremaButDiscardRoundTripNoise() {
        val bounds = Rect.makeLTRB(0.125f, -506.00003f, 750.00006f, 22.75f)
        val em = bounds.inEm(1000)
        for (size in listOf(17.6f, 40f, 1000f)) {
            assertEquals(
                MathRect(0.000125f * size, -0.506f * size, 0.750f * size, 0.02275f * size),
                em.atSize(size),
            )
        }
    }

    @Test
    fun scriptDigitDescenderSurvivesRasterHintingWithoutInflatingTheOutlineOrAdvance() {
        // The two ScriptScript forms of 3 descend 8 and 13 design units below the baseline.
        for ((font, depth) in listOf(LeteSansMath.load() to 8, StixTwoMath.load() to 13)) {
            SkiaMathFontFace(font).use { face ->
                val style = MathStyle.ScriptScript
                val range = SourceRange(0, 1)
                for (size in listOf(22f, 17.6f)) {
                    val shaped = face.shape("3", size, style, range).glyphs.single()
                    val paint = face.measureGlyph(shaped.glyphId, size, style, range).glyphs.single()
                    val outlined = face.measureGlyphOutlineBounds(shaped.glyphId, size, style, range)
                    assertEquals(MathGlyphBoundsSource.Outline, outlined.boundsSource)
                    val outline = outlined.glyphs.single()
                    assertEquals(depth.toFloat() / font.unitsPerEm * size, outline.inkBounds.bottom)
                    assertTrue(paint.inkBounds.bottom >= 2f)
                    assertEquals(shaped.inkBounds, paint.inkBounds)
                    assertEquals(shaped.advance, outline.advance)
                }
            }
        }
    }

    @Test
    fun paintEnvelopeKeepsWiderNativeBoundsAndExcludesEmptyGlyphs() {
        val outline = Rect.makeLTRB(-0.02f, -0.52f, 0.32f, 0.01f)
        val native = Rect.makeLTRB(-5f, -10f, 9f, 0f)
        assertEquals(MathRect(-5f, -12f, 9f, 2f), outline.paintBounds(20f, native))

        SkiaMathFontFace(LeteSansMath.load()).use { face ->
            val space = face.shape(" ", 40f, MathStyle.Text, SourceRange(0, 1)).glyphs.single()
            assertEquals(MathRect(0f, 0f, 0f, 0f), space.inkBounds)
            val measured = face.measureGlyphOutlineBounds(space.glyphId, 40f, MathStyle.Text, SourceRange(0, 1))
            assertEquals(MathGlyphBoundsSource.FontReported, measured.boundsSource)
            assertEquals(space.inkBounds, measured.glyphs.single().inkBounds)
        }
    }
}
