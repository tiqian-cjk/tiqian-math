package org.tiqian.math.layout

import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.MathTable
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride

/** Only a row encountered during a probe may be measured again by the enclosing layout. */
internal fun MathLayoutPass.measureAlignmentRow(
    table: MathTable,
    style: MathStyle,
    alphabet: MathAlphabetOverride?,
    overwide: () -> Boolean,
): Boolean {
    // Arrow labels have their own measurement/diagnostic scope. Pending clauses have
    // independent geometry and replay handles that a fit decision cannot represent.
    if (arrowMeasurements != null || taggedDisplay.hasPendingClauses) return probeLayout(block = overwide)
    val rows = alignmentMeasurements
    if (decisionLog.recording && rows == null) return probeLayout(block = overwide)
    val measurements = rows ?: AlignmentRowMeasurements().also { alignmentMeasurements = it }
    return measurements.measure(this, table, style, alphabet, overwide)
}

/**
 * Nested single-row alignments probe the same subtree before laying it out. Retain only
 * the fit decision. The viewport and font are fixed for one pass, and the actual layout
 * still owns the placements, construction IDs, tags and public explanation. Outside label
 * probes, probeLayout retains each resource failure once, at its first occurrence.
 */
internal class AlignmentRowMeasurements {
    private class Key(
        private val table: MathTable,
        private val style: MathStyle,
        private val alphabet: MathAlphabetOverride?,
        pass: MathLayoutPass,
    ) {
        private val scale = pass.userSizeScale
        private val completing = pass.taggedDisplay.completionExpected
        private val baseline = pass.taggedDisplay.bodyLastBaselineY.toRawBits()

        // Hashing the data class would recursively walk the subtree on every lookup.
        // A range alone cannot identify a table emitted by a macro.
        override fun hashCode(): Int = table.range.hashCode()

        override fun equals(other: Any?): Boolean = other is Key && table === other.table &&
            style == other.style && alphabet == other.alphabet && scale == other.scale &&
            completing == other.completing && baseline == other.baseline
    }

    private val entries = HashMap<Key, ExtenderBudget.Measurement<Boolean>>()

    fun measure(
        pass: MathLayoutPass,
        table: MathTable,
        style: MathStyle,
        alphabet: MathAlphabetOverride?,
        overwide: () -> Boolean,
    ): Boolean {
        val key = Key(table, style, alphabet, pass)
        val cached = entries[key]
        if (cached != null) pass.extenders.reuse(cached)?.let { return it }
        if (pass.decisionLog.recording) return pass.probeLayout(block = overwide)

        val hostRequests = pass.hostTextRequests
        val measured = pass.extenders.measure { pass.probeLayout(block = overwide) }
        // A provider may allocate a fresh replay ID on each call, even in a discarded
        // probe. A request anywhere in the subtree also disqualifies all enclosing probes.
        if (hostRequests == pass.hostTextRequests) entries[key] = measured
        return measured.value
    }
}
