package org.tiqian.math.layout

import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.core.SourceRange
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertSame

class BackgroundFillIndexTest {
    @Test
    fun everyPrefixMatchesReversePaintOrderOnSharedEdgesAndOverlaps() {
        val rng = Random(913)
        val index = BackgroundFillIndex()
        val rules = mutableListOf<MathRulePlacement>()
        fun checkPoint(x: Float, y: Float) {
            val expected = rules.lastOrNull { x >= it.left && x <= it.right && y >= it.top && y <= it.bottom }
            assertSame(expected, index.at(x, y), "point ($x, $y), prefix ${rules.size}")
        }
        repeat(257) { i ->
            val left = if (i < 33) i * 4f else rng.nextInt(-10, 140).toFloat()
            val top = rng.nextInt(-15, 10).toFloat()
            val right = left + if (i < 32) 3f else rng.nextInt(15).toFloat()
            val bottom = top + rng.nextInt(12).toFloat()
            val rule = MathRulePlacement(left, top, right, bottom, SourceRange(i, i + 1))
            checkPoint(left, top)
            index.add(rule)
            rules += rule
            checkPoint(left, top)
            checkPoint(right, bottom)
            checkPoint(left, bottom)
            checkPoint(right, top)
            repeat(10) { checkPoint(rng.nextInt(-15, 160).toFloat(), rng.nextInt(-20, 25).toFloat()) }
        }
        checkPoint(Float.NaN, 0f)
        checkPoint(0f, Float.NaN)
    }
}
