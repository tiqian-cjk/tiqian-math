package org.tiqian.math.font.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.MathPositionedBox
import org.tiqian.math.layout.MathRenderPlan
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class AndroidGlyphPathReplayTest {
    @Test
    fun lookupsDoNotMutateStoredKeysOrChangeAccessOrder() {
        val cache = NativeGlyphPathCache(2)
        val first = Path()
        val second = Path()
        val adjacent = Float.fromBits(24f.toRawBits() + 1)
        cache.put(1u, 24f, first)
        cache.put(1u, adjacent, second)
        assertSame(second, cache.get(1u, adjacent))
        assertSame(first, cache.get(1u, 24f))
        assertNull(cache.get(2u, 24f))
        cache.put(2u, 24f, Path())
        assertNull(cache.get(1u, adjacent))
        assertSame(first, cache.get(1u, 24f))
        cache.clear()
        assertNull(cache.get(1u, 24f))
    }

    @Test
    fun movingTheDestinationCannotMoveTheStoredGlyph() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val face = AndroidMathFontFace.loadLete(context)
        val glyph = face.use {
            val glyph = MathLayoutEngine(face).layout("x").box.glyphs.single()
            val id = glyph.glyphId
            val size = glyph.fontSizePx
            assertTrue(face.hasGlyphPath(id, size))
            val target = Path()
            val original = assertNotNull(face.glyphPath(id, size))
            val expected = RectF().also { original.computeBounds(it, true) }
            repeat(5) { index ->
                assertSame(target, face.copyGlyphPath(id, size, target))
                assertEquals(expected, RectF().also { target.computeBounds(it, true) })
                target.offset(10f, index.toFloat())
                original.reset()
            }
            glyph
        }
        assertFailsWith<IllegalStateException> { face.hasGlyphPath(glyph.glyphId, glyph.fontSizePx) }
        assertFailsWith<IllegalStateException> { face.copyGlyphPath(glyph.glyphId, glyph.fontSizePx, Path()) }
    }

    @Test
    fun eachDrawOwnsItsPaintAndPathAcrossReentrantHostCallbacks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AndroidMathFontFace.loadLete(context).use { face ->
            val renderer = AndroidMathRenderer(face)
            val engine = MathLayoutEngine(face)
            val plain = engine.layout("a").box
            val decorated = engine.layout("\\cancel{x}").box
            val boxes = List(16) { i ->
                MathPositionedBox(if (i % 2 == 0) decorated else plain, 8f + (i % 8) * 32f, 27f + (i / 8) * 34f)
            }
            val expected = Bitmap.createBitmap(282, 100, Bitmap.Config.ARGB_8888)
            val actual = Bitmap.createBitmap(282, 100, Bitmap.Config.ARGB_8888)
            try {
                val a = Canvas(expected)
                val b = Canvas(actual)
                for (p in boxes) {
                    renderer.drawBox(a, p.box, p.x, p.baselineFromTop, Color.BLUE) {
                        renderer.drawBox(a, plain, p.x + 3.25f, p.baselineFromTop + 2f, Color.RED)
                    }
                }
                renderer.drawPlan(b, MathRenderPlan(boxes, 282f, 100f, 27f), Color.BLUE) { p ->
                    renderer.drawBox(b, plain, p.x + 3.25f, p.baselineFromTop + 2f, Color.RED)
                }
                assertTrue(expected.sameAs(actual))
            } finally {
                expected.recycle()
                actual.recycle()
            }
        }
    }
}
