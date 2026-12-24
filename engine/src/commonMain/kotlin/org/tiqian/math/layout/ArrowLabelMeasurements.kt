package org.tiqian.math.layout

import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathNode
import org.tiqian.math.core.MathStyle
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride

/**
 * Each nested arrow lays out its labels in the current script style and also measures them
 * in fixed scriptstyle. Keep only the evidence the arrow needs from that second traversal.
 * A measurement never supplies paint groups, host text handles or a box for final replay.
 */
internal class ArrowLabelMeasurements {
    class Metrics(
        val width: Float,
        val glyphs: String,
        val scriptPlacements: List<String>,
        val diagnostics: List<MathDiagnostic>,
    )

    // Include the label itself. A macro can emit several different labels with one source range.
    private data class Key(
        val node: MathNode,
        val alphabet: MathAlphabetOverride?,
        val scale: Float,
    )

    private val entries = HashMap<Key, ExtenderBudget.Measurement<Metrics>>()

    fun measure(pass: MathLayoutPass, node: MathNode, alphabet: MathAlphabetOverride?): Metrics {
        val key = Key(node, alphabet, pass.userSizeScale)
        val cached = entries[key]
        if (cached != null) pass.extenders.reuse(cached)?.let { return it }
        val measured = pass.extenders.measure { probe(pass, node, alphabet) }
        entries[key] = measured
        return measured.value
    }

    private fun probe(pass: MathLayoutPass, node: MathNode, alphabet: MathAlphabetOverride?): Metrics =
        pass.probeLayout(keepResourceDiagnostics = false) {
            val decisionStart = pass.decisions.size
            val diagnosticStart = pass.diagnostics.size
            val label = pass.layoutNode(node, MathStyle.Script, alphabet)
            val scripts = buildList {
                for (index in decisionStart until pass.decisions.size) {
                    val decision = pass.decisions[index]
                    if (decision.name == "OpenTypeMathScriptPlacement") add(decision.details.toString())
                }
            }
            Metrics(
                width = with(pass) { label.completedTeXScriptFieldWidth() },
                glyphs = label.box.glyphs.joinToString(",") { "${it.glyphId}@${it.fontSizePx}:${it.advance}" },
                scriptPlacements = scripts,
                diagnostics = pass.diagnostics.subList(diagnosticStart, pass.diagnostics.size).toList(),
            )
        }
}
