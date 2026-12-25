package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.DiagnosticSeverity
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathFormulaLineMetrics
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathList
import org.tiqian.math.core.MathMode
import org.tiqian.math.core.MathParseResult
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class MathFormulaCapabilityClassifierTest {
    private val warning = MathDiagnostic(
        DiagnosticCode.UnknownCommand, "a", SourceRange(0, 1), DiagnosticSeverity.Warning,
    )
    private val error = warning.copy(severity = DiagnosticSeverity.Error)
    private val missing = warning.copy(code = DiagnosticCode.MissingGlyph)

    @Test
    fun mergedDiagnosticsKeepEveryDistinctFieldAndSnapshotTheInputs() {
        val longer = warning.copy(range = SourceRange(0, 2))
        val later = warning.copy(range = SourceRange(1, 2))
        val otherMessage = warning.copy(message = "z")
        val first = mutableListOf(later, warning, otherMessage, longer)
        val second = mutableListOf(error, missing, warning.copy())
        val classifier = MathFormulaCapabilityClassifier
        val merged = classifier.mergeDiagnostics(first, second)
        val fallback = checkNotNull(classifier.classify(layoutResult(first), second))
        first.clear()
        second.clear()

        assertEquals(listOf(missing, error, warning, otherMessage, longer, later), merged)
        assertSame(warning, merged[2])
        assertEquals(merged, fallback.diagnostics)
        assertEquals(listOf(listOf(missing), listOf(error)), fallback.reasons.map { it.diagnostics })
        assertEquals(fallback, classifier.classify("ab", merged))
    }

    @Test
    fun preparedEvaluationsStopAtTheFirstBlockingStageAndKeepReadyWarnings() {
        val parseDiagnostics = mutableListOf(error)
        val layoutDiagnostics = mutableListOf(missing)
        val renderDiagnostics = mutableListOf(warning)
        var layouts = 0
        var inspections = 0
        val pipeline = object : MathFormulaProductionPipeline {
            override fun prepare(source: String) = MathPreparedFormula(
                MathParseResult(source, MathList(emptyList(), SourceRange(0, 2)), parseDiagnostics),
                MathResourceLimits.Default,
            )

            override fun layout(prepared: MathPreparedFormula, options: MathLayoutOptions): MathLayoutResult {
                layouts++
                return layoutResult(layoutDiagnostics)
            }
        }
        val engine = MathFormulaCapabilityEngine(pipeline) {
            inspections++
            renderDiagnostics
        }
        val invalid = engine.prepare("ab")
        parseDiagnostics.clear()
        assertEquals(listOf(error), invalid.evaluate().diagnostics)
        assertEquals(0, layouts)

        val prepared = engine.prepare("ab")
        val blocked = assertIs<MathFormulaCapabilityResult.FallbackRequired>(prepared.evaluate())
        assertEquals(0, inspections)
        layoutDiagnostics.clear()
        assertEquals(listOf(missing), blocked.diagnostics)

        val ready = assertIs<MathFormulaCapabilityResult.Ready>(prepared.evaluate())
        renderDiagnostics += missing
        assertEquals(listOf(warning), ready.diagnostics)
        val rejected = assertIs<MathFormulaCapabilityResult.FallbackRequired>(prepared.evaluate())
        assertEquals(listOf(missing, warning), rejected.diagnostics)
        assertEquals(2, inspections)
    }

    private fun layoutResult(diagnostics: List<MathDiagnostic>) = MathLayoutResult(
        source = "ab",
        mode = MathMode.Inline,
        initialStyle = MathStyle.Text,
        box = MathBox(0f, 0f, 0f, MathRect(0f, 0f, 0f, 0f), emptyList(), emptyList(), SourceRange(0, 2)),
        fragments = emptyList(),
        breakOpportunities = emptyList(),
        diagnostics = diagnostics,
        lineMetrics = MathFormulaLineMetrics(8f, 2f, 0f, 0f, 8f, 2f, 8f, 2f),
        decisions = emptyList(),
        debugDumpRenderer = { "" },
        fontSizePx = 10f,
        resourceLimits = MathResourceLimits.Default,
    )
}
