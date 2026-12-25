package org.tiqian.math.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.tiqian.math.core.*

class MathBoxArgumentRecoveryTest {
    private val parser = MathParser()

    @Test
    fun sparseBboxOptionsPreserveTrimmedRangesAndRecoverBeforeTheBody() {
        val prefix = "\\bbox[" + ", \t".repeat(128)
        val options = " 1PX, \t#cAf\u2003, , 2px, #0f0, bad "
        val source = prefix + options + "{x}+y"
        val result = parser.parse(source)
        fun rangeOf(part: String) = SourceRange(source.indexOf(part), source.indexOf(part) + part.length)
        val optionsRange = SourceRange(source.indexOf('['), source.indexOf('{'))
        assertEquals(
            listOf(
                DiagnosticCode.UnclosedBboxOptions to optionsRange,
                DiagnosticCode.DuplicateBboxOption to rangeOf("2px"),
                DiagnosticCode.DuplicateBboxOption to rangeOf("#0f0"),
                DiagnosticCode.InvalidBboxOption to rangeOf("bad"),
            ),
            result.diagnostics.map { it.code to it.range },
        )
        val box = assertIs<MathBbox>(result.root.children.first())
        assertEquals(optionsRange, box.optionsRange)
        assertEquals(MathBboxDimension(1f, MathBboxDimensionUnit.Pixel, "1PX", rangeOf("1PX")), box.options.padding)
        assertEquals(MathBboxColor("#cAf", MathPaintColor(204, 170, 255), rangeOf("#cAf")), box.options.background)
        assertEquals(rangeOf("{x}"), box.body.range)
        assertEquals("y", assertIs<MathSymbol>(result.root.children.last()).sourceText)
    }

    @Test
    fun ruleRetainsSignedRaiseAndReadsJoinedTextForTheWidth() {
        val source = "\\rule[ -  .25Em {1p\\textbf{t}}{2px}+x"
        val result = parser.parse(source)
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
        val rule = assertIs<MathRuleBox>(result.root.children.first())
        assertEquals(
            MathBboxDimension(
                -0.25f, MathBboxDimensionUnit.Em, "-  .25Em",
                SourceRange(source.indexOf('[') + 1, source.indexOf('{')),
            ),
            rule.raise,
        )
        assertEquals(1f, rule.width.value)
        assertEquals(MathBboxDimensionUnit.Point, rule.width.unit)
        assertEquals(2f, rule.height.value)
        assertEquals("x", assertIs<MathSymbol>(result.root.children.last()).sourceText)
        val invalid = parser.parse("\\rule[+1pt]{-1em}{1e2px}")
        assertEquals(List(3) { DiagnosticCode.InvalidRuleDimension }, invalid.diagnostics.map { it.code })
    }

    @Test
    fun missingRowSpacingBracketsLeaveTheNextSeparatorAndEndCommandUntouched() {
        val first = "\\\\[1pt"
        val second = "\\\\[2em"
        val source = "\\begin{matrix}x" + first + second + "\\end{matrix}+z"
        val result = parser.parse(source)
        assertEquals(listOf(first, second), result.diagnostics.map {
            assertEquals(DiagnosticCode.InvalidRowSpacing, it.code)
            source.substring(it.range.start, it.range.endExclusive)
        })
        val table = assertIs<MathTable>(result.root.children.first())
        assertEquals(2, table.rows.size)
        assertTrue(table.rows.all { it.additionalSpacing == null })
        assertEquals("z", assertIs<MathSymbol>(result.root.children.last()).sourceText)
    }

    @Test
    fun onlyAsciiHexDigitsAreAcceptedAndNamedColorsKeepTheirPriority() {
        assertEquals(MathPaintColor(0, 255, 0), resolvePaintColorText("GrEeN"))
        assertEquals(MathPaintColor(102, 51, 153), resolvePaintColorText("RebeccaPurple"))
        assertEquals(MathPaintColor(10, 255, 176), resolvePaintColorText("#0AfFb0"))
        assertEquals(MathPaintColor(0, 255, 187), resolvePaintColorText("#0fB"))
        for (invalid in listOf("#", "#12", "#1234", "#000000ff", "#１ab", "#0g0", "#00000!")) {
            assertNull(resolvePaintColorText(invalid), invalid)
        }
    }
}
