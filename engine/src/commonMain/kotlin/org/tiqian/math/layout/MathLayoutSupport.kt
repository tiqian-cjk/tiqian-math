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


internal fun MathBox.texCleanSideScriptVerticalMetrics(): SideScriptBoxVerticalMetrics =
    SideScriptBoxVerticalMetrics(
        logicalAscentPx = texCleanBoxMetrics.ascent,
        logicalDescentPx = texCleanBoxMetrics.descent,
        inkTopPx = -texCleanBoxMetrics.ascent,
        inkBottomPx = texCleanBoxMetrics.descent,
    )

/** Place the contents and apply any enclosing field's logical width in the same copy. */
internal fun MathBox.translated(
    dx: Float,
    dy: Float,
    width: Float = this.width,
    range: SourceRange = this.range,
): MathBox = copy(
    width = width,
    range = range,
    inkBounds = inkBounds.translated(dx, dy),
    glyphs = glyphs.mapChanged { it.translated(dx, dy) },
    rules = rules.mapChanged { it.translated(dx, dy) },
    hostTextRuns = hostTextRuns.mapChanged { it.translated(dx, dy) },
)

/** Reuse a bound only when all four replay coordinates match, including the sign of zero. */
internal fun MathRect.withEdges(left: Float, top: Float, right: Float, bottom: Float): MathRect =
    if (this.left.compareTo(left) == 0 && this.top.compareTo(top) == 0 &&
        this.right.compareTo(right) == 0 && this.bottom.compareTo(bottom) == 0
    ) this else MathRect(left, top, right, bottom)

internal fun MathRect.positionedAt(x: Float, baselineY: Float, previous: MathRect = this): MathRect =
    previous.withEdges(left + x, top + baselineY, right + x, bottom + baselineY)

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
    return moved({ it + dx }, { it + dy }, constructionGroupId)
}

private fun Float.isNegativeZero(): Boolean = this == 0f && toRawBits() == Int.MIN_VALUE

internal fun MathRulePlacement.translated(dx: Float, dy: Float) = moved({ it + dx }, { it + dy })

internal fun MathHostTextPlacement.translated(dx: Float, dy: Float) = moved({ it + dx }, { it + dy })

/**
 * Position a child in a stack, then inset the stack. Grouping the offsets changes Float
 * rounding. Apply both additions per coordinate, including the outer +0 on the baseline,
 * without creating a second set of glyphs, rules and host runs.
 */
internal class InsetTranslation(private val dx: Float, private val dy: Float, private val inset: Float) {
    private fun horizontal(value: Float): Float = value + dx + inset
    private fun vertical(value: Float): Float = value + dy + 0f

    fun glyph(placement: MathGlyphPlacement, group: Int? = placement.constructionGroupId) =
        placement.moved(::horizontal, ::vertical, group)

    fun rule(placement: MathRulePlacement) = placement.moved(::horizontal, ::vertical)

    fun host(placement: MathHostTextPlacement) = placement.moved(::horizontal, ::vertical)
}

private inline fun MathRect.moved(horizontal: (Float) -> Float, vertical: (Float) -> Float) =
    MathRect(horizontal(left), vertical(top), horizontal(right), vertical(bottom))

private inline fun MathGlyphPlacement.moved(
    horizontal: (Float) -> Float,
    vertical: (Float) -> Float,
    group: Int?,
) = copy(
    constructionGroupId = group,
    x = horizontal(x),
    baselineY = vertical(baselineY),
    inkBounds = inkBounds.moved(horizontal, vertical),
)

private inline fun MathRulePlacement.moved(horizontal: (Float) -> Float, vertical: (Float) -> Float) = copy(
    left = horizontal(left),
    right = horizontal(right),
    top = vertical(top),
    bottom = vertical(bottom),
    lineSegment = lineSegment?.let { line ->
        line.copy(
            startX = horizontal(line.startX),
            startY = vertical(line.startY),
            endX = horizontal(line.endX),
            endY = vertical(line.endY),
        )
    },
)

private inline fun MathHostTextPlacement.moved(horizontal: (Float) -> Float, vertical: (Float) -> Float) = copy(
    x = horizontal(x),
    baselineY = vertical(baselineY),
    inkBounds = inkBounds.moved(horizontal, vertical),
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
    return translated(left, 0f, width = left + width + right)
}
