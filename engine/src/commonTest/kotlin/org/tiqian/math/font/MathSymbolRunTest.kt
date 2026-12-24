package org.tiqian.math.font

import org.tiqian.math.core.MathAlphabet
import org.tiqian.math.core.MathFamily
import org.tiqian.math.core.MathLargeOperatorIdentity
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.MathSymbolIdentity
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.opentype.OpenTypeMathFont
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class MathSymbolRunTest {
    @Test
    fun singleSymbolKeepsSelectionSupportAndTheOriginalRequest() {
        val range = SourceRange(7, 11)
        val run = MeasuredMathRun(emptyList(), 2f, 1f, 0f, true)
        val texts = mutableListOf<String>()
        val face = ShapeProbe { text, size, style, source ->
            texts += text
            assertEquals(18f, size)
            assertEquals(MathStyle.Script, style)
            assertEquals(range, source)
            run
        }
        assertEquals(ResolvedMathSymbol(run, 0x1D400, true), face.resolveSymbol(request('A', range), 18f))
        assertEquals(ResolvedMathSymbol(run, '?'.code, false), face.resolveSymbol(request('?', range), 18f))
        assertEquals(listOf("\uD835\uDC00", "?"), texts)
    }

    @Test
    fun operatorKeepsStyledRunAndUsesTheSeparateConstructionGlyph() {
        val range = SourceRange(4, 8)
        val glyph = MeasuredMathGlyph(42u, 0f, 5f, MathRect(0f, -1f, 1f, 0f))
        val run = MeasuredMathRun(listOf(glyph), 5f, 1f, 0f, false)
        val styles = mutableListOf<MathStyle>()
        val face = ShapeProbe { text, size, style, source ->
            assertEquals("∑", text)
            assertEquals(16f, size)
            assertEquals(range, source)
            styles += style
            if (style == MathStyle.Text) run.copy(glyphs = listOf(glyph.copy(glyphId = 99u))) else run
        }
        val request = MathOperatorGlyphRequest(
            MathLargeOperatorIdentity.Sum, MathStyle.ScriptCramped, range, MathResourceLimits.Default,
        )
        val resolved = face.resolveOperator(request, 16f)
        assertSame(run, resolved.run)
        assertEquals(99u.toUShort(), resolved.constructionBaseGlyphId)
        assertEquals(listOf(MathStyle.ScriptCramped, MathStyle.Text), styles)
        assertEquals(0, MathStyle.DisplayCramped.openTypeScriptLevel)
        assertEquals(0, MathStyle.Text.openTypeScriptLevel)
        assertEquals(1, MathStyle.ScriptCramped.openTypeScriptLevel)
        assertEquals(2, MathStyle.ScriptScript.openTypeScriptLevel)
    }

    @Test
    fun mapsReorderedRepeatedAndOutOfRangeClustersInTheShapedText() {
        val a = SourceRange(5, 6)
        val question = SourceRange(11, 16)
        val b = SourceRange(4, 5)
        val end = SourceRange(20, 21)
        val requests = listOf(request('A', a), request('?', question), request('B', b), request('!', end))
        val clusters = listOf(3, 0, 4, 1, 2, 0, 5, 6, -1, Int.MAX_VALUE)
        val glyphs = clusters.map { MeasuredMathGlyph(1u, 0f, 1f, MathRect(0f, -1f, 1f, 0f), textCluster = it) }
        val run = MeasuredMathRun(glyphs, 10f, 1f, 0f, false)
        var calls = 0
        val face = ShapeProbe { text, size, style, range ->
            calls++
            assertEquals("\uD835\uDC00?\uD835\uDC01!", text)
            assertEquals(18f, size)
            assertEquals(MathStyle.Script, style)
            assertEquals(SourceRange(a.start, end.endExclusive), range)
            run
        }

        val result = face.resolveSymbols(requests, 18f)
        assertEquals(1, calls)
        assertSame(run, result.run)
        assertEquals(listOf(0x1D400, '?'.code, 0x1D401, '!'.code), result.backendScalars)
        assertEquals(listOf(true, false, true, false), result.supported)
        assertEquals(listOf(b, a, b, a, question, a, end, end, end, end), result.glyphSourceRanges)
    }

    @Test
    fun aBackendMayProduceNoGlyphsForAValidRun() {
        val run = MeasuredMathRun(emptyList(), 0f, 0f, 0f, true)
        val face = ShapeProbe { _, _, _, _ -> run }
        val result = face.resolveSymbols(listOf(request('A', SourceRange.Empty)), 18f)
        assertSame(run, result.run)
        assertEquals(emptyList(), result.glyphSourceRanges)
    }

    @Test
    fun rejectsInvalidRequestsBeforeCallingTheShaper() {
        val face = ShapeProbe { _, _, _, _ -> error("invalid requests must not reach the backend") }
        val first = request('A', SourceRange(2, 3))
        val wrongFamily = first.copy(family = MathFamily.Symbols)
        val wrongStyle = first.copy(style = MathStyle.Text)
        val wrongAlphabet = first.copy(alphabet = MathAlphabet.MathNormal)
        fun reject(vararg requests: MathSymbolGlyphRequest) = assertFailsWith<IllegalArgumentException> {
            face.resolveSymbols(requests.toList(), 18f)
        }
        assertEquals("a symbol run must not be empty", reject().message)
        assertEquals("one shaping run cannot mix math styles", reject(first, wrongFamily, wrongStyle).message)
        for (other in listOf(wrongFamily, wrongAlphabet)) {
            assertEquals("one shaping run cannot mix math families or alphabets", reject(first, other).message)
        }
        reject(first, first.copy(sourceRange = SourceRange.Empty))
        for (scalar in listOf(-1, 0xD800, 0xDFFF, 0x110000)) {
            reject(first.copy(identity = MathSymbolIdentity.Literal(scalar)))
        }
    }

    private fun request(char: Char, range: SourceRange) = MathSymbolGlyphRequest(
        MathSymbolIdentity.Literal(char.code), MathFamily.Letters, MathAlphabet.Bold, MathStyle.Script, range,
    )

    private class ShapeProbe(
        val measure: (String, Float, MathStyle, SourceRange) -> MeasuredMathRun,
    ) : MathFontFace {
        override fun shape(text: String, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange) =
            measure(text, fontSizePx, style, sourceRange)

        override val mathFont: OpenTypeMathFont get() = error("unused")

        override fun measureGlyph(
            glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
        ): MeasuredMathRun = error("unused")
    }
}
