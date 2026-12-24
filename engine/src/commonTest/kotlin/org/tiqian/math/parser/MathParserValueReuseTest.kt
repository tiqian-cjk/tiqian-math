package org.tiqian.math.parser

import org.tiqian.math.core.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MathParserValueReuseTest {
    @Test
    fun asciiSpellingsKeepTokenKindsAndExactUtf16Slices() {
        val source = "x_1^z + x𝒜α\\%\\a  %tail\n\uD800"
        val result = MathTokenizer().tokenize(source)
        assertTrue(result.diagnostics.isEmpty())
        var offset = 0
        for (token in result.tokens) {
            assertEquals(offset, token.range.start)
            val spelling = source.substring(offset, token.range.endExclusive)
            val expected = when (token.kind) {
                MathTokenKind.ControlSymbol, MathTokenKind.ControlWord -> spelling.drop(1)
                else -> spelling
            }
            assertEquals(expected, token.text)
            offset = token.range.endExclusive
        }
        assertEquals(source.length, offset)
        assertEquals(listOf(" ", " ", "  ", "\n"), result.tokens.filter { it.kind == MathTokenKind.Space }.map { it.text })
        assertEquals(MathTokenKind.End, result.tokens.last().kind)
    }

    @Test
    fun literalSpecsAreSharedWithoutLosingTheOriginalSpellingOrAlphabet() {
        for (letter in 'A'..'Z') {
            for (char in listOf(letter, letter.lowercaseChar())) {
                val spec = TeXMathSymbolTable.literal(char.code)
                assertSame(spec, TeXMathSymbolTable.literal(char.code))
                assertEquals(MathSymbolIdentity.LatinLetter(char), spec.identity)
                assertEquals(MathFamily.Letters, spec.family)
                assertEquals(MathFamilyBinding.Variable, spec.familyBinding)
            }
        }
        for (char in '0'..'9') {
            val spec = TeXMathSymbolTable.literal(char.code)
            assertSame(spec, TeXMathSymbolTable.literal(char.code))
            assertEquals(MathSymbolIdentity.Digit(char), spec.identity)
            assertEquals(MathFamily.Operators, spec.family)
        }

        val source = "A+𝒜+α+\\alpha+A"
        val result = MathParser().parse(source)
        assertTrue(result.diagnostics.isEmpty())
        val symbols = result.root.children.map { assertIs<MathSymbol>(it) }
        for (symbol in symbols) {
            assertEquals(source.substring(symbol.range.start, symbol.range.endExclusive), symbol.sourceText)
        }
        assertEquals(MathAtomClass.Binary, symbols[1].atomClass)
        assertEquals(MathAlphabet.MathNormal, symbols[0].alphabet)
        assertEquals(MathAlphabet.Script, symbols[2].alphabet)
        assertEquals(symbols[0].identity, symbols[2].identity)
        assertEquals(symbols[4].identity, symbols[6].identity)
        assertSame(symbols.first().identity, symbols.last().identity)
    }

    @Test
    fun scriptRangeIncludesDiscardedArgumentsAndOutOfOrderMacroTokens() {
        val parser = MathParser(listOf(MathMacroDefinition("swap", 2, "#2#1")))
        val source = "\\swap{^b}{x^a}"
        val result = parser.parse(source)
        val scripts = assertIs<MathScripts>(result.root.children.single())
        val marker = source.indexOf('^')
        assertEquals(SourceRange(marker, source.lastIndex), scripts.range)
        assertEquals("a", assertIs<MathSymbol>(scripts.superscript).sourceText)
        assertEquals(DiagnosticCode.DuplicateSuperscript, result.diagnostics.single().code)
        assertEquals(SourceRange(marker, marker + 1), result.diagnostics.single().range)

        val operator = "\\sum^1\\limits_2\\nolimits^3"
        val modified = parser.parse(operator)
        val atom = assertIs<MathScripts>(modified.root.children.single())
        assertEquals(SourceRange(0, operator.length), atom.range)
        assertEquals(SourceRange(0, operator.indexOf("^3")), atom.base.range)
        assertEquals(MathLimitsPolicy.NoLimits, assertIs<MathOperator>(atom.base).limitsPolicy)
        assertEquals(DiagnosticCode.DuplicateSuperscript, modified.diagnostics.single().code)
    }

    @Test
    fun generalizedFractionRetainsTheWholeNumeratorAndItsExactNodeBudget() {
        val parser = MathParser()
        val numerator = "a+".repeat(600) + "b"
        val source = numerator + "\\over c"
        // Root, fraction, two lists, one atom for each numerator character and one denominator.
        val count = numerator.length + 5
        val result = parser.parse(source, MathResourceLimits(maximumNodeCount = count))
        assertTrue(result.diagnostics.isEmpty())
        val fraction = assertIs<MathFraction>(result.root.children.single())
        val top = assertIs<MathList>(fraction.numerator)
        assertEquals(numerator.length, top.children.size)
        assertEquals(SourceRange(0, numerator.length), top.range)
        assertEquals(SourceRange(0, source.length), result.root.range)
        assertEquals("b", assertIs<MathSymbol>(top.children.last()).sourceText)
        val rejected = parser.parse(source, MathResourceLimits(maximumNodeCount = count - 1))
        assertEquals(DiagnosticCode.AstNodeCountLimitExceeded, rejected.diagnostics.single().code)
        assertTrue(rejected.root.children.isEmpty())
    }

    @Test
    fun emptyGeneralizedFieldsKeepOpeningOffsetsAndDiagnosticOrder() {
        val result = MathParser().parse("{\\over")
        assertEquals(
            listOf(
                DiagnosticCode.MissingGeneralizedFractionNumerator,
                DiagnosticCode.UnclosedGroup,
                DiagnosticCode.MissingGeneralizedFractionDenominator,
            ),
            result.diagnostics.map { it.code },
        )
        val group = assertIs<MathGroup>(result.root.children.single())
        val fraction = assertIs<MathFraction>(group.body.children.single())
        assertEquals(SourceRange(1, 1), fraction.numerator.range)
        assertEquals(SourceRange(1, 1), fraction.denominator.range)
        assertEquals(SourceRange(1, 6), fraction.range)
    }
}
