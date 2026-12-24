package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathConstructionOutlineEvidence

internal fun MathConstructionOutlineEvidence.evidenceLabel(): String = when (this) {
    is MathConstructionOutlineEvidence.Available -> "Available($source)"
    is MathConstructionOutlineEvidence.Unavailable -> "Unavailable($reason)"
}

internal fun unicodeLabel(scalar: Int): String = "U+${scalar.toString(16).uppercase().padStart(4, '0')}"

internal const val RADICAL_SIGN = "\u221A"
internal const val AMSMATH_RELBAR = "\u2212"

internal enum class ScriptBaseKind {
    Character,
    CompoundBox,
    ExtendedShape,
}

internal fun MathBox.singleGlyphOrNull(): MathGlyphPlacement? =
    if (rules.isEmpty() && hostTextRuns.isEmpty() && glyphs.size == 1) glyphs.single() else null

internal fun MathBox.sideScriptVerticalMetrics(): SideScriptBoxVerticalMetrics =
    SideScriptBoxVerticalMetrics(
        logicalAscentPx = ascent,
        logicalDescentPx = descent,
        inkTopPx = inkBounds.top,
        inkBottomPx = inkBounds.bottom,
    )

internal fun MathBox.texCleanSideScriptVerticalMetrics(): SideScriptBoxVerticalMetrics =
    SideScriptBoxVerticalMetrics(
        logicalAscentPx = texCleanBoxMetrics.ascent,
        logicalDescentPx = texCleanBoxMetrics.descent,
        inkTopPx = -texCleanBoxMetrics.ascent,
        inkBottomPx = texCleanBoxMetrics.descent,
    )

internal fun MathBox.translated(dx: Float, dy: Float): MathBox = copy(
    inkBounds = inkBounds.translated(dx, dy),
    glyphs = glyphs.mapChanged { it.translated(dx, dy) },
    rules = rules.mapChanged { it.translated(dx, dy) },
    hostTextRuns = hostTextRuns.mapChanged { it.translated(dx, dy) },
)

internal fun MathGlyphPlacement.translated(
    dx: Float,
    dy: Float,
    constructionGroupId: Int? = this.constructionGroupId,
): MathGlyphPlacement {
    // At the origin an immutable placement can be shared by every enclosing box.
    // Adding +0 normalizes -0, which is observable in data class equality and replay.
    if (dx == 0f && dy == 0f && constructionGroupId == this.constructionGroupId &&
        !x.isNegativeZero() && !baselineY.isNegativeZero() &&
        !inkBounds.left.isNegativeZero() && !inkBounds.top.isNegativeZero() &&
        !inkBounds.right.isNegativeZero() && !inkBounds.bottom.isNegativeZero()
    ) return this
    return copy(
        constructionGroupId = constructionGroupId,
        x = x + dx,
        baselineY = baselineY + dy,
        inkBounds = inkBounds.translated(dx, dy),
    )
}

private fun Float.isNegativeZero(): Boolean = this == 0f && toRawBits() == Int.MIN_VALUE

internal fun MathRulePlacement.translated(dx: Float, dy: Float) = copy(
    left = left + dx,
    right = right + dx,
    top = top + dy,
    bottom = bottom + dy,
    lineSegment = lineSegment?.let { line ->
        line.copy(
            startX = line.startX + dx,
            startY = line.startY + dy,
            endX = line.endX + dx,
            endY = line.endY + dy,
        )
    },
)

internal fun MathHostTextPlacement.translated(dx: Float, dy: Float) = copy(
    x = x + dx,
    baselineY = baselineY + dy,
    inkBounds = inkBounds.translated(dx, dy),
)

/** Preserve the input list when every placement already has the requested properties. */
internal inline fun <T : Any> List<T>.mapChanged(transform: (T) -> T): List<T> {
    var output: ArrayList<T>? = null
    forEachIndexed { index, item ->
        val mapped = transform(item)
        if (mapped !== item && output == null) {
            output = ArrayList<T>(size).also { if (index > 0) it.addAll(subList(0, index)) }
        }
        output?.add(mapped)
    }
    return output ?: this
}

/** Applies a surrounding color declaration without overwriting a nested declaration. */
internal fun MathBox.withInheritedPaintColor(color: MathPaintColor): MathBox {
    val tintedGlyphs = glyphs.mapChanged { if (it.paintColor == null) it.copy(paintColor = color) else it }
    val tintedRules = rules.mapChanged { if (it.paintColor == null) it.copy(paintColor = color) else it }
    val tintedGroups = constructionPaintGroups.mapChanged { if (it.paintColor == null) it.copy(paintColor = color) else it }
    val tintedRuns = hostTextRuns.mapChanged { if (it.paintColor == null) it.copy(paintColor = color) else it }
    if (tintedGlyphs === glyphs && tintedRules === rules &&
        tintedGroups === constructionPaintGroups && tintedRuns === hostTextRuns
    ) return this
    return copy(
        glyphs = tintedGlyphs,
        rules = tintedRules,
        constructionPaintGroups = tintedGroups,
        hostTextRuns = tintedRuns,
    )
}

internal fun MathBox.withHorizontalKerns(left: Float, right: Float): MathBox {
    require(left >= 0f && right >= 0f) { "math limit kerns must not be negative" }
    val shifted = translated(left, 0f)
    return shifted.copy(width = left + width + right)
}
