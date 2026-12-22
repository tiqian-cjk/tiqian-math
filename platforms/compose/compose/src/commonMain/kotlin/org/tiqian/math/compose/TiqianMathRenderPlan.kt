package org.tiqian.math.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathMode
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.layout.MathFormulaCapabilityResult
import org.tiqian.math.layout.MathRenderPlan
import kotlin.math.ceil

@Composable
internal fun ReadyTiqianMath(
    result: MathLayoutResult,
    modifier: Modifier,
    requestedLineHeightPx: Float?,
    color: Color,
    displayEquationTagColor: Color,
    softWrap: Boolean,
    face: MathReplayableFontFace,
    textRunProvider: MathTextRunProvider?,
    onMathLayout: (MathLayoutResult) -> Unit,
    displayScrollState: ScrollState?,
    displayHorizontalInsetPx: Float,
    displayContentWidthPx: Float?,
    fallback: (@Composable (MathFormulaCapabilityResult.FallbackRequired) -> Unit)?,
) {
    if (result.mode == MathMode.Display) {
        val resolvedDisplayScrollState = displayScrollState ?: rememberScrollState()
        if (result.taggedDisplayReplay != null) {
            SideEffect { onMathLayout(result) }
            TaggedDisplayTiqianMath(
                result = result,
                requestedLineHeightPx = requestedLineHeightPx,
                color = color,
                tagColor = displayEquationTagColor,
                face = face,
                textRunProvider = textRunProvider,
                scrollState = resolvedDisplayScrollState,
                horizontalInsetPx = displayHorizontalInsetPx,
                modifier = modifier,
            )
        } else {
            ScrollableDisplayTiqianMath(
                result = result,
                requestedLineHeightPx = requestedLineHeightPx,
                color = color,
                softWrap = softWrap,
                face = face,
                textRunProvider = textRunProvider,
                scrollState = resolvedDisplayScrollState,
                horizontalInsetPx = displayHorizontalInsetPx,
                displayContentWidthPx = displayContentWidthPx,
                modifier = modifier,
                onMathLayout = onMathLayout,
                fallback = fallback,
            )
        }
        return
    }

    InlineTiqianMath(
        result = result,
        modifier = modifier,
        requestedLineHeightPx = requestedLineHeightPx,
        color = color,
        softWrap = softWrap,
        face = face,
        textRunProvider = textRunProvider,
        onMathLayout = onMathLayout,
        fallback = fallback,
    )
}

@Composable
internal fun FixedTiqianMathPlan(
    plan: MathRenderPlan,
    modifier: Modifier,
    color: Color,
    face: MathReplayableFontFace,
    textRunProvider: MathTextRunProvider?,
) {
    Layout(
        modifier = modifier,
        content = {
            Canvas(Modifier.fillMaxSize()) {
                drawPlatformMathPlan(face, textRunProvider, plan, color)
            }
        },
    ) { measurables, constraints ->
        val width = ceil(plan.width).toInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = ceil(plan.height).toInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        val child = measurables.single().measure(Constraints.fixed(width, height))
        layout(
            width,
            height,
            alignmentLines = mapOf(FirstBaseline to plan.firstBaseline.toInt()),
        ) {
            child.place(0, 0)
        }
    }
}
