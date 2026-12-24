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
        record { MathLayoutDecision(name, range, fields(details)) }
    }

    /** Write large explanations directly in replay order, only for the final layout. */
    inline fun record(
        name: String,
        range: SourceRange,
        capacity: Int,
        write: MutableMap<String, String>.() -> Unit,
    ) {
        record { MathLayoutDecision(name, range, buildMap(capacity, write)) }
    }

    /** Width-only probes never build the script explanation or evaluate its fields. */
    inline fun scriptPlacement(
        range: SourceRange,
        capacity: Int = 4,
        write: MutableMap<String, String>.() -> Unit,
    ) {
        val sink = scriptSink
        if (!recording && sink == null) return
        val details = buildMap(capacity, write)
        if (sink != null) {
            sink.add(details.toString())
        } else {
            committed.add(MathLayoutDecision("OpenTypeMathScriptPlacement", range, details))
        }
    }

    private fun fields(details: Array<out Pair<String, Any?>>): Map<String, String> =
        buildMap(details.size) {
            for ((key, value) in details) put(key, value.toString())
        }
}

/** Store the string directly, without a Pair and vararg array for each explanation. */
internal fun MutableMap<String, String>.putDetail(name: String, value: Any?) {
    put(name, value.toString())
}

internal fun MutableMap<String, String>.putDetail(name: String, value: Float) {
    put(name, value.toString())
}
