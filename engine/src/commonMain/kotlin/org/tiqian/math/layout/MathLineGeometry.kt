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
    private var logicalWidth = 0f
    private val visualLeft get() = if (hasInk) minOf(0f, inkLeft) else 0f
    private val visualRight get() = maxOf(logicalWidth, if (hasInk) inkRight else 0f)
    val visualWidth get() = visualRight - visualLeft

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
        return LineGeometry(
            placements, logicalWidth, ink, visualLeft, visualRight, visualWidth,
            (-ink.top).coerceAtLeast(0f), ink.bottom.coerceAtLeast(0f),
        )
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
): LineGeometry {
    val measure = LineMeasure()
    val placements = ArrayList<MathLineFragmentPlacement>(range.last - range.first + 1)
    for (index in range) {
        val fragment = fragments[index]
        val glue = if (index == range.last) 0f else resolvedGlue?.get(index - range.first) ?: fragment.trailingGlue.naturalPx
        val x = measure.append(fragment, glue)
        placements += MathLineFragmentPlacement(index, x, glue)
    }
    return measure.geometry(placements)
}

/** Both breakers fit ink overhangs before distributing finite glue. Never stretch the final line. */
internal fun adjustedLineGeometry(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    availableWidth: Float,
    stretch: Boolean,
): LineGeometry {
    val natural = geometry(fragments, range)
    if (!stretch && natural.visualWidth <= availableWidth + GEOMETRY_EPSILON_PX) return natural
    val overhang = natural.visualWidth - natural.logicalWidth
    val target = (availableWidth - overhang).coerceAtLeast(0f)
    val difference = target - natural.logicalWidth
    if (abs(difference) <= GEOMETRY_EPSILON_PX || range.first == range.last) return natural

    val resolved = internalGlue(fragments, range) { it.naturalPx }
    distributeGlue(fragments, range.first, resolved, difference)
    return geometry(fragments, range, resolved)
}

private val adjustmentPriorities = MathAdjustmentPriority.entries
    .filterNot { it == MathAdjustmentPriority.None }
    .sortedBy { it.order }

private fun distributeGlue(
    fragments: List<MathInlineFragment>,
    start: Int,
    resolved: FloatArray,
    difference: Float,
) {
    var remaining = difference
    // Compact the still-adjustable offsets in place, preserving source order between rounds.
    val eligible = IntArray(resolved.lastIndex)
    for (priority in adjustmentPriorities) {
        if (abs(remaining) <= GEOMETRY_EPSILON_PX) break
        var count = 0
        for (offset in 0 until resolved.lastIndex) {
            if (fragments[start + offset].trailingGlue.priority == priority) eligible[count++] = offset
        }
        while (count > 0 && abs(remaining) > GEOMETRY_EPSILON_PX) {
            val share = remaining / count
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

internal data class LineGeometry(
    val placements: List<MathLineFragmentPlacement>,
    val logicalWidth: Float,
    val inkBounds: MathRect,
    val visualLeft: Float,
    val visualRight: Float,
    val visualWidth: Float,
    val inkAscent: Float,
    val inkDescent: Float,
) {
    fun brokenLine(
        metrics: MathFormulaLineMetrics,
        top: Float,
        maxWidthPx: Float,
        extraDescent: Float = 0f,
        offset: Float = 0f,
        breakKind: MathBreakKind? = null,
        isClause: Boolean = false,
    ): MathBrokenLine {
        val safe = metrics.forInk(inkAscent, inkDescent)
        return MathBrokenLine(
            fragments = placements,
            logicalWidth = logicalWidth,
            inkBounds = inkBounds,
            visualLeft = visualLeft,
            visualRight = visualRight,
            width = visualWidth,
            inkAscent = inkAscent,
            inkDescent = inkDescent,
            ascent = safe.logicalAscentPx,
            descent = safe.logicalDescentPx + extraDescent,
            baselineFromTop = top + safe.logicalAscentPx,
            unbreakableOverflow = offset + visualWidth > maxWidthPx + GEOMETRY_EPSILON_PX,
            horizontalOffsetPx = offset,
            breakKind = breakKind,
            isClause = isClause,
        )
    }
}
