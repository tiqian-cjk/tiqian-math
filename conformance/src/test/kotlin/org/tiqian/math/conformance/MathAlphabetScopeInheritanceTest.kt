package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.tiqian.math.core.MathPaintColor
import org.tiqian.math.layout.MathLayoutEngine

class MathAlphabetScopeInheritanceTest {
    @Test
    fun nestedAlphabetsInheritPaintAndSizeAndRestoreOuterDeclarations() {
        conformanceBackend.openFace(conformanceBackend.loadLeteFont()).use { face ->
            val source = """x\Large\color{red}\mathrm{a\mathbf{b\small\color{blue}c}d}e"""
            val result = MathLayoutEngine(face).layout(source)
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            val glyphs = result.box.glyphs
            assertEquals(listOf("x", "a", "b", "c", "d", "e"), glyphs.map {
                source.substring(it.sourceRange.start, it.sourceRange.endExclusive)
            })
            val red = MathPaintColor(255, 0, 0)
            val blue = MathPaintColor(0, 0, 255)
            assertEquals(listOf(null, red, red, blue, red, red), glyphs.map { it.paintColor })
            val large = glyphs[1].fontSizePx
            assertTrue(large > glyphs.first().fontSizePx)
            assertTrue(glyphs[3].fontSizePx < glyphs.first().fontSizePx)
            assertEquals(listOf(large, large, large), listOf(2, 4, 5).map { glyphs[it].fontSizePx })
        }
    }
}
