package org.tiqian.math.font.android

import android.graphics.Canvas
import android.graphics.Paint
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
        plan.boxes.forEach { positioned ->
            drawBox(
                canvas = canvas,
                box = positioned.box,
                originX = positioned.x,
                baselineFromTop = positioned.baselineFromTop,
                color = color,
                drawHostText = drawHostText?.let { callback -> { callback(positioned) } },
            )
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
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }

        fun drawRect(rule: MathRulePlacement) {
            paint.color = resolvedMathPaintArgb(rule.paintColor, color)
            canvas.drawRect(
                originX + rule.left,
                baselineFromTop + rule.top,
                originX + rule.right,
                baselineFromTop + rule.bottom,
                paint,
            )
        }

        for (rule in box.rules) {
            if (rule.constructionGroupId == null && rule.paintLayer == MathPaintLayer.Background) drawRect(rule)
        }

        for (glyph in box.glyphs) {
            if (glyph.constructionGroupId != null) continue
            check(faces.replayFaceOwnership(glyph.faceId) != MathReplayFaceOwnership.Conflict) {
                "Replay face ownership conflict for ${glyph.faceId}"
            }
            val replayFace = checkNotNull(faces.replayFace(glyph.faceId)) {
                "No Android replay face ${glyph.faceId}"
            }
            val path = replayFace.glyphPath(glyph.glyphId, glyph.fontSizePx)
                ?: error("Glyph ${glyph.glyphId} passed Android preflight without a replayable path")
            path.offset(originX + glyph.x, baselineFromTop + glyph.baselineY)
            paint.color = resolvedMathPaintArgb(glyph.paintColor, color)
            canvas.drawPath(path, paint)
        }
        drawHostText?.invoke()
        for (rule in box.rules) {
            if (rule.constructionGroupId != null || rule.paintLayer != MathPaintLayer.Foreground) continue
            if (rule.paintRole != MathRulePaintRole.Border && rule.lineSegment == null) drawRect(rule)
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
            if (rule.paintRole == MathRulePaintRole.Border) drawRect(rule)
        }
    }
}

private fun resolvedMathPaintArgb(explicit: MathPaintColor?, formulaArgb: Int): Int =
    explicit?.modulatedArgb(formulaArgb) ?: formulaArgb
