package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import org.tiqian.math.core.MathTeXCleanBoxEvidence

class CompletedBoxEvidenceTest {
    @Test
    fun uniformSubtreesReuseAnImmutableOrderedCompletion() {
        for (source in MathTeXCleanBoxEvidence.entries) {
            val paint = setOf(source)
            val leaf = completedBoxEvidence(paint, listOf(paint)) { it }
            val parent = completedBoxEvidence(paint, listOf(leaf, paint, emptySet())) { it }
            assertSame(leaf, parent)
            assertEquals(listOf(source, MathTeXCleanBoxEvidence.CompletedChildBox).distinct(), parent.toList())
        }
    }

    @Test
    fun mixedChildSourcesKeepTheirFirstAppearanceBeforeOrAfterCompletion() {
        val all = MathTeXCleanBoxEvidence.entries
        for (first in all) for (second in all) for (third in all) {
            val paint = setOf(first)
            val children = listOf(setOf(second, first), setOf(third, second))
            val expected = (paint + children.flatten() + MathTeXCleanBoxEvidence.CompletedChildBox).toList()
            assertEquals(expected, completedBoxEvidence(paint, children) { it }.toList())
        }
    }
}
