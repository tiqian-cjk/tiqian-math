package org.tiqian.math.parser

import org.tiqian.math.core.*
import org.tiqian.math.parser.ParserState.Companion.textControlSymbols
import org.tiqian.math.parser.ParserState.ParsedFractionAlignment
import org.tiqian.math.parser.ParserState.ParsedOptionalMathList
import org.tiqian.math.parser.ParserState.ParsedRadicalDegree
import org.tiqian.math.parser.ParserState.ParsedTextArgument

/** Raw option lists retain source spelling. The caller owns any recovery token. */
internal class RawBracketArgument(
    val content: SourceRange,
    val range: SourceRange,
    val closed: Boolean,
)

internal inline fun ParserState.readRawBracketArgument(stopBefore: (MathToken) -> Boolean): RawBracketArgument? {
    skipIgnored()
    val opening = peek()
    if (opening.kind != MathTokenKind.Symbol || opening.text != "[") return null
    advance()
    val start = opening.range.endExclusive
    while (true) {
        val token = peek()
        val closes = token.kind == MathTokenKind.Symbol && token.text == "]"
        if (closes || token.kind == MathTokenKind.End || stopBefore(token)) {
            val content = SourceRange(start, token.range.start.coerceAtLeast(start))
            val last = if (closes) advance().range else content
            return RawBracketArgument(content, opening.range.cover(last), closes)
        }
        advance()
    }
}

internal fun ParserState.parseTextArgument(
    command: MathToken,
    role: String,
    requestedWeight: MathFontWeight? = null,
): ParsedTextArgument = withResourceRecursion(command.range) {
    val segments = TextSegments(this)
    val ranges = collectTextArgument(command, role, requestedWeight, segments)
    ParsedTextArgument(segments.finish(), ranges.content, ranges.total)
}

private data class TextArgumentRanges(val content: SourceRange, val total: SourceRange)

private fun ParserState.collectTextArgument(
    command: MathToken,
    role: String,
    requestedWeight: MathFontWeight?,
    segments: TextSegments,
): TextArgumentRanges {
    skipIgnored()
    val opening = peek()
    if (opening.kind != MathTokenKind.OpenGroup) {
        if (!opening.isArgumentBoundary()) {
            val token = advance()
            val decoded = if (token.kind == MathTokenKind.ControlSymbol) textControlSymbols[token.text] else null
            if (decoded != null || token.kind == MathTokenKind.Symbol || token.kind == MathTokenKind.Space) {
                // A single, unbraced ~ is literal. Only a braced text run decodes it as NBSP.
                segments.append(token.range, requestedWeight, decoded)
                return TextArgumentRanges(token.range, token.range)
            }
        }
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingCommandArgument,
            "Command \\${command.text} requires a text token or braced $role",
            command.range,
        )
        val insertion = SourceRange(command.range.endExclusive, command.range.endExclusive)
        return TextArgumentRanges(insertion, insertion)
    }
    advance()
    var depth = 1
    var closing: MathToken? = null
    var lastContentEnd = opening.range.endExclusive
    while (depth > 0) {
        val token = peek()
        when (token.kind) {
            MathTokenKind.End -> {
                diagnostics += MathDiagnostic(
                    DiagnosticCode.UnclosedGroup,
                    "$role opened here is not closed",
                    opening.range,
                )
                break
            }
            MathTokenKind.OpenGroup -> {
                advance()
                depth += 1
                lastContentEnd = token.range.endExclusive
            }
            MathTokenKind.CloseGroup -> {
                advance()
                depth -= 1
                if (depth == 0) {
                    closing = token
                } else {
                    lastContentEnd = token.range.endExclusive
                }
            }
            MathTokenKind.Comment -> {
                advance()
                lastContentEnd = token.range.endExclusive
            }
            MathTokenKind.ControlWord -> {
                advance()
                if (token.text == "textbf") {
                    val nested = withResourceRecursion(token.range) {
                        collectTextArgument(token, "bold text content", MathFontWeight.Bold, segments)
                    }
                    lastContentEnd = nested.total.endExclusive
                } else {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.UnsupportedCommand,
                        diagnosticMessage("Text-mode command \\", token.text, " is not supported"),
                        token.range,
                    )
                    lastContentEnd = token.range.endExclusive
                }
            }
            MathTokenKind.ControlSymbol -> {
                advance()
                val decoded = textControlSymbols[token.text]
                if (decoded == null) {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.UnsupportedCommand,
                        "Text-mode control symbol \\${token.text} is not supported",
                        token.range,
                    )
                } else {
                    segments.append(token.range, requestedWeight, decoded)
                }
                lastContentEnd = token.range.endExclusive
            }
            else -> {
                advance()
                val decoded = if (token.kind == MathTokenKind.Symbol && token.text == "~") "\u00A0" else null
                segments.append(token.range, requestedWeight, decoded)
                lastContentEnd = token.range.endExclusive
            }
        }
    }
    val contentEnd = closing?.range?.start ?: lastContentEnd
    val contentRange = SourceRange(opening.range.endExclusive, contentEnd.coerceAtLeast(opening.range.endExclusive))
    val totalRange = closing?.let { opening.range.cover(it.range) } ?: opening.range.cover(contentRange)
    return TextArgumentRanges(contentRange, totalRange)
}

