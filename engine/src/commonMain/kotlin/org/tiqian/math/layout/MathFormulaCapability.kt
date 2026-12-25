package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.DiagnosticSeverity
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.font.MathFormulaRenderPreflight

/** Formula-wide production decision. A formula is never partially accepted. */
enum class MathFormulaCapabilityCategory {
    UnsupportedSyntax,
    MalformedSource,
    MissingLayoutConstraint,
    MissingGlyph,
    MissingTextProvider,
    HostTextReplayUnavailable,
    HostTextShapingUnsupported,
    HostTextEvidenceInvalid,
    ReplayFaceOwnershipConflict,
    MissingMathConstruction,
    InsufficientMathConstruction,
    ConstructionOutlineUnavailable,
    GlyphOutlineUnavailable,
    ConstructionPaintOwnershipInvalid,
    UnsupportedFontCapability,
    ResourceLimitExceeded,
}

data class MathFormulaFallbackReason(
    val category: MathFormulaCapabilityCategory,
    val diagnostics: List<MathDiagnostic>,
)

sealed interface MathFormulaCapabilityResult {
    val source: String
    val diagnostics: List<MathDiagnostic>

    data class Ready(
        val layoutResult: MathLayoutResult,
        override val diagnostics: List<MathDiagnostic> = layoutResult.diagnostics,
    ) : MathFormulaCapabilityResult {
        override val source: String get() = layoutResult.source
    }

    data class FallbackRequired(
        override val source: String,
        override val diagnostics: List<MathDiagnostic>,
        val reasons: List<MathFormulaFallbackReason>,
    ) : MathFormulaCapabilityResult
}

class MathFormulaStrictException(
    val fallback: MathFormulaCapabilityResult.FallbackRequired,
) : IllegalStateException(
    "Formula requires host fallback: " + fallback.reasons.joinToString { it.category.name },
)

/** Classifies parse, layout and render diagnostics in order, stopping at the first unsafe stage. */
class MathFormulaCapabilityEngine(
    private val pipeline: MathFormulaProductionPipeline,
    private val renderPreflight: MathFormulaRenderPreflight,
) {
    /** Reuse one parse for different layout constraints, bound to this pipeline and renderer. */
    fun prepare(source: String): Prepared {
        val prepared = pipeline.prepare(source)
        check(prepared.source == source) { "Prepared formula source does not match its request" }
        return Prepared(prepared)
    }

    inner class Prepared internal constructor(private val formula: MathPreparedFormula) {
        private val parseFailure = MathFormulaCapabilityClassifier.classify(formula.source, formula.diagnostics)

        /** Layout and preflight depend on the current options, including the available width. */
        fun evaluate(options: MathLayoutOptions = MathLayoutOptions()): MathFormulaCapabilityResult {
            parseFailure?.let { return it }
            val layoutResult = pipeline.layout(formula, options)
            check(layoutResult.source == formula.source) { "Layout result source does not match its prepared formula" }
            MathFormulaCapabilityClassifier.classify(layoutResult)?.let { return it }

            val renderDiagnostics = renderPreflight.inspect(layoutResult)
            val allDiagnostics = MathFormulaCapabilityClassifier.mergeDiagnostics(
                layoutResult.diagnostics,
                renderDiagnostics,
            )
            return MathFormulaCapabilityClassifier.classifyNormalized(formula.source, allDiagnostics)
                ?: MathFormulaCapabilityResult.Ready(layoutResult, allDiagnostics)
        }
    }

    fun evaluate(
        source: String,
        options: MathLayoutOptions = MathLayoutOptions(),
    ): MathFormulaCapabilityResult = prepare(source).evaluate(options)

    fun requireReady(
        source: String,
        options: MathLayoutOptions = MathLayoutOptions(),
    ): MathLayoutResult = when (val result = evaluate(source, options)) {
        is MathFormulaCapabilityResult.Ready -> result.layoutResult
        is MathFormulaCapabilityResult.FallbackRequired -> throw MathFormulaStrictException(result)
    }
}

object MathFormulaCapabilityClassifier {
    /** NOTE: warnings in these categories describe incomplete output and are not safe! */
    private val blockingWarningCodes = setOf(
        DiagnosticCode.MissingGlyph,
        DiagnosticCode.MissingTextRunProvider,
        DiagnosticCode.NonReplayableHostTextRun,
        DiagnosticCode.UnsupportedHostTextShaping,
        DiagnosticCode.InvalidHostTextRunEvidence,
        DiagnosticCode.ReplayFaceOwnershipConflict,
        DiagnosticCode.MissingMathTable,
        DiagnosticCode.MalformedFont,
        DiagnosticCode.UnsupportedMathDeviceAdjustment,
        DiagnosticCode.MissingMathConstruction,
        DiagnosticCode.MathVariantTooShort,
        DiagnosticCode.MissingConstructionOutlineEvidence,
        DiagnosticCode.MissingGlyphOutlineEvidence,
        DiagnosticCode.InvalidConstructionPaintOwnership,
    )

