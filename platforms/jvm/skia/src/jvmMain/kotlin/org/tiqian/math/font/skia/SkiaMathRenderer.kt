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
        try {
            boxes.forEach { positioned ->
                positioned.box.rules.filter {
                    it.constructionGroupId == null && it.paintLayer == MathPaintLayer.Background
                }.forEach { rule ->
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
            }

            when (glyphMode) {
                SkiaGlyphRenderMode.TextBlob -> drawGlyphTextBlobs(canvas, boxes, color, paint, fonts)
                SkiaGlyphRenderMode.OutlinePath -> drawGlyphOutlines(canvas, boxes, color, paint)
            }

            drawHostText?.invoke()

            boxes.forEach { positioned ->
                positioned.box.rules.filter {
                    it.constructionGroupId == null && it.paintLayer == MathPaintLayer.Foreground &&
                        it.paintRole != MathRulePaintRole.Border && it.lineSegment == null
                }.forEach { rule ->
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
                val knownGroupIds = positioned.box.constructionPaintGroups.mapTo(mutableSetOf()) { it.id }
                val referencedGroupIds = buildSet {
                    positioned.box.glyphs.mapNotNullTo(this) { it.constructionGroupId }
                    positioned.box.rules.mapNotNullTo(this) { it.constructionGroupId }
                }
                check(knownGroupIds == referencedGroupIds) {
                    "Construction paint ownership mismatch: known=$knownGroupIds referenced=$referencedGroupIds"
                }
                positioned.box.constructionPaintGroups.forEach { group ->
                    val constructionFace = checkNotNull(faces.constructionFace(group.faceId)) {
                        "No Skia construction face ${group.faceId}"
                    }
                    when (val outline = constructionFace.constructionOutline(positioned.box, group)) {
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
                positioned.box.rules.filter {
                    it.constructionGroupId == null && it.paintLayer == MathPaintLayer.Foreground &&
                        it.lineSegment != null
                }.forEach { rule ->
                    val line = checkNotNull(rule.lineSegment)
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
                positioned.box.rules.filter {
                    it.constructionGroupId == null && it.paintLayer == MathPaintLayer.Foreground &&
                        it.paintRole == MathRulePaintRole.Border
                }.forEach { rule ->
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
        val replayGlyphs = boxes.flatMap { positioned ->
            positioned.box.glyphs.filter { it.constructionGroupId == null }.map { glyph ->
                Triple(
                    glyph,
                    positioned.x + glyph.x,
                    positioned.baselineFromTop + glyph.baselineY,
                )
            }
        }
        var glyphIndex = 0
        while (glyphIndex < replayGlyphs.size) {
            val first = replayGlyphs[glyphIndex]
            val groupKey = Triple(
                first.first.faceId,
                first.first.fontSizePx,
                resolvedMathPaintArgb(first.first.paintColor, color),
            )
            var groupEnd = glyphIndex + 1
            while (groupEnd < replayGlyphs.size) {
                val candidate = replayGlyphs[groupEnd].first
                val candidateKey = Triple(
                    candidate.faceId,
                    candidate.fontSizePx,
                    resolvedMathPaintArgb(candidate.paintColor, color),
                )
                if (candidateKey != groupKey) break
                groupEnd += 1
            }
            val glyphs = replayGlyphs.subList(glyphIndex, groupEnd)
            val (faceId, size, groupColor) = groupKey
            val fontKey = faceId to size
            check(faces.replayFaceOwnership(faceId) != MathReplayFaceOwnership.Conflict) {
                "Replay face ownership conflict for $faceId"
            }
            val replayFace = checkNotNull(faces.replayFace(faceId)) { "No Skia replay face $faceId" }
            val font = fonts.getOrPut(fontKey) { replayFace.font(size) }
            TextBlobBuilder().use { builder ->
                builder.appendRunPos(
                    font,
                    glyphs.map { it.first.glyphId.toShort() }.toShortArray(),
                    glyphs.map { Point(it.second, it.third) }.toTypedArray(),
                )
                builder.build()?.use { blob ->
                    paint.color = groupColor
                    canvas.drawTextBlob(blob, 0f, 0f, paint)
                }
            }
            glyphIndex = groupEnd
        }
    }

    private fun drawGlyphOutlines(
        canvas: Canvas,
        boxes: List<MathPositionedBox>,
        color: Int,
        paint: Paint,
    ) {
        boxes.forEach { positioned ->
            positioned.box.glyphs.filter { it.constructionGroupId == null }.forEach { glyph ->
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
