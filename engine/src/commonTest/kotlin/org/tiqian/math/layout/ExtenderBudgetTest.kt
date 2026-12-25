package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExtenderBudgetTest {
    private val range = SourceRange(0, 4)

    @Test
    fun replayPaysForTheWholeMeasurementAndMissesDoNotConsume() {
        val diagnostics = mutableListOf<MathDiagnostic>()
        val budget = ExtenderBudget(MathResourceLimits.Default.copy(maximumExtenderCount = 5), diagnostics)
        val measurement = budget.measure {
            assertTrue(budget.consume(2, range))
            "measured"
        }
        assertEquals("measured", budget.reuse(measurement))
        assertNull(budget.reuse(measurement))
        assertTrue(diagnostics.isEmpty())
        assertTrue(budget.consume(1, range))
    }

    @Test
    fun projectedValuesRetainBothTheOriginalCostAndQuotaObservations() {
        val budget = ExtenderBudget(MathResourceLimits.Default.copy(maximumExtenderCount = 5), mutableListOf())
        val observed = budget.measure { budget.limitsForNextConstruction() }.withValue("projection")
        val consumed = budget.measure { budget.consume(2, range) }.withValue("width")
        assertNull(budget.reuse(observed))
        assertEquals("width", budget.reuse(consumed))
        assertEquals(1, budget.limitsForNextConstruction().maximumExtenderCount)
        assertNull(budget.reuse(consumed))
    }

    @Test
    fun nestedCacheHitPropagatesAnObservedQuotaWithoutSpendingIt() {
        val budget = ExtenderBudget(MathResourceLimits.Default.copy(maximumExtenderCount = 4), mutableListOf())
        val inner = budget.measure { budget.limitsForNextConstruction().maximumExtenderCount }
        val outer = budget.measure { checkNotNull(budget.reuse(inner)) }
        assertEquals(4, budget.reuse(outer))
        assertTrue(budget.consume(1, range))
        assertNull(budget.reuse(inner))
        assertNull(budget.reuse(outer))
    }

    @Test
    fun aRejectedConstructionIsReusableOnlyAtTheSameRemainingLimit() {
        val diagnostics = mutableListOf<MathDiagnostic>()
        val budget = ExtenderBudget(MathResourceLimits.Default.copy(maximumExtenderCount = 1), diagnostics)
        val rejected = budget.measure { budget.consume(2, range) }
        assertEquals(false, budget.reuse(rejected))
        assertEquals(DiagnosticCode.ExtenderCountLimitExceeded, diagnostics.single().code)
        assertTrue(budget.consume(1, range))
        assertNull(budget.reuse(rejected))
    }
}
