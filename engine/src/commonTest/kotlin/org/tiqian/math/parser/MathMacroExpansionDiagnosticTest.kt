package org.tiqian.math.parser

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class MathMacroExpansionDiagnosticTest {
    @Test
    fun repeatedCyclesShareTheFullPathButRetainAllTokensAndInvocationRanges() {
        val parent = "a".repeat(4096)
        val count = 256
        val expander = MathMacroExpander(
            listOf(MathMacroDefinition(parent, 0, "\\r".repeat(count)), MathMacroDefinition("r", 0, "\\r")),
        )
        val invocation = "\\$parent"
        val result = expander.expand(tokens("$invocation+$invocation"))
        assertEquals(2 * count + 2, result.tokens.size)
        assertEquals("+", result.tokens[count].text)
        assertEquals(MathTokenKind.End, result.tokens.last().kind)
        assertEquals(2 * count, result.diagnostics.size)
        val first = result.diagnostics.first()
        assertEquals("Recursive macro expansion: $parent -> r -> r", first.message)
        assertNotSame(first, result.diagnostics[1])
        result.diagnostics.forEachIndexed { index, diagnostic ->
            val offset = if (index < count) 0 else invocation.length + 1
            assertEquals(SourceRange(offset, offset + invocation.length), diagnostic.range)
            assertEquals(DiagnosticCode.RecursiveMacro, diagnostic.code)
            assertSame(first.message, diagnostic.message)
        }
    }

    @Test
    fun cyclesWithTheSameStackOrTargetStillDescribeDifferentPaths() {
        val expander = MathMacroExpander(
            listOf(MathMacroDefinition("a", 0, "\\b"), MathMacroDefinition("b", 0, "\\a\\b")),
        )
        val result = expander.expand(tokens("\\a\\b"))
        assertEquals(
            listOf("a -> b -> a", "a -> b -> b", "b -> a -> b", "b -> b")
                .map { "Recursive macro expansion: $it" },
            result.diagnostics.map { it.message },
        )
        assertEquals(listOf("a", "b", "b", "b", ""), result.tokens.map { it.text })
    }

    @Test
    fun parameterNumbersAndCodesAreKeptSeparateAcrossFrames() {
        val expander = MathMacroExpander(
            listOf(
                MathMacroDefinition("wrap", 0, "\\need"),
                MathMacroDefinition("need", 2, "#1"),
                MathMacroDefinition("bad", 0, "#2#1"),
            ),
        )
        val result = expander.expand(tokens("\\wrap\\bad".repeat(2)))
        val expected = listOf(
            DiagnosticCode.MissingMacroArgument to "Macro \\need is missing argument 1",
            DiagnosticCode.MissingMacroArgument to "Macro \\need is missing argument 2",
            DiagnosticCode.InvalidParameterMarker to "Macro \\bad references absent parameter #2",
            DiagnosticCode.InvalidParameterMarker to "Macro \\bad references absent parameter #1",
        )
        assertEquals(expected + expected, result.diagnostics.map { it.code to it.message })
        for (index in expected.indices) {
            assertSame(result.diagnostics[index].message, result.diagnostics[index + expected.size].message)
        }
        assertEquals(listOf("need", "need", ""), result.tokens.map { it.text })
    }

    @Test
    fun theDepthDiagnosticStillPrecedesAnExhaustedOutputBudget() {
        val expander = MathMacroExpander(
            listOf(MathMacroDefinition("a", 0, "x")),
            MacroExpansionLimits(maximumDepth = 0, maximumOutputTokens = 2),
        )
        val result = expander.expand(tokens("\\a\\a\\a"))
        assertEquals(
            List(3) { DiagnosticCode.MacroExpansionDepthExceeded } + DiagnosticCode.MacroExpansionBudgetExceeded,
            result.diagnostics.map { it.code },
        )
        assertEquals("Macro expansion exceeded depth 0", result.diagnostics.first().message)
        assertSame(result.diagnostics.first().message, result.diagnostics[2].message)
        assertEquals(SourceRange(4, 6), result.diagnostics.last().range)
        assertEquals(listOf("x", "x", ""), result.tokens.map { it.text })
    }

    @Test
    fun evictingOldPathsDoesNotChangeSubsequentMessages() {
        val names = (1..80).map { "n".repeat(it) }
        val expander = MathMacroExpander(names.map { MathMacroDefinition(it, 0, "\\$it") })
        val order = names + names.first()
        val result = expander.expand(tokens(order.joinToString("") { "\\$it" }))
        assertEquals(order.map { "Recursive macro expansion: $it -> $it" }, result.diagnostics.map { it.message })
    }

    private fun tokens(source: String) = MathTokenizer().tokenize(source).tokens
}
