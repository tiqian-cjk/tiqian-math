package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.parser.MathFormulaParser
import org.tiqian.math.parser.MathParser

data class MathLayoutOptions(
    val mode: MathMode = MathMode.Inline,
    val fontSizePx: Float = 24f,
    /** Primarily for embedding in an existing TeX-style context; null derives from [mode]. */
    val initialStyle: MathStyle? = null,
    /**
     * Formula-scoped equivalent of TeX's `\nulldelimiterspace`; fixed across math styles.
     * Null keeps the plain-TeX 1.2pt-to-10pt proportion at the formula's text size.
     */
    val nullDelimiterSpacePx: Float? = null,
    /**
     * Formula-scoped equivalent of TeX's `\scriptspace`; fixed across math styles.
     * Null keeps plain TeX/XeTeX's 0.5pt value. The OpenType MATH `SpaceAfterScript`
     * constant remains available to non-TeX dialects, but is not XeTeX's default.
     */
    val scriptSpacePx: Float? = null,
    /** Plain-TeX `\delimiterfactor`; 901 means roughly 90.1% of the axis-symmetric span. */
    val delimiterFactor: Int = 901,
    /** Formula-scoped `\delimitershortfall` in pixels; null keeps the plain-TeX 5pt/10pt ratio. */
    val delimiterShortfallPx: Float? = null,
    /** BCP-47 locale forwarded only to host-owned upright text atoms. */
    val textLocale: String? = null,
    /** TeX `\arraycolsep` for each side of a matrix/array cell; null is 0.5em. */
    val arrayColumnSeparationPx: Float? = null,
    /** LaTeX `\fboxsep`; null is the standard 3pt converted to CSS pixels. */
    val fboxSeparationPx: Float? = null,
    /** LaTeX `\fboxrule`; null is the standard 0.4pt converted to CSS pixels. */
    val fboxRuleThicknessPx: Float? = null,
    /** LaTeX `\arrayrulewidth`; null is the standard 0.4pt converted to CSS pixels. */
    val arrayRuleThicknessPx: Float? = null,
    /** cancel.sty's default `\thinlines` width; null is LaTeX's standard 0.4pt. */
    val cancelLineThicknessPx: Float? = null,
    /** Completed display-row width used to right-align explicit amsmath equation tags. */
    val displayWidthPx: Float? = null,
    /** Whether a completed display equation may break at the engine's legal math breakpoints. */
    val softWrapDisplay: Boolean = false,
    /** Pixel length of cancel.sty's 1pt picture unit; null is 96/72.27. */
    val cancelPicturePointPx: Float? = null,
) {
    init {
        require(fontSizePx.isFinite() && fontSizePx > 0f) { "math font size must be finite and positive" }
        require(nullDelimiterSpacePx == null || nullDelimiterSpacePx.isFinite() && nullDelimiterSpacePx >= 0f) {
            "null delimiter space must be finite and non-negative"
        }
        require(scriptSpacePx == null || scriptSpacePx.isFinite() && scriptSpacePx >= 0f) {
            "script space must be finite and non-negative"
        }
        require(delimiterFactor > 0) { "delimiter factor must be positive" }
        require(delimiterShortfallPx == null || delimiterShortfallPx.isFinite() && delimiterShortfallPx >= 0f) {
            "delimiter shortfall must be finite and non-negative"
        }
        require(arrayColumnSeparationPx == null || arrayColumnSeparationPx.isFinite() && arrayColumnSeparationPx >= 0f) {
            "array column separation must be finite and non-negative"
        }
        require(fboxSeparationPx == null || fboxSeparationPx.isFinite() && fboxSeparationPx >= 0f) {
            "fbox separation must be finite and non-negative"
        }
        require(fboxRuleThicknessPx == null || fboxRuleThicknessPx.isFinite() && fboxRuleThicknessPx >= 0f) {
            "fbox rule thickness must be finite and non-negative"
        }
        require(arrayRuleThicknessPx == null || arrayRuleThicknessPx.isFinite() && arrayRuleThicknessPx >= 0f) {
            "array rule thickness must be finite and non-negative"
        }
        require(cancelLineThicknessPx == null || cancelLineThicknessPx.isFinite() && cancelLineThicknessPx >= 0f) {
            "cancel line thickness must be finite and non-negative"
        }
        require(displayWidthPx == null || displayWidthPx.isFinite() && displayWidthPx > 0f) {
            "display width must be finite and positive"
        }
        require(cancelPicturePointPx == null || cancelPicturePointPx.isFinite() && cancelPicturePointPx > 0f) {
            "cancel picture point size must be finite and positive"
        }
    }
}

