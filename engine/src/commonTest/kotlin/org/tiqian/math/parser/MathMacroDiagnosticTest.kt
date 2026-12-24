package org.tiqian.math.parser

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MathMacroDiagnosticTest {
    @Test
    fun repeatedLongCommandsShareMessagesWhileKeepingEveryOccurrenceAndRange() {
        val copies = 256
        val command = "\\" + "z".repeat(4096)
        val invocation = "\\copy{$command}"
        val parser = MathParser(listOf(MathMacroDefinition("copy", 1, "#1".repeat(copies))))
        val result = parser.parse("$invocation+$invocation")
        assertEquals(copies * 2, result.diagnostics.size)
        val first = result.diagnostics.first()
        assertEquals("Command $command is not supported by the current Markdown-math slice", first.message)
        assertNotSame(first, result.diagnostics[1])
        result.diagnostics.forEachIndexed { index, diagnostic ->
            val offset = if (index < copies) 6 else invocation.length + 7
            assertEquals(DiagnosticCode.UnknownCommand, diagnostic.code)
            assertEquals(SourceRange(offset, offset + command.length), diagnostic.range)
            assertSame(first.message, diagnostic.message)
        }
    }

    @Test
    fun commandTextAndDelimiterContextsKeepIndependentMessagesInSourceOrder() {
        val replacement = "#1\\text{#1}\\big#1\\left#1\\right#1"
        val parser = MathParser(listOf(MathMacroDefinition("mixed", 1, replacement.repeat(2))))
        val source = "\\mixed{\\unknown}"
        val result = parser.parse(source)
        val expected = listOf(
            DiagnosticCode.UnknownCommand to "Command \\unknown is not supported by the current Markdown-math slice",
            DiagnosticCode.UnsupportedCommand to "Text-mode command \\unknown is not supported",
            DiagnosticCode.UnsupportedDelimiter to "\\unknown is not a supported delimiter after \\big",
            DiagnosticCode.UnsupportedDelimiter to "\\unknown is not a supported delimiter after \\left",
            DiagnosticCode.UnsupportedDelimiter to "\\unknown is not a supported delimiter after \\right",
        )
        assertEquals(expected + expected, result.diagnostics.map { it.code to it.message })
        for (index in expected.indices) {
            val first = result.diagnostics[index]
            val second = result.diagnostics[index + expected.size]
            assertEquals(SourceRange(7, source.length - 1), first.range)
            assertEquals(first.range, second.range)
            assertSame(first.message, second.message)
        }
    }

    @Test
    fun differentReplacementWordsCanHaveTheSameInvocationRange() {
        val parser = MathParser(listOf(MathMacroDefinition("two", 0, "\\unknownone\\unknowntwo\\unknownone")))
        val diagnostics = parser.parse("\\two").diagnostics
        assertEquals(3, diagnostics.size)
        assertTrue(diagnostics.all { it.range == SourceRange(0, 4) })
        assertTrue(diagnostics[0].message.contains("\\unknownone"))
        assertTrue(diagnostics[1].message.contains("\\unknowntwo"))
        assertSame(diagnostics[0].message, diagnostics[2].message)
    }

    @Test
    fun repeatedInvalidColorBboxAndEnvironmentNamesKeepDistinctMessages() {
        val parser = MathParser(listOf(MathMacroDefinition("copy", 1, "#1#1")))
        val source = "\\copy{\\color{unknown}\\bbox[unknown]{x}\\begin{unknown}y\\end{unknown}}"
        val diagnostics = parser.parse(source).diagnostics
        val codes = listOf(
            DiagnosticCode.UnknownColorName, DiagnosticCode.InvalidBboxOption, DiagnosticCode.UnsupportedEnvironment,
        )
        assertEquals(codes + codes, diagnostics.map { it.code })
        assertEquals(codes.size, diagnostics.map { it.message }.distinct().size)
        for (index in codes.indices) assertSame(diagnostics[index].message, diagnostics[index + codes.size].message)
    }

    @Test
    fun environmentMismatchesShareOnlyMessagesWithMatchingOpeningAndClosingNames() {
        val wrong = "z".repeat(2048)
        val matrix = "\\begin{matrix}x\\end{$wrong}"
        val equation = "\\begin{equation}y\\end{$wrong}"
        val other = "\\begin{matrix}z\\end{other}"
        val source = "\\copy{$matrix$equation$other}"
        val parser = MathParser(listOf(MathMacroDefinition("copy", 1, "#1#1")))
        val diagnostics = parser.parse(source).diagnostics
        val expected = listOf(
            "Expected \\end{matrix} but found \\end{$wrong}",
            "Expected \\end{equation} but found \\end{$wrong}",
            "Expected \\end{matrix} but found \\end{other}",
        )
        assertEquals(
            List(6) { DiagnosticCode.MismatchedEnvironmentEnd } + List(2) { DiagnosticCode.MisplacedDisplayEnvironment },
            diagnostics.map { it.code },
        )
        assertEquals(expected + expected, diagnostics.take(6).map { it.message })
        for (index in expected.indices) {
            val diagnostic = diagnostics[index]
            val (start, end) = diagnostic.range
            assertEquals(if (index == 2) "\\end{other}" else "\\end{$wrong}", source.substring(start, end))
            assertSame(diagnostic.message, diagnostics[index + 3].message)
            assertEquals(diagnostic.range, diagnostics[index + 3].range)
        }
    }

    @Test
    fun missingEnvironmentNamesPrecedeMismatchesAndKeepTheirOwnRanges() {
        for (name in listOf("matrix", "equation")) {
            val prefix = "\\begin{$name}x"
            for (endCommand in listOf("\\end", "\\end{}")) {
                val source = prefix + endCommand
                val diagnostics = MathParser().parse(source).diagnostics
                val endRange = SourceRange(prefix.length, source.length)
                val nameRange = if (endCommand == "\\end") endRange else SourceRange(source.length - 1, source.length - 1)
                assertEquals(
                    listOf(
                        DiagnosticCode.MissingEnvironmentName to nameRange,
                        DiagnosticCode.MismatchedEnvironmentEnd to endRange,
                    ),
                    diagnostics.map { it.code to it.range },
                )
                assertEquals("Expected \\end{$name} but found \\end{}", diagnostics.last().message)
            }
        }
    }

    @Test
    fun rejectedAstStillReportsDistinctPriorErrorsBeforeTheBudgetViolation() {
        val parser = MathParser(listOf(MathMacroDefinition("copy", 1, "#1#1")))
        val result = parser.parse("\\copy{\\unknown}", MathResourceLimits(maximumNodeCount = 2))
        assertTrue(result.root.children.isEmpty())
        assertEquals(
            listOf(DiagnosticCode.UnknownCommand, DiagnosticCode.AstNodeCountLimitExceeded),
            result.diagnostics.map { it.code },
        )
        assertTrue(result.diagnostics.all { it.range == SourceRange(6, 14) })
    }
}
