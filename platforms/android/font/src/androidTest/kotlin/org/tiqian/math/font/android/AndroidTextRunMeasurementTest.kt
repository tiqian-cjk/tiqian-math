package org.tiqian.math.font.android

import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathTextOrigin
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.font.MathTextRunRequest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class AndroidTextRunMeasurementTest {
    @Test
    fun coverageAndReplayRemainExactAfterScalarCollisionsAndSizeChanges() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = context.assets.open(AndroidMathFontFace.LeteAssetPath).use { it.readBytes() }
        val direct = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = createReplayTypeface(bytes)
            isSubpixelText = true
        }
        textProvider().use { provider ->
            val face = assertNotNull(provider.replayFace(provider.faceId))
            // Some scalars share the low byte, others occupy two UTF-16 code units.
            val scalars = listOf(0x41, 0x141, 0x10FF41, 0x41, 0x1D49C, 0x20, 0x10FFFF, 0x1D49C)
            for (size in listOf(24f, Float.fromBits(24f.toRawBits() + 1), 12f, 24f)) {
                direct.textSize = size
                scalars.forEachIndexed { index, scalar ->
                    val suffix = String(Character.toChars(scalar))
                    val value = "$index$suffix"
                    val run = assertIs<MathTextRunProviderResult.Ready>(
                        provider.shapeTextAtom(request(value).copy(fontSizePx = size)),
                    ).run
                    assertEquals(!direct.hasGlyph(index.toString()) || !direct.hasGlyph(suffix), run.missingGlyph)
                    val glyph = run.glyphs.single()
                    val outline = assertNotNull(face.glyphPath(glyph.glyphId, size))
                    val rect = RectF()
                    if (!outline.isEmpty) outline.computeBounds(rect, true)
                    assertEquals(MathRect(rect.left, rect.top, rect.right, rect.bottom), glyph.inkBounds)
                    outline.reset()
                }
            }
        }
    }

    @Test
    fun shortTextReusesOnlyGeometryAndBindsEveryRequestIndependently() {
        val provider = textProvider()
        provider.use {
            val original = request("a 𝒜")
            val other = original.copy(
                requestedWeight = MathFontWeight.Bold,
                origin = MathTextOrigin.EquationTag,
                sourceRange = SourceRange(11, 15),
            )
            val first = assertIs<MathTextRunProviderResult.Ready>(provider.shapeTextAtom(original)).run
            val next = assertIs<MathTextRunProviderResult.Ready>(provider.shapeTextAtom(other)).run
            assertEquals(first.width, next.width)
            assertEquals(first.missingGlyph, next.missingGlyph)
            val a = first.glyphs.single()
            val b = next.glyphs.single()
            assertEquals(a.inkBounds, b.inkBounds)
            assertEquals(a.glyphId, b.glyphId)
            assertEquals(original.sourceRange, assertNotNull(a.hostTextDecision).sourceRange)
            val decision = assertNotNull(b.hostTextDecision)
            assertEquals(other.sourceRange, decision.sourceRange)
            assertEquals(SourceRange(0, 4), decision.clusterRangeUtf16)
            assertEquals(other.origin.name, decision.hostRole)
            assertEquals(other.requestedWeight, decision.requestedWeight)
            assertEquals(MathFontWeight.Regular, decision.resolvedWeight)
            assertNotNull(decision.substitutionReason)
            assertEquals(AndroidMeasuredRunCacheStats(1, 1, 1), provider.measurementCacheStats())

            val adjacentSize = Float.fromBits(original.fontSizePx.toRawBits() + 1)
            provider.shapeTextAtom(other.copy(fontSizePx = adjacentSize))
            provider.shapeTextAtom(request("other"))
            assertEquals(AndroidMeasuredRunCacheStats(3, 1, 3), provider.measurementCacheStats())
            assertIs<MathTextRunProviderResult.CapabilityIssue>(provider.shapeTextAtom(request("אבג")))
            assertEquals(AndroidMeasuredRunCacheStats(3, 1, 3), provider.measurementCacheStats())
        }
        assertEquals(0, provider.measurementCacheStats().entries)
    }

    @Test
    fun evictionAndLongRequestsLeavePreviouslyIssuedReplayIdsValid() {
        textProvider().use { provider ->
            val original = request("label")
            val run = assertIs<MathTextRunProviderResult.Ready>(provider.shapeTextAtom(original)).run
            val id = run.glyphs.single().glyphId
            val face = assertNotNull(provider.replayFace(provider.faceId))
            val initial = assertNotNull(face.glyphPath(id, original.fontSizePx))
            initial.reset()
            repeat(300) { provider.shapeTextAtom(request("row $it")) }
            val after = provider.measurementCacheStats()
            assertEquals(256, after.entries)
            assertTrue(!assertNotNull(face.glyphPath(id, original.fontSizePx)).isEmpty)
            assertEquals(run, assertIs<MathTextRunProviderResult.Ready>(provider.shapeTextAtom(original)).run)
            assertEquals(after.misses + 1, provider.measurementCacheStats().misses)
            val beforeLong = provider.measurementCacheStats()
            repeat(2) { provider.shapeTextAtom(request("x".repeat(129))) }
            assertEquals(beforeLong, provider.measurementCacheStats())
        }
    }

    private fun request(text: String) = MathTextRunRequest(
        text, SourceRange(0, text.length), 24f, MathFontWeight.Regular, origin = MathTextOrigin.TextCommand,
    )

    private fun textProvider(): AndroidMathTextRunProvider {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = context.assets.open(AndroidMathFontFace.LeteAssetPath).use { it.readBytes() }
        return AndroidMathTextRunProvider.fromBytes(MathFaceId("standalone"), bytes)
    }
}
