package org.tiqian.math.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange

class MathMacroCallPathTest {
    @Test
    fun repeatedDeepChainsResetBeforeTheirSiblingAndRespectTheExactDepthBoundary() {
        val names = List(96) { i -> ('a' + i / 26).toString() + ('a' + i % 26) }
        val definitions = names.mapIndexed { i, name ->
            MathMacroDefinition(name, 0, names.getOrNull(i + 1)?.let { "\\$it" } ?: "x")
        }
        val expander = MathMacroExpander(definitions)
        val input = MathTokenizer().tokenize("\\aa".repeat(12)).tokens
        val limit = MathResourceLimits(maximumRecursionDepth = names.size)
        val exact = expander.expand(input, limit)
        assertTrue(exact.diagnostics.isEmpty(), exact.diagnostics.toString())
        assertEquals(input.map { it.range }, exact.tokens.map { it.range })
        assertEquals(List(12) { "x" } + "", exact.tokens.map { it.text })

        val tooDeep = expander.expand(input, limit.copy(maximumRecursionDepth = names.size - 1))
        assertEquals(exact.tokens, tooDeep.tokens)
        assertEquals(
            input.dropLast(1).map { DiagnosticCode.MacroExpansionDepthExceeded to it.range },
            tooDeep.diagnostics.map { it.code to it.range },
        )
    }

    @Test
    fun cyclePathsRetainCallOrderAcrossNestedCallsAndRepeatedSiblings() {
        val expander = MathMacroExpander(
            listOf(
                MathMacroDefinition("outer", 0, "\\left\\right\\left\\outer"),
                MathMacroDefinition("left", 0, "\\left\\leaf\\left"),
                MathMacroDefinition("right", 0, "\\leaf"),
                MathMacroDefinition("leaf", 0, "\\outer"),
            ),
        )
        val result = expander.expand(MathTokenizer().tokenize("\\outer").tokens)
        val left = listOf("outer -> left -> left", "outer -> left -> leaf -> outer", "outer -> left -> left")
        val paths = left + "outer -> right -> leaf -> outer" + left + "outer -> outer"
        assertEquals(paths.map { "Recursive macro expansion: $it" }, result.diagnostics.map { it.message })
        assertTrue(result.diagnostics.all { it.code == DiagnosticCode.RecursiveMacro && it.range == SourceRange(0, 6) })
        assertEquals(paths.map { it.substringAfterLast(" -> ") } + "", result.tokens.map { it.text })
        assertSame(result.diagnostics[0].message, result.diagnostics[2].message)
        assertSame(result.diagnostics[1].message, result.diagnostics[5].message)
    }

    @Test
    fun recursiveNameIsRejectedBeforeReadingArgumentsOrChargingTheOutput() {
        val expander = MathMacroExpander(
            listOf(
                MathMacroDefinition("a", 1, "\\b"),
                MathMacroDefinition("b", 0, "\\a{y}\\a"),
            ),
            MacroExpansionLimits(maximumOutputTokens = 4),
        )
        val result = expander.expand(MathTokenizer().tokenize("\\a{x}").tokens)
        assertEquals(listOf("a", "{", "y", "}", ""), result.tokens.map { it.text })
        assertEquals(
            listOf(DiagnosticCode.RecursiveMacro, DiagnosticCode.RecursiveMacro, DiagnosticCode.MacroExpansionBudgetExceeded),
            result.diagnostics.map { it.code },
        )
        assertTrue(result.diagnostics.all { it.range == SourceRange(0, 5) })
    }

    @Test
    fun declaredArityControlsConsumptionWhileMarkersControlSubstitution() {
        val expander = MathMacroExpander(
            listOf(
                MathMacroDefinition("skip", 0, "shadowed"),
                MathMacroDefinition("skip", 2, "#"),
                MathMacroDefinition("bad", 0, "u#1v#1"),
            ),
        )
        val source = "\\skip{a}z\\bad\\skip % ignored\n{b}q\\skip{c}"
        val bad = SourceRange(source.indexOf("\\bad"), source.indexOf("\\skip", 1))
        val last = source.lastIndexOf("\\skip")
        val result = expander.expand(MathTokenizer().tokenize(source).tokens)
        assertEquals(listOf("#", "u", "v", "#", "skip", "{", "c", "}", ""), result.tokens.map { it.text })
        assertEquals(
            listOf(SourceRange(0, bad.start), bad, bad, SourceRange(bad.endExclusive, last)),
            result.tokens.take(4).map { it.range },
        )
        assertEquals(
            listOf(
                DiagnosticCode.InvalidParameterMarker to bad,
                DiagnosticCode.InvalidParameterMarker to bad,
                DiagnosticCode.MissingMacroArgument to SourceRange(last, source.length),
            ),
            result.diagnostics.map { it.code to it.range },
        )
        assertEquals("Macro \\skip is missing argument 2", result.diagnostics.last().message)
    }

