package org.tiqian.math.font.skia

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Font
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.Point
import org.jetbrains.skia.Rect
import org.jetbrains.skia.TextBlobBuilder
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathPaintColor
import org.tiqian.math.core.MathPaintLayer
import org.tiqian.math.core.MathReplayFaceOwnership
import org.tiqian.math.core.MathRulePaintRole
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.layout.MathConstructionPaintIndex
import org.tiqian.math.layout.MathPositionedBox
import org.tiqian.math.layout.MathRenderPlan

enum class SkiaGlyphRenderMode {
    /** Batches consecutive glyphs sharing one face, size, and color into Skia text blobs. */
    TextBlob,

    /** Converts each glyph to an explicit vector outline path for font-independent export (such as SVG). */
    OutlinePath,
}

/** Replays immutable [MathRenderPlan] or [MathBox] geometry onto a Skia [Canvas] without Compose. */
class SkiaMathRenderer(
    private val faces: SkiaReplayCatalog,
) {
    fun drawBox(
        canvas: Canvas,
        box: MathBox,
        originX: Float,
        baselineFromTop: Float,
        color: Int,
        glyphMode: SkiaGlyphRenderMode = SkiaGlyphRenderMode.TextBlob,
        drawHostText: (() -> Unit)? = null,
    ) {
        drawBoxes(
            canvas = canvas,
            boxes = listOf(MathPositionedBox(box, originX, baselineFromTop)),
            color = color,
            glyphMode = glyphMode,
            drawHostText = drawHostText,
        )
    }

    fun drawPlan(
        canvas: Canvas,
        plan: MathRenderPlan,
        color: Int,
        glyphMode: SkiaGlyphRenderMode = SkiaGlyphRenderMode.TextBlob,
        drawHostText: (() -> Unit)? = null,
    ) {
        drawBoxes(
            canvas = canvas,
            boxes = plan.boxes,
            color = color,
            glyphMode = glyphMode,
            drawHostText = drawHostText,
        )
    }

    private fun drawBoxes(
        canvas: Canvas,
        boxes: List<MathPositionedBox>,
        color: Int,
        glyphMode: SkiaGlyphRenderMode,
        drawHostText: (() -> Unit)?,
    ) {
        val paint = Paint().apply {
            this.color = color
            if (glyphMode == SkiaGlyphRenderMode.OutlinePath) {
                isAntiAlias = true
            }
        }
        val fonts = mutableMapOf<Pair<MathFaceId, Float>, Font>()
        fun drawRect(positioned: MathPositionedBox, rule: MathRulePlacement) {
            paint.color = resolvedMathPaintArgb(rule.paintColor, color)
            canvas.drawRect(
                Rect.makeLTRB(
                    positioned.x + rule.left,
                    positioned.baselineFromTop + rule.top,
                    positioned.x + rule.right,
                    positioned.baselineFromTop + rule.bottom,
                ),
                paint,
            )
        }

        try {
            for (positioned in boxes) {
                for (rule in positioned.box.rules) {
                    if (rule.constructionGroupId == null && rule.paintLayer == MathPaintLayer.Background) {
                        drawRect(positioned, rule)
                    }
                }
            }

            when (glyphMode) {
                SkiaGlyphRenderMode.TextBlob -> drawGlyphTextBlobs(canvas, boxes, color, paint, fonts)
                SkiaGlyphRenderMode.OutlinePath -> drawGlyphOutlines(canvas, boxes, color, paint)
            }

            drawHostText?.invoke()

            for (positioned in boxes) {
                for (rule in positioned.box.rules) {
                    if (rule.constructionGroupId != null || rule.paintLayer != MathPaintLayer.Foreground) continue
                    if (rule.paintRole != MathRulePaintRole.Border && rule.lineSegment == null) {
                        drawRect(positioned, rule)
                    }
                }
                val constructions = MathConstructionPaintIndex(positioned.box)
                constructions.checkGroupIds()
                positioned.box.constructionPaintGroups.forEach { group ->
                    val constructionFace = checkNotNull(faces.constructionFace(group.faceId)) {
                        "No Skia construction face ${group.faceId}"
                    }
                    when (val outline = constructionFace.constructionOutline(constructions, group)) {
                        is MathConstructionOutlineResult.Available -> {
                            val saveCount = canvas.save()
                            try {
                                canvas.translate(positioned.x, positioned.baselineFromTop)
                                paint.color = resolvedMathPaintArgb(group.paintColor, color)
                                canvas.drawPath(outline.path, paint)
                            } finally {
                                canvas.restoreToCount(saveCount)
                            }
                        }
                        is MathConstructionOutlineResult.Unavailable ->
                            throw MathConstructionOutlineUnavailableException(outline)
                    }
                }
                for (rule in positioned.box.rules) {
                    if (rule.constructionGroupId != null || rule.paintLayer != MathPaintLayer.Foreground) continue
                    val line = rule.lineSegment ?: continue
                    paint.color = resolvedMathPaintArgb(rule.paintColor, color)
                    paint.mode = PaintMode.STROKE
                    paint.strokeWidth = line.thickness
                    canvas.drawLine(
                        positioned.x + line.startX,
                        positioned.baselineFromTop + line.startY,
                        positioned.x + line.endX,
                        positioned.baselineFromTop + line.endY,
                        paint,
                    )
                    paint.mode = PaintMode.FILL
                }
                for (rule in positioned.box.rules) {
                    if (rule.constructionGroupId != null || rule.paintLayer != MathPaintLayer.Foreground) continue
                    if (rule.paintRole == MathRulePaintRole.Border) drawRect(positioned, rule)
                }
            }
        } finally {
            fonts.values.forEach(Font::close)
            paint.close()
        }
    }

    private fun drawGlyphTextBlobs(
        canvas: Canvas,
        boxes: List<MathPositionedBox>,
        color: Int,
        paint: Paint,
        fonts: MutableMap<Pair<MathFaceId, Float>, Font>,
    ) {
        // A run can span multiple boxes and skip construction glyphs, which paint later.
        // Keep only the current run and reuse the buffers when its font or color changes.
        var ids = ShortArray(16)
        val positions = ArrayList<Point>()
        fun flush(fontKey: Pair<MathFaceId, Float>, runColor: Int) {
            val (faceId, size) = fontKey
            check(faces.replayFaceOwnership(faceId) != MathReplayFaceOwnership.Conflict) {
                "Replay face ownership conflict for $faceId"
            }
            val replayFace = checkNotNull(faces.replayFace(faceId)) { "No Skia replay face $faceId" }
            val font = fonts.getOrPut(fontKey) { replayFace.font(size) }
            TextBlobBuilder().use { builder ->
                val glyphs = if (positions.size == ids.size) ids else ids.copyOf(positions.size)
                builder.appendRunPos(font, glyphs, positions.toTypedArray())
                builder.build()?.use { blob ->
                    paint.color = runColor
                    canvas.drawTextBlob(blob, 0f, 0f, paint)
                }
            }
            positions.clear()
        }

        var fontKey: Pair<MathFaceId, Float>? = null
        var runColor = 0
        for (positioned in boxes) {
            for (glyph in positioned.box.glyphs) {
                if (glyph.constructionGroupId != null) continue
                val glyphColor = resolvedMathPaintArgb(glyph.paintColor, color)
                if (fontKey == null || fontKey.first != glyph.faceId ||
                    fontKey.second.toBits() != glyph.fontSizePx.toBits() || runColor != glyphColor
                ) {
                    if (fontKey != null) flush(fontKey, runColor)
                    fontKey = glyph.faceId to glyph.fontSizePx
                    runColor = glyphColor
                }
                if (positions.size == ids.size) ids = ids.copyOf(ids.size * 2)
                ids[positions.size] = glyph.glyphId.toShort()
                positions += Point(positioned.x + glyph.x, positioned.baselineFromTop + glyph.baselineY)
            }
        }
        if (fontKey != null) flush(fontKey, runColor)
    }

    private fun drawGlyphOutlines(
        canvas: Canvas,
        boxes: List<MathPositionedBox>,
        color: Int,
        paint: Paint,
    ) {
        for (positioned in boxes) {
            for (glyph in positioned.box.glyphs) {
                if (glyph.constructionGroupId != null) continue
                check(faces.replayFaceOwnership(glyph.faceId) != MathReplayFaceOwnership.Conflict) {
                    "Replay face ownership conflict for ${glyph.faceId}"
                }
                val replayFace = checkNotNull(faces.replayFace(glyph.faceId)) {
                    "No Skia replay face ${glyph.faceId}"
                }
                when (val outline = replayFace.glyphOutline(glyph.glyphId, glyph.fontSizePx)) {
                    is SkiaGlyphOutline.PathOutline -> outline.path.use { path ->
                        val saveCount = canvas.save()
                        try {
                            canvas.translate(positioned.x + glyph.x, positioned.baselineFromTop + glyph.baselineY)
                            paint.color = resolvedMathPaintArgb(glyph.paintColor, color)
                            canvas.drawPath(path, paint)
                        } finally {
                            canvas.restoreToCount(saveCount)
                        }
                    }
                    SkiaGlyphOutline.Blank -> Unit
                    SkiaGlyphOutline.Unavailable ->
                        error("No vector outline for glyph ${glyph.glyphId} in ${glyph.faceId}")
                }
            }
        }
    }
}

private fun resolvedMathPaintArgb(explicit: MathPaintColor?, formulaArgb: Int): Int =
    explicit?.modulatedArgb(formulaArgb) ?: formulaArgb
