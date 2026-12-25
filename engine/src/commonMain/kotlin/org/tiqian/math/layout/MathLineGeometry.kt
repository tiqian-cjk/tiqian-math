package org.tiqian.math.layout

import org.tiqian.math.core.MathBreakKind
import org.tiqian.math.core.MathBrokenLine
import org.tiqian.math.core.MathFormulaLineMetrics
import org.tiqian.math.core.MathGlueAdjustment
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathLineFragmentPlacement
import org.tiqian.math.core.MathRect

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

    /** Width probes discard vertical extents. Always reset before materializing a line. */
    fun appendWidth(fragment: MathInlineFragment, gluePx: Float): Float = advance(fragment, gluePx) {}

    /** Returns the origin of the appended fragment, including its leading kern. */
    fun append(fragment: MathInlineFragment, gluePx: Float): Float = advance(fragment, gluePx) { ink ->
        inkTop = minOf(inkTop, ink.top + 0f)
        inkBottom = maxOf(inkBottom, ink.bottom + 0f)
    }

    private inline fun advance(fragment: MathInlineFragment, gluePx: Float, mergeVertical: (MathRect) -> Unit): Float {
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
            inkRight = maxOf(inkRight, right)
            mergeVertical(ink)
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

internal fun geometry(
    fragments: List<MathInlineFragment>,
    range: IntRange,
    resolvedGlue: FloatArray? = null,
): LineGeometry = LineMeasure().replay(fragments, range.first, range.last, resolvedGlue)

internal fun LineMeasure.replay(
    fragments: List<MathInlineFragment>,
    first: Int,
    last: Int,
    resolvedGlue: FloatArray? = null,
): LineGeometry = replayWithGlue(fragments, first, last, resolvedGlue) {}

/** The observer sees only internal, unresolved glue. Both endpoints are inclusive. */
internal inline fun LineMeasure.replayWithGlue(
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
