package org.tiqian.math.parser

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathSymbol
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MathMacroRecoveryTest {
    @Test
    fun nestedMissingArgumentsDoNotRescanOrCopyTheirSuffixes() {
        val count = 2048
        val source = "\\m{".repeat(count)
        val tokens = MathTokenizer().tokenize(source).tokens
        var reads = 0
        val input = object : AbstractList<MathToken>() {
            override val size = tokens.size - 1 // The expansion frame excludes End.
            override fun get(index: Int): MathToken {
                reads++
                return tokens[index]
            }
        }
        val reader = MacroArgumentReader(input)
        repeat(count) { index ->
            val opening = index * 2 + 1
            val argument = reader.read(opening)
            assertEquals(input.size, argument.nextIndex)
            assertEquals(input.size - opening - 1, argument.tokens.size)
            assertEquals(SourceRange(index * 3 + 2, source.length), argument.range)
        }
        assertTrue(reads <= input.size * 2, "Read $reads tokens for $count nested invocations")

        val result = MathMacroExpander(listOf(MathMacroDefinition("m", 2, "#1"))).expand(tokens)
        assertEquals(tokens, result.tokens)
        assertEquals(count, result.diagnostics.size)
        result.diagnostics.forEachIndexed { index, diagnostic ->
            assertEquals(DiagnosticCode.MissingMacroArgument, diagnostic.code)
            assertEquals(SourceRange(index * 3, source.length), diagnostic.range)
        }
    }

    @Test
    fun missingArgumentsAreReportedBeforeTheOutputBudgetStopsRecovery() {
        val tokens = MathTokenizer().tokenize("\\m{\\m{").tokens
        val result = MathMacroExpander(
            listOf(MathMacroDefinition("m", 2, "#1")),
            MacroExpansionLimits(maximumOutputTokens = 2),
        ).expand(tokens)
        assertEquals(tokens.take(2) + tokens.last(), result.tokens)
        assertEquals(
            listOf(
                DiagnosticCode.MissingMacroArgument to SourceRange(0, 6),
                DiagnosticCode.MissingMacroArgument to SourceRange(3, 6),
                DiagnosticCode.MacroExpansionBudgetExceeded to SourceRange(3, 5),
            ),
            result.diagnostics.map { it.code to it.range },
        )
    }

    @Test
    fun nestedGroupsCoverReorderedRangesAndExcludeOnlyTheirOwnBraces() {
        val input = listOf(
            MathToken(MathTokenKind.OpenGroup, "{", SourceRange(10, 11)),
            MathToken(MathTokenKind.OpenGroup, "{", SourceRange(11, 12)),
            MathToken(MathTokenKind.Symbol, "a", SourceRange(30, 31)),
            MathToken(MathTokenKind.Symbol, "b", SourceRange(2, 3)),
            MathToken(MathTokenKind.CloseGroup, "}", SourceRange(12, 13)),
            MathToken(MathTokenKind.CloseGroup, "}", SourceRange(13, 14)),
            MathToken(MathTokenKind.Symbol, "z", SourceRange(32, 33)),
        )
        val reader = MacroArgumentReader(input)
        val outer = reader.read(0)
        assertEquals(SourceRange(2, 31), outer.range)
        assertEquals(input.subList(1, 5), outer.tokens)
        assertEquals(6, outer.nextIndex)
        val nested = reader.read(1)
        assertEquals(SourceRange(2, 31), nested.range)
        assertEquals(input.subList(2, 4), nested.tokens)
        assertEquals(5, nested.nextIndex)
    }

    @Test
    fun interleavedReplacementSymbolsShareOnlyTheirOwnInvocationSpelling() {
        val copies = 128
        val parser = MathParser(listOf(MathMacroDefinition("m", 1, "x#1\\alpha+".repeat(copies))))
        for (letter in listOf("a", "b")) {
            val invocation = "\\m{" + letter + " ".repeat(4096) + "}"
            val source = "y+" + invocation + "z"
            val result = parser.parse(source)
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            val nodes = result.root.children
            assertEquals(3 + 4 * copies, nodes.size)
            val spelling = assertIs<MathSymbol>(nodes[2]).sourceText
            assertEquals(invocation, spelling)
            repeat(copies) { index ->
                val start = 2 + 4 * index
                val argument = assertIs<MathSymbol>(nodes[start + 1])
                assertEquals(letter, argument.sourceText)
                assertEquals(SourceRange(5, 6), argument.range)
                for (offset in listOf(0, 2, 3)) {
                    val literal = assertIs<MathSymbol>(nodes[start + offset])
                    assertEquals(SourceRange(2, 2 + invocation.length), literal.range)
                    assertSame(spelling, literal.sourceText)
                }
            }
            assertEquals("z", assertIs<MathSymbol>(nodes.last()).sourceText)
        }
    }

    @Test
    fun aSupplementaryReplacementHasTheInvocationSpellingEvenWhenLengthsMatch() {
        val result = MathParser(listOf(MathMacroDefinition("m", 0, "𝑥"))).parse("\\m+𝑥")
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
        assertEquals(listOf("\\m", "+", "𝑥"), result.root.children.map { assertIs<MathSymbol>(it).sourceText })
    }
}
