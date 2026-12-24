package org.tiqian.math.layout

import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathRulePlacement

/**
 * Append adapted backgrounds in paint order. A fill can only see earlier fills, while
 * subsequent glyphs and rules see the complete stack. Edges count as covered.
 */
internal class BackgroundFillIndex {
    private val rules = ArrayList<MathRulePlacement>()
    private var blocks: PaintBlocks? = null

    /** Reuse the resolved fills in their original paint order when merging foreground rules. */
    operator fun get(index: Int): MathRulePlacement = rules[index]

    fun add(rule: MathRulePlacement) {
        // The common single-row case only needs the sorted list. Build the block index
        // on the first overlap, shared edge or change in direction.
        val separated = rule.left <= rule.right && (rules.isEmpty() || rules.last().right < rule.left)
        rules.add(rule)
        if (blocks == null && !separated) blocks = PaintBlocks()
        blocks?.include(rules)
    }

    fun at(x: Float, y: Float): MathRulePlacement? {
        blocks?.let { return it.topmost(rules, x, y) }
        var low = 0
        var high = rules.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val rule = rules[mid]
            when {
                x < rule.left -> high = mid - 1
                x > rule.right -> low = mid + 1
                else -> return rule.takeIf { !x.isNaN() && y >= it.top && y <= it.bottom }
            }
        }
        return null
    }

    /**
     * Fenwick tree of bounding rectangles. Each entry ends a contiguous block of runs.
     * For example, the first 13 runs partition into [0,8), [8,12), [12,13). A point
     * outside a block can skip all its fills without reordering overlapping backgrounds.
     */
    private class PaintBlocks {
        private val bounds = ArrayList<MathRect>()

        private fun blockStart(end: Int) = end and (end - 1)

        // Keep short runs flat. A separate rectangle for each leaf would duplicate
        // the rule's own bounds and allocate an index even for two nested fills.
        fun include(rules: List<MathRulePlacement>) {
            val completeRuns = rules.size / RunSize
            while (bounds.size < completeRuns) {
                val first = bounds.size * RunSize
                var left = Float.POSITIVE_INFINITY
                var top = Float.POSITIVE_INFINITY
                var right = Float.NEGATIVE_INFINITY
                var bottom = Float.NEGATIVE_INFINITY
                for (index in first until first + RunSize) {
                    val rule = rules[index]
                    left = minOf(left, rule.left)
                    top = minOf(top, rule.top)
                    right = maxOf(right, rule.right)
                    bottom = maxOf(bottom, rule.bottom)
                }
                val start = blockStart(bounds.size + 1)
                var end = bounds.size
                while (end > start) {
                    val block = bounds[end - 1]
                    left = minOf(left, block.left)
                    top = minOf(top, block.top)
                    right = maxOf(right, block.right)
                    bottom = maxOf(bottom, block.bottom)
                    end = blockStart(end)
                }
                bounds.add(MathRect(left, top, right, bottom))
            }
        }

        fun topmost(rules: List<MathRulePlacement>, x: Float, y: Float): MathRulePlacement? {
            var end = rules.size
            while (end > 0) {
                if (end % RunSize == 0) {
                    val run = end / RunSize
                    val block = bounds[run - 1]
                    if (x < block.left || x > block.right || y < block.top || y > block.bottom) {
                        end = blockStart(run) * RunSize
                        continue
                    }
                }
                val rule = rules[--end]
                if (x >= rule.left && x <= rule.right && y >= rule.top && y <= rule.bottom) return rule
            }
            return null
        }

        private companion object {
            const val RunSize = 8
        }
    }
}
