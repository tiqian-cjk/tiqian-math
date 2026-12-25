package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathMode
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.MathLayoutOptions

class TableAndTagPlacementTest {
    @Test
    fun flattenedDisplayUsesTheReplayOrderAndOffsetsForPinnedClausesAndMultipleTags() {
        conformanceBackend.openLeteFace().use { face ->
            conformanceBackend.openSingleFaceTextProvider(
                MathFaceId("tag-text"), conformanceBackend.loadLeteBytes(),
            ).use { text ->
                val engine = MathLayoutEngine(face, textRunProvider = text)
                fun checkReplay(source: String, viewport: Float, clauseCount: Int, tagCount: Int) {
                    val result = engine.layout(
                        source,
                        MathLayoutOptions(
                            mode = MathMode.Display, fontSizePx = 24f, displayWidthPx = viewport, softWrapDisplay = true,
                        ),
                    )
                    assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
                    val replay = assertNotNull(result.taggedDisplayReplay)
                    assertEquals(clauseCount, replay.pinnedClauses.size)
                    assertEquals(tagCount, replay.tags.size)
                    val layers = buildList {
                        add(Triple(replay.body, replay.bodyLogicalX, 0f))
                        for (clause in replay.pinnedClauses) {
                            assertEquals(clause.sourceRange, clause.box.range)
                            add(Triple(clause.box, clause.logicalX, clause.baselineY))
                        }
                        for (tag in replay.tags) add(Triple(tag.box, tag.logicalX, tag.baselineY))
                    }
                    assertProjection(result.fragments.single().box, layers)
                }

                checkReplay("""\rule{20em}{1em},\sqrt{x}\tag{1}""", 160f, clauseCount = 1, tagCount = 1)
                checkReplay(
                    """\begin{align*}a&=\sqrt{b}\tag{1}\\c&=\frac{d}{e}\tag{2}\end{align*}""",
                    440f, clauseCount = 0, tagCount = 2,
                )
            }
        }
    }

    private fun assertProjection(box: MathBox, layers: List<Triple<MathBox, Float, Float>>) {
        assertEquals(
            layers.flatMap { (child, x, y) ->
                child.glyphs.map { it.copy(x = it.x + x, baselineY = it.baselineY + y, inkBounds = it.inkBounds.translated(x, y)) }
            },
            box.glyphs,
        )
        assertEquals(
            layers.flatMap { (child, x, y) ->
                child.hostTextRuns.map {
                    it.copy(x = it.x + x, baselineY = it.baselineY + y, inkBounds = it.inkBounds.translated(x, y))
                }
            },
            box.hostTextRuns,
        )
        assertEquals(
            layers.flatMap { (child, x, y) ->
                child.rules.map { it.copy(left = it.left + x, top = it.top + y, right = it.right + x, bottom = it.bottom + y) }
            },
            box.rules,
        )
        assertEquals(layers.flatMap { it.first.constructionPaintGroups }, box.constructionPaintGroups)
    }

    @Test
    fun arrayRulesStayBetweenTheirRowsInPaintOrder() {
        conformanceBackend.openLeteFace().use { face ->
            val source = """\begin{array}{c}\sqrt{x}\\\hline\frac{a}{b}\\\hline\sqrt{y}\end{array}"""
            val result = MathLayoutEngine(face).layout(source)
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            val rules = result.box.rules
            assertEquals(5, rules.size)
            assertEquals(source.indexOf("\\hline"), rules[1].sourceRange.start)
            assertEquals(source.lastIndexOf("\\hline"), rules[3].sourceRange.start)
            assertEquals(result.box.constructionPaintGroups.map { it.id }, rules.mapNotNull { it.constructionGroupId })
            assertTrue(rules.zipWithNext().all { (previous, next) -> previous.bottom <= next.top })
        }
    }
}
