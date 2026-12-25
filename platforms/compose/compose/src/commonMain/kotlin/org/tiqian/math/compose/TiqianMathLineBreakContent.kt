package org.tiqian.math.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import org.tiqian.math.core.MathBrokenLayout
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.layout.MathFormulaCapabilityClassifier
import org.tiqian.math.layout.MathFormulaCapabilityResult
import org.tiqian.math.layout.MathFormulaStrictException
import org.tiqian.math.layout.MathRenderPlan
import org.tiqian.math.layout.breakIntoLines

/** A Ready result can acquire blocking diagnostics when the host width becomes known. */
internal fun lineBreakFailure(
    result: MathLayoutResult,
    broken: MathBrokenLayout?,
): MathFormulaCapabilityResult.FallbackRequired? =
    if (broken == null || broken.diagnostics.isEmpty()) null else {
        MathFormulaCapabilityClassifier.classify(result, broken.diagnostics)
    }

internal sealed class InlineMeasurement(val wrapWidthPx: Int) {
    class Ready(wrapWidthPx: Int, val plan: MathRenderPlan) : InlineMeasurement(wrapWidthPx)
    class Rejected(
        wrapWidthPx: Int,
        val failure: MathFormulaCapabilityResult.FallbackRequired,
    ) : InlineMeasurement(wrapWidthPx)
}

/**
 * Bound to one measure policy. Height-only remeasurements can reuse the plan, while the
 * child is still measured against each new set of constraints. A new composition replaces
 * this policy together with its inputs, without comparing layout trees or retaining old plans.
 */
internal class InlineFormulaMeasure(
    private val result: MathLayoutResult,
    private val requestedLineHeightPx: Float?,
    private val softWrap: Boolean,
) {
    private var last: InlineMeasurement? = null

    fun measure(constraints: Constraints): InlineMeasurement {
        val width = if (softWrap && constraints.hasBoundedWidth && result.fragments.size > 1) {
            constraints.maxWidth.coerceAtLeast(1)
        } else {
            Constraints.Infinity
        }
        val previous = last
        if (previous != null && previous.wrapWidthPx == width) return previous

        val broken = if (width == Constraints.Infinity) null else result.breakIntoLines(width.toFloat())
        val failure = lineBreakFailure(result, broken)
        val measurement = when {
            failure != null -> InlineMeasurement.Rejected(width, failure)
            broken != null -> InlineMeasurement.Ready(width, MathRenderPlan.broken(result, broken, requestedLineHeightPx))
            else -> InlineMeasurement.Ready(width, MathRenderPlan.unbroken(result, requestedLineHeightPx))
        }
        last = measurement
        return measurement
    }
}

/** Select the host fallback before composing a canvas for a constraint-dependent break. */
@Composable
internal fun InlineTiqianMath(
    result: MathLayoutResult,
    modifier: Modifier,
    requestedLineHeightPx: Float?,
    color: Color,
    softWrap: Boolean,
    face: MathReplayableFontFace,
    textReplay: FormulaTextReplay,
    onMathLayout: (MathLayoutResult) -> Unit,
    fallback: (@Composable (MathFormulaCapabilityResult.FallbackRequired) -> Unit)?,
) {
    val measurePolicy = InlineFormulaMeasure(result, requestedLineHeightPx, softWrap)
    SubcomposeLayout(modifier = modifier) { constraints ->
        val measurable = when (val measurement = measurePolicy.measure(constraints)) {
            is InlineMeasurement.Rejected -> {
                val failure = measurement.failure
                val errorPresentation = fallback ?: throw MathFormulaStrictException(failure)
                subcompose(InlineFormulaSlot.Fallback) {
                    Box(propagateMinConstraints = true) { errorPresentation(failure) }
                }.single()
            }
            is InlineMeasurement.Ready -> subcompose(InlineFormulaSlot.Math) {
                SideEffect { onMathLayout(result) }
                FixedTiqianMathPlan(measurement.plan, Modifier, color, face, textReplay)
            }.single()
        }
        val child = measurable.measure(constraints)
        val baseline = child[FirstBaseline]
        layout(
            child.width,
            child.height,
            alignmentLines = if (baseline == AlignmentLine.Unspecified) emptyMap() else mapOf(FirstBaseline to baseline),
        ) {
            child.place(0, 0)
        }
    }
}

private enum class InlineFormulaSlot { Math, Fallback }
