package org.tiqian.math.font.android

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathPaintColor
import org.tiqian.math.core.MathPaintLayer
import org.tiqian.math.core.MathReplayFaceOwnership
import org.tiqian.math.core.MathRulePaintRole
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.layout.MathConstructionPaintIndex
import org.tiqian.math.layout.MathPositionedBox
import org.tiqian.math.layout.MathRenderPlan

/** Replays one immutable layout box without remeasuring or resolving any glyph. */
class AndroidMathRenderer(
    private val faces: AndroidReplayCatalog,
) {
    fun drawPlan(
        canvas: Canvas,
        plan: MathRenderPlan,
        color: Int,
        drawHostText: ((MathPositionedBox) -> Unit)? = null,
    ) {
        if (plan.boxes.isEmpty()) return
        val painter = BoxPainter(faces, canvas, color)
        for (positioned in plan.boxes) {
            painter.draw(positioned.box, positioned.x, positioned.baselineFromTop) {
                drawHostText?.invoke(positioned)
            }
        }
    }

    fun drawBox(
        canvas: Canvas,
        box: MathBox,
        originX: Float,
        baselineFromTop: Float,
        color: Int,
        drawHostText: (() -> Unit)? = null,
    ) {
        BoxPainter(faces, canvas, color).draw(box, originX, baselineFromTop) { drawHostText?.invoke() }
    }
}

/** One draw owns the paint and destination path, even during a nested host callback. */
private class BoxPainter(
    private val faces: AndroidReplayCatalog,
    private val canvas: Canvas,
    private val color: Int,
) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var destination: Path? = null

    inline fun draw(box: MathBox, originX: Float, baselineFromTop: Float, host: () -> Unit) {
        backgroundAndGlyphs(box, originX, baselineFromTop)
        host()
        foreground(box, originX, baselineFromTop)
    }

    private fun drawRect(rule: MathRulePlacement, originX: Float, baselineFromTop: Float) {
        paint.color = resolvedMathPaintArgb(rule.paintColor, color)
        canvas.drawRect(
            originX + rule.left,
            baselineFromTop + rule.top,
            originX + rule.right,
            baselineFromTop + rule.bottom,
            paint,
        )
    }

    private fun backgroundAndGlyphs(box: MathBox, originX: Float, baselineFromTop: Float) {
        for (rule in box.rules) {
            if (rule.constructionGroupId == null && rule.paintLayer == MathPaintLayer.Background) {
                drawRect(rule, originX, baselineFromTop)
            }
        }

        for (glyph in box.glyphs) {
            if (glyph.constructionGroupId != null) continue
            check(faces.replayFaceOwnership(glyph.faceId) != MathReplayFaceOwnership.Conflict) {
                "Replay face ownership conflict for ${glyph.faceId}"
            }
            val replayFace = checkNotNull(faces.replayFace(glyph.faceId)) {
                "No Android replay face ${glyph.faceId}"
            }
            val target = destination
            val path = when {
                replayFace !is AndroidMathFontFace -> replayFace.glyphPath(glyph.glyphId, glyph.fontSizePx)
                target == null -> replayFace.glyphPath(glyph.glyphId, glyph.fontSizePx)?.also { destination = it }
                else -> replayFace.copyGlyphPath(glyph.glyphId, glyph.fontSizePx, target)
            } ?: error("Glyph ${glyph.glyphId} passed Android preflight without a replayable path")
            path.offset(originX + glyph.x, baselineFromTop + glyph.baselineY)
            paint.color = resolvedMathPaintArgb(glyph.paintColor, color)
            canvas.drawPath(path, paint)
        }
    }

    private fun foreground(box: MathBox, originX: Float, baselineFromTop: Float) {
        for (rule in box.rules) {
            if (rule.constructionGroupId != null || rule.paintLayer != MathPaintLayer.Foreground) continue
            if (rule.paintRole != MathRulePaintRole.Border && rule.lineSegment == null) {
                drawRect(rule, originX, baselineFromTop)
            }
        }

        val constructions = MathConstructionPaintIndex(box)
        constructions.checkGroupIds()
        box.constructionPaintGroups.forEach { group ->
            val constructionFace = checkNotNull(faces.constructionFace(group.faceId)) {
                "No Android construction face ${group.faceId}"
            }
            when (val construction = constructionFace.constructionPath(constructions, group)) {
                is AndroidMathConstructionPathResult.Available -> {
                    val saveCount = canvas.save()
                    try {
                        canvas.translate(originX, baselineFromTop)
                        paint.color = resolvedMathPaintArgb(group.paintColor, color)
                        canvas.drawPath(construction.path, paint)
                    } finally {
                        canvas.restoreToCount(saveCount)
                    }
                }
                is AndroidMathConstructionPathResult.Unavailable ->
                    throw AndroidMathConstructionPathUnavailableException(construction)
            }
        }
        for (rule in box.rules) {
            if (rule.constructionGroupId != null || rule.paintLayer != MathPaintLayer.Foreground) continue
            val line = rule.lineSegment ?: continue
            paint.color = resolvedMathPaintArgb(rule.paintColor, color)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = line.thickness
            canvas.drawLine(
                originX + line.startX,
                baselineFromTop + line.startY,
                originX + line.endX,
                baselineFromTop + line.endY,
                paint,
            )
            paint.style = Paint.Style.FILL
        }
        for (rule in box.rules) {
            if (rule.constructionGroupId != null || rule.paintLayer != MathPaintLayer.Foreground) continue
            if (rule.paintRole == MathRulePaintRole.Border) drawRect(rule, originX, baselineFromTop)
        }
    }
}

private fun resolvedMathPaintArgb(explicit: MathPaintColor?, formulaArgb: Int): Int =
    explicit?.modulatedArgb(formulaArgb) ?: formulaArgb
