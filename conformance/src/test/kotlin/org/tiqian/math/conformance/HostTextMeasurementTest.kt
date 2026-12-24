package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathMode
import org.tiqian.math.core.MathTeXCleanBoxEvidence
import org.tiqian.math.core.MathTeXCleanBoxPolicy
import org.tiqian.math.font.MathFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.font.opentype.OpenTypeMathFont
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.MathLayoutOptions

class HostTextMeasurementTest {
    @Test
    fun aHostTextAtomAlreadyOwnsItsCleanMetricsBeforeHorizontalCompletion() {
        val hostId = MathFaceId("embedded-text")
        conformanceBackend.openLeteFace().use { face ->
            conformanceBackend.openHostTextProbe(hostId).use { provider ->
                var queries = 0
                val counting = object : MathFontFace by face {
                    override fun mathFontForOrNull(faceId: MathFaceId): OpenTypeMathFont? {
                        if (faceId == hostId) queries++
                        return face.mathFontForOrNull(faceId)
                    }
                }
                val result = MathLayoutEngine(counting, textRunProvider = provider).layout("""\text{rank}""")
                assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
                val run = provider.runs.single()
                val atom = result.fragments.single().box
                assertTrue(atom.glyphs.isNotEmpty())
                // Horizontal completion may query the paint evidence once per glyph.
                // The host atom itself has no need to measure mathematical outlines.
                assertTrue(queries <= atom.glyphs.size, "$queries queries for ${atom.glyphs.size} host glyphs")
                assertEquals(run.ascent, atom.ascent)
                assertEquals(run.descent, atom.descent)
                assertEquals(run.ascent, atom.texCleanBoxMetrics.ascent)
                assertEquals(run.descent, atom.texCleanBoxMetrics.descent)
                assertEquals(MathTeXCleanBoxPolicy.CompletedLayoutBox, atom.texCleanBoxMetrics.policy)
                assertEquals(setOf(MathTeXCleanBoxEvidence.HostTextRunMetrics), atom.texCleanBoxMetrics.evidence)
                assertEquals(atom.inkBounds, result.box.inkBounds)
            }
        }
    }

    @Test
    fun onlyTheFinalHostRunDescribesTextInsideNestedAlignmentProbes() {
        val hostId = MathFaceId("probe-text")
        conformanceBackend.openLeteFace().use { face ->
            conformanceBackend.openHostTextProbe(hostId).use { delegate ->
                val provider = MathTextRunProvider { request ->
                    val run = assertIs<MathTextRunProviderResult.Ready>(delegate.shapeTextAtom(request)).run
                    val call = delegate.runs.size
                    val glyphs = run.glyphs.map { glyph ->
                        glyph.copy(hostTextDecision = checkNotNull(glyph.hostTextDecision).copy(fontKey = "font-$call"))
                    }
                    MathTextRunProviderResult.Ready(run.copy(glyphs = glyphs, ascent = run.ascent + call))
                }
                val result = MathLayoutEngine(face, textRunProvider = provider).layout(
                    """\begin{aligned}\begin{aligned}\text{rank}\end{aligned}\end{aligned}""",
                    MathLayoutOptions(mode = MathMode.Display, displayWidthPx = 500f, softWrapDisplay = true),
                )
                assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
                assertEquals(4, delegate.runs.size)
                val details = result.decisions.single { it.name == "TeXEmbeddedText" }.details
                assertEquals("rank", details["text"])
                assertEquals(hostId.value, details["faceIds"])
                assertEquals("font-4", details["hostFontKeys"])
                assertEquals((delegate.runs.last().ascent + 4).toString(), details["logicalAscentPx"])
                assertEquals("null", details["textLocale"])
                assertEquals("", details["hostTextBoxIds"])
                assertTrue(result.box.glyphs.all { it.hostTextDecision?.fontKey == "font-4" })
            }
        }
    }
}
