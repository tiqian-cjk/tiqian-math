package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.tiqian.math.core.MathMode
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.MathLayoutOptions
import org.tiqian.math.layout.constructionPaintOwnershipDiagnostics
import org.tiqian.math.parser.MathMacroDefinition
import org.tiqian.math.parser.MathParser

class DisplayRowPlacementTest {
    @Test
    fun identicalRowsFromOneMacroKeepTheirOwnPaintGroups() {
        conformanceBackend.openLeteFace().use { face ->
            val source = """\sqrt{x}\\\sqrt{x}\\\sqrt{x}"""
            val engine = MathLayoutEngine(face, MathParser(listOf(MathMacroDefinition("rows", 0, source))))
            for (width in listOf(null, 300f, 12f)) {
                val options = MathLayoutOptions(mode = MathMode.Display, softWrapDisplay = true, displayWidthPx = width)
                val plain = engine.layout(source, options).box
                val expanded = engine.layout("""\rows""", options)
                val box = expanded.box
                val expected = plain.constructionPaintGroups.map { it.id }
                assertEquals(3, expected.distinct().size)
                assertEquals(expected, box.constructionPaintGroups.map { it.id })
                assertEquals(expected, box.rules.mapNotNull { it.constructionGroupId })
                assertEquals(expected, box.glyphs.mapNotNull { it.constructionGroupId }.distinct())
                assertEquals(plain.inkBounds, box.inkBounds)
                assertTrue(expanded.diagnostics.isEmpty(), expanded.diagnostics.toString())
                assertTrue(box.constructionPaintOwnershipDiagnostics().isEmpty())
            }
        }
    }
}
