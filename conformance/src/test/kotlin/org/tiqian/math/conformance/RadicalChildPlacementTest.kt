package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.tiqian.math.core.MathConstructionPaintKind
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathTeXCleanBoxEvidence
import org.tiqian.math.layout.MathLayoutEngine

class RadicalChildPlacementTest {
    @Test
    fun nestedSignsKeepTheirOwnOverbarsAndColorsAcrossFractionAndIndexPlacement() {
        conformanceBackend.openLeteFace().use { face ->
            conformanceBackend.openSingleFaceTextProvider(
                MathFaceId("radical-text"), conformanceBackend.loadLeteBytes(),
            ).use { text ->
                val engine = MathLayoutEngine(face, textRunProvider = text)
                for (index in listOf("", "[4]")) {
                    val source = "\\color{red}\\sqrt$index{\\frac{\\text{ab}}{\\color{blue}\\sqrt[3]{x_i}}}"
                    val result = engine.layout(source)
                    assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
                    val box = result.fragments.single().box
                    val groups = box.constructionPaintGroups
                    assertEquals(2, groups.size)
                    val (outer, inner) = groups
                    assertEquals(source.indexOf("\\sqrt"), outer.sourceRange.start)
                    assertEquals(source.lastIndexOf("\\sqrt"), inner.sourceRange.start)
                    assertTrue(outer.id != inner.id)
                    assertTrue(assertNotNull(outer.paintColor) != assertNotNull(inner.paintColor))
                    // Child rules precede the parent's rule. The fraction rule belongs to neither sign.
                    assertEquals(listOf(inner.id, null, outer.id), box.rules.map { it.constructionGroupId })
                    assertEquals(outer.paintColor, box.rules[1].paintColor)
                    for (group in groups) {
                        assertEquals(MathConstructionPaintKind.Radical, group.kind)
                        val bar = box.rules.single { it.constructionGroupId == group.id }
                        val sign = box.glyphs.filter { it.constructionGroupId == group.id }
                        assertTrue(sign.isNotEmpty())
                        assertTrue(sign.all { it.paintColor == group.paintColor })
                        assertEquals(group.sourceRange, bar.sourceRange)
                        assertEquals(group.paintColor, bar.paintColor)
                    }
                    val textGlyphs = box.glyphs.filter { it.hostTextDecision != null }
                    assertTrue(textGlyphs.isNotEmpty() || box.hostTextRuns.isNotEmpty())
                    assertTrue(textGlyphs.all { it.paintColor == outer.paintColor && it.baselineY < 0f })
                    assertTrue(box.hostTextRuns.all { it.paintColor == outer.paintColor && it.baselineY < 0f })
                    assertTrue(MathTeXCleanBoxEvidence.CompletedChildBox in box.texCleanBoxMetrics.evidence)
                }
            }
        }
    }
}
