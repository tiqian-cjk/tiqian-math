package org.tiqian.math.font.skia

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.Path
import org.jetbrains.skia.Surface
import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathMode
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import org.tiqian.math.layout.MathFormulaCapabilityResult
import org.tiqian.math.layout.MathLayoutOptions
import org.tiqian.math.layout.MathRenderPlan
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SkiaMathRendererTest {
    @Test
    fun textBlobAndOutlinePathReplaySpacesTagsAndConstructions() {
        SkiaMathFontFamily.loadBundledLete().use { mathFace ->
            SkiaMathTextRunProvider.fromBytes(
                MathFaceId("lete-host-text"),
                LeteSansMath.loadBytes(),
                MathFontWeight.Regular,
            ).use { textProvider ->
                val spaceRun = mathFace.shape(" ", 24f, MathStyle.Text, SourceRange(0, 1))
                val spaceGlyphId = spaceRun.glyphs.single().glyphId
                val regularFace = checkNotNull(mathFace.replayFace(mathFace.faceId))
                assertEquals(SkiaGlyphOutline.Blank, regularFace.glyphOutline(spaceGlyphId, 24f))

                val catalog = combineSkiaReplayCatalogs(mathFace, textProvider)
                val renderer = SkiaMathRenderer(catalog)
                val formulas = listOf(
                    "\\text{a b}+\\sqrt{\\frac{x}{y}}" to MathLayoutOptions(mode = MathMode.Inline, fontSizePx = 28f),
                    "x+y=z\\tag{Eq. 1}" to MathLayoutOptions(
                        mode = MathMode.Display,
                        fontSizePx = 28f,
                        displayWidthPx = 420f,
                    ),
                )

                for (mode in SkiaGlyphRenderMode.entries) {
                    val engine = mathFace.formulaCapabilityEngine(textProvider, mode)
                    for ((source, options) in formulas) {
                        val result = engine.requireReady(source, options)
                        val plan = MathRenderPlan.unbroken(result)
                        val nonTransparentPixels = renderAndCountInkPixels(renderer, plan, mode)
                        assertTrue(
                            nonTransparentPixels > 0,
                            "expected visible ink for '$source' in $mode, got 0 pixels",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun outlinePathPreflightAndRendererRejectGlyphWithInkBoundsButNoVectorOutline() {
        SkiaMathFontFace(LeteSansMath.load(), MathFaceId("lete-single")).use { realFace ->
            val bitmapLikeFace = object : SkiaReplayFace, SkiaReplayCatalog {
                override val faceId: MathFaceId get() = realFace.faceId
                override val resolvedWeight: MathFontWeight get() = realFace.resolvedWeight
                override fun font(fontSizePx: Float) = realFace.font(fontSizePx)
                override fun glyphPath(glyphId: UShort, fontSizePx: Float): Path? = null
                override fun canReplayGlyph(glyphId: UShort): Boolean = realFace.canReplayGlyph(glyphId)
                override fun replayFace(faceId: MathFaceId): SkiaReplayFace? =
                    if (faceId == realFace.faceId) this else null
                override fun constructionFace(faceId: MathFaceId): SkiaMathFontFace? = null
            }
            val letterGlyph = realFace.shape("x", 24f, MathStyle.Text, SourceRange(0, 1)).glyphs.single()
            assertEquals(
                SkiaGlyphOutline.Unavailable,
                bitmapLikeFace.glyphOutline(letterGlyph.glyphId, 24f),
                "non-empty font bounds with null vector path must classify as Unavailable",
            )

            val layout = realFace.formulaCapabilityEngine().requireReady("x", MathLayoutOptions(fontSizePx = 24f))
            assertTrue(
                SkiaMathFormulaRenderPreflight(bitmapLikeFace, glyphMode = SkiaGlyphRenderMode.TextBlob)
                    .inspect(layout)
                    .isEmpty(),
            )
            val outlineDiagnostics = SkiaMathFormulaRenderPreflight(
                bitmapLikeFace,
                glyphMode = SkiaGlyphRenderMode.OutlinePath,
            ).inspect(layout)
            assertEquals(listOf(DiagnosticCode.MissingGlyphOutlineEvidence), outlineDiagnostics.map { it.code })

            Surface.makeRasterN32Premul(64, 64).use { surface ->
                val error = assertFailsWith<IllegalStateException> {
                    SkiaMathRenderer(bitmapLikeFace).drawPlan(
                        canvas = surface.canvas,
                        plan = MathRenderPlan.unbroken(layout),
                        color = Color.BLACK,
                        glyphMode = SkiaGlyphRenderMode.OutlinePath,
                    )
                }
                assertTrue(error.message.orEmpty().contains("No vector outline"))
            }
        }
    }

    @Test
    fun outlinePathDistinguishesMissingAndConflictingReplayFaceOwnership() {
        SkiaMathFontFace(LeteSansMath.load(), MathFaceId("shared-face")).use { face ->
            val layout = face.formulaCapabilityEngine().requireReady("x", MathLayoutOptions(fontSizePx = 24f))
            val plan = MathRenderPlan.unbroken(layout)
            val emptyCatalog = object : SkiaReplayCatalog {
                override fun replayFace(faceId: MathFaceId): SkiaReplayFace? = null
                override fun constructionFace(faceId: MathFaceId): SkiaMathFontFace? = null
            }
            val conflictingCatalog = combineSkiaReplayCatalogs(face, face)

            Surface.makeRasterN32Premul(64, 64).use { surface ->
                val missingError = assertFailsWith<IllegalStateException> {
                    SkiaMathRenderer(emptyCatalog).drawPlan(
                        canvas = surface.canvas,
                        plan = plan,
                        color = Color.BLACK,
                        glyphMode = SkiaGlyphRenderMode.OutlinePath,
                    )
                }
                assertTrue(missingError.message.orEmpty().contains("No Skia replay face"))

                val conflictError = assertFailsWith<IllegalStateException> {
                    SkiaMathRenderer(conflictingCatalog).drawPlan(
                        canvas = surface.canvas,
                        plan = plan,
                        color = Color.BLACK,
                        glyphMode = SkiaGlyphRenderMode.OutlinePath,
                    )
                }
                assertTrue(conflictError.message.orEmpty().contains("Replay face ownership conflict"))
            }

            val fallback = assertIs<MathFormulaCapabilityResult.FallbackRequired>(
                face.formulaCapabilityEngine(
                    textRunProvider = null,
                    glyphMode = SkiaGlyphRenderMode.OutlinePath,
                ).evaluate("\\Bbbk"),
            )
            assertTrue(fallback.diagnostics.isNotEmpty())
        }
    }

    private fun renderAndCountInkPixels(
        renderer: SkiaMathRenderer,
        plan: MathRenderPlan,
        mode: SkiaGlyphRenderMode,
    ): Int {
        val width = ceil(plan.width).toInt().coerceAtLeast(1) + 8
        val height = ceil(plan.height).toInt().coerceAtLeast(1) + 8
        return Surface.makeRasterN32Premul(width, height).use { surface ->
            surface.canvas.clear(Color.TRANSPARENT)
            renderer.drawPlan(
                canvas = surface.canvas,
                plan = plan.insetHorizontally(2f),
                color = Color.BLACK,
                glyphMode = mode,
            )
            Bitmap().use { bitmap ->
                bitmap.allocN32Pixels(width, height)
                check(surface.readPixels(bitmap, 0, 0))
                var count = 0
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        if (Color.getA(bitmap.getColor(x, y)) != 0) count += 1
                    }
                }
                count
            }
        }
    }
}
