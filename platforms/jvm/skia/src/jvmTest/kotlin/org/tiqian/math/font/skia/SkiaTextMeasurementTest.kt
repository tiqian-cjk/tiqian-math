package org.tiqian.math.font.skia

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathTextOrigin
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.font.MathTextRunRequest

class SkiaTextMeasurementTest {
    private fun provider() = SkiaMathTextRunProvider.fromBytes(MathFaceId("labels"), LeteSansMath.loadBytes())

    private fun request(text: String, start: Int = 0) = MathTextRunRequest(
        text, SourceRange(start, start + text.length), 24f, MathFontWeight.Regular,
        origin = MathTextOrigin.TextCommand,
    )

    private fun SkiaMathTextRunProvider.measure(request: MathTextRunRequest) =
        assertIs<MathTextRunProviderResult.Ready>(shapeTextAtom(request)).run

    @Test
    fun reusedGeometryGetsTheCurrentSourceWeightAndRole() {
        provider().use { text ->
            val original = request("fi 𝒜a\u0308", 3)
            val moved = request(original.text, 71).copy(
                origin = MathTextOrigin.EquationTag, requestedWeight = MathFontWeight.Bold, locale = "und",
            )
            val first = text.measure(original)
            val second = text.measure(moved)
            assertTrue(first.glyphs.isNotEmpty())
            assertEquals(provider().use { it.measure(moved) }, second)
            assertEquals(first.width, second.width)
            assertEquals(first.ascent, second.ascent)
            assertEquals(first.descent, second.descent)
            second.glyphs.forEachIndexed { index, glyph ->
                val old = assertNotNull(first.glyphs[index].hostTextDecision)
                val decision = assertNotNull(glyph.hostTextDecision)
                assertEquals(old.clusterRangeUtf16, decision.clusterRangeUtf16)
                assertEquals(old.sourceRange.start + 68, decision.sourceRange.start)
                assertEquals(old.sourceRange.endExclusive + 68, decision.sourceRange.endExclusive)
                assertEquals(moved.origin.name, decision.hostRole)
                assertEquals(moved.requestedWeight, decision.requestedWeight)
                assertEquals(MathFontWeight.Regular, decision.resolvedWeight)
                assertEquals("RequestedWeightUnavailableInExplicitFace", decision.substitutionReason)
            }
            assertEquals(first, text.measure(original))
            assertEquals(MathMeasuredRunCacheStats(1, 2, 1), text.measurementCacheStats())
        }
    }

    @Test
    fun sizeLanguageAndContentAreDistinctAndLargeRunsDoNotDisplaceLabels() {
        provider().use { text ->
            val base = request("rank")
            text.measure(base)
            text.measure(base.copy(fontSizePx = Float.fromBits(24f.toRawBits() + 1)))
            text.measure(base.copy(locale = "en"))
            text.measure(request("Rank"))
            repeat(2) { text.measure(request("long ".repeat(50))) }
            assertEquals(MathMeasuredRunCacheStats(4, 0, 6), text.measurementCacheStats())
            repeat(140) { text.measure(request("term $it")) }
            assertEquals(128, text.measurementCacheStats().entries)
            text.measure(base)
            assertEquals(MathMeasuredRunCacheStats(128, 0, 147), text.measurementCacheStats())
            val bad = request("a\u05D0", 36)
            val issue = assertIs<MathTextRunProviderResult.CapabilityIssue>(text.shapeTextAtom(bad))
            assertEquals(SourceRange(37, 38), issue.issue.sourceRange)
            assertEquals(MathMeasuredRunCacheStats(128, 0, 147), text.measurementCacheStats())
        }
    }

    @Test
    fun concurrentRequestsUseOneShapeAndReleaseItOnClose() {
        val text = provider()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val results = pool.invokeAll(List(32) { index ->
                Callable { text.measure(request("operator", index)).glyphs.first().hostTextDecision?.sourceRange?.start }
            })
            results.forEachIndexed { index, result -> assertEquals(index, result.get(10, TimeUnit.SECONDS)) }
            assertEquals(MathMeasuredRunCacheStats(1, 31, 1), text.measurementCacheStats())
        } finally {
            pool.shutdownNow()
            text.close()
        }
        assertEquals(0, text.measurementCacheStats().entries)
        assertFailsWith<IllegalStateException> { text.measure(request("operator")) }
    }
}
