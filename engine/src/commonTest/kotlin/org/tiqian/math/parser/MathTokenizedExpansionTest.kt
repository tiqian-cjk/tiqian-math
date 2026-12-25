package org.tiqian.math.parser

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MathTokenizedExpansionTest {
    private val tokenizer = MathTokenizer()
    private val definitions = listOf(
        MathMacroDefinition("dup", 1, "#1#1"),
        MathMacroDefinition("drop", 1, ""),
        MathMacroDefinition("nested", 0, "\\dup{x}"),
    )

    @Test
    fun unusedDefinitionsKeepTheOriginalStreamAndLiteralSpellings() {
        val expander = MathMacroExpander(definitions)
        val parser = MathParser(definitions)
        val plain = MathParser()
        for (source in listOf(
            "",
            "\\frac{𝒜+\\alpha}{x}".repeat(128),
            "dup+\\duplex % \\dup{bad}\n\\unknown+𝒜\\",
        )) {
            val input = tokenizer.tokenize(source).tokens
            val exact = MathResourceLimits(maximumTokenCount = input.lastIndex.coerceAtLeast(1))
            assertNull(expander.expandTokenizedOrNull(input, exact))
            assertEquals(plain.parse(source, exact), parser.parse(source, exact))
        }
    }

    @Test
    fun expandingOnlyTheSuffixMatchesCompleteExpansionAtEveryOutputBoundary() {
        for (suffix in listOf("\\dup{𝒜}", "\\nested", "\\drop{x}+y", "\\dup", "\\dup{{a}{b}}")) {
            val input = tokenizer.tokenize("\\alpha+x % tag\n$suffix").tokens
            for (limit in 1..input.size + 2) {
                val expander = MathMacroExpander(definitions, MacroExpansionLimits(maximumOutputTokens = limit))
                val result = assertNotNull(expander.expandTokenizedOrNull(input, MathResourceLimits.Default))
                assertEquals(expander.expand(input), result, "suffix=$suffix limit=$limit")
            }
        }
    }

    @Test
    fun anExactPrefixCanStillBeFollowedByAnEmptyReplacement() {
        val limits = MacroExpansionLimits(maximumOutputTokens = 3)
        val parser = MathParser(definitions, limits)
        val accepted = parser.parse("a+b\\drop{x}")
        assertTrue(accepted.diagnostics.isEmpty())
        assertEquals(MathParser().parse("a+b").root, accepted.root)

        for (macros in listOf(emptyList(), definitions)) {
            val rejected = MathParser(macros, limits).parse("a+b\\")
            assertTrue(rejected.root.children.isEmpty())
            assertEquals(
                listOf(DiagnosticCode.TrailingEscape, DiagnosticCode.MacroExpansionBudgetExceeded),
                rejected.diagnostics.map { it.code },
            )
            assertTrue(rejected.diagnostics.all { it.range == SourceRange(3, 4) })
        }
    }

    @Test
    fun publicExpansionStillNormalizesUnframedAndEmbeddedEnds() {
        val expander = MathMacroExpander(definitions)
        val tokens = tokenizer.tokenize("xy").tokens
        val expected = MacroExpansionResult(tokens, emptyList())
        assertEquals(expected, expander.expand(tokens.dropLast(1)))
        assertEquals(expected, expander.expand(listOf(tokens[0], tokens.last(), tokens[1], tokens.last())))
        assertEquals(tokenizer.tokenize("").tokens, expander.expand(emptyList()).tokens)
    }
}
