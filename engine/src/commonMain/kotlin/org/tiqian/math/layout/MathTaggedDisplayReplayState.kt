package org.tiqian.math.layout

import org.tiqian.math.core.MathPinnedClauseReplay
import org.tiqian.math.core.MathTaggedDisplayReplay

/**
 * Per-pass state for the one tagged display body a formula may complete.
 *
 * 1. Before laying out a tagged body, the table or `\tag` layout calls [expectCompletion].
 * 2. While a completion is expected, responsive replays may [pinClause] clause lines to the
 *    viewport, and soft-wrapped bodies record their last baseline.
 * 3. The tagged completion calls [drainPinnedClauses], which also ends the expectation, and then
 *    [complete], whose replay enters `MathLayoutResult`.
 *
 * A clause pinned without a pending completion would silently vanish from paint, so producers must
 * honor [completionExpected]. The pass is per-layout, so this state never crosses formulas.
 */
internal class MathTaggedDisplayReplayState {
    var completed: MathTaggedDisplayReplay? = null
        private set
    var bodyLastBaselineY: Float = 0f
        private set
    var completionExpected: Boolean = false
        private set
    private val pendingPinnedClauses = mutableListOf<MathPinnedClauseReplay>()
    val hasPendingClauses: Boolean get() = pendingPinnedClauses.isNotEmpty()

    fun expectCompletion(expected: Boolean) {
        completionExpected = expected
    }

    /** A soft-wrapped tagged body reports the offset of its last baseline from its first. */
    fun recordBodyLastBaseline(offsetY: Float) {
        bodyLastBaselineY = offsetY
    }

    /** A wrapped boxed field inside the body can only push the last baseline further down. */
    fun extendBodyLastBaseline(offsetY: Float) {
        bodyLastBaselineY = maxOf(bodyLastBaselineY, offsetY)
    }

    fun pinClause(clause: MathPinnedClauseReplay) {
        pendingPinnedClauses += clause
    }

    /** Moves clauses pinned inside a frame interior into the enclosing display viewport. */
    fun shiftPendingClauses(deltaX: Float) {
        if (pendingPinnedClauses.isEmpty()) return
        val shifted = pendingPinnedClauses.map { it.copy(logicalX = it.logicalX + deltaX) }
        pendingPinnedClauses.clear()
        pendingPinnedClauses += shifted
    }

    fun drainPinnedClauses(): List<MathPinnedClauseReplay> {
        val clauses = pendingPinnedClauses.toList()
        pendingPinnedClauses.clear()
        completionExpected = false
        return clauses
    }

    /** Stores the completed replay; returns true when it replaces an earlier completion. */
    fun complete(replay: MathTaggedDisplayReplay): Boolean {
        val replaced = completed != null
        completed = replay
        return replaced
    }

    /** A probe may move, drain or replace pending clauses, so their count alone is insufficient. */
    class Mark internal constructor(
        internal val bodyLastBaselineY: Float,
        internal val completed: MathTaggedDisplayReplay?,
        internal val completionExpected: Boolean,
        internal val pendingClauses: List<MathPinnedClauseReplay>,
    )

    private companion object {
        val initial = Mark(0f, null, false, emptyList())
    }

    fun matches(mark: Mark): Boolean =
        completed === mark.completed && completionExpected == mark.completionExpected &&
            bodyLastBaselineY.compareTo(mark.bodyLastBaselineY) == 0 && pendingPinnedClauses == mark.pendingClauses

    fun mark(): Mark = if (matches(initial)) initial else {
        Mark(bodyLastBaselineY, completed, completionExpected, pendingPinnedClauses.toList())
    }

    fun rollback(mark: Mark) {
        bodyLastBaselineY = mark.bodyLastBaselineY
        completed = mark.completed
        completionExpected = mark.completionExpected
        pendingPinnedClauses.clear()
        if (mark.pendingClauses.isNotEmpty()) pendingPinnedClauses.addAll(mark.pendingClauses)
    }
}
