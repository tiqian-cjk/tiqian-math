package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import org.tiqian.math.core.*
import org.tiqian.math.font.*
import org.tiqian.math.font.opentype.OpenTypeMathFont

class GlyphOutlineMeasurementsTest {
    @Test
    fun hitsPreserveFaceGlyphSizeBitsAndStyleWhileIgnoringSourceRange() {
        val source = CountingFace()
        val cache = GlyphOutlineMeasurements(source)
        val initial = SourceRange(0, 1)
        val later = SourceRange(2, 3)
        val other = MathFaceId("fallback")
        val first = cache.measure(source.faceId, 1u, 12f, MathStyle.Text, initial)
        val secondSize = Float.fromBits(12f.toRawBits() + 1)
        val resized = cache.measure(source.faceId, 1u, secondSize, MathStyle.Text, initial)
        val fallback = cache.measure(other, 1u, 12f, MathStyle.Text, initial)
        val script = cache.measure(source.faceId, 1u, 12f, MathStyle.Script, initial)
        val different = cache.measure(source.faceId, 2u, 12f, MathStyle.Text, initial)

        assertSame(first, cache.measure(source.faceId, 1u, 12f, MathStyle.Text, later))
        assertSame(different, cache.measure(source.faceId, 2u, 12f, MathStyle.Text, later))
        assertSame(script, cache.measure(source.faceId, 1u, 12f, MathStyle.Script, later))
        assertSame(resized, cache.measure(source.faceId, 1u, secondSize, MathStyle.Text, later))
        assertSame(fallback, cache.measure(other, 1u, 12f, MathStyle.Text, later))
        assertEquals(listOf(source.faceId, source.faceId, other, source.faceId, source.faceId), source.calls)
        assertNotSame(first, GlyphOutlineMeasurements(source).measure(source.faceId, 1u, 12f, MathStyle.Text, later))
    }

    @Test
    fun nestedAndFailedRequestsDoNotOverwriteTheCallersKey() {
        val source = CountingFace()
        val cache = GlyphOutlineMeasurements(source)
        fun request(glyph: UShort) = cache.measure(source.faceId, glyph, 10f, MathStyle.Text, SourceRange.Empty)
        source.beforeMeasure = { error("no evidence") }
        assertFailsWith<IllegalStateException> { request(1u) }
        lateinit var nested: MeasuredMathRun
        source.beforeMeasure = {
            source.beforeMeasure = null
            nested = request(2u)
        }
        val outer = request(1u)
        assertNotSame(nested, outer)
        assertSame(outer, request(1u))
        assertSame(nested, request(2u))
        assertEquals(3, source.calls.size)
    }

    @Test
    fun collisionsAndReentrantMissesStillMeasureEachKeyOnlyOnce() {
        val source = CountingFace()
        val cache = GlyphOutlineMeasurements(source)
        fun request(id: Int) = cache.measure(source.faceId, id.toUShort(), 18f, MathStyle.Text, SourceRange.Empty)
        lateinit var inner: MeasuredMathRun
        source.beforeMeasure = {
            source.beforeMeasure = null
            inner = request(17)
        }
        val outer = request(1)
        val runs = List(256) { request(it) }
        for (index in runs.indices.reversed()) assertSame(runs[index], request(index))
        assertSame(outer, request(1))
        assertSame(inner, request(17))
        assertEquals(256, source.calls.size)
    }

    @Test
    fun singleGlyphBoundsMatchTheGeneralUnionForEverySideOfTheOrigin() {
        val pass = MathLayoutPass(CountingFace(), null, MathResourceLimits.Default)
        val range = SourceRange(3, 5)
        val bounds = listOf(
            MathRect(0f, -0f, 0f, -0f),
            MathRect(-2f, -3f, 1f, 0.25f),
            MathRect(-5f, 1f, -2f, 4f),
            MathRect(1f, -3f, 3f, -1f),
        )
        for (ink in bounds) {
            for (dx in listOf(-0f, 0f, 0.125f, -4.25f)) {
                for (dy in listOf(-0f, 0f, 3.75f, -1.25f)) {
                    // No MATH face owns this glyph. Both paths must use the reported ink.
                    val measured = MeasuredMathGlyph(
                        9u, dx, 4f, ink, baselineOffsetPx = dy, faceId = MathFaceId("external"),
                    )
                    val run = MeasuredMathRun(listOf(measured), 4f, 3f, 2f, false)
                    val placement = measured.place(range, MathStyle.Text, 18f)
                    assertEquals(ink.translated(dx, dy), placement.inkBounds)
                    val expected = pass.geometryExtents(4f, listOf(placement), emptyList(), range)
                    val actual = pass.measuredRunBox(run, range, MathStyle.Text, 18f)
                    assertEquals(expected, actual)
                    assertEquals(
                        expected.texCleanBoxMetrics.ascent.toRawBits(),
                        actual.texCleanBoxMetrics.ascent.toRawBits(),
                    )
                }
            }
        }
    }

    private class CountingFace : MathFontFace {
        val calls = mutableListOf<MathFaceId>()
        var beforeMeasure: (() -> Unit)? = null

        private fun measured(id: MathFaceId): MeasuredMathRun {
            calls += id
            beforeMeasure?.invoke()
            return MeasuredMathRun(emptyList(), 8f, 0f, 0f, false)
        }

        override fun measureGlyphOutlineBounds(
            glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
        ) = measured(faceId)

        override fun measureGlyphOutlineBoundsForFace(
            faceId: MathFaceId, glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
        ): MeasuredMathRun {
            check(faceId != this.faceId)
            return measured(faceId)
        }

        override val mathFont: OpenTypeMathFont get() = error("unused")
        override fun resolveSymbol(request: MathSymbolGlyphRequest, fontSizePx: Float): ResolvedMathSymbol = error("unused")
        override fun resolveOperator(request: MathOperatorGlyphRequest, fontSizePx: Float): ResolvedMathOperator =
            error("unused")

        override fun shape(
            text: String, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
        ): MeasuredMathRun = error("unused")

        override fun measureGlyph(
            glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
        ): MeasuredMathRun = error("unused")
    }
}