    /** Returns null only when all supplied diagnostics are safe. */
    fun classify(
        layoutResult: MathLayoutResult,
        additionalDiagnostics: List<MathDiagnostic> = emptyList(),
    ): MathFormulaCapabilityResult.FallbackRequired? {
        if (layoutResult.diagnostics.none(::requiresFallback) && additionalDiagnostics.none(::requiresFallback)) {
            return null
        }
        val merged = mergeDiagnostics(layoutResult.diagnostics, additionalDiagnostics)
        return classifyNormalized(layoutResult.source, merged)
    }

    fun classify(
        source: String,
        diagnostics: List<MathDiagnostic>,
    ): MathFormulaCapabilityResult.FallbackRequired? {
        // Parse and layout only need a sorted snapshot when this stage stops the pipeline.
        if (diagnostics.none(::requiresFallback)) return null
        return classifyNormalized(source, mergeDiagnostics(diagnostics))
    }

    /** The caller already took a sorted, deduplicated snapshot with [mergeDiagnostics]. */
    internal fun classifyNormalized(
        source: String,
        normalizedDiagnostics: List<MathDiagnostic>,
    ): MathFormulaCapabilityResult.FallbackRequired? {
        if (normalizedDiagnostics.isEmpty()) return null
        val blocking = normalizedDiagnostics.filter(::requiresFallback)
        if (blocking.isEmpty()) return null

        val reasons = blocking
            .groupBy { category(it.code) }
            .entries
            .sortedBy { it.key.name }
            .map { (category, categoryDiagnostics) ->
                MathFormulaFallbackReason(category, categoryDiagnostics)
            }
        return MathFormulaCapabilityResult.FallbackRequired(
            source = source,
            diagnostics = normalizedDiagnostics,
            reasons = reasons,
        )
    }

    fun mergeDiagnostics(vararg groups: List<MathDiagnostic>): List<MathDiagnostic> {
        if (groups.all { it.isEmpty() }) return emptyList()
        val unique = linkedSetOf<MathDiagnostic>()
        for (group in groups) unique.addAll(group)
        return unique.sortedWith(diagnosticComparator)
    }

    fun requiresFallback(diagnostic: MathDiagnostic): Boolean =
        diagnostic.severity == DiagnosticSeverity.Error || diagnostic.code in blockingWarningCodes

