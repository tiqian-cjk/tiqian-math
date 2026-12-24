package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.MathTeXCleanBoxEvidence
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.MathFontFace
import org.tiqian.math.font.MathGlyphBoundsSource
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.layout.MathLayoutEngine

class TableCleanMetricsTest {
    @Test
    fun tableRetainsCellEvidenceInRowOrderWithMixedOutlineSources() {
        val source = """\begin{array}{cc}x&z\\\hline x&z\end{array}"""
        conformanceBackend.openLeteFace().use { face ->
            val measurements = mutableListOf<Int>()
            val mixed = object : MathFontFace by face {
                override fun measureGlyphOutlineBounds(
                    glyphId: UShort,
                    fontSizePx: Float,
                    style: MathStyle,
                    sourceRange: SourceRange,
                ): MeasuredMathRun {
                    measurements += sourceRange.start
                    val run = face.measureGlyphOutlineBounds(glyphId, fontSizePx, style, sourceRange)
                    return if (source[sourceRange.start] == 'x') {
                        run.copy(boundsSource = MathGlyphBoundsSource.FontReported)
                    } else {
                        run.copy(boundsSource = MathGlyphBoundsSource.Outline)
                    }
                }
            }
            val result = MathLayoutEngine(mixed).layout(source)
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            assertEquals(listOf(source.indexOf('x'), source.indexOf('z')), measurements)

            val table = result.fragments.single().box
            assertEquals(1, table.rules.size)
            assertEquals(table.ascent, table.texCleanBoxMetrics.ascent)
            assertEquals(table.descent, table.texCleanBoxMetrics.descent)
            // The first cell completes before the second contributes its outline.
            // The separator is painted by the table itself and adds no cell evidence.
            assertEquals(
                listOf(
                    MathTeXCleanBoxEvidence.FontReportedGlyphBounds,
                    MathTeXCleanBoxEvidence.CompletedChildBox,
                    MathTeXCleanBoxEvidence.GlyphOutline,
                ),
                table.texCleanBoxMetrics.evidence.toList(),
            )
        }
    }
}
