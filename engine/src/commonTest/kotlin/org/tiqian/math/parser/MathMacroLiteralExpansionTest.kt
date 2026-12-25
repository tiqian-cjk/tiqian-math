package org.tiqian.math.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange

class MathMacroLiteralExpansionTest {
    private val tokenizer = MathTokenizer()
    private val pair = listOf(
        MathMacroDefinition("word", 0, "p\\leaf"),
        MathMacroDefinition("leaf", 0, "xy"),
    )

    @Test
    fun replayUsesTheNewInvocationRangeAndRetainsPartialOutputAtTheLimit() {
        val expander = MathMacroExpander(pair, MacroExpansionLimits(maximumOutputTokens = 7))
        val result = expander.expand(tokenizer.tokenize("\\word".repeat(3)).tokens)
        assertEquals("pxypxyp", result.tokens.joinToString("") { it.text })
        assertEquals(
            List(3) { SourceRange(0, 5) } + List(3) { SourceRange(5, 10) } +
                listOf(SourceRange(10, 15), SourceRange(15, 15)),
            result.tokens.map { it.range },
        )
        assertEquals(DiagnosticCode.MacroExpansionBudgetExceeded, result.diagnostics.single().code)
        assertEquals(SourceRange(10, 15), result.diagnostics.single().range)
    }

    @Test
    fun insufficientNestedWorkStillEmitsThePrefixBeforeTheFailingChild() {
        val expander = MathMacroExpander(
            pair + listOf(
                MathMacroDefinition("drop", 1, ""),
                MathMacroDefinition("block", 0, "\\drop{" + "x".repeat(997) + "}"),
                MathMacroDefinition("tail", 0, "\\drop{" + "x".repeat(991) + "}"),
            ),
        )
        // 249,994 units before the first word. The second can pay for p and the
        // call to leaf, but not for the two tokens of its nested replacement.
        val prefix = "\\block".repeat(249) + "\\tail\\word"
        val result = expander.expand(tokenizer.tokenize(prefix + "\\word").tokens)
        assertEquals("pxyp", result.tokens.joinToString("") { it.text })
        assertEquals(DiagnosticCode.MacroExpansionBudgetExceeded, result.diagnostics.single().code)
        assertEquals(SourceRange(prefix.length, prefix.length + 5), result.diagnostics.single().range)
    }

    @Test
    fun aCachedTopLevelCallCannotHideRecursionInAnotherInvocation() {
        val expander = MathMacroExpander(
            listOf(MathMacroDefinition("ok", 0, "\\id{x}"), MathMacroDefinition("id", 1, "#1")),
        )
        val result = expander.expand(tokenizer.tokenize("\\ok\\id{\\ok}\\ok").tokens)
        assertEquals(listOf("x", "id", "{", "x", "}", "x", ""), result.tokens.map { it.text })
        assertEquals("Recursive macro expansion: id -> ok -> id", result.diagnostics.single().message)
        assertEquals(SourceRange(7, 10), result.diagnostics.single().range)
        assertEquals(SourceRange(11, 14), result.tokens[5].range)
    }

    @Test
    fun anUnusedParameterStillDeterminesTheExtentOfEveryInvocation() {
        val expander = MathMacroExpander(pair + MathMacroDefinition("skip", 1, "\\word"))
        val result = expander.expand(tokenizer.tokenize("\\skip{a}\\skip{bb}\\skip").tokens)
        assertEquals("pxypxy", result.tokens.take(6).joinToString("") { it.text })
        assertEquals(List(3) { SourceRange(8, 17) }, result.tokens.subList(3, 6).map { it.range })
        assertEquals("skip", result.tokens[6].text)
        assertEquals(DiagnosticCode.MissingMacroArgument, result.diagnostics.single().code)
        assertEquals(result.tokens[6].range, result.diagnostics.single().range)
    }

    @Test
    fun theMaximumSupportedDepthDoesNotLeakBetweenSiblingCalls() {
        val names = List(512) { i -> "m" + ('a' + i / 26) + ('a' + i % 26) }
        val expander = MathMacroExpander(names.mapIndexed { i, name ->
            MathMacroDefinition(name, 0, names.getOrNull(i + 1)?.let { "\\$it" } ?: "x")
        })
        val input = tokenizer.tokenize("\\maa\\maa").tokens
        val exact = expander.expand(input, MathResourceLimits(maximumRecursionDepth = 512))
        assertEquals(emptyList(), exact.diagnostics)
        assertEquals(listOf("x", "x", ""), exact.tokens.map { it.text })
        assertEquals(input.map { it.range }, exact.tokens.map { it.range })

        val limited = expander.expand(input, MathResourceLimits(maximumRecursionDepth = 511))
        assertEquals(exact.tokens, limited.tokens)
        assertEquals(List(2) { DiagnosticCode.MacroExpansionDepthExceeded }, limited.diagnostics.map { it.code })
        assertEquals(input.dropLast(1).map { it.range }, limited.diagnostics.map { it.range })
    }

    @Test
    fun equalDepthAndOutermostNameDoNotImplyEqualCallPaths() {
        val expander = MathMacroExpander(
            listOf(
                MathMacroDefinition("outer", 1, "#1"),
                MathMacroDefinition("safe", 1, "#1"),
                MathMacroDefinition("id", 1, "#1"),
                MathMacroDefinition("ok", 0, "\\id{x}"),
            ),
        )
        val first = "\\outer{\\safe{\\ok}}"
        val second = "\\outer{\\id{\\ok}}"
        val source = first + second + first
        val result = expander.expand(tokenizer.tokenize(source).tokens)
        assertEquals(listOf("x", "id", "{", "x", "}", "x", ""), result.tokens.map { it.text })
        val fault = source.indexOf("\\ok", first.length)
        assertEquals(SourceRange(fault, fault + 3), result.diagnostics.single().range)
        assertEquals("Recursive macro expansion: outer -> id -> ok -> id", result.diagnostics.single().message)
        val last = source.lastIndexOf("\\ok")
        assertEquals(SourceRange(last, last + 3), result.tokens[5].range)
    }
}
