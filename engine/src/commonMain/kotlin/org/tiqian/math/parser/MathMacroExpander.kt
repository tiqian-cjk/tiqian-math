package org.tiqian.math.parser

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange
import org.tiqian.math.core.mathResourceLimitDiagnostic

private const val ABSOLUTE_MAXIMUM_MACRO_EXPANSION_DEPTH = 512
private const val ABSOLUTE_MAXIMUM_MACRO_OUTPUT_TOKENS = 250_000
private const val MAX_CACHED_MESSAGES = 64

/** Bound the number of distinct diagnostic spellings or call paths retained during one request. */
internal inline fun <K> LinkedHashMap<K, String>.cachedDiagnosticMessage(key: K, message: () -> String): String =
    getOrPut(key) {
        if (size >= MAX_CACHED_MESSAGES) remove(keys.first())
        message()
    }

data class MathMacroDefinition(
    val name: String,
    val parameterCount: Int,
    val replacement: String,
) {
    init {
        require(name.matches(Regex("[A-Za-z]+"))) { "macro name must be an ASCII control word" }
        require(parameterCount in 0..9) { "macro parameter count must be between 0 and 9" }
    }
}

data class MacroExpansionLimits(
    val maximumDepth: Int = 32,
    val maximumOutputTokens: Int = 20_000,
) {
    init {
        require(maximumDepth in 0..ABSOLUTE_MAXIMUM_MACRO_EXPANSION_DEPTH) {
            "maximumDepth must be between 0 and $ABSOLUTE_MAXIMUM_MACRO_EXPANSION_DEPTH"
        }
        require(maximumOutputTokens in 1..ABSOLUTE_MAXIMUM_MACRO_OUTPUT_TOKENS) {
            "maximumOutputTokens must be between 1 and $ABSOLUTE_MAXIMUM_MACRO_OUTPUT_TOKENS"
        }
    }
}

data class MacroExpansionResult(
    val tokens: List<MathToken>,
    val diagnostics: List<MathDiagnostic>,
)

/**
 * Expands only macros supplied explicitly by the host. Source-level `newcommand`
 * is intentionally outside the Markdown-math slice.
 */
