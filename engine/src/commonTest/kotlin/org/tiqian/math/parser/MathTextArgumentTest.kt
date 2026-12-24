package org.tiqian.math.parser

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.MathText
import org.tiqian.math.core.MathTextSegment
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MathTextArgumentTest {
    @Test
    fun mixedEscapesCommentsAndNestedWeightsKeepTheirUtf16Spans() {
        val source = "\\text{A𝑥~\\%b{中}C\\textbf{D\\,e\\textbf{F}g}h%ignored\nI}"
        val text = parseText(source)
        assertEquals(SourceRange(0, source.length), text.range)
        assertEquals(SourceRange(6, source.length - 1), text.contentRange)
        assertEquals(
            listOf(
                MathTextSegment("A𝑥\u00A0%b", SourceRange(6, 13)),
                MathTextSegment("中", SourceRange(14, 15)),
                MathTextSegment("C", SourceRange(16, 17)),
                MathTextSegment("D\u2009e", SourceRange(25, 29), MathFontWeight.Bold),
                MathTextSegment("F", SourceRange(37, 38), MathFontWeight.Bold),
                MathTextSegment("g", SourceRange(39, 40), MathFontWeight.Bold),
                MathTextSegment("h", SourceRange(41, 42)),
                MathTextSegment("\nI", SourceRange(50, 52)),
            ),
            text.segments,
        )
    }

    @Test
    fun unbracedArgumentsJoinAdjacentTextWithTheSameWeightAndKeepLiteralTildes() {
        val text = parseText("\\textbf{a\\textbf~b\\textbf\\%c}")
        assertEquals(
            listOf(
                MathTextSegment("a", SourceRange(8, 9), MathFontWeight.Bold),
                MathTextSegment("~b", SourceRange(16, 18), MathFontWeight.Bold),
                MathTextSegment("%c", SourceRange(25, 28), MathFontWeight.Bold),
            ),
            text.segments,
        )
        assertEquals("~", parseText("\\text~").text)
    }

    @Test
    fun plainRunsAndDeeplyNestedDiscontinuousTextKeepOnlyTheExpectedSegments() {
        val plain = "a𝑥  中".repeat(3000)
        val text = parseText("\\text{" + plain + "}")
        assertEquals(MathTextSegment(plain, SourceRange(6, 6 + plain.length)), text.segments.single())

        val depth = 64
        val count = 2000
        val prefix = "\\textbf{".repeat(depth)
        val nested = parseText(prefix + "a{}".repeat(count) + "}".repeat(depth))
        assertEquals(count, nested.segments.size)
        nested.segments.forEachIndexed { index, segment ->
            val start = prefix.length + 3 * index
            assertEquals(MathTextSegment("a", SourceRange(start, start + 1), MathFontWeight.Bold), segment)
        }
    }

    @Test
    fun repeatedMacroRangesReuseTheirSpellingAndReorderedArgumentsStaySeparate() {
        val parser = MathParser(
            listOf(
                MathMacroDefinition("m", 1, "x".repeat(256)),
                MathMacroDefinition("rev", 2, "#2#1"),
            ),
        )
        val invocation = "\\m{" + " ".repeat(4096) + "}"
        val repeated = parseText("\\text{" + invocation + "}", parser).segments
        assertEquals(256, repeated.size)
        assertEquals(invocation, repeated.first().text)
        for (segment in repeated) {
            assertEquals(SourceRange(6, 6 + invocation.length), segment.range)
            assertSame(repeated.first().text, segment.text)
        }
        val reordered = parseText("\\text{A\\rev{u}{v}B}", parser)
        assertEquals(
            listOf(
                MathTextSegment("A", SourceRange(6, 7)),
                MathTextSegment("v", SourceRange(15, 16)),
                MathTextSegment("u", SourceRange(12, 13)),
                MathTextSegment("B", SourceRange(17, 18)),
            ),
            reordered.segments,
        )
    }

    @Test
    fun nestedRecoveryKeepsDiagnosticOrderAndTheUnclosedOuterRange() {
        val source = "\\text{a\\textbf{b\\bad\\?c\\textbf^d"
        val result = MathParser().parse(source)
        assertEquals(
            listOf(
                DiagnosticCode.UnsupportedCommand to SourceRange(16, 20),
                DiagnosticCode.UnsupportedCommand to SourceRange(20, 22),
                DiagnosticCode.MissingCommandArgument to SourceRange(23, 30),
                DiagnosticCode.UnclosedGroup to SourceRange(14, 15),
                DiagnosticCode.UnclosedGroup to SourceRange(5, 6),
            ),
            result.diagnostics.map { it.code to it.range },
        )
        val text = assertIs<MathText>(result.root.children.single())
        assertEquals(SourceRange(6, source.length), text.contentRange)
        assertEquals("abc^d", text.text)
    }

    @Test
    fun nestedWeightsStillConsumeOneRecursionFrameEach() {
        val source = "\\text{a\\textbf{b\\textbf{c}}}"
        val parser = MathParser()
        val accepted = parser.parse(source, MathResourceLimits(maximumRecursionDepth = 4))
        assertTrue(accepted.diagnostics.isEmpty(), accepted.diagnostics.toString())
        val rejected = parser.parse(source, MathResourceLimits(maximumRecursionDepth = 3))
        assertTrue(rejected.root.children.isEmpty())
        assertEquals(DiagnosticCode.RecursionDepthLimitExceeded, rejected.diagnostics.single().code)
        assertEquals(SourceRange(16, 23), rejected.diagnostics.single().range)
    }

    private fun parseText(source: String, parser: MathParser = MathParser()): MathText {
        val result = parser.parse(source)
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
        return assertIs<MathText>(result.root.children.single())
    }
}
