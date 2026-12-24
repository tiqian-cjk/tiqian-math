package org.tiqian.math.conformance

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.font.MathFontFace
import org.tiqian.math.font.MathSymbolGlyphRequest
import org.tiqian.math.layout.MathLayoutEngine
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
