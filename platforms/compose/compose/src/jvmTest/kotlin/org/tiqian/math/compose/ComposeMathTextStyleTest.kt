package org.tiqian.math.compose

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame

@OptIn(ExperimentalComposeUiApi::class)
class ComposeMathTextStyleTest {
    @Test
    fun presentationChangesKeepTheEvaluatedFormulaAndItsHostText() {
        withFormula(fontSizePx = 20f) { render ->
            val first = render(TextStyle(color = Color.Red, fontSize = 18.sp, lineHeight = 24.sp))
            val initialLayout = assertNotNull(first.layoutResult)
            val translucent = Color.Blue.copy(alpha = 0.5f)
            val updated = render(TextStyle(
                color = translucent,
                fontSize = 36.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 30.sp,
            ))
            assertSame(initialLayout, updated.layoutResult)
            assertSame(first.resolved.textReplay, updated.resolved.textReplay)
            assertEquals(translucent, updated.resolved.color)
            assertEquals(30f, updated.resolved.requestedLineHeightPx)
            assertEquals(20.sp, updated.hostStyle().fontSize)
            assertEquals(FontWeight.Normal, updated.hostStyle().fontWeight)
            assertEquals(TextUnit.Unspecified, updated.hostStyle().lineHeight)
            assertEquals(Color.Unspecified, updated.hostStyle().color)

            val inherited = render(TextStyle.Default)
            assertSame(initialLayout, inherited.layoutResult)
            assertSame(first.resolved.textReplay, inherited.resolved.textReplay)
            assertEquals(Color.Black, inherited.resolved.color)
        }
    }

    @Test
    fun changesToTheEffectiveSizeWeightAndSpacingUpdateHostText() {
        withFormula { render ->
            val original = TextStyle(fontSize = 18.sp)
            val first = render(original)
            val larger = render(original.copy(fontSize = 23.sp))
            assertNotSame(first.layoutResult, larger.layoutResult)
            assertEquals(23.sp, larger.hostStyle().fontSize)

            val boldStyle = original.copy(fontSize = 23.sp, fontWeight = FontWeight.Bold)
            val bold = render(boldStyle)
            assertNotSame(larger.layoutResult, bold.layoutResult)
            assertEquals(FontWeight.Bold, bold.hostStyle().fontWeight)

            val spaced = render(boldStyle.copy(letterSpacing = 2.sp))
            assertNotSame(bold.layoutResult, spaced.layoutResult)
            assertEquals(2.sp, spaced.hostStyle().letterSpacing)
        }
    }

    @Test
    fun aBrushWithUnspecifiedColorRetainsItsIdentityAndAlphaInTheMeasurementStyle() {
        withFormula { render ->
            val gradient = Brush.linearGradient(listOf(Color.Red, Color.Blue))
            val style = TextStyle(brush = gradient, alpha = 0.25f, fontSize = 20.sp)
            val first = render(style)
            assertEquals(Color.Unspecified, first.hostStyle().color)
            assertSame(gradient, first.hostStyle().brush)
            assertEquals(0.25f, first.hostStyle().alpha)

            val opaque = render(style.copy(brush = gradient, alpha = 1f))
            assertNotSame(first.resolved.textReplay, opaque.resolved.textReplay)
            assertNotSame(first.layoutResult, opaque.layoutResult)
            assertEquals(1f, opaque.hostStyle().alpha)

            val reversed = Brush.linearGradient(listOf(Color.Blue, Color.Red))
            val updated = render(style.copy(brush = reversed, alpha = 1f))
            assertNotSame(opaque.layoutResult, updated.layoutResult)
            assertSame(reversed, updated.hostStyle().brush)
            assertEquals(0.25f, first.hostStyle().alpha)
            assertSame(gradient, first.hostStyle().brush)
        }
    }

    private fun TiqianMathFormula.hostStyle(): TextStyle {
        val run = assertNotNull(layoutResult).box.hostTextRuns.single()
        val catalog = assertNotNull(resolved.textReplay.catalog)
        return assertNotNull(catalog.textLayout(run.runId)).layoutInput.style
    }

    private fun withFormula(
        fontSizePx: Float? = null,
        verify: ((TextStyle) -> TiqianMathFormula) -> Unit,
    ) {
        val style = mutableStateOf(TextStyle.Default)
        lateinit var current: TiqianMathFormula
        ImageComposeScene(width = 260, height = 100, density = Density(1f)) {
            current = rememberTiqianMathFormula("x+\\text{ab}", style = style.value, fontSizePx = fontSizePx)
            TiqianMathFormulaCanvas(current)
        }.use { scene ->
            var frame = 0L
            verify { next ->
                style.value = next
                Snapshot.sendApplyNotifications()
                scene.render(frame).close()
                frame += 16_000_000L
                current
            }
        }
    }
}
