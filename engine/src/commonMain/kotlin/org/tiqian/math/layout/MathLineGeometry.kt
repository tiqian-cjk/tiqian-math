package org.tiqian.math.layout

import org.tiqian.math.core.MathAdjustmentPriority
import org.tiqian.math.core.MathBreakKind
import org.tiqian.math.core.MathBrokenLine
import org.tiqian.math.core.MathFormulaLineMetrics
import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathLineFragmentPlacement
import org.tiqian.math.core.MathRect
import kotlin.math.abs

/**
 * Probe a line without creating placements. The final fragment keeps its italic correction but
 * loses its glue. Keep the next origin separately so extending a probe uses exactly the same
 * floating-point addition order as replay, even at a break right on the fit threshold.
 */
internal class LineMeasure {
    private var nextX = 0f
    private var inkLeft = 0f
    private var inkTop = 0f
    private var inkRight = 0f
    private var inkBottom = 0f
    private var hasInk = false
    var logicalWidth = 0f
        private set
    val visualLeft get() = if (hasInk) minOf(0f, inkLeft) else 0f
    private val visualRight get() = maxOf(logicalWidth, if (hasInk) inkRight else 0f)
    val visualWidth get() = visualRight - visualLeft

    /** The first non-empty ink replaces every edge. No placement refers to this scratch state. */
    fun reset() {
        nextX = 0f
        logicalWidth = 0f
        hasInk = false
    }

    /** Returns the origin of the appended fragment, including its leading kern. */
    fun append(fragment: MathInlineFragment, gluePx: Float): Float {
        val x = nextX + fragment.leadingKernPx
        val ink = fragment.box.inkBounds
        val left = ink.left + x
        val right = ink.right + x
        if (!hasInk) {
            inkLeft = left
            inkTop = ink.top + 0f
            inkRight = right
            inkBottom = ink.bottom + 0f
            hasInk = right - left != 0f || inkBottom - inkTop != 0f
        } else {
            inkLeft = minOf(inkLeft, left)
            inkTop = minOf(inkTop, ink.top + 0f)
            inkRight = maxOf(inkRight, right)
            inkBottom = maxOf(inkBottom, ink.bottom + 0f)
        }
        val advance = fragment.box.width + fragment.trailingItalicCorrectionPx
        logicalWidth = x + advance
        nextX = x + (advance + gluePx)
        return x
    }

    fun geometry(placements: List<MathLineFragmentPlacement>): LineGeometry {
        val ink = if (hasInk) MathRect(inkLeft, inkTop, inkRight, inkBottom) else MathRect(0f, 0f, 0f, 0f)
        return LineGeometry(placements, logicalWidth, ink)
    }
}

internal inline fun internalGlue(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    selector: (MathGlueAdjustment) -> Float,
): FloatArray = FloatArray(range.last - range.first + 1) { offset ->
    val index = range.first + offset
    if (index == range.last) 0f else selector(fragments[index].trailingGlue)
}

internal fun geometry(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    resolvedGlue: FloatArray? = null,
): LineGeometry = LineMeasure().replay(fragments, range.first, range.last, resolvedGlue)

private fun LineMeasure.replay(
    fragments: List<MathInlineFragment>,
    first: Int,
    last: Int,
    resolvedGlue: FloatArray? = null,
): LineGeometry = replayWithGlue(fragments, first, last, resolvedGlue) {}

/** The observer sees only internal, unresolved glue. Both endpoints are inclusive. */
private inline fun LineMeasure.replayWithGlue(
    fragments: List<MathInlineFragment>,
    first: Int,
    last: Int,
    resolvedGlue: FloatArray? = null,
    observeNaturalGlue: (MathGlueAdjustment) -> Unit,
): LineGeometry {
    reset()
    val placements = ArrayList<MathLineFragmentPlacement>(last - first + 1)
    for (index in first..last) {
        val fragment = fragments[index]
        val glue = when {
            index == last -> 0f
            resolvedGlue != null -> resolvedGlue[index - first]
            else -> fragment.trailingGlue.also(observeNaturalGlue).naturalPx
        }
        val x = append(fragment, glue)
        placements += MathLineFragmentPlacement(index, x, glue)
    }
    return geometry(placements)
}

/** Both breakers fit ink overhangs before distributing finite glue. Never stretch the final line. */
internal fun adjustedLineGeometry(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    availableWidth: Float,
    stretch: Boolean,
): LineGeometry = LineFitter(fragments).fit(range, availableWidth, stretch)

