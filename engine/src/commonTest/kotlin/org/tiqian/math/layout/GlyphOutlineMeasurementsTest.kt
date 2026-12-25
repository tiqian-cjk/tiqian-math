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

    @Test
    fun paintedEvidenceAndCompletedMetricsStayIndependentAcrossAllPaintKinds() {
        val pass = MathLayoutPass(CountingFace(), null, MathResourceLimits.Default)
        val range = SourceRange(5, 8)
        val glyph = MathGlyphPlacement(
            2u, 0f, 0f, 5f, MathRect(1f, -8f, 4f, -1f), 18f, range, MathStyle.Text,
            faceId = MathFaceId("external"),
        )
        val host = MathHostTextPlacement(
            MathHostTextRunId("run"), 0f, 0f, 6f, 10f, 2f, MathRect(1f, -10f, 5f, -1f), range,
            MathFontWeight.Regular,
        )
        val rule = MathRulePlacement(2f, -5f, 9f, -2f, range)
        for (glyphs in listOf(emptyList(), listOf(glyph), listOf(glyph, glyph))) {
            for (rules in listOf(emptyList(), listOf(rule))) {
                for (hosts in listOf(emptyList(), listOf(host))) {
                    val natural = pass.geometryExtents(8f, glyphs, rules, range, hostTextRuns = hosts)
                    val completed = pass.completedGeometry(
                        8f, glyphs, rules, range, emptyList(), hosts,
                        ascent = 3f, descent = 4f, cleanAscent = 2f, cleanDescent = 6f,
                    ) { it + MathTeXCleanBoxEvidence.CompletedChildBox }
                    assertEquals(natural.inkBounds, completed.inkBounds)
                    assertEquals(3f, completed.ascent)
                    assertEquals(4f, completed.descent)
                    assertEquals(2f, completed.texCleanBoxMetrics.ascent)
                    assertEquals(6f, completed.texCleanBoxMetrics.descent)
                    val expected = buildList {
                        if (glyphs.isNotEmpty()) add(MathTeXCleanBoxEvidence.GlyphOutline)
                        if (hosts.isNotEmpty()) add(MathTeXCleanBoxEvidence.HostTextRunMetrics)
                        if (rules.isNotEmpty()) add(MathTeXCleanBoxEvidence.RuleGeometry)
                        if (isEmpty()) add(MathTeXCleanBoxEvidence.Empty)
                        add(MathTeXCleanBoxEvidence.CompletedChildBox)
                    }
                    assertEquals(expected, completed.texCleanBoxMetrics.evidence.toList())
                    val noChildren = pass.geometryExtentsPreservingLogicalChildren(
                        8f, glyphs, rules, range, emptyList(), hostTextRuns = hosts,
                    )
                    assertEquals(0f, noChildren.ascent)
                    assertEquals(0f, noChildren.descent)
                    assertEquals(natural.texCleanBoxMetrics.ascent, noChildren.texCleanBoxMetrics.ascent)
                    assertEquals(natural.texCleanBoxMetrics.descent, noChildren.texCleanBoxMetrics.descent)
                    assertEquals(expected, noChildren.texCleanBoxMetrics.evidence.toList())
                }
            }
        }
    }

    @Test
    fun completedInkOnlyDoesNotRequestFontOrGlyphMeasurements() {
        val face = CountingFace()
        val pass = MathLayoutPass(face, null, MathResourceLimits.Default)
        val ink = MathRect(-1f, -6f, 7f, 2f)
        val glyph = MathGlyphPlacement(9u, 0f, 0f, 8f, ink, 18f, SourceRange.Empty, MathStyle.Text)
        val box = pass.completedGeometry(
            8f, listOf(glyph), emptyList(), SourceRange.Empty, emptyList(), emptyList(),
            ascent = 4f, descent = 1f, outlines = OutlineUse.None,
        ) { setOf(MathTeXCleanBoxEvidence.CompletedChildBox) }
        assertEquals(ink, box.inkBounds)
        assertEquals(4f, box.texCleanBoxMetrics.ascent)
        assertEquals(emptyList(), face.calls)
    }

    @Test
    fun identicalCharacterOutlineIsReusedButAnUnpaintedOriginIsExcluded() {
        val pass = MathLayoutPass(CountingFace(), null, MathResourceLimits.Default)
        val glyph = MathGlyphPlacement(
            9u, 0f, 0f, 8f, MathRect(-1f, -6f, 7f, 2f), 18f, SourceRange.Empty, MathStyle.Text,
            faceId = MathFaceId("external"),
        )
        val original = pass.singleGlyphBox(8f, glyph)
        assertSame(original, pass.characterOutlineBox(original))
        val inset = glyph.copy(inkBounds = MathRect(1f, -6f, 7f, -2f))
        val padded = pass.singleGlyphBox(8f, inset)
        assertEquals(MathRect(0f, -6f, 7f, 0f), padded.inkBounds)
        assertEquals(inset.inkBounds, pass.characterOutlineBox(padded).inkBounds)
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
