package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.opentype.MathConstructionKind

/**
 * A construction is centered before it becomes a completed TeX box. Keep both signed
 * ink limits and the origin-inclusive bounds used by the normal glyph fallback.
 */
internal class VerticalGlyphRun(val width: Float, val glyphs: List<MathGlyphPlacement>) {
    val inkTop: Float = glyphs.minOfOrNull { it.inkBounds.top } ?: 0f
    val inkBottom: Float = glyphs.maxOfOrNull { it.inkBounds.bottom } ?: 0f
    val boxTop: Float get() = minOf(inkTop, 0f)
    val boxBottom: Float get() = maxOf(inkBottom, 0f)
    val boxHeight: Float get() = boxBottom - boxTop
}

internal fun MeasuredMathRun.verticalGlyphs(
    range: SourceRange,
    style: MathStyle,
    size: Float,
): VerticalGlyphRun = VerticalGlyphRun(width, glyphs.map { it.place(range, style, size) })

internal fun MathLayoutPass.verticalPaintGroup(
    kind: MathConstructionPaintKind,
    construction: MathConstructionKind?,
    range: SourceRange,
    faceId: MathFaceId,
): MathConstructionPaintGroup = MathConstructionPaintGroup(
    id = nextConstructionPaintGroupId++,
    kind = kind,
    shapeKind = when (construction) {
        MathConstructionKind.Assembly -> MathConstructionShapeKind.Assembly
        MathConstructionKind.Variant -> MathConstructionShapeKind.Variant
        MathConstructionKind.BaseGlyph, null -> MathConstructionShapeKind.BaseGlyph
    },
    sourceRange = range,
    outlinePolicy = MathConstructionOutlinePolicy.RequireOutlineUnion,
    faceId = faceId,
)

/** Preserve shaped x coordinates (including -0) while shifting and grouping the paint once. */
internal fun MathLayoutPass.centeredGlyphBox(
    run: VerticalGlyphRun,
    shift: Float,
    range: SourceRange,
    group: MathConstructionPaintGroup? = null,
): MathBox {
    val positioned = run.glyphs.map { glyph ->
        glyph.copy(
            baselineY = glyph.baselineY + shift,
            inkBounds = glyph.inkBounds.translated(0f, shift),
            constructionGroupId = group?.id,
        )
    }
    return geometryExtents(run.width, positioned, emptyList(), range, listOfNotNull(group))
}