private val adjustmentPriorities = MathAdjustmentPriority.entries
    .filterNot { it == MathAdjustmentPriority.None }
    .sortedBy { it.order }
    .toTypedArray()

/** One per break request. Only scalar placement values escape the reusable glue buffers. */
internal class LineFitter(private val fragments: List<MathInlineFragment>) {
    private val measure = LineMeasure()
    private var resolved = EmptyGlue
    private var eligible = EmptyOffsets

    fun fit(range: IntRange, availableWidth: Float, stretch: Boolean): LineGeometry =
        fit(range.first, range.last, availableWidth, stretch)

    /** Breakers pass inclusive indices directly, even when nearly every fragment starts a line. */
    fun fit(first: Int, last: Int, availableWidth: Float, stretch: Boolean): LineGeometry {
        if (first >= last) return measure.replay(fragments, first, last)
        // Preserve the first replay even for an overwide, indivisible run with no internal glue.
        // A fixed nonzero advance may still need FloatArray rounding on JS.
        val natural = if (!stretch && first == 0 && last == fragments.lastIndex) {
            var hasGlue = false
            val line = measure.replayWithGlue(fragments, first, last) { glue ->
                if (glue.naturalPx != 0f || glue.priority != MathAdjustmentPriority.None) hasGlue = true
            }
            if (!hasGlue || line.visualWidth <= availableWidth + GEOMETRY_EPSILON_PX) return line
            line
        } else {
            null
        }

        // For selected lines, measure and gather glue together, deferring placements until the
        // final advances are known. The terminal glue never participates in distribution.
        val length = last - first
        if (resolved.size < length) resolved = FloatArray(maxOf(length, resolved.size * 2))
        if (natural == null) measure.reset()
        var priorities = 0
        for (offset in 0 until length) {
            val fragment = fragments[first + offset]
            val glue = fragment.trailingGlue
            // Natural measurement precedes FloatArray rounding on Kotlin/JS.
            if (natural == null) measure.append(fragment, glue.naturalPx)
            resolved[offset] = glue.naturalPx
            priorities = priorities or (1 shl glue.priority.ordinal)
        }
        if (natural == null) measure.append(fragments[last], 0f)
        val visual = natural?.visualWidth ?: measure.visualWidth
        val logical = natural?.logicalWidth ?: measure.logicalWidth
        val overhang = visual - logical
        val difference = (availableWidth - overhang).coerceAtLeast(0f) - logical
        if ((!stretch && visual <= availableWidth + GEOMETRY_EPSILON_PX) || abs(difference) <= GEOMETRY_EPSILON_PX) {
            return natural ?: measure.replay(fragments, first, last)
        }
        distributeGlue(first, length, priorities, difference)
        return measure.replay(fragments, first, last, resolved)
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

internal data class LineGeometry(
    val placements: List<MathLineFragmentPlacement>,
    val logicalWidth: Float,
    val inkBounds: MathRect,
) {
    val visualLeft get() = minOf(0f, inkBounds.left)
    private val visualRight get() = maxOf(logicalWidth, inkBounds.right)
    val visualWidth = visualRight - visualLeft

    fun brokenLine(
        metrics: MathFormulaLineMetrics,
        top: Float,
        maxWidthPx: Float,
        extraDescent: Float = 0f,
        offset: Float = 0f,
        breakKind: MathBreakKind? = null,
        isClause: Boolean = false,
        pinFittingClauses: Boolean = false,
    ): MathBrokenLine {
        val overflow = offset + visualWidth > maxWidthPx + GEOMETRY_EPSILON_PX
        val inkAscent = (-inkBounds.top).coerceAtLeast(0f)
        val inkDescent = inkBounds.bottom.coerceAtLeast(0f)
        val ascent = metrics.ascentForInk(inkAscent)
        return MathBrokenLine(
            fragments = placements,
            logicalWidth = logicalWidth,
            inkBounds = inkBounds,
            visualLeft = visualLeft,
            visualRight = visualRight,
            width = visualWidth,
            inkAscent = inkAscent,
            inkDescent = inkDescent,
            ascent = ascent,
            descent = metrics.descentForInk(inkDescent) + extraDescent,
            baselineFromTop = top + ascent,
            unbreakableOverflow = overflow,
            horizontalOffsetPx = offset,
            breakKind = breakKind,
            isClause = isClause,
            pinned = pinFittingClauses && isClause && !overflow,
        )
    }
}
