package org.tiqian.math.parser

import org.tiqian.math.core.*

private val bboxDimensionPattern = Regex(
    "(\\.\\d+|\\d+(?:\\.\\d*)?)(pt|em|ex|mu|px|in|cm|mm)",
    RegexOption.IGNORE_CASE,
)
private val bboxDimensionUnits = MathBboxDimensionUnit.entries.associateBy { it.sourceName }
private val bboxBorderPattern = Regex(
    "border\\s*:\\s*((?:\\.\\d+|\\d+(?:\\.\\d*)?)(?:pt|em|ex|mu|px|in|cm|mm))" +
        "(?:\\s+(solid))?(?:\\s+([A-Za-z0-9]+|#[0-9A-Fa-f]{3}|#[0-9A-Fa-f]{6}))?\\s*",
    RegexOption.IGNORE_CASE,
)

/** A missing closing bracket leaves the body available to the command. */
private fun ParserState.readBoxOptions(): RawBracketArgument? =
    readRawBracketArgument { it.kind == MathTokenKind.OpenGroup }

internal fun ParserState.parseBbox(command: MathToken): MathBbox {
    val argument = readBoxOptions()
    if (argument != null && !argument.closed) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.UnclosedBboxOptions,
            "Optional bbox properties are not closed",
            argument.range,
        )
    }
    val options = if (argument == null) MathBboxOptions() else parseBboxOptions(argument)
    val body = parseBboxRequiredArgument(command)
    return MathBbox(
        body = body,
        options = options,
        commandRange = command.range,
        optionsRange = argument?.range,
        range = command.range.cover(body.range),
    )
}

private fun ParserState.parseBboxRequiredArgument(command: MathToken): MathNode {
    skipIgnored()
    val displayContainerDepth = structureDepth + if (peek().kind == MathTokenKind.OpenGroup) 1 else 0
    boxDisplayContainerDepths += displayContainerDepth
    return try {
        parseRequiredArgument(command, "bbox math field")
    } finally {
        boxDisplayContainerDepths.removeAt(boxDisplayContainerDepths.lastIndex)
    }
}

private fun ParserState.parseBboxOptions(argument: RawBracketArgument): MathBboxOptions {
    var padding: MathBboxDimension? = null
    var background: MathBboxColor? = null
    var border: MathBboxBorder? = null
    forEachBboxOption(argument.content) { part, range ->
        val dimension = parseBoxDimension(part, range)
        when {
            dimension != null -> {
                if (padding != null) {
                    duplicateBboxProperty("padding", range)
                } else {
                    padding = dimension
                }
            }
            part.contains(':') -> {
                val parsedBorder = parseBboxBorder(part, range)
                if (parsedBorder == null) {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.UnsupportedBboxStyle,
                        "Only the safe 'border: <dimension> [solid] [color]' bbox style is supported",
                        range,
                    )
                } else if (border != null) {
                    duplicateBboxProperty("border", range)
                } else {
                    border = parsedBorder
                }
            }
            else -> {
                val parsedColor = parseBboxColor(part, range)
                if (parsedColor == null) {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.InvalidBboxOption,
                        diagnosticMessage("'", part, "' is not a supported bbox color, padding dimension, or border"),
                        range,
                    )
                } else if (background != null) {
                    duplicateBboxProperty("background", range)
                } else {
                    background = parsedColor
                }
            }
        }
    }
    return MathBboxOptions(padding, background, border)
}

/** Emit only non-empty trimmed arguments, without a temporary list of strings and ranges. */
private inline fun ParserState.forEachBboxOption(range: SourceRange, visit: (String, SourceRange) -> Unit) {
    var start = -1
    var end = -1
    for (offset in range.start..range.endExclusive) {
        if (offset == range.endExclusive || source[offset] == ',') {
            if (start >= 0) visit(source.substring(start, end), SourceRange(start, end))
            start = -1
        } else if (!source[offset].isWhitespace()) {
            if (start < 0) start = offset
            end = offset + 1
        }
    }
}

private fun parseBboxColor(text: String, range: SourceRange): MathBboxColor? {
    val color = resolvePaintColorText(text) ?: return null
    return MathBboxColor(text, color, range)
}

private fun parseBboxBorder(text: String, range: SourceRange): MathBboxBorder? {
    val match = bboxBorderPattern.matchEntire(text) ?: return null
    val widthText = match.groupValues[1]
    val widthOffset = text.indexOf(widthText)
    val widthRange = SourceRange(range.start + widthOffset, range.start + widthOffset + widthText.length)
    val width = parseBoxDimension(widthText, widthRange) ?: return null
    val style = if (match.groupValues[2].equals("solid", ignoreCase = true)) {
        MathBboxBorderStyle.Solid
    } else {
        MathBboxBorderStyle.None
    }
    val colorText = match.groupValues[3].takeIf { it.isNotEmpty() }
    val color = colorText?.let {
        val offset = text.lastIndexOf(it)
        parseBboxColor(it, SourceRange(range.start + offset, range.start + offset + it.length))
            ?: return null
    }
    return MathBboxBorder(width, style, color, range)
}

private fun ParserState.duplicateBboxProperty(name: String, range: SourceRange) {
    diagnostics += MathDiagnostic(
        DiagnosticCode.DuplicateBboxOption,
        "Bbox $name is specified more than once",
        range,
    )
}

internal fun ParserState.parseRuleBox(token: MathToken): MathNode {
    val raise = parseOptionalRuleRaise(token)
    val width = parseRuleDimensionArgument(token, "width")
    val height = parseRuleDimensionArgument(token, "height")
    if (width == null || height == null) {
        val range = token.range.cover((height ?: width ?: raise)?.range ?: token.range)
        return MathErrorNode(sourceSlice(range), range)
    }
    val range = token.range.cover(height.range)
    return MathRuleBox(width, height, raise, token.range, range)
}

private fun ParserState.parseRuleDimensionArgument(command: MathToken, role: String): MathBboxDimension? {
    val argument = parseTextArgument(command, role)
    parseBoxDimension(argument.text.trim(), argument.contentRange)?.let { return it }
    diagnostics += MathDiagnostic(
        DiagnosticCode.InvalidRuleDimension,
        "Command \\${command.text} requires a TeX dimension for its $role",
        argument.contentRange,
    )
    return null
}

private fun ParserState.parseOptionalRuleRaise(command: MathToken): MathBboxDimension? {
    val content = readBoxOptions()?.content ?: return null
    parseBoxDimension(sourceSlice(content).trim(), content, allowNegative = true)?.let { return it }
    diagnostics += MathDiagnostic(
        DiagnosticCode.InvalidRuleDimension,
        "Command \\${command.text} has an invalid optional raise dimension",
        content,
    )
    return null
}

/** Bbox and rule share a unit grammar. Only the optional rule raise may have a leading minus. */
private fun parseBoxDimension(
    text: String,
    range: SourceRange,
    allowNegative: Boolean = false,
): MathBboxDimension? {
    val negative = allowNegative && text.startsWith('-')
    val magnitude = if (negative) text.drop(1).trim() else text
    val first = magnitude.firstOrNull() ?: return null
    if (first != '.' && !first.isDigit()) return null
    val match = bboxDimensionPattern.matchEntire(magnitude) ?: return null
    val value = match.groupValues[1].toFloatOrNull() ?: return null
    val unit = bboxDimensionUnits[match.groupValues[2].lowercase()] ?: return null
    if (!value.isFinite() || value < 0f) return null
    return MathBboxDimension(if (negative) -value else value, unit, text, range)
}
