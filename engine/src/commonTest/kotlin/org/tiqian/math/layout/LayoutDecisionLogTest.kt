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
}
