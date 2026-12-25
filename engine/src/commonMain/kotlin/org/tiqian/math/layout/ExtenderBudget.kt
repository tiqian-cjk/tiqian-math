package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange
import org.tiqian.math.core.mathResourceLimitDiagnostic
import org.tiqian.math.font.opentype.MathVerticalConstruction
import org.tiqian.math.font.opentype.OpenTypeMathException

/** Reservations are formula-wide, including limits consumed by a discarded measurement. */
internal class ExtenderBudget(
    private val limits: MathResourceLimits,
    private val diagnostics: MutableList<MathDiagnostic>,
) {
    private var used = 0L
    private val remaining: Long get() = limits.maximumExtenderCount - used

    // A constructor can consult the remaining quota without consuming any extenders.
    // Mark such dependencies even when a nested probe later discards its diagnostics.
    private var observations = 0L

    fun limitsForNextConstruction(): MathResourceLimits {
        observations++
        return limits.copy(maximumExtenderCount = remaining.toInt())
    }

    fun consume(count: Long, range: SourceRange): Boolean {
        if (count < 0L || count > remaining) {
            reject(count, range)
            return false
        }
        used += count
        return true
    }

    fun reject(count: Long, range: SourceRange) {
        observations++
        val actual = if (count < 0L || count > Long.MAX_VALUE - used) Long.MAX_VALUE else used + count
        diagnostics += mathResourceLimitDiagnostic(
            code = DiagnosticCode.ExtenderCountLimitExceeded,
            resource = "extenderCount",
            actual = actual,
            limit = limits.maximumExtenderCount,
            range = range,
        )
    }

    class Measurement<T : Any> internal constructor(
        val value: T,
        internal val cost: Long,
        internal val requiredRemaining: Long?,
    ) {
        /** Retain only a projection of the measured value, with exactly the same budget dependency. */
        fun <R : Any> withValue(projected: R) = Measurement(projected, cost, requiredRemaining)
    }

    fun <T : Any> measure(block: () -> T): Measurement<T> {
        val before = remaining
        val reads = observations
        val value = block()
        return Measurement(value, before - remaining, if (observations == reads) null else before)
    }

    /** A hit pays exactly the original cost. A miss must run the normal diagnostic path. */
    fun <T : Any> reuse(measurement: Measurement<T>): T? {
        if (measurement.cost > remaining) return null
        if (measurement.requiredRemaining != null) {
            if (measurement.requiredRemaining != remaining) return null
            observations++
        }
        used += measurement.cost
        return measurement.value
    }
}

internal fun MathLayoutPass.limitsForNextConstruction(): MathResourceLimits = extenders.limitsForNextConstruction()

internal fun MathLayoutPass.consumeConstructionExtenders(
    construction: MathVerticalConstruction,
    range: SourceRange,
): Boolean {
    val records = construction.assemblyValidation?.extenderCount ?: 0
    return consumeExtenders(construction.extenderRepetitions.toLong() * records, range)
}

internal fun MathLayoutPass.consumeExtenders(count: Long, range: SourceRange): Boolean = extenders.consume(count, range)

internal fun MathLayoutPass.recordConstructionFailure(failure: OpenTypeMathException, range: SourceRange) {
    if (failure.diagnosticCode == DiagnosticCode.ExtenderCountLimitExceeded) {
        extenders.reject(failure.resourceActual ?: (resourceLimits.maximumExtenderCount + 1L), range)
    } else {
        diagnostics += MathDiagnostic(
            code = failure.diagnosticCode,
            message = failure.message ?: "OpenType math construction exceeded its resource limit",
            range = range,
        )
    }
}
