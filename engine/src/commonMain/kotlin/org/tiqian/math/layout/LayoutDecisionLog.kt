package org.tiqian.math.layout

import org.tiqian.math.core.MathLayoutDecision
import org.tiqian.math.core.SourceRange

/**
 * Only final layout contributes to the public explanation. A measuring pass may request
 * script evidence for its own label, independently of any enclosing measurement.
 */
internal class LayoutDecisionLog {
    private val committed = ArrayList<MathLayoutDecision>()
    val entries: List<MathLayoutDecision> get() = committed

    private class Probe(val scripts: MutableList<String>?)
    private var probe: Probe? = null

    fun <T> measuring(scripts: MutableList<String>?, block: () -> T): T {
        val outer = probe
        probe = Probe(scripts)
        try {
            return block()
        } finally {
            probe = outer
        }
    }

    val recording: Boolean get() = probe == null

    inline fun record(create: () -> MathLayoutDecision) {
        if (recording) committed.add(create())
    }

    fun record(name: String, range: SourceRange, details: Array<out Pair<String, Any?>>) {
        record { MathLayoutDecision(name, range, fields(details)) }
    }

    fun scriptPlacement(range: SourceRange, vararg details: Pair<String, Any?>) {
        val current = probe
        if (current == null) {
            record("OpenTypeMathScriptPlacement", range, details)
        } else {
            current.scripts?.add(fields(details).toString())
        }
    }

    private fun fields(details: Array<out Pair<String, Any?>>): Map<String, String> =
        buildMap(details.size) {
            for ((key, value) in details) put(key, value.toString())
        }
}
