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
        require(name.isNotEmpty() && name.all { it.isAsciiLetter() }) { "macro name must be an ASCII control word" }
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
    private val macros = definitions.associateBy({ it.name }, { HostMacro(it, tokenizer) })

    private class HostMacro(definition: MathMacroDefinition, tokenizer: MathTokenizer) {
        val name = definition.name
        val parameterCount = definition.parameterCount
        val replacement by lazy {
            Replacement(tokenizer.tokenize(definition.replacement, hostReplacementTokenizationLimits))
        }
    }

    private class Replacement(result: TokenizationResult) {
        val resourceDiagnostic = result.diagnostics.firstOrNull {
            it.code == DiagnosticCode.SourceLengthLimitExceeded || it.code == DiagnosticCode.TokenCountLimitExceeded
        }
        // Only the tokenizer's trailing End is framing. Discard a rejected body entirely.
        val tokens = if (resourceDiagnostic == null) result.tokens.dropLast(1) else emptyList()
        val hasParameters = tokens.any { it.kind == MathTokenKind.Parameter }
    }

    fun expand(
        input: List<MathToken>,
        resourceLimits: MathResourceLimits = MathResourceLimits.Default,
    ): MacroExpansionResult {
        // Public callers can supply an unframed stream or embed End tokens.
        val state = newState(resourceLimits)
        expandTokens(input.filterNot { it.kind == MathTokenKind.End }, state)
        val end = input.lastOrNull()?.range?.endExclusive ?: 0
        return state.finish(MathToken(MathTokenKind.End, "", SourceRange(end, end)))
    }

    /**
     * The tokenizer supplies exactly one trailing End. Reuse its stream unchanged (null)
     * until a host macro or a tighter output budget actually requires expansion.
     */
    internal fun expandTokenizedOrNull(
        input: List<MathToken>,
        resourceLimits: MathResourceLimits,
    ): MacroExpansionResult? {
        val count = input.lastIndex
        val limit = minOf(count, maximumOutputTokens(resourceLimits))
        var prefix = if (macros.isEmpty()) limit else 0
        while (prefix < limit && macroFor(input[prefix]) == null) prefix++
        if (prefix == count) return null
        // The next token may be a macro with empty output, even at the exact limit.
        val state = newState(resourceLimits)
        if (prefix > 0) state.output.addAll(input.subList(0, prefix))
        expandTokens(input.subList(prefix, count), state)
        return state.finish(input[count])
    }

    private fun macroFor(token: MathToken): HostMacro? =
        if (token.kind == MathTokenKind.ControlWord) macros[token.text] else null

    private fun maximumOutputTokens(resourceLimits: MathResourceLimits) =
        minOf(limits?.maximumOutputTokens ?: resourceLimits.maximumTokenCount, resourceLimits.maximumTokenCount)

    private fun newState(resourceLimits: MathResourceLimits) =
        ExpansionState(
            maximumDepth = minOf(
                limits?.maximumDepth ?: resourceLimits.maximumRecursionDepth,
                resourceLimits.maximumRecursionDepth,
            ),
            maximumOutputTokens = maximumOutputTokens(resourceLimits),
            maximumIntermediateWork = hostReplacementTokenizationLimits.maximumTokenCount.toLong(),
            diagnosticCode = if (limits == null || resourceLimits.maximumTokenCount < limits.maximumOutputTokens) {
                DiagnosticCode.TokenCountLimitExceeded
            } else {
                DiagnosticCode.MacroExpansionBudgetExceeded
            },
        )

    // Each frame consumes only its own input. An argument cannot extend into
    // the parent frame's unconsumed suffix.
    private fun expandTokens(input: List<MathToken>, state: ExpansionState) {
        if (state.depth > state.maximumDepth) {
            val range = input.firstOrNull()?.range ?: SourceRange.Empty
            state.report(DiagnosticCode.MacroExpansionDepthExceeded, range, number = state.maximumDepth) {
                "Macro expansion exceeded depth ${state.maximumDepth}"
            }
            for (token in input) if (!state.emit(token)) break
            return
        }

        var reader: InvocationReader? = null
        var cyclePath: List<String>? = null
        var index = 0
        while (index < input.size && !state.exhausted) {
            val token = input[index]
            val macro = macroFor(token)
            if (macro == null) {
                if (!state.emit(token)) break
                index++
                continue
            }
            if (state.isActive(macro.name)) {
                // Sibling calls can change the active set. The message cache needs an
                // immutable, ordered key, shared by all cycles in this frame.
                val stack = cyclePath ?: state.snapshotPath().also { cyclePath = it }
                state.report(DiagnosticCode.RecursiveMacro, token.range, macro.name, stack = stack) {
                    "Recursive macro expansion: ${(stack + macro.name).joinToString(" -> ")}"
                }
                if (!state.emit(token)) break
                index++
                continue
            }

            val invocation = if (macro.parameterCount > 0) {
                reader ?: InvocationReader(input).also { reader = it }
            } else null
            if (invocation != null && !invocation.read(index, macro, state)) {
                if (!state.emit(token)) break
                index++
                continue
            }

            val substituted = macro.substitute(invocation?.arguments.orEmpty(), invocation?.range ?: token.range, state)
                ?: break
            state.withMacro(macro.name) {
                expandTokens(substituted, state)
            }
            index = invocation?.nextIndex ?: index + 1
        }
    }

    // One reader per frame. Arguments are consumed by substitution before the next read.
    private class InvocationReader(private val input: List<MathToken>) {
        private val reader = MacroArgumentReader(input)
        val arguments = ArrayList<List<MathToken>>()
        var nextIndex = 0
            private set
        var range = SourceRange.Empty
            private set

        fun read(index: Int, macro: HostMacro, state: ExpansionState): Boolean {
            arguments.clear()
            nextIndex = index + 1
            range = input[index].range
            for (number in 1..macro.parameterCount) {
                while (nextIndex < input.size && input[nextIndex].kind in ignoredKinds) nextIndex++
                if (nextIndex >= input.size) {
                    state.report(DiagnosticCode.MissingMacroArgument, range, macro.name, number) {
                        "Macro \\${macro.name} is missing argument $number"
                    }
                    continue
                }
                val argument = reader.read(nextIndex)
                arguments.add(argument.tokens)
                nextIndex = argument.nextIndex
                range = range.cover(argument.range)
            }
            return arguments.size == macro.parameterCount
        }
    }

    private fun HostMacro.substitute(
        arguments: List<List<MathToken>>,
        range: SourceRange,
        state: ExpansionState,
    ): List<MathToken>? {
        val body = replacement
        body.resourceDiagnostic?.let {
            state.abort(it.copy(message = "Macro \\$name replacement: ${it.message}", range = range))
            return null
        }
        if (!body.hasParameters) {
            if (body.tokens.isEmpty()) return emptyList()
            if (!state.consumeIntermediate(body.tokens.size.toLong(), range)) return null
            return body.tokens.map { it.copy(range = range) }
        }

        // Parameters can report errors before the budget runs out. Charge them in token order.
        val substituted = mutableListOf<MathToken>()
        for (token in body.tokens) {
            if (token.kind == MathTokenKind.Parameter) {
                val number = token.parameterIndex ?: 1
                val argument = arguments.getOrElse(number - 1) {
                    state.report(DiagnosticCode.InvalidParameterMarker, range, name, number) {
                        "Macro \\$name references absent parameter #$number"
                    }
                    emptyList()
                }
                // Even an empty or invalid parameter consumes one unit of work.
                if (!state.consumeIntermediate(maxOf(1, argument.size).toLong(), range)) return null
                substituted.addAll(argument)
            } else {
                if (!state.consumeIntermediate(1L, range)) return null
                substituted += token.copy(range = range)
            }
        }
        return substituted
    }

    private data class MessageKey(
        val code: DiagnosticCode,
        val name: String,
        val number: Int,
        val stack: List<String>,
    )

    private class ExpansionState(
        val maximumDepth: Int,
        private val maximumOutputTokens: Int,
        private val maximumIntermediateWork: Long,
        private val diagnosticCode: DiagnosticCode,
    ) {
        val diagnostics = mutableListOf<MathDiagnostic>()
        private var messages: LinkedHashMap<MessageKey, String>? = null
        val output = mutableListOf<MathToken>()
        private var intermediateWork = 0L
        var exhausted: Boolean = false
            private set

        fun finish(end: MathToken): MacroExpansionResult {
            output += end
            return MacroExpansionResult(output, diagnostics)
        }

        // Keep the common single-level call allocation-free. Deeper calls are
        // unique on an active path, so one ordered set serves lookup and tracing.
        private var outermost: String? = null
        private var nested: LinkedHashSet<String>? = null

        val depth: Int get() = if (outermost == null) 0 else 1 + (nested?.size ?: 0)

        fun isActive(name: String): Boolean = name == outermost || nested?.contains(name) == true

        fun snapshotPath(): List<String> = buildList(depth) {
            add(checkNotNull(outermost))
            nested?.let { addAll(it) }
        }

        inline fun withMacro(name: String, expand: () -> Unit) {
            val first = outermost == null
            if (first) {
                outermost = name
            } else {
                val active = nested ?: LinkedHashSet<String>().also { nested = it }
                active.add(name)
            }
            try {
                expand()
            } finally {
                if (first) outermost = null else nested?.remove(name)
            }
        }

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

        fun emit(token: MathToken): Boolean {
            if (output.size >= maximumOutputTokens) {
                rejectOutput(token.range)
                return false
            }
            output += token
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