/**
 * Resolves unset (`null`) fixed point-sized LaTeX defaults (`\fboxsep`, `\fboxrule`,
 * `\arrayrulewidth`, and `cancel.sty` stroke/unit lengths) from 96dpi CSS pixels by
 * [densityScale], preserving any explicit per-option pixel overrides.
 */
fun MathLayoutOptions.withDensityScaledLatexDimensions(densityScale: Float): MathLayoutOptions {
    require(densityScale.isFinite() && densityScale > 0f) { "densityScale must be finite and positive" }
    val pointPx = TEX_POINT_TO_PX * densityScale
    return copy(
        fboxSeparationPx = fboxSeparationPx ?: (DEFAULT_FBOX_SEPARATION_PT * pointPx),
        fboxRuleThicknessPx = fboxRuleThicknessPx ?: (DEFAULT_FBOX_RULE_THICKNESS_PT * pointPx),
        arrayRuleThicknessPx = arrayRuleThicknessPx ?: (DEFAULT_ARRAY_RULE_THICKNESS_PT * pointPx),
        cancelLineThicknessPx = cancelLineThicknessPx ?: (DEFAULT_CANCEL_LINE_THICKNESS_PT * pointPx),
        cancelPicturePointPx = cancelPicturePointPx ?: pointPx,
    )
}

class MathPreparedFormula internal constructor(
    val parseResult: MathParseResult,
    internal val resourceLimits: MathResourceLimits,
) {
    val source: String get() = parseResult.source
    val diagnostics: List<MathDiagnostic> get() = parseResult.diagnostics
}

/** Parse-once production pipeline; analysis callers may still use [MathLayoutEngine.layout]. */
interface MathFormulaProductionPipeline {
    fun prepare(source: String): MathPreparedFormula

    fun layout(
        prepared: MathPreparedFormula,
        options: MathLayoutOptions = MathLayoutOptions(),
    ): MathLayoutResult
}

class MathLayoutEngine(
    internal val glyphSource: MathFontFace,
    private val parser: MathFormulaParser = MathParser(),
    internal val textRunProvider: MathTextRunProvider? = null,
    val resourceLimits: MathResourceLimits = MathResourceLimits.Default,
) : MathFormulaProductionPipeline {
    override fun prepare(source: String): MathPreparedFormula {
        if (source.length > resourceLimits.maximumSourceLength) {
            return MathPreparedFormula(
                parseResult = MathParseResult(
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
                ),
                resourceLimits = resourceLimits,
            )
        }
        val parsed = parser.parse(source, resourceLimits)
        val resourceDiagnostic = inspectMathAstResources(parsed.root, resourceLimits)
        return MathPreparedFormula(
            parseResult = if (resourceDiagnostic == null) {
                parsed
            } else {
                parsed.copy(
                    root = MathList(emptyList(), SourceRange.Empty),
                    diagnostics = (parsed.diagnostics + resourceDiagnostic).distinct(),
                )
            },
            resourceLimits = resourceLimits,
        )
    }

    fun layout(source: String, options: MathLayoutOptions = MathLayoutOptions()): MathLayoutResult =
        layout(prepare(source), options)

    override fun layout(
        prepared: MathPreparedFormula,
        options: MathLayoutOptions,
    ): MathLayoutResult {
        // A prepared formula is bounded. Reparse on deliberate cross-engine reuse rather
        // than allowing a wider preparation budget to bypass this engine's token limits.
        val bounded = if (prepared.resourceLimits == resourceLimits) prepared else prepare(prepared.source)
        return MathLayoutPass(glyphSource, textRunProvider, resourceLimits)
            .layout(bounded.parseResult, options)
    }
}