class MathMacroExpander(
    definitions: List<MathMacroDefinition> = emptyList(),
    private val limits: MacroExpansionLimits? = null,
) {
    private val tokenizer = MathTokenizer()
    private val definitionsByName = definitions.associateBy { it.name }
    private val replacements = definitionsByName.mapValues { (_, definition) ->
        lazy {
            tokenizer.tokenize(definition.replacement, hostReplacementTokenizationLimits)
        }
    }

    fun expand(
        input: List<MathToken>,
        resourceLimits: MathResourceLimits = MathResourceLimits.Default,
    ): MacroExpansionResult {
        val effectiveMaximum = minOf(
            limits?.maximumOutputTokens ?: resourceLimits.maximumTokenCount,
            resourceLimits.maximumTokenCount,
        )
        return expand(
            input = input,
            maximumOutputTokens = effectiveMaximum,
            maximumDepth = minOf(
                limits?.maximumDepth ?: resourceLimits.maximumRecursionDepth,
                resourceLimits.maximumRecursionDepth,
            ),
            outputDiagnosticCode = if (limits == null || resourceLimits.maximumTokenCount < limits.maximumOutputTokens) {
                DiagnosticCode.TokenCountLimitExceeded
            } else {
                DiagnosticCode.MacroExpansionBudgetExceeded
            },
        )
    }

    private fun expand(
        input: List<MathToken>,
        maximumOutputTokens: Int,
        maximumDepth: Int,
        outputDiagnosticCode: DiagnosticCode,
    ): MacroExpansionResult {
        val state = ExpansionState(
            maximumOutputTokens = maximumOutputTokens,
            maximumIntermediateWork = hostReplacementTokenizationLimits.maximumTokenCount.toLong(),
            diagnosticCode = outputDiagnosticCode,
        )
        val output = expandTokens(
            input.filterNot { it.kind == MathTokenKind.End },
            depth = 0,
            maximumDepth = maximumDepth,
            stack = emptyList(),
            state = state,
        ).toMutableList()
        val endRange = input.lastOrNull()?.range ?: SourceRange.Empty
        output += MathToken(MathTokenKind.End, "", SourceRange(endRange.endExclusive, endRange.endExclusive))
        return MacroExpansionResult(output, state.diagnostics)
    }

    private fun expandTokens(
        input: List<MathToken>,
        depth: Int,
        maximumDepth: Int,
        stack: List<String>,
        state: ExpansionState,
    ): List<MathToken> {
        if (depth > maximumDepth) {
            val range = input.firstOrNull()?.range ?: SourceRange.Empty
            state.report(DiagnosticCode.MacroExpansionDepthExceeded, range, number = maximumDepth) {
                "Macro expansion exceeded depth $maximumDepth"
            }
            return buildList {
                input.forEach { token ->
                    if (!state.consumeOutput(token.range)) return@buildList
                    add(token)
                }
            }
        }

        val output = mutableListOf<MathToken>()
        var reader: MacroArgumentReader? = null
        var index = 0
        while (index < input.size && !state.exhausted) {
            val token = input[index]
            val definition = if (token.kind == MathTokenKind.ControlWord) definitionsByName[token.text] else null
            if (definition == null) {
                if (!state.consumeOutput(token.range)) break
                output += token
                index++
                continue
            }
            if (definition.name in stack) {
                state.report(DiagnosticCode.RecursiveMacro, token.range, definition.name, stack = stack) {
                    "Recursive macro expansion: ${(stack + definition.name).joinToString(" -> ")}"
                }
                if (!state.consumeOutput(token.range)) break
                output += token
                index++
                continue
            }

            val arguments = mutableListOf<List<MathToken>>()
            var cursor = index + 1
            var invocationRange = token.range
            var missing = false
            repeat(definition.parameterCount) { argumentIndex ->
                while (cursor < input.size && input[cursor].kind in ignoredKinds) cursor++
                if (cursor >= input.size) {
                    state.report(DiagnosticCode.MissingMacroArgument, invocationRange, definition.name, argumentIndex + 1) {
                        "Macro \\${definition.name} is missing argument ${argumentIndex + 1}"
                    }
                    arguments.add(emptyList())
                    missing = true
                } else {
                    val argumentsInStream = reader ?: MacroArgumentReader(input).also { reader = it }
                    val argument = argumentsInStream.read(cursor)
                    arguments += argument.tokens
                    cursor = argument.nextIndex
                    invocationRange = invocationRange.cover(argument.range)
                }
            }
            if (missing) {
                if (!state.consumeOutput(token.range)) break
                output += token
                index++
                continue
            }

            val tokenizedReplacement = replacements.getValue(definition.name).value
            val replacementResourceDiagnostic = tokenizedReplacement.diagnostics.firstOrNull {
                it.code == DiagnosticCode.SourceLengthLimitExceeded ||
                    it.code == DiagnosticCode.TokenCountLimitExceeded
            }
            if (replacementResourceDiagnostic != null) {
                state.abort(
                    replacementResourceDiagnostic.copy(
                        message = "Macro \\${definition.name} replacement: " +
                            replacementResourceDiagnostic.message,
                        range = invocationRange,
                    ),
                )
                break
            }

            val substituted = mutableListOf<MathToken>()
            replacementLoop@ for (replacementToken in tokenizedReplacement.tokens) {
                if (replacementToken.kind == MathTokenKind.End) continue
                val replacement = if (replacementToken.kind == MathTokenKind.Parameter) {
                    val argumentIndex = (replacementToken.parameterIndex ?: 1) - 1
                    arguments.getOrElse(argumentIndex) {
                        state.report(DiagnosticCode.InvalidParameterMarker, invocationRange, definition.name, argumentIndex + 1) {
                            "Macro \\${definition.name} references absent parameter #${argumentIndex + 1}"
                        }
                        emptyList()
                    }
                } else {
                    listOf(replacementToken.copy(range = invocationRange))
                }
                val work = maxOf(1, replacement.size).toLong()
                if (!state.consumeIntermediate(work, invocationRange)) break@replacementLoop
                substituted += replacement
            }
            if (state.exhausted) break
            output += expandTokens(
                substituted,
                depth + 1,
                maximumDepth,
                stack + definition.name,
                state,
            )
            index = cursor
        }
        return output
    }

    private data class MessageKey(
        val code: DiagnosticCode,
        val name: String,
        val number: Int,
        val stack: List<String>,
    )

    private class ExpansionState(
        private val maximumOutputTokens: Int,
        private val maximumIntermediateWork: Long,
        private val diagnosticCode: DiagnosticCode,
    ) {
        val diagnostics = mutableListOf<MathDiagnostic>()
        private var messages: LinkedHashMap<MessageKey, String>? = null
        private var emittedOutputTokens = 0
        private var intermediateWork = 0L
        var exhausted: Boolean = false
            private set

        // Each frame's stack is immutable. Repeated cycles can share even a long path
        // without retaining every distinct path or suppressing any occurrence.
        inline fun report(
            code: DiagnosticCode,
            range: SourceRange,
            name: String = "",
            number: Int = 0,
            stack: List<String> = emptyList(),
            message: () -> String,
        ) {
            val cache = messages ?: LinkedHashMap<MessageKey, String>().also { messages = it }
            val text = cache.cachedDiagnosticMessage(MessageKey(code, name, number, stack), message)
            diagnostics += MathDiagnostic(code, text, range)
        }

        fun consumeOutput(range: SourceRange): Boolean {
            if (emittedOutputTokens >= maximumOutputTokens) {
                rejectOutput(range)
                return false
            }
            emittedOutputTokens += 1
            return true
        }

        fun consumeIntermediate(work: Long, range: SourceRange): Boolean {
            require(work > 0L)
            if (work > maximumIntermediateWork - intermediateWork) {
                rejectIntermediate(range)
                return false
            }
            intermediateWork += work
            return true
        }

        fun abort(diagnostic: MathDiagnostic) {
            if (exhausted) return
            exhausted = true
            diagnostics += diagnostic
        }

        private fun rejectOutput(range: SourceRange) {
            if (exhausted) return
            exhausted = true
            diagnostics += if (diagnosticCode == DiagnosticCode.TokenCountLimitExceeded) {
                mathResourceLimitDiagnostic(
                    code = diagnosticCode,
                    resource = "tokenCount",
                    actual = maximumOutputTokens.toLong() + 1L,
                    limit = maximumOutputTokens,
                    range = range,
                )
            } else {
                MathDiagnostic(
                    code = diagnosticCode,
                    message = "Macro expansion exceeded $maximumOutputTokens output tokens",
                    range = range,
                )
            }
        }

        private fun rejectIntermediate(range: SourceRange) {
            if (exhausted) return
            exhausted = true
            diagnostics += MathDiagnostic(
                code = DiagnosticCode.MacroExpansionBudgetExceeded,
                message = "Macro expansion exceeded $maximumIntermediateWork intermediate replacement work units",
                range = range,
            )
        }
    }

    private companion object {
        /**
         * Host-owned definitions are not part of the formula source or its raw token stream. Keep
         * their compilation independent from per-formula limits, but inside MathResourceLimits'
         * absolute safety envelope; a breach is reported at the invoking formula range.
         */
        val hostReplacementTokenizationLimits = MathResourceLimits(
            maximumSourceLength = 1_000_000,
            maximumTokenCount = ABSOLUTE_MAXIMUM_MACRO_OUTPUT_TOKENS,
        )

        val ignoredKinds = setOf(MathTokenKind.Space, MathTokenKind.Comment)
    }
}

