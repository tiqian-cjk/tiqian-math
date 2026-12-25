package org.tiqian.math.font.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathLineSegment
import org.tiqian.math.core.MathPaintColor
import org.tiqian.math.core.MathPaintLayer
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathRulePaintRole
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import org.tiqian.math.layout.MathPositionedBox
import org.tiqian.math.layout.MathRenderPlan
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class AndroidMathRendererOrderTest {
    @Test
    fun eachBoxFinishesItsPaintLayersBeforeTheNextHostCallback() {
        val range = SourceRange.Empty
        val background = MathRulePlacement(
            0f, -10f, 22f, 0f, range,
            paintColor = MathPaintColor(0, 0, 255), paintLayer = MathPaintLayer.Background,
        )
        val fill = background.copy(
            left = 6f, paintColor = MathPaintColor(0, 255, 0), paintLayer = MathPaintLayer.Foreground,
        )
        val stroke = fill.copy(
            paintRole = MathRulePaintRole.Cancellation,
            paintColor = MathPaintColor(255, 0, 0),
            lineSegment = MathLineSegment(6f, -5f, 22f, -5f, 2f),
        )
        val border = fill.copy(
            left = 16f, paintRole = MathRulePaintRole.Border, paintColor = MathPaintColor(255, 255, 0),
        )
        val glyph = MathGlyphPlacement(
            1.toUShort(), 0f, 0f, 8f, MathRect(2f, -10f, 8f, 0f), 10f, range, MathStyle.Text,
            paintColor = MathPaintColor(255, 0, 255),
        )
        val box = MathBox(
            22f, 10f, 0f, MathRect(0f, -10f, 22f, 0f), listOf(glyph),
            rules = listOf(border, stroke, fill, background),
            range = range,
        )
        val entries = listOf(MathPositionedBox(box, 0f, 10f), MathPositionedBox(box, 24f, 10f))
        val bitmap = Bitmap.createBitmap(48, 10, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val callbacks = mutableListOf<Int>()
            val plan = MathRenderPlan(entries, 48f, 10f, 10f)
            AndroidMathRenderer(RectangleFace).drawPlan(canvas, plan, Color.BLACK) { positioned ->
                val x = positioned.x.toInt()
                callbacks += x
                assertEquals(Color.MAGENTA, bitmap.getPixel(x + 5, 5))
                assertEquals(Color.BLUE, bitmap.getPixel(x + 10, 5))
                if (x == 0) assertEquals(Color.TRANSPARENT, bitmap.getPixel(25, 5))
                else assertEquals(Color.RED, bitmap.getPixel(10, 5))
                canvas.drawRect(x + 4f, 0f, x + 10f, 10f, Paint().apply { color = Color.BLACK })
            }
            assertEquals(listOf(0, 24), callbacks)
            for (x in callbacks) {
                assertEquals(Color.BLUE, bitmap.getPixel(x + 1, 5))
                assertEquals(Color.MAGENTA, bitmap.getPixel(x + 3, 5))
                assertEquals(Color.BLACK, bitmap.getPixel(x + 5, 5))
                assertEquals(Color.GREEN, bitmap.getPixel(x + 8, 2))
                assertEquals(Color.RED, bitmap.getPixel(x + 10, 5))
                assertEquals(Color.YELLOW, bitmap.getPixel(x + 18, 5))
            }
        } finally {
            bitmap.recycle()
        }
    }

    private object RectangleFace : AndroidReplayFace, AndroidReplayCatalog {
        override val faceId = MathFaceId.LegacySingleFace
        override val resolvedWeight = MathFontWeight.Regular
        override fun replayFace(faceId: MathFaceId) = this
        override fun constructionFace(faceId: MathFaceId): AndroidMathFontFace? = null
        override fun glyphPath(glyphId: UShort, fontSizePx: Float) = Path().apply {
            addRect(2f, -10f, 8f, 0f, Path.Direction.CW)
        }
    }
}
