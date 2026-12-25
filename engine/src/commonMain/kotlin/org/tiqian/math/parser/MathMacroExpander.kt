package org.tiqian.math.parser

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.SourceRange
import org.tiqian.math.core.mathResourceLimitDiagnostic

private const val ABSOLUTE_MAXIMUM_MACRO_EXPANSION_DEPTH = 512
private const val ABSOLUTE_MAXIMUM_MACRO_OUTPUT_TOKENS = 250_000
private const val MAX_CACHED_MESSAGES = 64
private const val MAX_CACHED_TEMPLATES = 64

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
    private val macros = HashMap<String, HostMacro>(definitions.size).apply {
        for (definition in definitions) {
            // A later definition shadows the earlier body but keeps its identity in the path.
            val slot = get(definition.name)?.slot ?: size
            put(definition.name, HostMacro(definition, tokenizer, slot))
        }
    }

    private inner class HostMacro(definition: MathMacroDefinition, tokenizer: MathTokenizer, val slot: Int) {
        val name = definition.name
        val parameterCount = definition.parameterCount
        val replacement by lazy {
            Replacement(tokenizer.tokenize(definition.replacement, hostReplacementTokenizationLimits))
        }
    }

    private inner class Replacement(result: TokenizationResult) {
        val resourceDiagnostic = result.diagnostics.firstOrNull {
            it.code == DiagnosticCode.SourceLengthLimitExceeded || it.code == DiagnosticCode.TokenCountLimitExceeded
        }
        // Only the tokenizer's trailing End is framing. Discard a rejected body entirely.
        val tokens = if (resourceDiagnostic == null) result.tokens.dropLast(1) else emptyList()
        val hasParameters = tokens.any { it.kind == MathTokenKind.Parameter }
        val isTerminal = !hasParameters && tokens.none { macroFor(it) != null }
    }

    fun expand(
        input: List<MathToken>,
        resourceLimits: MathResourceLimits = MathResourceLimits.Default,
    ): MacroExpansionResult {
        // Public callers can supply an unframed stream or embed End tokens.
        val firstEnd = input.indexOfFirst { it.kind == MathTokenKind.End }
        val canonical = input is RandomAccess && (firstEnd < 0 || firstEnd == input.lastIndex)
        val body = if (canonical) input else input.filterNot { it.kind == MathTokenKind.End }
        val count = if (canonical && firstEnd >= 0) firstEnd else body.size
        val prefix = literalPrefix(body, count, resourceLimits)
        val state = expandSuffix(body, count, prefix, resourceLimits)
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
        val prefix = literalPrefix(input, count, resourceLimits)
        if (prefix == count) return null
        return expandSuffix(input, count, prefix, resourceLimits).finish(input[count])
    }

    private fun literalPrefix(input: List<MathToken>, count: Int, limits: MathResourceLimits): Int {
        val limit = minOf(count, maximumOutputTokens(limits))
        if (macros.isEmpty()) return limit
        var prefix = 0
        while (prefix < limit && macroFor(input[prefix]) == null) prefix++
        return prefix
    }

    private fun expandSuffix(
        input: List<MathToken>,
        count: Int,
        prefix: Int,
        limits: MathResourceLimits,
    ): ExpansionState {
        // The next token may be a macro with empty output, even at the exact limit.
        val state = newState(limits)
        if (prefix > 0) state.output.addAll(input.subList(0, prefix))
        if (prefix < count) expandTokens(input, state, start = prefix, end = count)
        return state
    }

    private fun macroFor(token: MathToken): HostMacro? =
        if (token.kind == MathTokenKind.ControlWord) macros[token.text] else null

    private fun maximumOutputTokens(resourceLimits: MathResourceLimits) =
        minOf(limits?.maximumOutputTokens ?: resourceLimits.maximumTokenCount, resourceLimits.maximumTokenCount)

    private fun newState(resourceLimits: MathResourceLimits) =
        ExpansionState(
            macroCount = macros.size,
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
    // A literal template is read directly. Its tokens acquire their invocation range
    // only on emission or when a parameter copies them into a mixed-origin replacement.
    private fun expandTokens(
        input: List<MathToken>,
        state: ExpansionState,
        literalRange: SourceRange? = null,
        start: Int = 0,
        end: Int = input.size,
    ) {
        var reader: InvocationReader? = null
        var cyclePath: List<String>? = null
        var index = start
        while (index < end && !state.exhausted) {
            val token = input[index]
            val macro = macroFor(token)
            if (macro == null) {
                if (!state.emit(token, literalRange)) break
                index++
                continue
            }
            if (state.isActive(macro)) {
                // Sibling calls can change the active set. The message cache needs an
                // immutable, ordered key, shared by all cycles in this frame.
                val stack = cyclePath ?: state.snapshotPath().also { cyclePath = it }
                state.report(DiagnosticCode.RecursiveMacro, literalRange ?: token.range, macro.name, stack = stack) {
                    "Recursive macro expansion: ${(stack + macro.name).joinToString(" -> ")}"
                }
                if (!state.emit(token, literalRange)) break
                index++
                continue
            }

            val invocation = if (macro.parameterCount > 0) {
                reader ?: InvocationReader(input, end, literalRange).also { reader = it }
            } else null
            if (invocation != null && !invocation.read(index, macro, state)) {
                if (!state.emit(token, literalRange)) break
                index++
                continue
            }

            val range = invocation?.range ?: literalRange ?: token.range
            val body = macro.replacement
            val error = body.resourceDiagnostic
            if (error != null) {
                state.abort(error.copy(message = "Macro \\${macro.name} replacement: ${error.message}", range = range))
                break
            }
            val tokens = if (body.hasParameters) {
                macro.substitute(body.tokens, invocation?.arguments.orEmpty(), range, literalRange, state) ?: break
            } else {
                if (body.tokens.isNotEmpty() && !state.consumeIntermediate(body.tokens.size.toLong(), range)) break
                body.tokens
            }
            val replacementRange = if (body.hasParameters) null else range
            if (state.depth == state.maximumDepth || body.isTerminal) {
                state.emitReplacement(tokens, replacementRange)
            } else if (replacementRange != null && literalRange == null) {
                state.expandLiteral(macro, replacementRange) { expandTokens(tokens, state, replacementRange) }
            } else {
                state.withMacro(macro) { expandTokens(tokens, state, replacementRange) }
            }
            index = invocation?.nextIndex ?: index + 1
        }
    }

    // One reader per frame. Arguments are consumed by substitution before the next read.
    private class InvocationReader(
        private val input: List<MathToken>,
        private val end: Int,
        private val literalRange: SourceRange?,
    ) {
        private val reader = MacroArgumentReader(input, end)
        val arguments = ArrayList<List<MathToken>>()
        var nextIndex = 0
            private set
        var range = SourceRange.Empty
            private set

        fun read(index: Int, macro: HostMacro, state: ExpansionState): Boolean {
            arguments.clear()
            nextIndex = index + 1
            range = literalRange ?: input[index].range
            for (number in 1..macro.parameterCount) {
                while (nextIndex < end && input[nextIndex].kind in ignoredKinds) nextIndex++
                if (nextIndex >= end) {
                    state.report(DiagnosticCode.MissingMacroArgument, range, macro.name, number) {
                        "Macro \\${macro.name} is missing argument $number"
                    }
                    continue
                }
                val argument = reader.read(nextIndex)
                arguments.add(argument.tokens)
                nextIndex = argument.nextIndex
                if (literalRange == null) range = range.cover(argument.range)
            }
            return arguments.size == macro.parameterCount
        }
    }

    private fun HostMacro.substitute(
        tokens: List<MathToken>,
        arguments: List<List<MathToken>>,
        range: SourceRange,
        literalRange: SourceRange?,
        state: ExpansionState,
    ): List<MathToken>? {
        // Parameters can report errors before the budget runs out. Charge them in token order.
        val substituted = mutableListOf<MathToken>()
        for (token in tokens) {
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
                if (literalRange == null) {
                    for (i in argument.indices) substituted += argument[i]
                } else {
                    argument.mapTo(substituted) { it.copy(range = literalRange) }
                }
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
        private val macroCount: Int,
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

        // The common single-level call needs no stack. Nested calls reuse one membership
        // table and an ordered path across siblings, without a set entry per invocation.
        private var outermost: HostMacro? = null
        private var nested: NestedCalls? = null

        private class NestedCalls(count: Int) {
            val active = BooleanArray(count)
            val path = ArrayList<HostMacro>()
        }

        val depth: Int get() = if (outermost == null) 0 else 1 + (nested?.path?.size ?: 0)

        fun isActive(macro: HostMacro): Boolean = macro === outermost || nested?.active?.get(macro.slot) == true

        fun snapshotPath(): List<String> {
            val first = outermost ?: return emptyList()
            return buildList(depth) {
                add(first.name)
                nested?.path?.mapTo(this) { it.name }
            }
        }

        inline fun withMacro(macro: HostMacro, expand: () -> Unit) {
            if (outermost == null) {
                outermost = macro
            } else {
                val calls = nested ?: NestedCalls(macroCount).also { nested = it }
                calls.path.add(macro)
                calls.active[macro.slot] = true
            }
            try {
                expand()
            } finally {
                if (macro === outermost) {
                    outermost = null
                } else {
                    val calls = checkNotNull(nested)
                    calls.active[macro.slot] = false
                    calls.path.removeAt(calls.path.lastIndex)
                }
            }
        }

        private class ExpandedLiteral(
            val callers: List<String>,
            val start: Int,
            val end: Int,
            val nestedWork: Long,
        )

        private fun samePath(callers: List<String>): Boolean {
            if (callers.size != depth) return false
            if (callers.isEmpty()) return true
            if (callers[0] != outermost?.name) return false
            val path = nested?.path ?: return true
            for (i in path.indices) if (callers[i + 1] != path[i].name) return false
            return true
        }

        private var literals: HashMap<HostMacro, ExpandedLiteral>? = null

        /**
         * Literal templates reached from source or substituted arguments have a single
         * invocation range. Their child calls are already covered by the outer replay.
         * Reuse output only on the same active path, preserving recursion and depth checks.
         * The caller has charged the template itself. If a nested charge cannot fit,
         * walk the calls normally to preserve partial output and diagnostic order.
         */
        inline fun expandLiteral(macro: HostMacro, range: SourceRange, expand: () -> Unit) {
            val prior = literals?.get(macro)
            if (prior != null && samePath(prior.callers) &&
                prior.nestedWork <= maximumIntermediateWork - intermediateWork &&
                prior.end - prior.start <= maximumOutputTokens - output.size
            ) {
                intermediateWork += prior.nestedWork
                for (i in prior.start until prior.end) output += output[i].copy(range = range)
                return
            }
            val start = output.size
            val work = intermediateWork
            val errors = diagnostics.size
            withMacro(macro, expand)
            if (exhausted || diagnostics.size != errors || prior != null) return
            val entries = literals ?: HashMap<HostMacro, ExpandedLiteral>().also { literals = it }
            if (entries.size < MAX_CACHED_TEMPLATES) {
                entries[macro] = ExpandedLiteral(snapshotPath(), start, output.size, intermediateWork - work)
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

        /** At the depth boundary the substituted tokens are still emitted verbatim. */
        fun emitReplacement(tokens: List<MathToken>, literalRange: SourceRange?) {
            if (depth == maximumDepth) {
                val range = tokens.firstOrNull()?.let { literalRange ?: it.range } ?: SourceRange.Empty
                report(DiagnosticCode.MacroExpansionDepthExceeded, range, number = maximumDepth) {
                    "Macro expansion exceeded depth $maximumDepth"
                }
            }
            for (token in tokens) if (!emit(token, literalRange)) break
        }

        fun emit(token: MathToken, literalRange: SourceRange?): Boolean {
            if (output.size >= maximumOutputTokens) {
                rejectOutput(literalRange ?: token.range)
                return false
            }
            output += if (literalRange == null) token else token.copy(range = literalRange)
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
internal class MacroArgumentReader(
    private val tokens: List<MathToken>,
    private val endExclusive: Int = tokens.size,
) {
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
            val token = if (cursor < endExclusive) tokens[cursor] else null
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
