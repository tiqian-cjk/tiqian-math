package org.tiqian.math.layout

import org.tiqian.math.core.MathLayoutDecision
import org.tiqian.math.core.SourceRange

/**
 * Only final layout contributes to the public explanation. A measuring pass may request
 * script evidence for its own label, independently of any enclosing measurement.
 */
internal class LayoutDecisionLog {
    private val numbers = DecisionNumbers()
    private val committed = ArrayList<MathLayoutDecision>()
    val entries: List<MathLayoutDecision> get() = committed

    var recording: Boolean = true
        private set
    private var scriptSink: MutableList<String>? = null

    fun <T> measuring(scripts: MutableList<String>?, block: () -> T): T {
        val wasRecording = recording
        val outerScripts = scriptSink
        recording = false
        scriptSink = scripts
        try {
            return block()
        } finally {
            recording = wasRecording
            scriptSink = outerScripts
        }
    }

    inline fun record(create: () -> MathLayoutDecision) {
        if (recording) committed.add(create())
    }

    fun record(name: String, range: SourceRange, details: Array<out Pair<String, Any?>>) {
        record(name, range, details.size) {
            for ((key, value) in details) putDetail(key, value)
        }
    }

    /** Capture fields in replay order, only for the final layout. */
    inline fun record(
        name: String,
        range: SourceRange,
        capacity: Int,
        write: DecisionFields.() -> Unit,
    ) {
        record { MathLayoutDecision(name, range, decisionFields(capacity, write)) }
    }

    private inline fun decisionFields(
        capacity: Int,
        write: DecisionFields.() -> Unit,
    ): Map<String, String> = buildMap(capacity) { DecisionFields(this, numbers).write() }

    /** Width-only probes never build the script explanation or evaluate its fields. */
    inline fun scriptPlacement(
        range: SourceRange,
        capacity: Int = 4,
        write: DecisionFields.() -> Unit,
    ) {
        val sink = scriptSink
        if (!recording && sink == null) return
        val details = decisionFields(capacity, write)
        if (sink != null) {
            sink.add(details.toString())
        } else {
            committed.add(MathLayoutDecision("OpenTypeMathScriptPlacement", range, details))
        }
    }
}
