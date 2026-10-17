package org.tiqian.math.compose

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathMode
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.layout.MathAuthorColorAdapter
import org.tiqian.math.layout.MathFormulaCapabilityEngine
import org.tiqian.math.layout.MathFormulaCapabilityResult
import org.tiqian.math.layout.MathFormulaStrictException
import org.tiqian.math.layout.MathLayoutOptions
import org.tiqian.math.layout.adaptAuthorColors

/** Test seam: injects layout corruption before the real production preflight and branch. */
@Composable
internal fun TiqianMathCapabilityBoundaryForTest(
    source: String,
    fontFace: MathReplayableFontFace,
    capabilityEngine: MathFormulaCapabilityEngine,
    strict: Boolean,
    modifier: Modifier = Modifier,
    fontSizePx: Float = 32f,
    mode: MathMode = MathMode.Inline,
    displayWidthPx: Float? = null,
    onMathLayout: (MathLayoutResult) -> Unit = {},
    fallback: @Composable (MathFormulaCapabilityResult.FallbackRequired) -> Unit,
) {
    val resolved = rememberResolvedFormulaCapability(
        source,
        mode,
        LocalTextStyle.current,
        fontSizePx,
        null,
        null,
        901,
        null,
        Color.Black,
        fontFace,
        null,
        null,
        capabilityEngine,
        displayWidthPx,
    )
    FormulaCapabilityContent(
        resolved,
        modifier,
        softWrap = true,
        onMathLayout,
        fallback = if (strict) null else fallback,
    )
}

@Composable
internal fun FormulaCapabilityContent(
    resolved: ResolvedFormulaCapability,
    modifier: Modifier,
    softWrap: Boolean,
    onMathLayout: (MathLayoutResult) -> Unit,
    fallback: (@Composable (MathFormulaCapabilityResult.FallbackRequired) -> Unit)?,
    displayScrollState: ScrollState? = null,
    displayHorizontalInsetPx: Float = 0f,
    displayEquationTagColor: Color = Color.Unspecified,
) {
    when (val capability = resolved.capability) {
        is MathFormulaCapabilityResult.Ready -> ReadyTiqianMath(
            capability.layoutResult,
            modifier,
            resolved.requestedLineHeightPx,
            resolved.color,
            displayEquationTagColor,
            softWrap,
            resolved.face,
            resolved.textRunProvider,
            onMathLayout,
            displayScrollState,
            displayHorizontalInsetPx,
            resolved.displayWidthPx,
            fallback,
        )
        is MathFormulaCapabilityResult.FallbackRequired -> {
            val errorPresentation = fallback ?: throw MathFormulaStrictException(capability)
            errorPresentation(capability)
        }
    }
}

@Composable
internal fun TiqianMathError(
    failure: MathFormulaCapabilityResult.FallbackRequired,
    modifier: Modifier,
    style: TextStyle,
    horizontalInsetPx: Float = 0f,
) {
    val label = failure.reasons.joinToString { it.category.name }
    val horizontalInset = with(LocalDensity.current) { horizontalInsetPx.toDp() }
    // OverlongErrorSourceElided: the diagnostic presentation is not source-faithful prose; a
    // pathological multi-10K-char source would otherwise stall the host text stack right after
    // the capability system declined it.
    val presentedSource = failure.source.ifEmpty { "∅" }.let { source ->
        if (source.length <= ErrorSourcePresentationLimit) {
            source
        } else {
            val cut = ErrorSourcePresentationLimit -
                if (source[ErrorSourcePresentationLimit - 1].isHighSurrogate()) 1 else 0
            source.take(cut) + "… [+${source.length - cut} chars]"
        }
    }
    BasicText(
        text = presentedSource,
        modifier = modifier
            .padding(horizontal = horizontalInset)
            .semantics {
                contentDescription = "Math formula error: $label"
            },
        style = style.copy(
            color = if (style.color != Color.Unspecified) style.color else Color.Red,
        ),
    )
}

/** AuthorColorAdaptation entry: rewrites Ready evidence once; measurement geometry is untouched. */
internal fun MathFormulaCapabilityResult.withAdaptedAuthorColors(
    adapter: MathAuthorColorAdapter?,
    backdrop: Color,
    formulaColor: Color,
): MathFormulaCapabilityResult {
    if (adapter == null || backdrop == Color.Unspecified) return this
    val ready = this as? MathFormulaCapabilityResult.Ready ?: return this
    return ready.copy(
        layoutResult = ready.layoutResult.adaptAuthorColors(
            adapter,
            backdropArgb = backdrop.toArgb(),
            formulaArgb = formulaColor.toArgb(),
        ),
    )
}

internal data class ResolvedFormulaCapability(
    val face: MathReplayableFontFace,
    val textRunProvider: MathTextRunProvider?,
    val capability: MathFormulaCapabilityResult,
    val requestedLineHeightPx: Float?,
    val resolvedFontSizePx: Float,
    val color: Color,
    val displayWidthPx: Float?,
)

/**
 * Breathing leading (per edge, in em) added to a formula's ink extent when it is embedded inline in
 * a host paragraph, so a superscript's ink top does not touch the line above without paying for the
 * math font's full line box on every formula-bearing line.
 */
internal const val InlineInkLeadingEm = 0.05f
private const val ErrorSourcePresentationLimit = 2000
private const val CssPixelsPerInch = 96f
private const val TeXPointsPerInch = 72.27f
private const val TeXPointAtDensityOne = CssPixelsPerInch / TeXPointsPerInch

