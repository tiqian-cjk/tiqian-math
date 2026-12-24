package org.tiqian.math.compose

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class ComposeMathTextReplayTest {
    @Test
    fun preflightAndDrawIncludeAllTextRunsBeyondTheMeasurementCacheLimit() {
        val source = textRuns(129)
        lateinit var formula: TiqianMathFormula
        ImageComposeScene(width = 5400, height = 80, density = Density(1f)) {
            formula = rememberTiqianMathFormula(source, fontSizePx = 12f, color = Color.Black)
            TiqianMathFormulaCanvas(formula)
        }.use { scene ->
            val ink = scene.inkPixels(0L)
            val result = assertNotNull(formula.layoutResult, formula.failure?.diagnostics.toString())
            val catalog = assertNotNull(formula.resolved.textReplay.catalog)
            assertEquals(129, result.box.hostTextRuns.size)
            result.box.hostTextRuns.forEachIndexed { index, placement ->
                val layout = assertNotNull(catalog.textLayout(placement.runId))
                assertEquals("r$index", layout.layoutInput.text.text)
            }
            assertTrue(ink > 0)
        }
    }

    @Test
    fun theNextFormulaRetainsCacheHitsWithoutKeepingUnrelatedLayouts() {
        val source = mutableStateOf("\\text{one}\\text{two}")
        lateinit var current: TiqianMathFormula
        ImageComposeScene(width = 180, height = 80, density = Density(1f)) {
            current = rememberTiqianMathFormula(source.value, fontSizePx = 12f)
            TiqianMathFormulaCanvas(current)
        }.use { scene ->
            scene.render(0L).close()
            val first = assertNotNull(current.resolved.textReplay.catalog)
            val (one, two) = assertNotNull(current.layoutResult).box.hostTextRuns
            val layout = assertNotNull(first.textLayout(one.runId))

            source.value = "\\text{one}"
            Snapshot.sendApplyNotifications()
            scene.render(16_000_000L).close()
            val second = assertNotNull(current.resolved.textReplay.catalog)
            assertSame(layout, second.textLayout(one.runId))
            assertNull(second.textLayout(two.runId))
            assertNotNull(first.textLayout(two.runId))
        }
    }

    @Test
    fun anEarlierFormulaStillDrawsAfterAnotherEvaluationEvictsItsMeasurements() {
        val source = mutableStateOf("\\text{saved}")
        val replayFirst = mutableStateOf(false)
        lateinit var current: TiqianMathFormula
        ImageComposeScene(width = 5400, height = 80, density = Density(1f)) {
            current = rememberTiqianMathFormula(source.value, fontSizePx = 12f, color = Color.Black)
            val first = remember { current }
            if (replayFirst.value) TiqianMathFormulaCanvas(first) else TiqianMathFormulaCanvas(current)
        }.use { scene ->
            val originalInk = scene.inkPixels(0L)
            assertTrue(originalInk > 0)

            source.value = textRuns(128)
            Snapshot.sendApplyNotifications()
            scene.render(16_000_000L).close()
            assertEquals(128, assertNotNull(current.layoutResult).box.hostTextRuns.size)

            replayFirst.value = true
            Snapshot.sendApplyNotifications()
            assertEquals(originalInk, scene.inkPixels(32_000_000L))
        }
    }

    private fun textRuns(count: Int) = (0 until count).joinToString("") { "\\text{r$it}" }

    private fun ImageComposeScene.inkPixels(time: Long): Int = render(time).use { image ->
        val pixels = image.toComposeImageBitmap().toPixelMap()
        var count = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            if (pixels[x, y].alpha > 0f) count++
        }
        count
    }
}