    fun category(code: DiagnosticCode): MathFormulaCapabilityCategory = when (code) {
        DiagnosticCode.UnknownCommand,
        DiagnosticCode.UnsupportedCommand,
        DiagnosticCode.UnsupportedMathAlphabet,
        DiagnosticCode.UnsupportedDelimiter,
        DiagnosticCode.UnsupportedEnvironment,
        DiagnosticCode.UnsupportedBboxStyle,
        DiagnosticCode.UnsupportedNegatedSymbol,
        -> MathFormulaCapabilityCategory.UnsupportedSyntax

        DiagnosticCode.SourceLengthLimitExceeded,
        DiagnosticCode.TokenCountLimitExceeded,
        DiagnosticCode.AstNodeCountLimitExceeded,
        DiagnosticCode.RecursionDepthLimitExceeded,
        DiagnosticCode.BreakpointCountLimitExceeded,
        DiagnosticCode.ExtenderCountLimitExceeded,
        DiagnosticCode.InvalidResolvedDimension,
        DiagnosticCode.MacroExpansionDepthExceeded,
        DiagnosticCode.MacroExpansionBudgetExceeded,
        -> MathFormulaCapabilityCategory.ResourceLimitExceeded

        DiagnosticCode.TrailingEscape,
        DiagnosticCode.InvalidParameterMarker,
        DiagnosticCode.InvalidRuleDimension,
        DiagnosticCode.MissingMacroArgument,
        DiagnosticCode.RecursiveMacro,
        DiagnosticCode.UnexpectedClosingGroup,
        DiagnosticCode.UnclosedGroup,
        DiagnosticCode.MissingScriptBase,
        DiagnosticCode.MissingScriptArgument,
        DiagnosticCode.DuplicateSubscript,
        DiagnosticCode.DuplicateSuperscript,
        DiagnosticCode.MissingCommandArgument,
        DiagnosticCode.MissingRadicalDegree,
        DiagnosticCode.UnclosedRadicalDegree,
        DiagnosticCode.MissingRadicalRadicand,
        DiagnosticCode.UnclosedRadicalRadicand,
        DiagnosticCode.MissingExtensibleArrowLabel,
        DiagnosticCode.UnclosedExtensibleArrowBelow,
        DiagnosticCode.InvalidContinuedFractionAlignment,
        DiagnosticCode.UnclosedContinuedFractionAlignment,
        DiagnosticCode.UnknownColorName,
        DiagnosticCode.MisplacedLimitsModifier,
        DiagnosticCode.MissingDelimiterAfterLeft,
        DiagnosticCode.MissingDelimiterAfterMiddle,
        DiagnosticCode.MissingDelimiterAfterRight,
        DiagnosticCode.MissingDelimiterAfterFixedSizeCommand,
        DiagnosticCode.UnexpectedRightDelimiter,
        DiagnosticCode.MiddleOutsideDelimitedGroup,
        DiagnosticCode.MissingRightDelimiter,
        DiagnosticCode.MissingEnvironmentName,
        DiagnosticCode.MissingEnvironmentEnd,
        DiagnosticCode.MismatchedEnvironmentEnd,
        DiagnosticCode.MisplacedDisplayEnvironment,
        DiagnosticCode.MissingArrayColumnSpecification,
        DiagnosticCode.InvalidArrayColumnSpecification,
        DiagnosticCode.InvalidRowSpacing,
        DiagnosticCode.UnexpectedAlignmentTab,
        DiagnosticCode.UnexpectedRowSeparator,
        DiagnosticCode.ExplicitMultilineRequiresDisplay,
        DiagnosticCode.MissingEquationTagArgument,
        DiagnosticCode.MultipleEquationTags,
        DiagnosticCode.MisplacedEquationTag,
        DiagnosticCode.UnclosedBboxOptions,
        DiagnosticCode.InvalidBboxOption,
        DiagnosticCode.DuplicateBboxOption,
        DiagnosticCode.MissingGeneralizedFractionNumerator,
        DiagnosticCode.MissingGeneralizedFractionDenominator,
        DiagnosticCode.AmbiguousGeneralizedFraction,
        DiagnosticCode.MissingNegatedAtom,
        DiagnosticCode.MisplacedHorizontalRule,
        -> MathFormulaCapabilityCategory.MalformedSource

        DiagnosticCode.MissingEquationTagDisplayWidth,
        -> MathFormulaCapabilityCategory.MissingLayoutConstraint

        DiagnosticCode.MissingGlyph -> MathFormulaCapabilityCategory.MissingGlyph
        DiagnosticCode.MissingTextRunProvider -> MathFormulaCapabilityCategory.MissingTextProvider
        DiagnosticCode.NonReplayableHostTextRun -> MathFormulaCapabilityCategory.HostTextReplayUnavailable
        DiagnosticCode.UnsupportedHostTextShaping -> MathFormulaCapabilityCategory.HostTextShapingUnsupported
        DiagnosticCode.InvalidHostTextRunEvidence -> MathFormulaCapabilityCategory.HostTextEvidenceInvalid
        DiagnosticCode.ReplayFaceOwnershipConflict -> MathFormulaCapabilityCategory.ReplayFaceOwnershipConflict
        DiagnosticCode.MissingMathConstruction -> MathFormulaCapabilityCategory.MissingMathConstruction
        DiagnosticCode.MathVariantTooShort,
        DiagnosticCode.InvalidExtensibleArrowFill,
        -> MathFormulaCapabilityCategory.InsufficientMathConstruction
        DiagnosticCode.MissingConstructionOutlineEvidence ->
            MathFormulaCapabilityCategory.ConstructionOutlineUnavailable
        DiagnosticCode.MissingGlyphOutlineEvidence ->
            MathFormulaCapabilityCategory.GlyphOutlineUnavailable
        DiagnosticCode.InvalidConstructionPaintOwnership ->
            MathFormulaCapabilityCategory.ConstructionPaintOwnershipInvalid

        DiagnosticCode.MissingMathTable,
        DiagnosticCode.MalformedFont,
        DiagnosticCode.UnsupportedMathDeviceAdjustment,
        DiagnosticCode.MissingBboxXHeight,
        -> MathFormulaCapabilityCategory.UnsupportedFontCapability
    }

    private val diagnosticComparator = compareBy<MathDiagnostic>(
        { it.range.start },
        { it.range.endExclusive },
        { it.code.name },
        { it.severity.name },
        { it.message },
    )
}
