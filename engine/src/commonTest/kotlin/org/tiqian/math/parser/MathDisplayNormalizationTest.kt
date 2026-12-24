package org.tiqian.math.parser

import org.tiqian.math.core.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MathDisplayNormalizationTest {
    @Test
    fun ordinaryRootsAndUntaggedFieldsReuseCompletedListsAfterOneScan() {
        val state = ParserState("x", emptyList(), mutableListOf(), MathResourceLimits.Default, hasMacros = false)
        val atom = MathParser().parse("x").root.children.single()
        var reads = 0
        val children = object : AbstractList<MathNode>() {
            override val size = 1024
            override fun get(index: Int): MathNode {
                reads++
                return atom
            }
        }
        val root = MathList(children, atom.range)
        assertSame(root, state.normalizeDisplay(root))
        assertEquals(children.size, reads)

        reads = 0
        assertSame(children, state.extractEquationTag(children).first)
        assertEquals(children.size, reads)

        reads = 0
        val group = MathGroup(root, root.range)
        val command = MathToken(MathTokenKind.ControlWord, "boxed", SourceRange.Empty)
        val boxed = state.boxedField(command, group)
        assertSame(group, boxed.body)
        assertEquals(children.size, reads)
        val boxedRoot = MathList(listOf(boxed), boxed.range)
        assertSame(boxedRoot, state.normalizeDisplay(boxedRoot))
        assertTrue(state.diagnostics.isEmpty())
    }

    @Test
    fun duplicateRowTagsPrecedeMisplacedDisplayDiagnosticsAndKeepOriginalSpans() {
        val display = "\\begin{equation}x\\end{equation}"
        val first = display + "\\tag{A}\\tag{B}"
        val second = "\\tag{C}\\tag{D}"
        val source = first + "\\\\[2pt]" + second + "\\\\"
        val result = MathParser().parse(source)
        val secondStart = source.indexOf(second)
        assertEquals(
            listOf(
                DiagnosticCode.MultipleEquationTags to SourceRange(first.indexOf("\\tag{B}"), first.length),
                DiagnosticCode.MultipleEquationTags to SourceRange(source.indexOf("\\tag{D}"), source.length - 2),
                DiagnosticCode.MisplacedDisplayEnvironment to SourceRange(0, display.length),
            ),
            result.diagnostics.map { it.code to it.range },
        )
        val rows = assertIs<MathDisplayRows>(result.root.children.single()).rows
        assertEquals(listOf("A", "C"), rows.map { it.tag?.text })
        assertEquals(SourceRange(0, first.length), rows[0].range)
        assertEquals(SourceRange(0, display.length), rows[0].body.range)
        assertEquals("2pt", rows[0].additionalSpacing?.sourceText)
        assertEquals(SourceRange(secondStart, source.length - 2), rows[1].range)
        assertEquals(SourceRange(secondStart, secondStart), rows[1].body.range)
    }

    @Test
    fun aSingleDisplayCanOwnTheOnlyRowOrBeWrappedInAnOuterTag() {
        val display = "\\begin{equation}x\\end{equation}"
        val parser = MathParser()
        val row = parser.parse(display + "\\\\")
        assertTrue(row.diagnostics.isEmpty(), row.diagnostics.toString())
        val rows = assertIs<MathDisplayRows>(row.root.children.single()).rows
        assertIs<MathDisplayEnvironment>(rows.single().body.children.single())
        val tagged = parser.parse(display + "\\tag{A}")
        assertTrue(tagged.diagnostics.isEmpty(), tagged.diagnostics.toString())
        assertIs<MathTaggedEquation>(tagged.root.children.single())
        val mixed = parser.parse("x" + display)
        assertEquals(DiagnosticCode.MisplacedDisplayEnvironment, mixed.diagnostics.single().code)
    }

    @Test
    fun aTaggedOuterBoxKeepsOnlyTheTerminalSeparatorAndReportsEarlierOnesFirst() {
        val source = "\\boxed{x\\\\y\\tag{A}\\tag{B}\\\\}"
        val result = MathParser().parse(source)
        assertEquals(
            listOf(DiagnosticCode.UnexpectedRowSeparator, DiagnosticCode.MultipleEquationTags),
            result.diagnostics.map { it.code },
        )
        val tagged = assertIs<MathTaggedEquation>(result.root.children.single())
        assertEquals("A", tagged.tag.text)
        val box = assertIs<MathBoxed>(tagged.body.children.single())
        assertEquals(SourceRange(source.length - 3, source.length - 1), box.terminalRowSeparator?.range)
        val body = assertIs<MathGroup>(box.body).body
        assertEquals(SourceRange(7, source.indexOf("\\tag")), body.range)
        assertEquals(SourceRange(8, 10), assertIs<MathErrorNode>(body.children[1]).range)
    }

    @Test
    fun emptyRowsStartAfterThePreviousSpacingAndTheLastSeparatorAddsNoRow() {
        val result = MathParser().parse("\\\\[2pt]\\\\x\\\\")
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
        val rows = assertIs<MathDisplayRows>(result.root.children.single()).rows
        assertEquals(listOf(SourceRange(0, 0), SourceRange(7, 7), SourceRange(9, 10)), rows.map { it.range })
    }
}
