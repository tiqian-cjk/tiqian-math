package org.tiqian.math.layout

import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathExtensibleArrow
import org.tiqian.math.core.MathNode
import org.tiqian.math.core.MathStyle

/**
 * amsmath paints labels in the surrounding script styles but measures both in fixed scriptstyle.
 * Retain just the evidence the arrow needs, shared by the arrows nested in one outer arrow.
 * A measurement never supplies paint groups, host text handles or a box for final replay.
 */
internal class ArrowLabelMeasurements {
    class Metrics(
        val width: Float,
        val glyphs: String,
        val scriptPlacements: List<String>,
        val diagnostics: List<MathDiagnostic>,
    )

    class Labels(
        val upper: LaidNode,
        val lower: LaidNode?,
        val measuredUpper: Metrics,
        val measuredLower: Metrics?,
    )

    // Include the label itself. A macro can emit several different labels with one source range.
    private data class Key(
        val node: MathNode,
        val alphabet: MathAlphabetOverride?,
        val scale: Float,
    )

    private val entries = HashMap<Key, ExtenderBudget.Measurement<Metrics>>()

    fun layout(
        pass: MathLayoutPass,
        arrow: MathExtensibleArrow,
        alphabet: MathAlphabetOverride?,
        upperStyle: MathStyle,
        lowerStyle: MathStyle,
    ): Labels {
        val start = pass.decisions.size
        val diagnosticStart = pass.diagnostics.size
        val hostRequests = pass.hostTextRequests
        val canCapture = upperStyle == MathStyle.Script && pass.decisionLog.recording
        val replay = if (canCapture) pass.taggedDisplay.mark() else null
        val capture = if (canCapture) {
            pass.extenders.measure { pass.layoutNode(arrow.above, upperStyle, alphabet) }
        } else null
        val upper = capture?.value ?: pass.layoutNode(arrow.above, upperStyle, alphabet)
        val end = pass.decisions.size
        val stable = diagnosticStart == pass.diagnostics.size && hostRequests == pass.hostTextRequests
        val lower = arrow.below?.let { pass.layoutNode(it, lowerStyle, alphabet).completedTeXMathField() }

        // Measure only after both painted labels. Even a matching style may now have a different
        // extender quota or tagged-display context. Host text is stateful and must be asked again.
        val measuredUpper = if (capture != null && stable && replay != null && pass.taggedDisplay.matches(replay) &&
            pass.extenders.reuse(capture) != null
        ) {
            val metrics = upper.metrics(pass.decisionLog.committedScripts(start, end), emptyList())
            entries[Key(arrow.above, alphabet, pass.userSizeScale)] = capture.withValue(metrics)
            metrics
        } else {
            measure(pass, arrow.above, alphabet)
        }
        val measuredLower = arrow.below?.let { measure(pass, it, alphabet) }
        for (diagnostic in measuredUpper.diagnostics) {
            if (diagnostic !in pass.diagnostics) pass.diagnostics += diagnostic
        }
        for (diagnostic in measuredLower?.diagnostics.orEmpty()) {
            if (diagnostic !in pass.diagnostics) pass.diagnostics += diagnostic
        }
        return Labels(upper.completedTeXMathField(), lower, measuredUpper, measuredLower)
    }

    private fun LaidNode.metrics(scripts: List<String>, diagnostics: List<MathDiagnostic>) = Metrics(
        width = completedTeXScriptFieldWidth(),
        glyphs = box.glyphs.joinToString(",") { "${it.glyphId}@${it.fontSizePx}:${it.advance}" },
        scriptPlacements = scripts,
        diagnostics = diagnostics,
    )

    private fun measure(pass: MathLayoutPass, node: MathNode, alphabet: MathAlphabetOverride?): Metrics {
        val key = Key(node, alphabet, pass.userSizeScale)
        val cached = entries[key]
        if (cached != null) pass.extenders.reuse(cached)?.let { return it }
        val measured = pass.extenders.measure { probe(pass, node, alphabet) }
        entries[key] = measured
        return measured.value
    }

    private fun probe(pass: MathLayoutPass, node: MathNode, alphabet: MathAlphabetOverride?): Metrics {
        val scripts = mutableListOf<String>()
        return pass.probeLayout(keepResourceDiagnostics = false, scriptPlacements = scripts) {
            val diagnosticStart = pass.diagnostics.size
            val label = pass.layoutNode(node, MathStyle.Script, alphabet)
            label.metrics(scripts, pass.diagnostics.subList(diagnosticStart, pass.diagnostics.size).toList())
        }
    }
}
