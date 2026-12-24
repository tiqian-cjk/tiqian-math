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
    inkBounds = inkBounds.translated(x, baselineY),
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
): MathBox = geometryExtents(run.width, run.glyphs.map { it.place(range, style, size) }, emptyList(), range)
