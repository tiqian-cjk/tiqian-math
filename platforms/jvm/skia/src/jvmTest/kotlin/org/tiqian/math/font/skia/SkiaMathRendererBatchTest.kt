package org.tiqian.math.font.skia

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.Surface
import org.tiqian.math.core.MathConstructionOutlinePolicy
import org.tiqian.math.core.MathConstructionPaintGroup
import org.tiqian.math.core.MathConstructionPaintKind
import org.tiqian.math.core.MathConstructionShapeKind
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathPaintColor
import org.tiqian.math.core.MathReplayFaceOwnership
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.MathLayoutOptions
import org.tiqian.math.layout.MathPositionedBox
import org.tiqian.math.layout.MathRenderPlan
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkiaMathRendererBatchTest {
    @Test
    fun batchesAcrossBoxesUntilTheFaceSizeOrResolvedColorChanges() {
        SkiaMathFontFace(LeteSansMath.load(), MathFaceId("primary")).use { face ->
            val events = mutableListOf<String>()
            val other = object : SkiaReplayFace by face {
                override val faceId = MathFaceId("other")
            }
            val catalog = object : SkiaReplayCatalog {
                override fun replayFaceOwnership(faceId: MathFaceId) = MathReplayFaceOwnership.Unique

                override fun replayFace(faceId: MathFaceId): SkiaReplayFace {
                    events += faceId.value
                    return if (faceId == other.faceId) other else face
                }

                override fun constructionFace(faceId: MathFaceId): SkiaMathFontFace {
                    events += "construction"
                    return face
                }
            }
            val renderer = SkiaMathRenderer(catalog)
            val engine = MathLayoutEngine(face)
            val samples = listOf("x", "y", "z", "w").map {
                engine.layout(it, MathLayoutOptions(fontSizePx = 16f)).box
            }
            assertEquals(samples.size, samples.map { it.glyphs.single().glyphId }.distinct().size)
            val glyph = samples.first().glyphs.single()
            val color = 0x80446688.toInt()
            val red = MathPaintColor(255, 0, 0)
            val group = MathConstructionPaintGroup(
                id = 1,
                kind = MathConstructionPaintKind.Radical,
                shapeKind = MathConstructionShapeKind.BaseGlyph,
                sourceRange = glyph.sourceRange,
                outlinePolicy = MathConstructionOutlinePolicy.RequireOutlineUnion,
                faceId = glyph.faceId,
            )
            // The first run skips two boxes and ends with an explicit color equivalent
            // to the inherited one after alpha modulation.
            val boxes = List(27) { index ->
                val box = samples[index % samples.size]
                val item = box.glyphs.single().copy(x = (index % 3).toFloat(), baselineY = -(index % 2).toFloat())
                val positioned = when (index) {
                    4 -> box.copy(glyphs = emptyList())
                    5 -> box.copy(
                        glyphs = listOf(item.copy(constructionGroupId = group.id)),
                        constructionPaintGroups = listOf(group),
                    )
                    20 -> box.copy(glyphs = listOf(item.copy(paintColor = MathPaintColor(0x44, 0x66, 0x88))))
                    21, 22 -> box.copy(glyphs = listOf(item.copy(paintColor = red)))
                    in 23..25 -> {
                        val id = if (index == 24) other.faceId else item.faceId
                        box.copy(glyphs = listOf(item.copy(paintColor = red, fontSizePx = 20f, faceId = id)))
                    }
                    else -> box.copy(glyphs = listOf(item))
                }
                MathPositionedBox(positioned, 4f + (index % 9) * 30f, 24f + (index / 9) * 32f)
            }
            // Keep the equivalent-color glyph and all later runs. The two skipped boxes
            // leave either 16 glyphs (exact buffer capacity) or 19 (growth) before red.
            for (firstRunSize in listOf(16, 19)) {
                val entries = boxes.take(firstRunSize + 1) + boxes.drop(20)
                // Disjoint cells let independent draws serve as a pixel reference for the batches.
                val expected = pixels { canvas ->
                    for (entry in entries) renderer.drawBox(canvas, entry.box, entry.x, entry.baselineFromTop, color)
                }
                events.clear()
                val actual = pixels { canvas ->
                    renderer.drawPlan(canvas, MathRenderPlan(entries, 272f, 96f, 24f), color) { events += "host" }
                }
                assertEquals(
                    listOf("primary", "primary", "primary", "other", "primary", "primary", "host", "construction"),
                    events,
                    "First run of $firstRunSize glyphs",
                )
                assertTrue(actual.any { it != Color.TRANSPARENT })
                assertContentEquals(expected, actual, "First run of $firstRunSize glyphs")
            }
        }
    }

    private fun pixels(draw: (Canvas) -> Unit): IntArray = Surface.makeRasterN32Premul(272, 96).use { surface ->
        surface.canvas.clear(Color.TRANSPARENT)
        draw(surface.canvas)
        Bitmap().use { bitmap ->
            bitmap.allocN32Pixels(272, 96)
            check(surface.readPixels(bitmap, 0, 0))
            IntArray(272 * 96) { bitmap.getColor(it % 272, it / 272) }
        }
    }
}
