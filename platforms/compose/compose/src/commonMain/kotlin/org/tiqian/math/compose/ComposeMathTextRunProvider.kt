package org.tiqian.math.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathHostTextRunId
import org.tiqian.math.core.MathRect
import org.tiqian.math.font.MathHostTextBox
import org.tiqian.math.font.MathHostTextBoxReplayCatalog
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.font.MathTextRunRequest
import org.tiqian.math.layout.MathFormulaCapabilityEngine
import org.tiqian.math.layout.MathFormulaCapabilityResult
import org.tiqian.math.layout.MathLayoutOptions
import org.tiqian.math.layout.MathPositionedBox

/** Compose-owned replay catalog for opaque host text boxes. */
internal fun interface ComposeMathTextReplayCatalog : MathHostTextBoxReplayCatalog {
    fun textLayout(runId: MathHostTextRunId): TextLayoutResult?

    override fun canReplayHostTextBox(runId: MathHostTextRunId): Boolean = textLayout(runId) != null
}

/** A host provider may own native replay faces. Built-in Compose text only needs its layouts. */
internal class FormulaTextReplay(
    val provider: MathTextRunProvider?,
    val catalog: ComposeMathTextReplayCatalog? = provider as? ComposeMathTextReplayCatalog,
)

internal fun Canvas.drawComposeMathTextRuns(
    replay: FormulaTextReplay,
    boxes: List<MathPositionedBox>,
    formulaColor: Color,
) {
    val catalog = replay.catalog ?: return
    val formulaArgb = formulaColor.toArgb()
    boxes.forEach { positioned ->
        positioned.box.hostTextRuns.forEach { run ->
            val layout = checkNotNull(catalog.textLayout(run.runId)) {
                "No Compose text replay for ${run.runId}"
            }
            val color = Color(run.paintColor?.modulatedArgb(formulaArgb) ?: formulaArgb)
            save()
            try {
                translate(
                    positioned.x + run.x,
                    positioned.baselineFromTop + run.baselineY - run.ascent,
                )
                layout.multiParagraph.paint(this, color = color)
            } finally {
                restore()
            }
        }
    }
}

@Composable
internal fun rememberComposeMathTextRunProvider(
    hostStyle: TextStyle,
    density: Density,
): ComposeMathTextRunProvider {
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)
    // The host owns solid color and line height. Size and weight arrive in each
    // MathTextRunRequest. Use the same color copy as measurement: when the source
    // color is already unspecified Compose preserves its brush and alpha.
    val measurementStyle = remember(hostStyle) {
        hostStyle.copy(
            color = Color.Unspecified,
            fontSize = TextUnit.Unspecified,
            fontWeight = null,
            lineHeight = TextUnit.Unspecified,
        )
    }
    return remember(textMeasurer, measurementStyle, density) {
        ComposeMathTextRunProvider(textMeasurer, measurementStyle, density)
    }
}

internal class ComposeMathTextRunProvider(
    private val textMeasurer: androidx.compose.ui.text.TextMeasurer,
    private val measurementStyle: TextStyle,
    private val density: Density,
) : MathTextRunProvider, MathHostTextBoxReplayCatalog {
    private val entries = LinkedHashMap<MathTextRunRequest, Entry>()
    private var recording: Recording? = null
    private var nextId = 0L

    /** Keep measurement reuse bounded independently of the lifetime of a returned formula. */
    fun evaluate(
        prepared: MathFormulaCapabilityEngine.Prepared,
        options: MathLayoutOptions,
    ): FormulaEvaluation {
        check(recording == null) { "Compose text evaluation is already in progress" }
        val current = Recording()
        recording = current
        try {
            val result = prepared.evaluate(options)
            val catalog = if (result is MathFormulaCapabilityResult.Ready) current.snapshot() else null
            return FormulaEvaluation(result, FormulaTextReplay(provider = null, catalog = catalog))
        } finally {
            recording = null
        }
    }

    override fun shapeTextAtom(request: MathTextRunRequest): MathTextRunProviderResult {
        val current = checkNotNull(recording)
        val entry = entries.getOrPut(request) { measure(request) }
        if (entries.size > MaximumEntries) entries.remove(entries.keys.first())
        current.measured[entry.box.runId] = entry.layout
        return MathTextRunProviderResult.ReadyBox(entry.box)
    }

    override fun canReplayHostTextBox(runId: MathHostTextRunId): Boolean =
        recording?.retain(runId) == true

    private fun measure(request: MathTextRunRequest): Entry {
        val requestedWeight = when (request.requestedWeight) {
            MathFontWeight.Regular -> FontWeight.Normal
            MathFontWeight.Bold -> FontWeight.Bold
        }
        val measuredStyle = measurementStyle.copy(
            fontSize = with(density) { request.fontSizePx.toSp() },
            fontWeight = requestedWeight,
        )
        val layout = textMeasurer.measure(
            text = request.text,
            style = measuredStyle,
            softWrap = false,
            maxLines = 1,
            constraints = Constraints(),
        )
        val width = layout.multiParagraph.width
        val ascent = layout.firstBaseline
        val descent = (layout.multiParagraph.height - ascent).coerceAtLeast(0f)
        val runId = MathHostTextRunId("compose-text-${nextId++}")
        val box = MathHostTextBox(
            runId = runId,
            width = width,
            ascent = ascent,
            descent = descent,
            inkBounds = MathRect(0f, -ascent, width, descent),
        )
        return Entry(box, layout)
    }

    // Layout can probe more runs than it paints. Preflight identifies the final placements.
    private class Recording {
        val measured = mutableMapOf<MathHostTextRunId, TextLayoutResult>()
        private val retained = mutableMapOf<MathHostTextRunId, TextLayoutResult>()

        fun retain(runId: MathHostTextRunId): Boolean {
            retained[runId] = measured[runId] ?: return false
            return true
        }

        fun snapshot(): ComposeMathTextReplayCatalog? =
            if (retained.isEmpty()) null else ComposeMathTextReplayCatalog(retained::get)
    }

    private data class Entry(
        val box: MathHostTextBox,
        val layout: TextLayoutResult,
    )

    private companion object {
        const val MaximumEntries = 128
    }
}
