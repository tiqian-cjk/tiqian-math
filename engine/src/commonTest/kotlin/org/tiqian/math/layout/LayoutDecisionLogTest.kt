package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.tiqian.math.core.MathLayoutDecision
import org.tiqian.math.core.SourceRange

class LayoutDecisionLogTest {
    @Test
    fun probesCaptureOnlyTheirOwnScriptsAndSkipDiscardedFields() {
        val log = LayoutDecisionLog()
        val range = SourceRange(1, 4)
        val outer = mutableListOf<String>()
        val inner = mutableListOf<String>()
        log.record { MathLayoutDecision("before", range, emptyMap()) }
        log.measuring(outer) {
            log.record { error("The probe must not request a replay decision") }
            log.scriptPlacement(range) {
                putDetail("shift", 1)
                putDetail("base", null)
            }
            log.measuring(null) {
                log.scriptPlacement(range) { error("A width probe does not need script fields") }
                log.record { error("A width probe does not publish a decision") }
            }
            log.measuring(inner) { log.scriptPlacement(range) { putDetail("shift", 3) } }
            log.scriptPlacement(range) { putDetail("shift", 4) }
        }
        log.scriptPlacement(range) { putDetail("shift", 5) }
        assertEquals(listOf("{shift=1, base=null}", "{shift=4}"), outer)
        assertEquals(listOf("{shift=3}"), inner)
        assertEquals(listOf("before", "OpenTypeMathScriptPlacement"), log.entries.map { it.name })
        assertEquals(mapOf("shift" to "5"), log.entries.last().details)
    }

    @Test
    fun largeDecisionsAreLazyAndKeepTheirOriginalFieldOrder() {
        val log = LayoutDecisionLog()
        val range = SourceRange(0, 2)
        log.measuring(mutableListOf()) {
            log.record("unused", range, capacity = 8) { error("Only script fields are needed") }
        }
        log.record("limits", range, capacity = 3) {
            putDetail("upper", -0f)
            putDetail("lower", null)
            putDetail("style", "display")
        }
        val entry = log.entries.single()
        assertEquals("limits", entry.name)
        assertEquals(range, entry.range)
        assertEquals(listOf("upper", "lower", "style"), entry.details.keys.toList())
        assertEquals(listOf((-0f).toString(), "null", "display"), entry.details.values.toList())
    }

    @Test
    fun failedMeasurementsRestoreTheEnclosingDestination() {
        val log = LayoutDecisionLog()
        val range = SourceRange(0, 1)
        val scripts = mutableListOf<String>()
        assertFailsWith<IllegalStateException> {
            log.measuring(scripts) {
                try {
                    log.measuring(null) { error("cancel measurement") }
                } finally {
                    log.scriptPlacement(range) { putDetail("name", "outer") }
                }
            }
        }
        log.record { MathLayoutDecision("committed", range, emptyMap()) }
        assertEquals(listOf("{name=outer}"), scripts)
        assertEquals("committed", log.entries.single().name)
    }

    @Test
    fun snapshotsPreserveMutableInputsDuplicateFieldsAndMapSemantics() {
        val range = SourceRange(7, 9)
        val log = LayoutDecisionLog()
        val pieces = mutableListOf("head")
        val fields = arrayOf<Pair<String, Any?>>(
            "pieces" to pieces, "level" to 1, "range" to range, "level" to 2,
            "missing" to null, "offset" to -0f,
        )
        log.record("snapshot", range, fields)
        pieces += "tail"
        fields[0] = "unrelated" to false
        val actual = log.entries.single().details
        val expected = linkedMapOf(
            "pieces" to "[head]", "level" to "2", "range" to range.toString(),
            "missing" to "null", "offset" to (-0f).toString(),
        )
        assertEquals(expected.toString(), actual.toString())
        assertEquals(expected.keys.toList(), actual.keys.toList())
        assertEquals(expected.values.toList(), actual.values.toList())
        assertEquals(expected.size, actual.size)
        assertEquals(expected.hashCode(), actual.hashCode())
        assertEquals(expected, actual)
        assertEquals(actual, expected)
        assertEquals(null, actual["absent"])
        assertEquals(true, "missing" in actual)
    }

    @Test
    fun numericLabelsRetainExactFloatTextAcrossBothRecordingPaths() {
        val log = LayoutDecisionLog()
        val values = listOf(
            0f, -0f, 0f, -0f, 12f, Float.fromBits(12f.toRawBits() + 1),
            Float.MIN_VALUE, Float.MAX_VALUE, Float.NaN, Float.POSITIVE_INFINITY,
        ) + List(256) { it / 11f }
        for (value in values + values.asReversed()) {
            log.record("pairs", SourceRange.Empty, arrayOf("value" to value))
            log.record("fields", SourceRange.Empty, 1) { putDetail("value", value) }
        }
        val expected = (values + values.asReversed()).flatMap { listOf(it.toString(), it.toString()) }
        assertEquals(expected, log.entries.map { it.details.getValue("value") })
    }
}
