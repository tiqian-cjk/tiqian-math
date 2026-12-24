package org.tiqian.math.parser

import org.tiqian.math.core.*

interface MathFormulaParser {
    fun parse(
        source: String,
        resourceLimits: MathResourceLimits = MathResourceLimits.Default,
    ): MathParseResult
}

class MathParser(
    macros: List<MathMacroDefinition> = emptyList(),
    expansionLimits: MacroExpansionLimits? = null,
) : MathFormulaParser {
    private val tokenizer = MathTokenizer()
    private val hasMacros = macros.isNotEmpty()

    // Without host macros or a separate output budget the tokenizer already supplies the
    // complete, bounded token stream, including its single trailing End.
    private val macroExpander = if (!hasMacros && expansionLimits == null) {
        null
    } else {
        MathMacroExpander(macros, expansionLimits)
    }

    override fun parse(source: String, resourceLimits: MathResourceLimits): MathParseResult {
        val tokenized = tokenizer.tokenize(source, resourceLimits)
        tokenized.diagnostics.firstOrNull { it.code.isResourceLimitCode() }?.let { diagnostic ->
            return rejectedParseResult(source, tokenized.diagnostics, diagnostic)
        }
        val diagnostics = tokenized.diagnostics.toMutableList()
        val tokens = macroExpander?.let { expander ->
            val expanded = expander.expand(tokenized.tokens, resourceLimits)
            diagnostics += expanded.diagnostics
            expanded.diagnostics.firstOrNull { it.code.isResourceLimitCode() }?.let { diagnostic ->
                return rejectedParseResult(source, diagnostics, diagnostic)
            }
            expanded.tokens
        } ?: tokenized.tokens
        return try {
            val result = ParserState(
                source = source,
                tokens = tokens,
                diagnostics = diagnostics,
                resourceLimits = resourceLimits,
                hasMacros = hasMacros,
            ).parse()
            inspectMathAstResources(result.root, resourceLimits)?.let { diagnostic ->
                rejectedParseResult(source, result.diagnostics, diagnostic)
            } ?: result
        } catch (failure: ParserResourceLimitSignal) {
            rejectedParseResult(
                source,
                diagnostics,
                failure.diagnostic,
            )
        }
    }
}

/** Enforce the engine's source and AST budgets even when a host supplies its own parser. */
internal fun MathFormulaParser.parseForLayout(source: String, resourceLimits: MathResourceLimits): MathParseResult {
    if (source.length > resourceLimits.maximumSourceLength) {
        return MathParseResult(
            source = source,
            root = MathList(emptyList(), SourceRange.Empty),
            diagnostics = listOf(
                mathResourceLimitDiagnostic(
                    code = DiagnosticCode.SourceLengthLimitExceeded,
                    resource = "sourceLength",
                    actual = source.length,
                    limit = resourceLimits.maximumSourceLength,
                    range = SourceRange(0, source.length),
                ),
            ),
        )
    }
    val parsed = parse(source, resourceLimits)
    // The built-in parser is final and has already inspected this tree with the same limits.
    if (this is MathParser) return parsed
    val violation = inspectMathAstResources(parsed.root, resourceLimits) ?: return parsed
    return parsed.copy(
        root = MathList(emptyList(), SourceRange.Empty),
        diagnostics = (parsed.diagnostics + violation).distinct(),
    )
}

private fun rejectedParseResult(
    source: String,
    diagnostics: List<MathDiagnostic>,
    resourceDiagnostic: MathDiagnostic,
): MathParseResult = MathParseResult(
    source = source,
    root = MathList(emptyList(), SourceRange.Empty),
    diagnostics = (diagnostics.filterNot { it.code.isResourceLimitCode() } + resourceDiagnostic).distinct(),
)

private fun DiagnosticCode.isResourceLimitCode(): Boolean = when (this) {
    DiagnosticCode.SourceLengthLimitExceeded,
    DiagnosticCode.TokenCountLimitExceeded,
    DiagnosticCode.AstNodeCountLimitExceeded,
    DiagnosticCode.RecursionDepthLimitExceeded,
    DiagnosticCode.MacroExpansionDepthExceeded,
    DiagnosticCode.MacroExpansionBudgetExceeded,
    -> true
    else -> false
}

