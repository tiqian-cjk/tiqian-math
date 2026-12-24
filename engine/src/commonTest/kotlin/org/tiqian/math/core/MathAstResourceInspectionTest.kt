package org.tiqian.math.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MathAstResourceInspectionTest {
    private fun range(index: Int) = SourceRange(index, index + 1)

    private fun symbol(index: Int) = MathSymbol(
        "x", MathSymbolIdentity.LatinLetter('x'), MathAtomClass.Ordinary,
        MathFamily.Letters, MathFamilyBinding.Variable, range = range(index),
    )

    private fun branch(index: Int, vararg children: MathNode) = MathList(children.asList(), range(index))

    @Test
    fun countsSiblingsBeforeDescendingRightToLeftAndRestoresParentDepth() {
        val left = branch(1, branch(2, symbol(3)), symbol(4))
        val right = branch(6, symbol(7), branch(8, MathErrorNode("?", range(9))), symbol(10))
        val root = branch(0, left, symbol(5), right)
        val limits = MathResourceLimits(maximumRecursionDepth = 4)
        val visits = listOf(1, 5, 6, 7, 8, 10, 9, 2, 4, 3)
        visits.forEachIndexed { index, expected ->
            val violation = inspectMathAstResources(root, limits.copy(maximumNodeCount = index + 1))
            assertEquals(DiagnosticCode.AstNodeCountLimitExceeded, violation?.code)
            assertEquals(range(expected), violation?.range)
        }
        assertNull(inspectMathAstResources(root, limits.copy(maximumNodeCount = visits.size + 1)))

        // The same node exceeds both limits. Depth takes precedence.
        val violation = inspectMathAstResources(root, limits.copy(maximumRecursionDepth = 3, maximumNodeCount = 7))
        assertEquals(DiagnosticCode.RecursionDepthLimitExceeded, violation?.code)
        assertEquals(range(9), violation?.range)
    }

    @Test
    fun stopsAtFirstViolationEvenForAHostListWithoutRandomAccess() {
        val children = listOf(symbol(1), symbol(2), symbol(3))
        var reads = 0
        val host = object : List<MathNode> by children {
            override fun get(index: Int): MathNode = error("Unexpected indexed access")
            override fun iterator(): Iterator<MathNode> {
                val iterator = children.iterator()
                return object : Iterator<MathNode> by iterator {
                    override fun next(): MathNode {
                        reads++
                        return iterator.next()
                    }
                }
            }
        }
        val violation = inspectMathAstResources(MathList(host, range(0)), MathResourceLimits(maximumNodeCount = 2))
        assertEquals(range(2), violation?.range)
        assertEquals(2, reads)
    }

    @Test
    fun checksEachOccurrenceAndDoesNotRetainResultsAcrossInspections() {
        val children = mutableListOf<MathNode>()
        val shared = MathList(children, range(2))
        val root = branch(0, shared, shared)
        val limits = MathResourceLimits(maximumNodeCount = 4)
        assertNull(inspectMathAstResources(root, limits))

        children.add(symbol(3))
        assertEquals(range(3), inspectMathAstResources(root, limits)?.range)
        children[0] = shared
        val cycle = inspectMathAstResources(root, MathResourceLimits(maximumRecursionDepth = 512))
        assertEquals(DiagnosticCode.RecursionDepthLimitExceeded, cycle?.code)
        assertEquals(range(2), cycle?.range)
    }
}
