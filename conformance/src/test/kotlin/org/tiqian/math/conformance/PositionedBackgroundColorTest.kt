package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathPaintColor
import org.tiqian.math.layout.MathAuthorColorAdapter
import org.tiqian.math.layout.MathAuthorColorRole
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.MathLayoutOptions
import org.tiqian.math.layout.adaptAuthorColors

class PositionedBackgroundColorTest {
    private val fill = MathPaintColor(204, 170, 255)
    private val inheritBackdrop = MathAuthorColorAdapter { color, role, backdrop ->
        if (role == MathAuthorColorRole.InheritedOnAuthorBackground) backdrop else color
    }

    @Test
    fun translatedConstructionUsesTheSameBackgroundInBodyAndFragment() {
        conformanceBackend.openLeteFace().use { face ->
            val result = MathLayoutEngine(face).layout("aa+\\bbox[#CAF]{\\sqrt{x}}", MathLayoutOptions(fontSizePx = 32f))
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            val adapted = result.adaptAuthorColors(inheritBackdrop, 0, -1)
            val fragment = adapted.fragments.last().box
            assertEquals(fill, fragment.constructionPaintGroups.single().paintColor)
            assertEquals(fill, adapted.box.constructionPaintGroups.single().paintColor)
            assertEquals(fill, adapted.box.glyphs.last().paintColor)
            assertTrue(adapted.box.glyphs.take(3).all { it.paintColor == null })
            assertEquals(result.box.inkBounds, adapted.box.inkBounds)
        }
    }

    @Test
    fun numeratorAndDenominatorSampleTheirPositionedInkOnce() {
        fun checkForeground(box: MathBox) {
            val glyphs = box.glyphs.filter { it.constructionGroupId == null }
            assertTrue(glyphs.any { it.baselineY < 0f } && glyphs.any { it.baselineY > 0f })
            for (glyph in glyphs) assertEquals(fill, glyph.paintColor)
        }
        conformanceBackend.openLeteFace().use { face ->
            val result = MathLayoutEngine(face).layout("\\bbox[#CAF]{\\frac{x_i}{\\sqrt{z}}}")
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            val adapted = result.adaptAuthorColors(inheritBackdrop, 0, -1)
            checkForeground(adapted.box)
            checkForeground(adapted.fragments.single().box)
        }
    }
}
