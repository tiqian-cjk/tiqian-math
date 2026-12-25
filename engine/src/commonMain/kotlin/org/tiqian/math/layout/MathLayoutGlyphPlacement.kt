package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MeasuredMathGlyph
import org.tiqian.math.font.MeasuredMathRun

/** Convert one measured local outline into a placement without losing face or fallback evidence. */
internal fun MeasuredMathGlyph.place(
    range: SourceRange,
    style: MathStyle,
    size: Float,
    x: Float = this.x,
    baselineY: Float = baselineOffsetPx,
    constructionGroupId: Int? = null,
    glyphId: UShort = this.glyphId,
    hostTextDecision: MathHostTextFaceDecision? = null,
): MathGlyphPlacement = MathGlyphPlacement(
    glyphId = glyphId,
    x = x,
    baselineY = baselineY,
    advance = advance,
    inkBounds = inkBounds.positionedAt(x, baselineY),
    fontSizePx = size,
    sourceRange = range,
    style = style,
    constructionGroupId = constructionGroupId,
    faceId = faceId,
    fontClass = fontClass,
    requestedWeight = requestedWeight,
    resolvedWeight = resolvedWeight,
    fallbackReason = fallbackReason,
    hostTextDecision = hostTextDecision,
)

internal fun MathLayoutPass.measuredRunBox(
    run: MeasuredMathRun,
    range: SourceRange,
    style: MathStyle,
    size: Float,
): MathBox {
    val glyph = run.glyphs.singleOrNull()
    if (glyph != null) return singleGlyphBox(run.width, glyph.place(range, style, size))
    val placements = run.glyphs.map { it.place(range, style, size) }
    return geometryExtents(run.width, placements, emptyList(), range)
}
