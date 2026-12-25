package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import org.tiqian.math.core.MathAtomClass

class BinaryCancellationTest {
    @Test
    fun streamingCancellationsMatchTeXNeighborsWithAndWithoutExplicitSpaces() {
        // The reference form looks at both neighbors in the compacted noad list.
        // Left neighbors have already been classified, right neighbors are still raw.
        val options = MathAtomClass.entries + listOf(null)
        val input = arrayOfNulls<MathAtomClass>(4)
        fun visit(index: Int) {
            if (index < input.size) {
                for (next in options) {
                    input[index] = next
                    visit(index + 1)
                }
                return
            }
            val indices = input.indices.filter { input[it] != null }
            val expected = mutableListOf<Int>()
            var left: MathAtomClass? = null
            for ((position, i) in indices.withIndex()) {
                val current = input[i]
                val right = indices.getOrNull(position + 1)?.let { input[it] }
                left = if (current == MathAtomClass.Binary &&
                    (left == null || left in binaryLeftCanceller || right == null || right in binaryRightCanceller)
                ) {
                    expected.add(i)
                    MathAtomClass.Ordinary
                } else current
            }
            val actual = mutableListOf<Int>()
            visitBinaryCancellations(input.size, { input[it] }) { actual.add(it) }
            assertEquals(expected, actual, input.contentToString())
        }
        visit(0)
    }
}
