package org.tiqian.math.layout

import org.tiqian.math.core.*

internal enum class ScriptBaseKind {
    Character,
    CompoundBox,
    ExtendedShape,
}

/** Layout of one math field before any surrounding list contributes spacing or class changes. */
internal data class LaidNode(
    val node: MathNode,
    val box: MathBox,
    val atomClass: MathAtomClass,
    val italicCorrectionPx: Float,
    val style: MathStyle,
    val scriptBaseKind: ScriptBaseKind,
    val horizontalKernPx: Float = 0f,
)

internal data class MathAlphabetOverride(
    val family: MathFamily? = null,
    val alphabet: MathAlphabet? = null,
    val version: MathVersion? = null,
)

/** Keep the original box when both the logical size and its signed zeroes are unchanged. */
internal fun MathBox.completedTeXBox(width: Float = this.width): MathBox {
    val clean = texCleanBoxMetrics
    if (this.width.compareTo(width) == 0 && ascent.compareTo(clean.ascent) == 0 &&
        descent.compareTo(clean.descent) == 0
    ) return this
    return copy(width = width, ascent = clean.ascent, descent = clean.descent)
}

internal fun LaidNode.withBox(box: MathBox): LaidNode = if (box === this.box) this else copy(box = box)

/** XeTeX `clean_box` completes a field with its terminal italic correction exactly once. */
internal fun LaidNode.completedTeXMathField(): LaidNode {
    val completed = box.completedTeXBox(completedTeXScriptFieldWidth())
    if (italicCorrectionPx.compareTo(0f) == 0) return withBox(completed)
    return copy(box = completed, italicCorrectionPx = 0f)
}

internal fun LaidNode.completedTeXScriptFieldWidth(): Float =
    box.width + italicCorrectionPx.coerceAtLeast(0f)
