package org.tiqian.math.font.opentype

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathResourceLimits
import kotlin.math.ceil

/** Selectable assemblies have at least one growing extender and valid participating connectors. */
internal fun validateAssembly(assembly: MathGlyphAssembly): MathGlyphAssemblyValidation {
    val minimum = assembly.minimumConnectorOverlap
    var extenderCount = 0
    var nonOverlappingAdvance = 0L
    var shortConnector = false
    val last = assembly.parts.lastIndex
    assembly.parts.forEachIndexed { index, part ->
        if (part.extender) {
            extenderCount++
            nonOverlappingAdvance += part.fullAdvance.toLong() - minimum
        }
        // Terminal ends of fixed parts face outwards. An extender can also join
        // itself, so both of its ends must be valid even at either boundary.
        if ((index > 0 || part.extender) && part.startConnectorLength < minimum ||
            (index < last || part.extender) && part.endConnectorLength < minimum
        ) {
            shortConnector = true
        }
    }
    val reasons: Set<MathGlyphAssemblyInvalidReason> = if (extenderCount > 0 && nonOverlappingAdvance > 0L && !shortConnector) {
        emptySet()
    } else buildSet {
        if (extenderCount == 0) add(MathGlyphAssemblyInvalidReason.NoExtender)
        if (nonOverlappingAdvance <= 0L) add(MathGlyphAssemblyInvalidReason.NonPositiveExtenderGrowth)
        if (shortConnector) add(MathGlyphAssemblyInvalidReason.ConnectorShorterThanMinimumOverlap)
    }
    return MathGlyphAssemblyValidation(
        valid = reasons.isEmpty(),
        invalidReasons = reasons,
        extenderCount = extenderCount,
        nonExtenderCount = assembly.parts.size - extenderCount,
        extenderNonOverlappingAdvance = nonOverlappingAdvance,
        checkedConnectionCount = last.coerceAtLeast(0) + extenderCount,
        validationPolicy = "TiqianOpenTypeTerminalConnectorCompatibility",
        specificationDivergence =
            "MathMLCore5.3.1RequiresEveryTerminalConnectorAtLeastMinimum",
    )
}

/** Resolves MathML Core r_min and checks the extender budget before list materialization. */
internal fun mathMlExtenderRepetitions(
    assembly: MathGlyphAssembly,
    validation: MathGlyphAssemblyValidation,
    target: Float,
    resourceLimits: MathResourceLimits,
): Int {
    check(validation.valid)
    val nonExtenderAdvance = assembly.parts.sumOf { part ->
        if (part.extender) 0L else part.fullAdvance.toLong()
    }
    val repetitionsNumerator = target.toDouble() - nonExtenderAdvance.toDouble() +
        assembly.minimumConnectorOverlap.toDouble() * (validation.nonExtenderCount - 1)
    val minimumRepetitions = if (validation.nonExtenderCount == 0) 1L else 0L
    val calculatedRepetitions = ceil(
        repetitionsNumerator / validation.extenderNonOverlappingAdvance.toDouble(),
    ).coerceAtLeast(minimumRepetitions.toDouble())
    if (!calculatedRepetitions.isFinite() || calculatedRepetitions > Int.MAX_VALUE.toDouble()) {
        throw extenderLimitException(Long.MAX_VALUE, resourceLimits.maximumExtenderCount)
    }
    val repetitions = calculatedRepetitions.toLong()
    val extenderCount = repetitions * validation.extenderCount.toLong()
    checkExtenderLimit(extenderCount, resourceLimits.maximumExtenderCount)
    return repetitions.toInt()
}

/**
 * Closed-form XeTeX repetition search at minimum connector overlap.
 *
 * Repetition zero is structurally special because extender records disappear, and is only
 * valid when a non-extender remains. From one repetition onward, every additional round
 * contributes the validated non-overlapping extender advance exactly once. Exact integer
 * design-unit sums keep selection O(part count) and avoid rounding drift at boundaries.
 * The extender budget is checked before materializing the O(output size) evidence.
 */
internal fun xeTeXExtenderRepetitions(
    assembly: MathGlyphAssembly,
    validation: MathGlyphAssemblyValidation,
    target: Float,
    resourceLimits: MathResourceLimits,
): Int {
    val repetitions = if (
        validation.nonExtenderCount > 0 &&
        xeTeXMinimumOverlapAdvance(assembly, includeExtenders = false).toDouble() >= target.toDouble()
    ) {
        0L
    } else {
        val oneRepetitionAdvance = xeTeXMinimumOverlapAdvance(assembly, includeExtenders = true)
        if (oneRepetitionAdvance.toDouble() >= target.toDouble()) {
            1L
        } else {
            val additional = ceil(
                (target.toDouble() - oneRepetitionAdvance.toDouble()) /
                    validation.extenderNonOverlappingAdvance.toDouble(),
            )
            if (!additional.isFinite() || additional > Int.MAX_VALUE.toDouble()) {
                throw extenderLimitException(Long.MAX_VALUE, resourceLimits.maximumExtenderCount)
            }
            1L + additional.toLong()
        }
    }
    val extenderCount = repetitions * validation.extenderCount.toLong()
    checkExtenderLimit(extenderCount, resourceLimits.maximumExtenderCount)
    if (repetitions > Int.MAX_VALUE.toLong()) {
        throw extenderLimitException(extenderCount, resourceLimits.maximumExtenderCount)
    }
    return repetitions.toInt()
}

private fun xeTeXMinimumOverlapAdvance(
    assembly: MathGlyphAssembly,
    includeExtenders: Boolean,
): Long {
    var advance = 0L
    var previousEndConnector = 0
    assembly.parts.forEach { part ->
        if (part.extender && !includeExtenders) return@forEach
        val firstOverlap = minOf(
            part.startConnectorLength,
            assembly.minimumConnectorOverlap,
            previousEndConnector,
        )
        advance += part.fullAdvance.toLong() - firstOverlap.toLong()
        previousEndConnector = part.endConnectorLength
    }
    return advance
}

private fun checkExtenderLimit(actual: Long, limit: Int) {
    if (actual > limit.toLong()) throw extenderLimitException(actual, limit)
}

private fun extenderLimitException(actual: Long, limit: Int): OpenTypeMathException =
    OpenTypeMathException(
        DiagnosticCode.ExtenderCountLimitExceeded,
        "Math resource extenderCount=$actual exceeds limit $limit",
        resourceActual = actual,
    )
