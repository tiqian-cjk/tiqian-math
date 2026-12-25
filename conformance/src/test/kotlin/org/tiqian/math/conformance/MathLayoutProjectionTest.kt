package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathLayoutDecision
import org.tiqian.math.core.MathTeXCleanBoxEvidence
import org.tiqian.math.core.SourceRange
import org.tiqian.math.layout.MathLayoutEngine

class MathLayoutProjectionTest {
    @Test
    fun singleGroupKeepsCompletedGeometryAndDistinctOuterRanges() {
        conformanceBackend.openLeteFace().use { face ->
            conformanceBackend.openSingleFaceTextProvider(
                MathFaceId("group-text"), conformanceBackend.loadLeteBytes(),
            ).use { text ->
                val engine = MathLayoutEngine(face, textRunProvider = text)
                val prefix = "\\color{red}"
                val depth = 24
                for (body in listOf("", "x+y", "\\sqrt{x}+\\cancel{y}", "\\!x+\\text{ab}")) {
                    val source = prefix + "{".repeat(depth) + body + "}".repeat(depth)
                    val layout = engine.layout(source)
                    assertTrue(layout.diagnostics.isEmpty(), layout.diagnostics.toString())
                    val group = layout.fragments.single().box
                    val outer = layout.box
                    assertEquals(SourceRange(0, source.length), outer.range)
                    assertEquals(SourceRange(prefix.length, source.length), group.range)
                    assertEquals(group.copy(range = outer.range), outer)
                    assertSame(group.glyphs, outer.glyphs)
                    assertSame(group.rules, outer.rules)
                    assertEquals(group.texCleanBoxMetrics.evidence.toList(), outer.texCleanBoxMetrics.evidence.toList())
                    assertTrue(MathTeXCleanBoxEvidence.CompletedChildBox in outer.texCleanBoxMetrics.evidence)
                    val groups = layout.decisions.filter { it.name == "TeXOrdSubMlist" }
                    assertEquals(
                        (depth - 1 downTo 0).map { SourceRange(prefix.length + it, source.length - it) },
                        groups.takeLast(depth).map { it.range },
                    )
                }
            }
        }
    }

    @Test
    fun debugDumpPreservesFieldOrderEmptyValuesAndTheCurrentCopiedResult() {
        conformanceBackend.openLeteFace().use { face ->
            val original = MathLayoutEngine(face).layout("x+y")
            val originalDump = original.debugDump
            val copy = original.copy(
                decisions = listOf(
                    MathLayoutDecision("empty", SourceRange(0, 0), emptyMap()),
                    MathLayoutDecision("fields", SourceRange(0, 2), linkedMapOf("z" to "", "a" to "α β")),
                ),
            )
            val lines = copy.debugDump.lines()
            assertEquals(
                listOf("decision empty range=0..0 ", "decision fields range=0..2 z= a=α β"),
                lines.filter { it.startsWith("decision ") },
            )
            assertEquals(
                originalDump.lines().filterNot { it.startsWith("decision ") },
                lines.filterNot { it.startsWith("decision ") },
            )
            assertSame(originalDump, original.debugDump)
        }
    }
}
