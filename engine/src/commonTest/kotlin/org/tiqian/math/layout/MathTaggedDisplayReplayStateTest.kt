package org.tiqian.math.layout

import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathPinnedClauseReplay
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MathTaggedDisplayReplayStateTest {
    @Test
    fun nestedProbesRestoreMovedAndDrainedClausesAndTheCompletionFlag() {
        val box = MathBox(1f, 1f, 0f, MathRect(0f, -1f, 1f, 0f), emptyList(), emptyList(), SourceRange.Empty)
        val clause = MathPinnedClauseReplay(box, SourceRange.Empty, 2f, 7f)
        val state = MathTaggedDisplayReplayState()
        state.expectCompletion(true)
        state.recordBodyLastBaseline(7f)
        state.pinClause(clause)
        val outer = state.mark()
        assertTrue(state.matches(outer))
        state.shiftPendingClauses(3f)
        assertFalse(state.matches(outer))
        val inner = state.mark()
        state.drainPinnedClauses()
        state.rollback(inner)
        assertTrue(state.completionExpected)
        assertEquals(listOf(clause.copy(logicalX = 5f)), state.drainPinnedClauses())
        state.recordBodyLastBaseline(42f)
        state.rollback(outer)
        assertTrue(state.matches(outer))
        assertTrue(state.completionExpected)
        assertEquals(7f, state.bodyLastBaselineY)
        assertEquals(listOf(clause), state.drainPinnedClauses())
    }
}
