package org.tiqian.math.font

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class TextClusterBoundariesTest {
    @Test
    fun logicalEndsCoverLigaturesSurrogatePairsAndReorderedGlyphs() {
        fun check(length: Int, vararg starts: Int) {
            var reads = 0
            val actual = utf16ClusterEnds(starts.size, length) { reads++; starts[it] }
            val expected = IntArray(starts.size) { index ->
                starts.filter { it > starts[index] }.minOrNull() ?: length
            }
            assertContentEquals(expected, actual)
            assertEquals(starts.size, reads)
        }
        check(0)
        check(3, 0)
        check(7, 0, 0, 2, 5, 5, 6)
        check(7, 6, 5, 5, 2, 0, 0)
        check(7, 5, 0, 2, 0, 6, 5)
        check(Int.MAX_VALUE, 1, 1, 1)
        check(Int.MAX_VALUE, 0, Int.MAX_VALUE - 1, 0)
    }
}