/**
 * Nested text commands contribute directly to the enclosing argument. Adjacent source
 * spans with the same weight form one segment, even after macro substitution.
 * Keep plain text as a source span and allocate a builder only when decoding an escape.
 */
private class TextSegments(private val parser: ParserState) {
    private val result = mutableListOf<MathTextSegment>()
    private var start = -1
    private var end = -1
    private var weight: MathFontWeight? = null
    private var decodedText: StringBuilder? = null
    private var literalStart = -1

    fun append(range: SourceRange, requestedWeight: MathFontWeight?, decoded: String?) {
        if (end != range.start || weight != requestedWeight) {
            flush()
            start = range.start
            literalStart = start
            weight = requestedWeight
        }
        if (decoded != null) {
            val text = decodedText ?: StringBuilder().also { decodedText = it }
            text.appendRange(parser.source, literalStart, range.start)
            text.append(decoded)
            literalStart = range.endExclusive
        }
        end = range.endExclusive
    }

    private fun flush() {
        if (start < 0) return
        val range = SourceRange(start, end)
        val text = decodedText?.appendRange(parser.source, literalStart, end)?.toString() ?: parser.sourceSlice(range)
        result += MathTextSegment(text, range, weight)
        decodedText = null
    }

    fun finish(): List<MathTextSegment> {
        flush()
        return result
    }
}

internal fun ParserState.parseRequiredArgument(command: MathToken, role: String): MathNode {
    skipIgnored()
    val next = peek()
    if (next.isArgumentBoundary()) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingCommandArgument,
            "Command \\${command.text} is missing its $role",
            command.range,
        )
        return MathErrorNode("", SourceRange(command.range.endExclusive, command.range.endExclusive))
    }
    return parsePrimary() ?: MathErrorNode("", next.range)
}

internal fun ParserState.parseOptionalRadicalDegree(): ParsedRadicalDegree? {
    skipIgnored()
    val opening = peek()
    if (opening.kind != MathTokenKind.Symbol || opening.text != "[") return null
    advance()

    val children = mutableListOf<MathNode>()
    var closing: MathToken? = null
    while (true) {
        skipIgnored()
        val token = peek()
        when {
            token.kind == MathTokenKind.End -> {
                diagnostics += MathDiagnostic(
                    DiagnosticCode.UnclosedRadicalDegree,
                    "Optional radical degree opened here is not closed with ]",
                    opening.range,
                )
                break
            }
            token.kind == MathTokenKind.Symbol && token.text == "]" -> {
                closing = advance()
                break
            }
            token.kind == MathTokenKind.CloseGroup -> {
                advance()
                diagnostics += MathDiagnostic(
                    DiagnosticCode.UnexpectedClosingGroup,
                    "Unexpected closing brace inside radical degree",
                    token.range,
                )
                children += MathErrorNode(token.text, token.range)
            }
            else -> parseAtomWithScripts()?.let { children += it }
        }
    }
    val bodyRange = when {
        children.isNotEmpty() -> children.first().range.cover(children.last().range)
        else -> SourceRange(opening.range.endExclusive, opening.range.endExclusive)
    }
    val range = closing?.let { opening.range.cover(it.range) } ?: opening.range.cover(bodyRange)
    if (children.isEmpty()) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingRadicalDegree,
            "Optional radical degree is empty",
            range,
        )
    }
    return ParsedRadicalDegree(
        node = if (children.isEmpty()) null else MathList(children, bodyRange),
        range = range,
    )
}