    @Test
    fun emptyReplacementStillEntersTheDepthCheck() {
        val expander = MathMacroExpander(
            listOf(MathMacroDefinition("drop", 1, "")),
            MacroExpansionLimits(maximumDepth = 0),
        )
        val result = expander.expand(MathTokenizer().tokenize("\\drop{x}+").tokens)
        assertEquals(listOf("+", ""), result.tokens.map { it.text })
        assertEquals(DiagnosticCode.MacroExpansionDepthExceeded, result.diagnostics.single().code)
        assertEquals(SourceRange.Empty, result.diagnostics.single().range)
    }

    @Test
    fun literalWorkStopsAtTheExactBoundaryBeforeTheNextParameterIsCharged() {
        val expander = MathMacroExpander(
            listOf(
                MathMacroDefinition("drop", 1, ""),
                MathMacroDefinition("batch", 0, "\\drop{" + "x".repeat(997) + "}"),
                MathMacroDefinition("bad", 0, "#1#2"),
            ),
        )
        // Each batch consumes 1,000 literal tokens, then contracts to nothing.
        val prefix = "\\batch".repeat(250) + "\\drop{}"
        val source = prefix + "\\bad"
        val result = expander.expand(MathTokenizer().tokenize(source).tokens)
        assertEquals(MathTokenKind.End, result.tokens.single().kind)
        assertEquals(
            listOf(DiagnosticCode.InvalidParameterMarker, DiagnosticCode.MacroExpansionBudgetExceeded),
            result.diagnostics.map { it.code },
        )
        assertEquals("Macro \\bad references absent parameter #1", result.diagnostics.first().message)
        assertTrue(result.diagnostics.all { it.range == SourceRange(prefix.length, source.length) })
    }

    @Test
    fun replacementResourceErrorsRequireCompleteArgumentsAndFollowEachInvocationRange() {
        val expander = MathMacroExpander(listOf(MathMacroDefinition("huge", 1, "x".repeat(1_000_001))))
        val tokenizer = MathTokenizer()
        for (prefix in listOf("", "p")) {
            val source = prefix + "\\huge{x}"
            val error = expander.expand(tokenizer.tokenize(source).tokens).diagnostics.single()
            assertEquals(DiagnosticCode.SourceLengthLimitExceeded, error.code)
            assertEquals(SourceRange(prefix.length, source.length), error.range)
            assertTrue(error.message.startsWith("Macro \\huge replacement:"))
        }
        val missing = expander.expand(tokenizer.tokenize("\\huge").tokens)
        assertEquals(DiagnosticCode.MissingMacroArgument, missing.diagnostics.single().code)
        assertEquals(listOf("huge", ""), missing.tokens.map { it.text })
    }

    @Test
    fun nestedLiteralArgumentsBindToEachInvocationAndKeepCallerArgumentsSeparate() {
        val expander = MathMacroExpander(
            listOf(
                MathMacroDefinition("word", 0, "shadowed"),
                MathMacroDefinition("start", 1, "\\nested#1"),
                MathMacroDefinition("nested", 0, "\\swap{P}{\\word}"),
                MathMacroDefinition("swap", 2, "#2#1#2"),
                MathMacroDefinition("word", 0, "x"),
            ),
        )
        val result = expander.expand(MathTokenizer().tokenize("\\start{a}+\\start{b}").tokens)
        val first = SourceRange(0, 9)
        val second = SourceRange(10, 19)
        assertTrue(result.diagnostics.isEmpty())
        assertEquals("xPxa+xPxb", result.tokens.joinToString("") { it.text })
        assertEquals(
            listOf(
                first, first, first, SourceRange(7, 8), SourceRange(9, 10),
                second, second, second, SourceRange(17, 18), SourceRange(19, 19),
            ),
            result.tokens.map { it.range },
        )
    }

    @Test
    fun incompleteCallsInLiteralBodiesRecoverAtTheCallerAndDoNotReadTheParentSuffix() {
        val expander = MathMacroExpander(
            listOf(MathMacroDefinition("go", 0, "\\two{a}"), MathMacroDefinition("two", 2, "#1#2")),
        )
        val result = expander.expand(MathTokenizer().tokenize("z\\go{b}").tokens)
        val invocation = SourceRange(1, 4)
        assertEquals(DiagnosticCode.MissingMacroArgument, result.diagnostics.single().code)
        assertEquals(invocation, result.diagnostics.single().range)
        assertEquals(listOf("z", "two", "{", "a", "}", "{", "b", "}", ""), result.tokens.map { it.text })
        assertTrue(result.tokens.subList(1, 5).all { it.range == invocation })
        assertEquals(SourceRange(4, 5), result.tokens[5].range)
    }

    @Test
    fun publicStreamsKeepUnframedTokensAndDiscardAllEmbeddedEnds() {
        val expander = MathMacroExpander(listOf(MathMacroDefinition("go", 0, "a")))
        val framed = MathTokenizer().tokenize("x\\go").tokens
        val unframed = framed.dropLast(1)
        val embedded = listOf(framed.last(), framed.first(), framed.last(), framed[1], framed.last())
        assertEquals(expander.expand(framed), expander.expand(unframed))
        assertEquals(expander.expand(framed), expander.expand(embedded))
        assertEquals(listOf("x", "a", ""), expander.expand(embedded).tokens.map { it.text })
    }
}