internal data class ResolvedLatexAbsoluteDimensions(
    val cancelPicturePointPx: Float,
    val fboxSeparationPx: Float,
    val fboxRuleThicknessPx: Float,
    val arrayRuleThicknessPx: Float,
    val cancelLineThicknessPx: Float,
)

internal fun Density.resolveLatexAbsoluteDimensions(): ResolvedLatexAbsoluteDimensions {
    val pointPx = TeXPointAtDensityOne.dp.toPx()
    return ResolvedLatexAbsoluteDimensions(
        cancelPicturePointPx = pointPx,
        fboxSeparationPx = 3f * pointPx,
        fboxRuleThicknessPx = 0.4f * pointPx,
        arrayRuleThicknessPx = 0.4f * pointPx,
        cancelLineThicknessPx = 0.4f * pointPx,
    )
}

internal fun MathLayoutOptions.withLatexAbsoluteDimensions(
    dimensions: ResolvedLatexAbsoluteDimensions,
) = copy(
    fboxSeparationPx = dimensions.fboxSeparationPx,
    fboxRuleThicknessPx = dimensions.fboxRuleThicknessPx,
    arrayRuleThicknessPx = dimensions.arrayRuleThicknessPx,
    cancelLineThicknessPx = dimensions.cancelLineThicknessPx,
    cancelPicturePointPx = dimensions.cancelPicturePointPx,
)

@Composable
internal fun rememberResolvedFormulaCapability(
    source: String,
    mode: MathMode,
    style: TextStyle,
    fontSizePx: Float?,
    nullDelimiterSpacePx: Float?,
    scriptSpacePx: Float?,
    delimiterFactor: Int,
    delimiterShortfallPx: Float?,
    color: Color,
    fontFace: MathReplayableFontFace?,
    textRunProvider: MathTextRunProvider?,
    textLocale: String?,
    capabilityEngineOverride: MathFormulaCapabilityEngine? = null,
    displayWidthPx: Float? = null,
    softWrapDisplay: Boolean = false,
    authorColorAdapter: MathAuthorColorAdapter? = null,
    authorColorBackdrop: Color = Color.Unspecified,
): ResolvedFormulaCapability {
    val density = LocalDensity.current
    val resolvedFontSizePx = fontSizePx ?: with(density) {
        (if (style.fontSize.isSpecified) style.fontSize else DefaultMathFontSize).toPx()
    }
    val requestedLineHeightPx = if (style.lineHeight.isSpecified) {
        with(density) { style.lineHeight.toPx() }
    } else {
        null
    }
    // Resolve fbox, array-rule, and cancel lengths once at the Compose boundary. Layout and replay
    // thereafter operate only in physical pixels, independently of TextStyle fontScale.
    val absoluteDimensions = density.resolveLatexAbsoluteDimensions()
    val composeTextRunProvider = rememberComposeMathTextRunProvider(style, density)
    val resolvedTextRunProvider = textRunProvider ?: composeTextRunProvider
    val resolvedColor = when {
        color != Color.Unspecified -> color
        style.color != Color.Unspecified -> style.color
        else -> Color.Black
    }
    val defaultFace = if (fontFace == null) rememberPlatformLeteMathFontFace() else null
    val familyFace = fontFace ?: checkNotNull(defaultFace)
    val requestedWeight = MathFontWeight.nearest(style.fontWeight?.weight ?: MathFontWeight.Regular.cssWeight)
    val resolvedFace = remember(familyFace, requestedWeight) {
        familyFace.selectWeight(requestedWeight) as? MathReplayableFontFace
            ?: error("Selected math weight is not Compose-replayable")
    }
    val defaultCapabilityEngine = remember(resolvedFace, resolvedTextRunProvider) {
        platformFormulaCapabilityEngine(resolvedFace, resolvedTextRunProvider)
    }
    val capabilityEngine = capabilityEngineOverride ?: defaultCapabilityEngine
    val capability = remember(
        source,
        mode,
        resolvedFontSizePx,
        nullDelimiterSpacePx,
        scriptSpacePx,
        delimiterFactor,
        delimiterShortfallPx,
        absoluteDimensions,
        textLocale,
        displayWidthPx,
        softWrapDisplay,
        capabilityEngine,
    ) {
        tiqianMathTraceSection("TiqianMath.evaluate") {
            capabilityEngine.evaluate(
                source,
                MathLayoutOptions(
                    mode = mode,
                    fontSizePx = resolvedFontSizePx,
                    nullDelimiterSpacePx = nullDelimiterSpacePx,
                    scriptSpacePx = scriptSpacePx,
                    delimiterFactor = delimiterFactor,
                    delimiterShortfallPx = delimiterShortfallPx,
                    textLocale = textLocale,
                    displayWidthPx = displayWidthPx,
                    softWrapDisplay = softWrapDisplay,
                ).withLatexAbsoluteDimensions(absoluteDimensions),
            )
        }
    }
    val adaptedCapability = remember(capability, authorColorAdapter, authorColorBackdrop, resolvedColor) {
        capability.withAdaptedAuthorColors(authorColorAdapter, authorColorBackdrop, resolvedColor)
    }
    return ResolvedFormulaCapability(
        resolvedFace,
        resolvedTextRunProvider,
        adaptedCapability,
        requestedLineHeightPx,
        resolvedFontSizePx,
        resolvedColor,
        displayWidthPx,
    )
}