internal fun ParserState.parseContinuedFractionAlignment(): ParsedFractionAlignment? {
    skipIgnored()
    val opening = peek()
    if (opening.kind != MathTokenKind.Symbol || opening.text != "[") return null
    advance()

    skipIgnored()
    val valueToken = peek()
    val alignment = if (valueToken.kind == MathTokenKind.Symbol && valueToken.text in setOf("l", "c", "r")) {
        advance()
        when (valueToken.text) {
            "l" -> MathFractionAlignment.Left
            "r" -> MathFractionAlignment.Right
            else -> MathFractionAlignment.Center
        }
    } else {
        diagnostics += MathDiagnostic(
            DiagnosticCode.InvalidContinuedFractionAlignment,
            "Continued-fraction alignment must be l, c, or r",
            valueToken.range,
        )
        if (valueToken.kind != MathTokenKind.End) advance()
        MathFractionAlignment.Center
    }

    skipIgnored()
    val closing = peek()
    val range = if (closing.kind == MathTokenKind.Symbol && closing.text == "]") {
        opening.range.cover(advance().range)
    } else {
        diagnostics += MathDiagnostic(
            DiagnosticCode.UnclosedContinuedFractionAlignment,
            "Continued-fraction alignment is not closed with ]",
            opening.range.cover(valueToken.range),
        )
        opening.range.cover(valueToken.range)
    }
    return ParsedFractionAlignment(alignment, range)
}

internal fun ParserState.parseOptionalExtensibleArrowBelow(): ParsedOptionalMathList? {
    skipIgnored()
    val opening = peek()
    if (opening.kind != MathTokenKind.Symbol || opening.text != "[") return null
    advance()

    val children = mutableListOf<MathNode>()
    var closing: MathToken? = null
    while (true) {
        skipIgnored()
        val token = peek()
        when {
            token.kind == MathTokenKind.End -> {
                diagnostics += MathDiagnostic(
                    DiagnosticCode.UnclosedExtensibleArrowBelow,
                    "Optional extensible-arrow lower label opened here is not closed with ]",
                    opening.range,
                )
                break
            }
            token.kind == MathTokenKind.Symbol && token.text == "]" -> {
                closing = advance()
                break
            }
            token.kind == MathTokenKind.CloseGroup -> {
                diagnostics += MathDiagnostic(
                    DiagnosticCode.UnclosedExtensibleArrowBelow,
                    "Optional extensible-arrow lower label is not closed before this group ends",
                    opening.range.cover(token.range),
                )
                break
            }
            else -> parseAtomWithScripts()?.let { children += it }
        }
    }
    val bodyRange = if (children.isEmpty()) {
        SourceRange(opening.range.endExclusive, opening.range.endExclusive)
    } else {
        children.first().range.cover(children.last().range)
    }
    val range = closing?.let { opening.range.cover(it.range) } ?: opening.range.cover(bodyRange)
    return ParsedOptionalMathList(
        node = MathList(children, bodyRange),
        range = range,
    )
}

internal fun ParserState.binRelClass(node: MathNode): MathAtomClass = when (node) {
    is MathSymbol -> node.atomClass.takeIf { it == MathAtomClass.Binary || it == MathAtomClass.Relation }
    is MathExtensibleArrow -> MathAtomClass.Relation
    is MathOverUnder -> node.atomClass.takeIf { it == MathAtomClass.Binary || it == MathAtomClass.Relation }
    is MathScripts -> binRelClass(node.base).takeIf { it == MathAtomClass.Binary || it == MathAtomClass.Relation }
    is MathGroup -> node.body.children.singleOrNull()?.let(::binRelClass)
        ?.takeIf { it == MathAtomClass.Binary || it == MathAtomClass.Relation }
    is MathList -> node.children.singleOrNull()?.let(::binRelClass)
        ?.takeIf { it == MathAtomClass.Binary || it == MathAtomClass.Relation }
    else -> null
} ?: MathAtomClass.Ordinary

internal fun ParserState.parseRadicalRadicand(command: MathToken): MathNode {
    skipIgnored()
    val next = peek()
    if (next.isArgumentBoundary()) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingRadicalRadicand,
            "Command \\sqrt is missing its radicand",
            command.range,
        )
        return MathErrorNode("", SourceRange(command.range.endExclusive, command.range.endExclusive))
    }
    return if (next.kind == MathTokenKind.OpenGroup) {
        advance()
        parseGroup(
            opening = next,
            unclosedCode = DiagnosticCode.UnclosedRadicalRadicand,
            unclosedMessage = "Radicand group opened here is not closed",
        )
    } else {
        parsePrimary() ?: MathErrorNode("", next.range)
    }
}
