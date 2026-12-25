package org.tiqian.math.layout

import org.tiqian.math.core.MathAtomClass
import org.tiqian.math.core.MathBreakKind
import org.tiqian.math.core.MathInlineFragment

/** The break cost and continuation bearing are independent of the chosen line and indent. */
internal data class ResponsiveBoundary(
    val position: Int,
    val kind: MathBreakKind?,
    /** Unclosed Opening fences left of this boundary; deeper boundaries cost more to break. */
    val fenceDepth: Int = 0,
    val inkFromVisualLeft: Float = 0f,
) {
    val penalty = if (kind == null) 0f else responsiveBreakPenalty(kind, fenceDepth)
    val usesAnchor: Boolean get() = kind != null && !startsClause()

    /** Place the first painted edge on the shared anchor, retaining its logical side bearing. */
    fun offsetAt(anchor: Float): Float =
        if (usesAnchor) (anchor - inkFromVisualLeft).coerceAtLeast(0f) else 0f
}

/** A leading operator takes precedence over a preceding punctuation break at the same edge. */
internal fun responsiveBreakKind(previous: MathInlineFragment, current: MathInlineFragment): MathBreakKind? =
    when (current.atomClass) {
        MathAtomClass.Relation -> MathBreakKind.RelationLeading
        MathAtomClass.Binary -> MathBreakKind.BinaryOperatorLeading
        else -> previous.breakAfter?.kind?.takeIf { it == MathBreakKind.PunctuationTrailing }
    }

/** Continue counting from a known predecessor without rediscovering the prefix. */
internal fun responsiveBreakCount(
    fragments: List<MathInlineFragment>,
    start: Int = 0,
    preceding: MathInlineFragment? = null,
): Int {
    var count = 0
    var previous = preceding
    for (position in start until fragments.size) {
        val current = fragments[position]
        if (previous != null && responsiveBreakKind(previous, current) != null) count++
        previous = current
    }
    return count
}

private val startBoundary = ResponsiveBoundary(0, null)

/** Start allocating at the first real break, after establishing that the input is admissible. */
internal inline fun responsiveBoundaries(
    fragments: List<MathInlineFragment>,
    limit: Int = Int.MAX_VALUE,
    onOverflow: (actual: Int) -> Nothing = { error("Unexpected breakpoint limit") },
): List<ResponsiveBoundary> {
    var result: ArrayList<ResponsiveBoundary>? = null
    // Plain parentheses do not group in TeX, so their interior operators are top-level fragments.
    // FenceDepthScaledBreakPenalty tracks how many Opening fences are unclosed at each boundary;
    // breaking inside a fence leaves it dangling open at the line end, so such boundaries only
    // win when every same-or-shallower alternative is markedly worse.
    var fenceDepth = 0
    var previous: MathInlineFragment? = null
    for (position in fragments.indices) {
        val current = fragments[position]
        val left = previous
        previous = current
        if (left == null) continue
        when (left.atomClass) {
            MathAtomClass.Opening -> fenceDepth += 1
            MathAtomClass.Closing -> fenceDepth = (fenceDepth - 1).coerceAtLeast(0)
            else -> Unit
        }
        val kind = responsiveBreakKind(left, current)
        if (kind != null) {
            val edges = result ?: run {
                // At most one boundary per remaining fragment. Only count the tail if
                // it could exceed the policy. Rejected input never builds a boundary table.
                val possible = fragments.size - position
                val capacity = if (possible <= limit) possible else {
                    val actual = 1 + responsiveBreakCount(fragments, position + 1, current)
                    if (actual > limit) onOverflow(actual)
                    actual
                }
                ArrayList<ResponsiveBoundary>(capacity + 2).also {
                    it.add(startBoundary)
                    result = it
                }
            }
            val leftEdge = current.leadingKernPx + current.box.inkBounds.left
            edges.add(ResponsiveBoundary(position, kind, fenceDepth, leftEdge - minOf(0f, leftEdge)))
        }
    }
    val end = ResponsiveBoundary(fragments.size, null)
    val edges = result ?: return listOf(startBoundary, end)
    edges.add(end)
    return edges
}

/**
 * A depth-0 punctuation-trailing break starts a new clause (e.g. a domain condition after a
 * comma), not an operator continuation, so its line follows ClauseContinuationRightAligned
 * placement. A comma inside a fence separates function arguments — never a clause.
 */
internal fun ResponsiveBoundary?.startsClause(): Boolean =
    this != null && kind == MathBreakKind.PunctuationTrailing && fenceDepth == 0

private fun responsiveBreakPenalty(kind: MathBreakKind, fenceDepth: Int): Float {
    val base = when (kind) {
        MathBreakKind.RelationLeading -> RESPONSIVE_RELATION_BREAK_PENALTY
        MathBreakKind.BinaryOperatorLeading -> RESPONSIVE_BINARY_BREAK_PENALTY
        // FencedArgumentComma: inside a fence a comma separates function arguments — the worst
        // legal break at its depth, unlike a top-level clause comma which is the cheapest.
        MathBreakKind.PunctuationTrailing -> if (fenceDepth > 0) {
            RESPONSIVE_FENCED_ARGUMENT_COMMA_PENALTY
        } else {
            RESPONSIVE_PUNCTUATION_BREAK_PENALTY
        }
        else -> error("responsive boundaries never produce break kind $kind")
    }
    return base + fenceDepth * RESPONSIVE_FENCE_DEPTH_PENALTY
}

// Relation breaks read best; a top-level punctuation break separates complete sub-formulas and
// must stay cheaper than tearing a term apart at a binary operator.
private const val RESPONSIVE_RELATION_BREAK_PENALTY = 0f
private const val RESPONSIVE_PUNCTUATION_BREAK_PENALTY = 20f
private const val RESPONSIVE_BINARY_BREAK_PENALTY = 40f
private const val RESPONSIVE_FENCED_ARGUMENT_COMMA_PENALTY = 200f

// FenceDepthScaledBreakPenalty: each unclosed fence at a boundary adds this much. The value sits
// above any realistic raggedness differential (lines cost at most ~1000, the final line 5000), so
// a fenced break can never be bought by better line balance — splitting a function's argument
// list to fill lines is worse than any number of short depth-0 lines. It stays far below the
// overflow penalty, so fenced breaks remain the last legal resort before clipping, and depth
// levels keep their order.
private const val RESPONSIVE_FENCE_DEPTH_PENALTY = 10_000f
