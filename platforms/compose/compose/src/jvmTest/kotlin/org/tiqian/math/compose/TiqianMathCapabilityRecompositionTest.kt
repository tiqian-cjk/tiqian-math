package org.tiqian.math.compose

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathMode
import org.tiqian.math.font.skia.LeteSansMath
import org.tiqian.math.font.skia.SkiaMathFontFace
import org.tiqian.math.font.skia.SkiaMathFormulaRenderPreflight
import org.tiqian.math.layout.MathFormulaCapabilityEngine
import org.tiqian.math.layout.MathFormulaProductionPipeline
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.MathLayoutOptions
import org.tiqian.math.layout.MathPreparedFormula
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalComposeUiApi::class)
class TiqianMathCapabilityRecompositionTest {
    @Test
    fun displayWidthChangeReusesPreparationButRepeatsLayoutAndPreflight() {
        SkiaMathFontFace(LeteSansMath.load()).use { face ->
            val preparedSources = mutableListOf<String>()
            val layoutWidths = mutableListOf<Float>()
            val inspectedSources = mutableListOf<String>()
            val delegate = MathLayoutEngine(face)
            val pipeline = object : MathFormulaProductionPipeline {
                override fun prepare(source: String): MathPreparedFormula {
                    preparedSources += source
                    return delegate.prepare(source)
                }

                override fun layout(prepared: MathPreparedFormula, options: MathLayoutOptions): MathLayoutResult {
                    layoutWidths += checkNotNull(options.displayWidthPx)
                    return delegate.layout(prepared, options)
                }
            }
            val preflight = SkiaMathFormulaRenderPreflight(face)
            val engine = MathFormulaCapabilityEngine(pipeline) { result ->
                inspectedSources += result.source
                preflight.inspect(result)
            }
            val source = mutableStateOf("x+y")
            val width = mutableFloatStateOf(240f)
            ImageComposeScene(width = 320, height = 100, density = Density(1f)) {
                TiqianMathCapabilityBoundaryForTest(
                    source = source.value,
                    fontFace = face,
                    capabilityEngine = engine,
                    strict = true,
                    mode = MathMode.Display,
                    displayWidthPx = width.floatValue,
                    fallback = {},
                )
            }.use { scene ->
                scene.render(0L).close()
                assertEquals(listOf("x+y"), inspectedSources)

                // Publish before rendering this exact frame. With a global write the AWT
                // event thread can take the change before the scene receives its notification.
                Snapshot.withMutableSnapshot { width.floatValue = 160f }
                scene.render(16_000_000L).close()
                assertEquals(listOf("x+y"), preparedSources)
                assertEquals(listOf(240f, 160f), layoutWidths)
                assertEquals(listOf("x+y", "x+y"), inspectedSources)

                Snapshot.withMutableSnapshot { source.value = "x-y" }
                scene.render(32_000_000L).close()
                assertEquals(listOf("x+y", "x-y"), preparedSources)
                assertEquals(listOf(240f, 160f, 160f), layoutWidths)
                assertEquals(listOf("x+y", "x+y", "x-y"), inspectedSources)
            }
        }
    }
}