private class ParserResourceLimitSignal(
    val diagnostic: MathDiagnostic,
) : RuntimeException()

private fun MathToken.isScriptMarker(): Boolean =
    kind == MathTokenKind.Superscript || kind == MathTokenKind.Subscript

// Leave these tokens for the enclosing list or script parser when an argument is missing.
internal fun MathToken.isArgumentBoundary(): Boolean =
    kind == MathTokenKind.End || kind == MathTokenKind.CloseGroup || isScriptMarker()

internal class ParserState(
    internal val source: String,
    private val tokens: List<MathToken>,
    internal val diagnostics: MutableList<MathDiagnostic>,
    private val resourceLimits: MathResourceLimits,
    hasMacros: Boolean,
) {
    // A replacement can emit thousands of different symbols with one invocation range.
    // Share the original spelling within this parse only, including across parameter tokens.
    private val expandedSlices = if (hasMacros) HashMap<SourceRange, String>() else null
    internal var lastRejectedControlWord: RejectedControlWord? = null
    private var expandedMessages: LinkedHashMap<List<String>, String>? = null

    // A long spelling can recur thousands of times in a macro argument.
    // Share only the message. Each occurrence still owns its diagnostic and source range.
    internal fun diagnosticMessage(vararg parts: String): String {
        if (expandedSlices == null) return parts.joinToString("")
        val messages = expandedMessages ?: LinkedHashMap<List<String>, String>().also {
            expandedMessages = it
        }
        return messages.cachedDiagnosticMessage(parts.asList()) { parts.joinToString("") }
    }

    private var index = 0
    private var recursionDepth = 0
    internal var structureDepth = 0
    internal val boxDisplayContainerDepths = mutableListOf<Int>()
    internal val rowSeparatorContainerDepths = mutableListOf<Int>()

    fun parse(): MathParseResult {
        val root = normalizeDisplay(parseList(stopAtClosingGroup = false, opening = null))
        return MathParseResult(source, root, diagnostics.toList())
    }

    private fun parseList(
        stopAtClosingGroup: Boolean,
        opening: MathToken?,
        unclosedCode: DiagnosticCode = DiagnosticCode.UnclosedGroup,
        unclosedMessage: String = "Group opened here is not closed",
        generalizedFractionAllowed: Boolean = true,
    ): MathList {
        val children = mutableListOf<MathNode>()
        while (true) {
            skipIgnored()
            val token = peek()
            if (token.kind == MathTokenKind.ControlWord && token.text in GENERALIZED_FRACTION_COMMANDS) {
                advance()
                val isChoose = token.text == "choose"
                val isOver = token.text == "over"
                if (!generalizedFractionAllowed) {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.AmbiguousGeneralizedFraction,
                        "Only one generalized fraction command is allowed in a math list",
                        token.range,
                    )
                    children += MathErrorNode(sourceSlice(token.range), token.range)
                    continue
                }
                val numerator = mathListFrom(children, token.range.start)
                if (children.isEmpty()) {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.MissingGeneralizedFractionNumerator,
                        "Command \\${token.text} requires material before it in the containing math list",
                        token.range,
                    )
                }
                val denominator = withResourceRecursion(token.range) {
                    parseList(
                        stopAtClosingGroup = stopAtClosingGroup,
                        opening = opening,
                        unclosedCode = unclosedCode,
                        unclosedMessage = unclosedMessage,
                        generalizedFractionAllowed = false,
                    )
                }
                if (denominator.children.isEmpty()) {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.MissingGeneralizedFractionDenominator,
                        "Command \\${token.text} requires material after it in the containing math list",
                        token.range,
                    )
                }
                val fractionRange = numerator.range.cover(token.range).cover(denominator.range)
                // The numerator owns the original child list. Return a separate
                // fraction list so a long numerator is never copied or cleared.
                val fraction = MathFraction(
                    numerator = numerator,
                    denominator = denominator,
                    kind = if (isOver) FractionKind.Barred else FractionKind.Ruleless,
                    hasParentheses = isChoose,
                    range = fractionRange,
                    origin = when {
                        isChoose -> MathFractionOrigin.GeneralizedChoose
                        isOver -> MathFractionOrigin.GeneralizedOver
                        else -> MathFractionOrigin.GeneralizedAtop
                    },
                    commandRange = token.range,
                )
                return MathList(listOf(fraction), fractionRange)
            }
            when (token.kind) {
                MathTokenKind.End -> {
                    if (stopAtClosingGroup && opening != null) {
                        diagnostics += MathDiagnostic(
                            unclosedCode,
                            unclosedMessage,
                            opening.range,
                        )
                    }
                    break
                }
                MathTokenKind.CloseGroup -> {
                    if (stopAtClosingGroup) break
                    advance()
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.UnexpectedClosingGroup,
                        "Unexpected closing brace",
                        token.range,
                    )
                    children += MathErrorNode(token.text, token.range)
                }
                else -> parseAtomWithScripts()?.let { children += it }
            }
        }

        return mathListFrom(children, opening?.range?.endExclusive ?: 0)
    }

    private fun mathListFrom(nodes: List<MathNode>, insertionOffset: Int): MathList {
        val range = when (nodes.size) {
            0 -> SourceRange(insertionOffset, insertionOffset)
            1 -> nodes.first().range
            else -> nodes.first().range.cover(nodes.last().range)
        }
        return MathList(nodes, range)
    }

    internal fun parseAtomWithScripts(): MathNode? {
        val first = peek()
        if (first.isScriptMarker()) {
            advance()
            diagnostics += MathDiagnostic(
                DiagnosticCode.MissingScriptBase,
                "Script marker has no base atom",
                first.range,
            )
            val argument = parseScriptArgument(first)
            val range = first.range.cover(argument.range)
            return MathErrorNode(sourceSlice(range), range)
        }

        var base = parsePrimary(allowImplicitCjkRun = true) ?: return null
        if (
            base is MathStyleDeclaration || base is MathAlphabetDeclaration || base is MathVersionDeclaration ||
            base is MathExplicitRowBreak || base is MathEquationTag
        ) {
            return base
        }
        var superscript: MathNode? = null
        var subscript: MathNode? = null
        // A macro can emit markers and arguments out of source order, and
        // even discarded duplicate scripts contribute to the node's range.
        var start = base.range.start
        var end = base.range.endExclusive
        while (true) {
            skipIgnored()
            val marker = peek()
            val modifiedOperator = if (
                marker.kind == MathTokenKind.ControlWord && marker.text in limitsModifiers
            ) {
                val policy = if (marker.text == "limits") MathLimitsPolicy.Limits else MathLimitsPolicy.NoLimits
                when (base) {
                    is MathOperator -> base.copy(
                        limitsPolicy = policy,
                        limitsModifierRange = marker.range,
                        range = base.range.cover(marker.range),
                    )
                    is MathOperatorName -> base.copy(
                        limitsPolicy = policy,
                        limitsModifierRange = marker.range,
                        range = base.range.cover(marker.range),
                    )
                    is MathOperatorNoad -> base.copy(
                        limitsPolicy = policy,
                        limitsModifierRange = marker.range,
                        range = base.range.cover(marker.range),
                    )
                    is MathBraceNoad -> base.copy(
                        limitsPolicy = policy,
                        limitsModifierRange = marker.range,
                        range = base.range.cover(marker.range),
                    )
                    else -> null
                }
            } else {
                null
            }
            if (modifiedOperator != null) {
                advance()
                base = modifiedOperator
                start = minOf(start, marker.range.start)
                end = maxOf(end, marker.range.endExclusive)
                continue
            }
            if (!marker.isScriptMarker()) break
            advance()
            if (base is MathDisplayEnvironment) {
                diagnostics += MathDiagnostic(
                    DiagnosticCode.MisplacedDisplayEnvironment,
                    "Display environment ${base.kind.sourceName} cannot be used as a scripted math atom",
                    marker.range,
                )
            }
            val argument = parseScriptArgument(marker)
            start = minOf(start, marker.range.start, argument.range.start)
            end = maxOf(end, marker.range.endExclusive, argument.range.endExclusive)
            if (marker.kind == MathTokenKind.Superscript) {
                if (superscript == null) {
                    superscript = argument
                } else {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.DuplicateSuperscript,
                        "Base already has a superscript",
                        marker.range,
                    )
                }
            } else {
                if (subscript == null) {
                    subscript = argument
                } else {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.DuplicateSubscript,
                        "Base already has a subscript",
                        marker.range,
                    )
                }
            }
        }
        if (superscript != null || subscript != null) {
            return MathScripts(base, superscript, subscript, SourceRange(start, end))
        }
        return base
    }

    private fun parseScriptArgument(marker: MathToken): MathNode {
        skipIgnored()
        val next = peek()
        if (next.isArgumentBoundary()) {
            diagnostics += MathDiagnostic(
                DiagnosticCode.MissingScriptArgument,
                "Script marker requires an argument",
                marker.range,
            )
            return MathErrorNode("", SourceRange(marker.range.endExclusive, marker.range.endExclusive))
        }
        return parsePrimary() ?: MathErrorNode("", next.range)
    }

    // Only list atoms may coalesce consecutive text. Unbraced command/script arguments
    // consume one primary, even when it is a CJK scalar; groups parse their own list.
    internal fun parsePrimary(allowImplicitCjkRun: Boolean = false): MathNode? {
        skipIgnored()
        val nextRange = peek().range
        return withResourceRecursion(nextRange) {
            val token = advance()
            when (token.kind) {
                MathTokenKind.Symbol -> parseSymbol(token, allowImplicitCjkRun)
                MathTokenKind.ControlSymbol -> parseControlSymbol(token)
                MathTokenKind.ControlWord -> parseControlWord(token)
                MathTokenKind.OpenGroup -> parseGroup(token)
                MathTokenKind.Parameter -> {
                    diagnostics += MathDiagnostic(
                        DiagnosticCode.InvalidParameterMarker,
                        "Parameter marker is only valid inside a registered macro replacement",
                        token.range,
                    )
                    MathErrorNode(token.text, token.range)
                }
                MathTokenKind.CloseGroup, MathTokenKind.End -> null
                MathTokenKind.Superscript, MathTokenKind.Subscript -> null
                MathTokenKind.Space, MathTokenKind.Comment -> null
            }
        }
    }

    private fun parseSymbol(token: MathToken, allowImplicitCjkRun: Boolean): MathNode {
        if (token.text == "&") {
            diagnostics += MathDiagnostic(
                DiagnosticCode.UnexpectedAlignmentTab,
                "Alignment tab & is only valid inside a supported table environment",
                token.range,
            )
            return MathErrorNode(token.text, token.range)
        }
        // Symbol tokens contain a single scalar. Preserve the literal fallback for invalid UTF-16.
        val scalar = token.text.singleUnicodeScalarOrNull() ?: 0xFFFD
        if (!scalar.isCjkMathTextScalar()) return symbolNode(token, TeXMathSymbolTable.literal(scalar))

        val segments = mutableListOf(MathTextSegment(token.text, token.range))
        var lastRange = token.range
        while (allowImplicitCjkRun) {
            val following = peek()
            if (
                following.kind != MathTokenKind.Symbol ||
                following.range.start != lastRange.endExclusive ||
                following.text.singleUnicodeScalarOrNull()?.isCjkMathTextScalar() != true
            ) {
                break
            }
            // In 中文^2 the script belongs to 文, even with spaces or comments before ^.
            if (tokens[nextSignificantIndex(index + 1)].isScriptMarker()) break
            advance()
            segments += MathTextSegment(following.text, following.range)
            lastRange = following.range
        }
        val contentRange = if (segments.size == 1) token.range else token.range.cover(lastRange)
        return MathText(
            segments = segments,
            commandRange = SourceRange(token.range.start, token.range.start),
            contentRange = contentRange,
            range = contentRange,
            origin = MathTextOrigin.ImplicitCjk,
        )
    }

    internal inline fun <T> withResourceRecursion(range: SourceRange, block: () -> T): T {
        enterRecursion(range)
        try {
            return block()
        } finally {
            recursionDepth -= 1
        }
    }

    private fun enterRecursion(range: SourceRange) {
        val attemptedDepth = recursionDepth + 1
        if (attemptedDepth > resourceLimits.maximumRecursionDepth) {
            throw ParserResourceLimitSignal(
                mathResourceLimitDiagnostic(
                    code = DiagnosticCode.RecursionDepthLimitExceeded,
                    resource = "recursionDepth",
                    actual = attemptedDepth,
                    limit = resourceLimits.maximumRecursionDepth,
                    range = range,
                ),
            )
        }
        recursionDepth = attemptedDepth
    }

    internal fun parseGroup(
        opening: MathToken,
        unclosedCode: DiagnosticCode = DiagnosticCode.UnclosedGroup,
        unclosedMessage: String = "Group opened here is not closed",
    ): MathGroup {
        structureDepth += 1
        val body = try {
            parseList(
                stopAtClosingGroup = true,
                opening = opening,
                unclosedCode = unclosedCode,
                unclosedMessage = unclosedMessage,
            )
        } finally {
            structureDepth -= 1
        }
        val closing = if (peek().kind == MathTokenKind.CloseGroup) advance() else null
        val range = if (closing != null) opening.range.cover(closing.range) else opening.range.cover(body.range)
        return MathGroup(body, range)
    }

    internal fun MathFixedDelimiterRole.asDelimiterSide(): MathDelimiterSide = when (this) {
        MathFixedDelimiterRole.Opening -> MathDelimiterSide.Left
        MathFixedDelimiterRole.Closing -> MathDelimiterSide.Right
        MathFixedDelimiterRole.Ordinary,
        MathFixedDelimiterRole.Relation,
        -> MathDelimiterSide.Middle
    }

    private fun nextSignificantIndex(start: Int): Int {
        var cursor = start
        while (cursor < tokens.lastIndex) {
            val kind = tokens[cursor].kind
            if (kind != MathTokenKind.Space && kind != MathTokenKind.Comment) break
            cursor++
        }
        return cursor
    }

    internal fun symbolNode(token: MathToken, spec: TeXMathSymbolSpec): MathSymbol = MathSymbol(
        // A control-word invocation always spans at least two UTF-16 code units.
        sourceText = if (token.kind == MathTokenKind.Symbol && (expandedSlices == null || token.range.length == 1)) {
            token.text
        } else {
            sourceSlice(token.range)
        },
        identity = spec.identity,
        atomClass = spec.atomClass,
        family = spec.family,
        familyBinding = spec.familyBinding,
        alphabet = spec.alphabet,
        range = token.range,
    )

    internal fun skipIgnored() {
        index = nextSignificantIndex(index)
    }

    internal fun peek(): MathToken = tokens.getOrElse(index) { tokens.last() }
    internal fun advance(): MathToken = peek().also { if (index < tokens.size) index++ }
    internal fun sourceSlice(range: SourceRange): String {
        if (range.endExclusive > source.length) return ""
        if (expandedSlices == null || range.length <= 1) return source.substring(range.start, range.endExclusive)
        return expandedSlices.getOrPut(range) { source.substring(range.start, range.endExclusive) }
    }

    internal companion object {
        val GENERALIZED_FRACTION_COMMANDS = setOf("over", "atop", "choose")

        val styleCommands = mapOf(
            "displaystyle" to MathStyleLevel.Display,
            "textstyle" to MathStyleLevel.Text,
            "scriptstyle" to MathStyleLevel.Script,
            "scriptscriptstyle" to MathStyleLevel.ScriptScript,
        )

        // LaTeX math-alphabet commands. Family only matters for MathNormal (Letters italicises,
        // Operators stays upright); an explicit alphabet drives the glyph directly.
        val alphabetCommands = mapOf(
            "mathrm" to (MathFamily.Operators to MathAlphabet.Roman),
            "mathnormal" to (MathFamily.Letters to MathAlphabet.MathNormal),
            "mathbf" to (MathFamily.Operators to MathAlphabet.Bold),
            // MathJax alias for mathbf.
            "bold" to (MathFamily.Operators to MathAlphabet.Bold),
            "mathit" to (MathFamily.Letters to MathAlphabet.Italic),
            "mathsf" to (MathFamily.Operators to MathAlphabet.SansSerif),
            "mathbb" to (MathFamily.Operators to MathAlphabet.DoubleStruck),
            "mathfrak" to (MathFamily.Operators to MathAlphabet.Fraktur),
            "mathcal" to (MathFamily.Operators to MathAlphabet.Script),
            "mathscr" to (MathFamily.Operators to MathAlphabet.Script),
            "mathtt" to (MathFamily.Operators to MathAlphabet.Monospace),
        )

        // Log-like function names (TeX \mathop). The "limits" group stacks scripts over/under in
        // display style; the rest keep side scripts. Amsmath's canonical limit operators are
        // det gcd inf injlim lim liminf limsup max min Pr projlim sup.
        val functionNames: Map<String, MathLimitsPolicy> = buildMap {
            listOf(
                "sin", "cos", "tan", "cot", "sec", "csc",
                "sinh", "cosh", "tanh", "coth",
                "arcsin", "arccos", "arctan",
                "exp", "log", "ln", "lg",
                "arg", "deg", "dim", "hom", "ker",
            ).forEach { put(it, MathLimitsPolicy.NoLimits) }
            listOf(
                "lim", "limsup", "liminf", "max", "min", "sup", "inf",
                "det", "gcd", "Pr", "injlim", "projlim",
            ).forEach { put(it, MathLimitsPolicy.Auto) }
        }

        val accentCommands = mapOf(
            "acute" to MathAccentIdentity.Acute,
            "grave" to MathAccentIdentity.Grave,
            "breve" to MathAccentIdentity.Breve,
            "check" to MathAccentIdentity.Check,
            "mathring" to MathAccentIdentity.Ring,
            "hat" to MathAccentIdentity.Hat,
            "bar" to MathAccentIdentity.Bar,
            "tilde" to MathAccentIdentity.Tilde,
            "dot" to MathAccentIdentity.Dot,
            "ddot" to MathAccentIdentity.DoubleDot,
            "vec" to MathAccentIdentity.Vec,
            "widehat" to MathAccentIdentity.WideHat,
            "widetilde" to MathAccentIdentity.WideTilde,
            "overleftarrow" to MathAccentIdentity.OverLeftArrow,
            "overrightarrow" to MathAccentIdentity.OverRightArrow,
            "underleftarrow" to MathAccentIdentity.UnderLeftArrow,
            "underrightarrow" to MathAccentIdentity.UnderRightArrow,
        )

        val ruleDecorationCommands = mapOf(
            "overline" to MathRuleDecorationKind.Overline,
            "underline" to MathRuleDecorationKind.Underline,
        )

        val overUnderCommands = mapOf(
            "overset" to MathOverUnderKind.Overset,
            "underset" to MathOverUnderKind.Underset,
            "stackrel" to MathOverUnderKind.StackRel,
        )

        val extensibleArrowCommands = mapOf(
            "xleftarrow" to MathExtensibleArrowIdentity.Left,
            "xrightarrow" to MathExtensibleArrowIdentity.Right,
        )

        val textControlSymbols = mapOf(
            " " to " ",
            "," to "\u2009",
            "\\" to "\\",
            "{" to "{",
            "}" to "}",
            "%" to "%",
            "#" to "#",
            "_" to "_",
            "&" to "&",
            "$" to "$",
        )

        val explicitlyUnsupportedCommands = setOf(
            "limits", "nolimits",
            "matrix", "cases", "newcommand", "def",
        )

        /** LaTeX 10pt-class size switches as em ratios (MathJax renders the same table). */
        val latexSizeScales = mapOf(
            "tiny" to 0.5f,
            "scriptsize" to 0.7f,
            "small" to 0.9f,
            "normalsize" to 1.0f,
            "large" to 1.2f,
            "Large" to 1.44f,
            "LARGE" to 1.728f,
            "huge" to 2.074f,
            "Huge" to 2.488f,
        )

        val tableEnvironments = MathTableEnvironment.entries.associateBy { it.sourceName }
        val displayEnvironments = MathDisplayEnvironmentKind.entries.associateBy { it.sourceName }

        val rowSpacingPattern = Regex("([+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+))\\s*([A-Za-z]+)")
        val rowSpacingUnits = MathTeXDimensionUnit.entries.associateBy { it.sourceName }
        val explicitMathSpaces = mapOf(
            "quad" to 18f,
            "qquad" to 36f,
        )
        val explicitControlSpaces = mapOf(
            "!" to -3f,
            "," to 3f,
            ":" to 4f,
            ">" to 4f,
            ";" to 5f,
            " " to 6f,
        )

        val limitsModifiers = setOf("limits", "nolimits")

        val delimiterBoundaryCommands = setOf("left", "middle", "right")
        val literalDelimiters = mapOf(
            "(" to MathDelimiterIdentity.LeftParenthesis,
            ")" to MathDelimiterIdentity.RightParenthesis,
            "[" to MathDelimiterIdentity.LeftBracket,
            "]" to MathDelimiterIdentity.RightBracket,
            "|" to MathDelimiterIdentity.VerticalBar,
            "/" to MathDelimiterIdentity.Solidus,
            "." to MathDelimiterIdentity.Invisible,
        )
        val controlSymbolDelimiters = mapOf(
            "{" to MathDelimiterIdentity.LeftBrace,
            "}" to MathDelimiterIdentity.RightBrace,
            "|" to MathDelimiterIdentity.DoubleVerticalBar,
        )
        val commandDelimiters = mapOf(
            "vert" to MathDelimiterIdentity.VerticalBar,
            "Vert" to MathDelimiterIdentity.DoubleVerticalBar,
            "lvert" to MathDelimiterIdentity.VerticalBar,
            "rvert" to MathDelimiterIdentity.VerticalBar,
            "lVert" to MathDelimiterIdentity.DoubleVerticalBar,
            "rVert" to MathDelimiterIdentity.DoubleVerticalBar,
            "lbrack" to MathDelimiterIdentity.LeftBracket,
            "rbrack" to MathDelimiterIdentity.RightBracket,
            "langle" to MathDelimiterIdentity.LeftAngleBracket,
            "rangle" to MathDelimiterIdentity.RightAngleBracket,
            "lfloor" to MathDelimiterIdentity.LeftFloor,
            "rfloor" to MathDelimiterIdentity.RightFloor,
            "lceil" to MathDelimiterIdentity.LeftCeiling,
            "rceil" to MathDelimiterIdentity.RightCeiling,
            "backslash" to MathDelimiterIdentity.ReverseSolidus,
            "uparrow" to MathDelimiterIdentity.UpArrow,
            "downarrow" to MathDelimiterIdentity.DownArrow,
            "updownarrow" to MathDelimiterIdentity.UpDownArrow,
            "Uparrow" to MathDelimiterIdentity.DoubleUpArrow,
            "Downarrow" to MathDelimiterIdentity.DoubleDownArrow,
            "Updownarrow" to MathDelimiterIdentity.DoubleUpDownArrow,
        )

        val fixedDelimiterCommands = buildMap {
            MathFixedDelimiterSize.entries.forEach { size ->
                put(size.commandStem, FixedDelimiterCommand(size, MathFixedDelimiterRole.Ordinary))
                put("${size.commandStem}l", FixedDelimiterCommand(size, MathFixedDelimiterRole.Opening))
                put("${size.commandStem}m", FixedDelimiterCommand(size, MathFixedDelimiterRole.Relation))
                put("${size.commandStem}r", FixedDelimiterCommand(size, MathFixedDelimiterRole.Closing))
            }
        }
    }

    internal data class ParsedTextArgument(
        val segments: List<MathTextSegment>,
        val contentRange: SourceRange,
        val totalRange: SourceRange,
    ) {
        val text: String
            get() = segments.singleOrNull()?.text ?: segments.joinToString("") { it.text }
    }

    internal data class ParsedRadicalDegree(
        val node: MathNode?,
        val range: SourceRange,
    )

    internal data class ParsedOptionalMathList(
        val node: MathNode,
        val range: SourceRange,
    )

    internal data class ParsedFractionAlignment(
        val alignment: MathFractionAlignment,
        val range: SourceRange,
    )

    internal data class FixedDelimiterCommand(
        val size: MathFixedDelimiterSize,
        val role: MathFixedDelimiterRole,
    )

    internal data class ParsedEnvironmentName(
        val name: String,
        val contentRange: SourceRange,
        val totalRange: SourceRange,
    )
}
