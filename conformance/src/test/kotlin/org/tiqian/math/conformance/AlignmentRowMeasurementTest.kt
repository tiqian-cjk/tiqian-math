package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathHostTextRunId
import org.tiqian.math.core.MathMode
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.font.MathFontFace
import org.tiqian.math.font.MathHostTextBox
import org.tiqian.math.font.MathSymbolGlyphRequest
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.MathLayoutOptions
import org.tiqian.math.layout.constructionPaintOwnershipDiagnostics

class AlignmentRowMeasurementTest {
    private val display = MathLayoutOptions(mode = MathMode.Display, displayWidthPx = 500f, softWrapDisplay = true)

    private fun nested(depth: Int, body: String) =
        "\\begin{aligned}".repeat(depth) + body + "\\end{aligned}".repeat(depth)

    @Test
    fun nestedProbesBoundSymbolRequestsAndKeepExactlyOneExplanationPerRow() {
        conformanceBackend.openLeteFace().use { face ->
            var resolutions = 0
            val counting = object : MathFontFace by face {
                override fun resolveSymbol(request: MathSymbolGlyphRequest, fontSizePx: Float) =
                    face.resolveSymbol(request, fontSizePx).also { resolutions++ }
            }
            val depth = 10
            val source = nested(depth, "x")
            val expected = MathLayoutEngine(face).layout(source, display.copy(displayWidthPx = null))
            val result = MathLayoutEngine(counting).layout(source, display)
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            assertTrue(resolutions in 1..(depth + 1), "Resolved the leaf $resolutions times")
            assertEquals(depth, result.decisions.count { it.name == "TeXMathTable" })
            assertEquals(expected.box, result.box)
            assertEquals(expected.decisions, result.decisions)
        }
    }

    @Test
    fun joinedDeclarationsDoNotLeakIntoIndividuallyLaidCellsOrOtherViewports() {
        conformanceBackend.openLeteFace().use { face ->
            val engine = MathLayoutEngine(face)
            val body = "x=x=x=x=x=x=x"
            val width = engine.layout(body, display).box.visualWidth
            for (declaration in listOf("\\scriptstyle", "\\tiny")) {
                // The joined probe carries the first cell's declaration over the ampersand.
                // The final second cell starts in display style at the original size.
                val source = nested(1, "$declaration &" + nested(1, body))
                val prepared = engine.prepare(source)
                val small = engine.layout("$declaration $body", display).box.visualWidth
                assertTrue(small < width)
                val narrow = engine.layout(prepared, display.copy(displayWidthPx = (small + width) / 2f))
                assertTrue(narrow.diagnostics.isEmpty(), narrow.diagnostics.toString())
                assertEquals(1, narrow.decisions.count { it.name == "SingleRowAlignmentLineBreak" })
                assertEquals(1, narrow.decisions.count { it.name == "TeXMathTable" })
                val wide = engine.layout(prepared, display.copy(displayWidthPx = width * 2f))
                assertTrue(wide.diagnostics.isEmpty(), wide.diagnostics.toString())
                assertEquals(2, wide.decisions.count { it.name == "TeXMathTable" })
            }
        }
    }

    @Test
    fun cachedProbeStillPaysItsEntireExtenderCost() {
        conformanceBackend.openLeteFace().use { face ->
            val depth = 3
            val source = nested(depth, """\xrightarrow{abcdefghijklmno}""")
            val reference = MathLayoutEngine(face).layout(source, display)
            val arrow = reference.decisions.single { it.name == "AmsmathXeTeXExtensibleArrow" }
            val leaderCount = arrow.details.getValue("leaderCount").toInt()
            assertTrue(leaderCount > 0)
            // Each row accounts for both its discarded probe and the chosen layout.
            val cost = leaderCount * (1 shl depth)
            fun limited(limit: Int) = MathLayoutEngine(
                face, resourceLimits = MathResourceLimits.Default.copy(maximumExtenderCount = limit),
            ).layout(source, display)

            val exact = limited(cost)
            assertTrue(exact.diagnostics.isEmpty(), exact.diagnostics.toString())
            assertEquals(reference.box, exact.box)
            assertEquals(reference.decisions, exact.decisions)
            assertEquals(listOf(1), exact.box.constructionPaintGroups.map { it.id })
            assertTrue(exact.box.constructionPaintOwnershipDiagnostics().isEmpty())

            val rejected = limited(cost - 1)
            assertEquals(listOf(DiagnosticCode.ExtenderCountLimitExceeded), rejected.diagnostics.map { it.code })
            assertTrue(rejected.box.constructionPaintGroups.isEmpty())
        }
    }

    @Test
    fun retainedProbeFailuresPrecedeOrdinaryDiagnosticsOnce() {
        conformanceBackend.openLeteFace().use { face ->
            val source = nested(3, """\text{a}\rule{10000em}{1em}""")
            val result = MathLayoutEngine(face).layout(source, display)
            assertEquals(
                listOf(DiagnosticCode.InvalidResolvedDimension, DiagnosticCode.MissingTextRunProvider),
                result.diagnostics.map { it.code },
            )
        }
    }

    @Test
    fun hostTextCallsInsideNestedRowsRetainTheirReplayIds() {
        conformanceBackend.openLeteFace().use { face ->
            var calls = 0
            val provider = MathTextRunProvider {
                calls++
                MathTextRunProviderResult.ReadyBox(
                    MathHostTextBox(
                        runId = MathHostTextRunId("run-$calls"),
                        width = 8f, ascent = 6f, descent = 2f,
                        inkBounds = MathRect(0f, -6f, 8f, 2f),
                    ),
                )
            }
            val source = nested(3, """\text{a}""")
            val result = MathLayoutEngine(face, textRunProvider = provider).layout(source, display)
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            assertEquals(8, calls)
            assertEquals("run-8", result.box.hostTextRuns.single().runId.value)
        }
    }
}