/**
 * Missing-argument recovery emits only the macro name, then visits its arguments again.
 * Remember nested groups on the first scan so a run of unclosed invocations stays linear.
 * Each expansion frame owns an unchanged token list, so argument bodies can be views.
 */
internal class MacroArgumentReader(private val tokens: List<MathToken>) {
    data class Argument(val tokens: List<MathToken>, val nextIndex: Int, val range: SourceRange)

    private class Group(val opening: Int, range: SourceRange, val parent: Group?) {
        private var start = range.start
        private var end = range.endExclusive

        // Substitution can reorder arguments, so the endpoints alone do not describe the span.
        fun include(range: SourceRange) {
            start = minOf(start, range.start)
            end = maxOf(end, range.endExclusive)
        }

        fun range() = SourceRange(start, end)
    }

    private var nestedGroups: Array<Argument?>? = null

    fun read(start: Int): Argument {
        nestedGroups?.get(start)?.let { return it }
        val first = tokens[start]
        if (first.kind != MathTokenKind.OpenGroup) {
            return Argument(listOf(first), start + 1, first.range)
        }

        var group = Group(start, first.range, null)
        var cursor = start + 1
        while (true) {
            val token = tokens.getOrNull(cursor)
            if (token != null && token.kind != MathTokenKind.CloseGroup) {
                if (token.kind == MathTokenKind.OpenGroup) {
                    group = Group(cursor, token.range, group)
                } else {
                    group.include(token.range)
                }
                cursor++
                continue
            }

            // At end of input every still-open group extends to the same boundary.
            val body = tokens.subList(group.opening + 1, cursor)
            if (token != null) {
                group.include(token.range)
                cursor++
            }
            val argument = Argument(body, cursor, group.range())
            val parent = group.parent ?: return argument
            val groups = nestedGroups ?: arrayOfNulls<Argument>(tokens.size).also { nestedGroups = it }
            groups[group.opening] = argument
            parent.include(argument.range)
            group = parent
        }
    }
}
