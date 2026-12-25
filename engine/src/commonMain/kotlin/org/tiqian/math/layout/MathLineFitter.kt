package org.tiqian.math.layout

import org.tiqian.math.core.MathAdjustmentPriority
import org.tiqian.math.core.MathInlineFragment
import kotlin.math.abs

private val adjustmentPriorities = MathAdjustmentPriority.entries
    .filterNot { it == MathAdjustmentPriority.None }
    .sortedBy { it.order }
    .toTypedArray()

/**
 * Both breakers fit ink overhangs before distributing finite glue. The final line never stretches.
 * One fitter per break request. Only scalar placement values escape the reusable glue buffers.
 */
internal class LineFitter(private val fragments: List<MathInlineFragment>) {
    private val measure = LineMeasure()
    private var resolved = EmptyGlue
    private var eligible = EmptyOffsets

    /** Breakers pass inclusive indices directly, even when nearly every fragment starts a line. */
    fun fit(first: Int, last: Int, availableWidth: Float, stretch: Boolean): LineGeometry {
        if (first >= last) return measure.replay(fragments, first, last)
        if (!stretch && first == 0 && last == fragments.lastIndex) {
            // Without a prior measurement, a fitting or glue-free formula needs only one replay.
            var hasGlue = false
            val natural = measure.replayWithGlue(fragments, first, last) { glue ->
                if (glue.naturalPx != 0f || glue.priority != MathAdjustmentPriority.None) hasGlue = true
            }
            if (!hasGlue) return natural
            val difference = adjustment(availableWidth, natural.logicalWidth, natural.visualWidth, stretch = false)
            return if (difference == 0f) natural else adjustUnbroken(difference)
        }

        // For selected lines, measure and gather glue together. Do not construct placements
        // until the final advances are known.
        measure.reset()
        val priorities = gatherGlue(first, last) { fragment, natural -> measure.appendWidth(fragment, natural) }
        measure.appendWidth(fragments[last], 0f)
        val difference = adjustment(availableWidth, measure.logicalWidth, measure.visualWidth, stretch)
        if (difference == 0f) return measure.replay(fragments, first, last)
        distributeGlue(first, last - first, priorities, difference)
        return measure.replay(fragments, first, last, resolved)
    }

    /** The anchor scan already measured this exact unbroken line in replay order. */
    fun fitMeasuredUnbroken(availableWidth: Float, logical: Float, visual: Float): LineGeometry {
        val difference = adjustment(availableWidth, logical, visual, stretch = false)
        if (difference == 0f || fragments.size <= 1) return measure.replay(fragments, 0, fragments.lastIndex)
        return adjustUnbroken(difference)
    }

    private fun adjustUnbroken(difference: Float): LineGeometry {
        val last = fragments.lastIndex
        val priorities = gatherGlue(0, last) { _, _ -> }
        distributeGlue(0, last, priorities, difference)
        return measure.replay(fragments, 0, last, resolved)
    }

    private fun adjustment(available: Float, logical: Float, visual: Float, stretch: Boolean): Float {
        if (!stretch && visual <= available + GEOMETRY_EPSILON_PX) return 0f
        val overhang = visual - logical
        val difference = (available - overhang).coerceAtLeast(0f) - logical
        return if (abs(difference) <= GEOMETRY_EPSILON_PX) 0f else difference
    }

    /** Natural measurement precedes FloatArray rounding on JS. The terminal glue is discarded. */
    private inline fun gatherGlue(
        first: Int,
        last: Int,
        observe: (MathInlineFragment, Float) -> Unit,
    ): Int {
        val length = last - first
        if (resolved.size < length) resolved = FloatArray(maxOf(length, resolved.size * 2))
        var priorities = 0
        for (offset in 0 until length) {
            val fragment = fragments[first + offset]
            val glue = fragment.trailingGlue
            observe(fragment, glue.naturalPx)
            resolved[offset] = glue.naturalPx
            priorities = priorities or (1 shl glue.priority.ordinal)
        }
        return priorities
    }

    private fun distributeGlue(start: Int, length: Int, priorities: Int, difference: Float) {
        var remaining = difference
        for (priority in adjustmentPriorities) {
            if (abs(remaining) <= GEOMETRY_EPSILON_PX) break
            if (priorities and (1 shl priority.ordinal) == 0) continue
            if (eligible.size < length) eligible = IntArray(resolved.size)
            var count = 0
            for (offset in 0 until length) {
                // Even a zero-capacity member contributes to the first round's divisor.
                if (fragments[start + offset].trailingGlue.priority == priority) eligible[count++] = offset
            }
            while (count > 0 && abs(remaining) > GEOMETRY_EPSILON_PX) {
                val share = remaining / count
                // Compact in place, preserving source order between rounds.
                var retained = 0
                for (slot in 0 until count) {
                    val index = eligible[slot]
                    val glue = fragments[start + index].trailingGlue
                    val capacity = if (remaining > 0f) glue.maximumPx - resolved[index] else resolved[index] - glue.minimumPx
                    val applied = if (remaining > 0f) minOf(share, capacity) else maxOf(share, -capacity)
                    resolved[index] += applied
                    remaining -= applied
                    if (capacity - abs(applied) > GEOMETRY_EPSILON_PX) eligible[retained++] = index
                }
                count = retained
            }
        }
    }

    private companion object {
        val EmptyGlue = FloatArray(0)
        val EmptyOffsets = IntArray(0)
    }
}
