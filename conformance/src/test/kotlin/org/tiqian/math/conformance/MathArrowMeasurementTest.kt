package org.tiqian.math.conformance

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathHostTextRunId
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.MathStyle
import org.tiqian.math.font.MathFontFace
import org.tiqian.math.font.MathHostTextBox
import org.tiqian.math.font.MathSymbolGlyphRequest
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.MathLayoutOptions
import org.tiqian.math.layout.constructionPaintOwnershipDiagnostics
import org.tiqian.math.parser.MathMacroDefinition
import org.tiqian.math.parser.MathParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MathArrowMeasurementTest {
    @Test
    fun nestedArrowsReuseScriptMeasurementsButKeepIndependentPaintGroups() {
        conformanceBackend.openFace(conformanceBackend.loadLeteFont()).use { face ->
            var resolutions = 0
            val counting = object : MathFontFace by face {
                override fun resolveSymbol(request: MathSymbolGlyphRequest, fontSizePx: Float) =
                    face.resolveSymbol(request, fontSizePx).also { resolutions++ }
            }
            val depth = 9
            val source = "\\xrightarrow{".repeat(depth) + "x" + "}".repeat(depth)
            val result = MathLayoutEngine(counting).layout(source)
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            assertTrue(resolutions in 1..(2 * depth), "Resolved the single leaf $resolutions times")
            assertEquals(depth, result.box.constructionPaintGroups.size)
            assertEquals(depth, result.decisions.count { it.name == "AmsmathXeTeXExtensibleArrow" })
            assertTrue(result.box.constructionPaintOwnershipDiagnostics().isEmpty())
        }
    }

    @Test
    fun identicalScriptStyleReusesOnlyTheUpperMeasurementAndItsScriptEvidence() {
        conformanceBackend.openFace(conformanceBackend.loadLeteFont()).use { face ->
            var resolutions = 0
            val counting = object : MathFontFace by face {
                override fun resolveSymbol(request: MathSymbolGlyphRequest, fontSizePx: Float) =
                    face.resolveSymbol(request, fontSizePx).also { resolutions++ }
            }
            val engine = MathLayoutEngine(counting)
            val result = engine.layout("""\xrightarrow{x_i^2}""")
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            assertEquals(3, resolutions)
            val script = result.decisions.single { it.name == "OpenTypeMathScriptPlacement" }
            val arrow = result.decisions.single { it.name == "AmsmathXeTeXExtensibleArrow" }
            assertEquals(script.details.toString(), arrow.details["measurementScriptPlacements"])

            resolutions = 0
            engine.layout("""\xrightarrow[x]{y}""")
            assertEquals(3, resolutions) // The lower label is painted cramped, measured uncramped.
            resolutions = 0
            engine.layout("""\xrightarrow[x]{y}""", MathLayoutOptions(initialStyle = MathStyle.Script))
            assertEquals(4, resolutions) // Both are painted at a smaller size.
        }
    }

    @Test
    fun aStatefulHostStillReceivesTheSeparateMeasurementRequest() {
        conformanceBackend.openFace(conformanceBackend.loadLeteFont()).use { face ->
            var calls = 0
            val provider = MathTextRunProvider {
                val id = MathHostTextRunId("label-${++calls}")
                val width = if (calls == 1) 12f else 37f
                MathTextRunProviderResult.ReadyBox(
                    MathHostTextBox(id, width, 5f, 1f, MathRect(0f, -5f, width, 1f)),
                )
            }
            val result = MathLayoutEngine(face, textRunProvider = provider).layout("""\xrightarrow{\text{ab}}""")
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            assertEquals(2, calls)
            assertEquals(MathHostTextRunId("label-1"), result.box.hostTextRuns.single().runId)
            assertEquals(12f, result.box.hostTextRuns.single().width)
            val arrow = result.decisions.single { it.name == "AmsmathXeTeXExtensibleArrow" }
            assertEquals(37f.toString(), arrow.details["measuredUpperWidthPx"])
        }
    }

    @Test
    fun repeatedMeasurementCannotBypassTheExtenderBudget() {
        conformanceBackend.openFace(conformanceBackend.loadLeteFont()).use { face ->
            val source = "\\xrightarrow{\\xrightarrow{\\xrightarrow{abcdefghijklmno}}}"
            val result = MathLayoutEngine(face).layout(source)
            val painted = result.decisions.filter { it.name == "AmsmathXeTeXExtensibleArrow" }
            assertEquals(3, painted.size)
            val visibleCount = painted.sumOf { it.details.getValue("leaderCount").toInt() }
            assertTrue(visibleCount > 0)
            val limited = MathLayoutEngine(
                face, resourceLimits = MathResourceLimits.Default.copy(maximumExtenderCount = visibleCount),
            ).layout(source)
            assertTrue(limited.diagnostics.any { it.code == DiagnosticCode.ExtenderCountLimitExceeded })
        }
    }

    @Test
    fun macroLabelsWithOneSourceRangeDoNotShareDifferentMeasurements() {
        conformanceBackend.openFace(conformanceBackend.loadLeteFont()).use { face ->
            val source = "\\xrightarrow{\\xleftarrow{x}+\\xleftarrow{abcdef}}"
            val parser = MathParser(listOf(MathMacroDefinition("arrows", 0, source)))
            val engine = MathLayoutEngine(face, parser)
            fun widths(input: String) = engine.layout(input).decisions
                .filter { it.name == "AmsmathXeTeXExtensibleArrow" }
                .map { it.details.getValue("measuredUpperWidthPx") }
            val plain = widths(source)
            assertEquals(3, plain.size)
            assertTrue(plain.first() != plain[1])
            assertEquals(plain, widths("\\arrows"))
        }
    }
}
