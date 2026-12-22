package org.tiqian.math.compose

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.tiqian.math.core.MathFontFamilySpec
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathMode
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.layout.DefaultInlineInkLeadingEm
import org.tiqian.math.layout.MathAuthorColorAdapter
import org.tiqian.math.layout.MathFormulaCapabilityResult
import org.tiqian.math.layout.MathRenderPlan

/** Loads Tiqian's platform-native product-default Lete face and owns its native lifetime. */
@Composable
fun rememberLeteMathFontFace(): MathReplayableFontFace = rememberPlatformLeteMathFontFace()

/** Loads one font family prebaked from the host's `tiqianMathFonts` Gradle declaration. */
@Composable
fun rememberPackagedMathFontFamily(familyId: String): MathReplayableFontFace =
    rememberPlatformPackagedMathFontFamily(familyId)

/** Loads one host-provided OpenType MATH font and keeps measurement and drawing on the same face. */
@Composable
fun rememberMathFontFace(fontBytes: ByteArray): MathReplayableFontFace =
    rememberPlatformMathFontFace(fontBytes)

/** Loads a class-safe, weighted OpenType MATH family whose selected face ids survive into replay. */
@Composable
fun rememberMathFontFamily(spec: MathFontFamilySpec): MathReplayableFontFace =
    rememberPlatformMathFontFamily(spec)

/** Creates a replayable formula preparer from already-loaded resources. */
fun createTiqianMathFormulaPreparer(
    fontFace: MathReplayableFontFace,
    textRunProvider: MathTextRunProvider? = null,
): TiqianMathFormulaPreparer = TiqianMathFormulaPreparer(fontFace, textRunProvider)

/** Stable measured presentation shared by an embedding paragraph and the math canvas. */
class TiqianMathFormula internal constructor(
    internal val resolved: ResolvedFormulaCapability,
) {
    val layoutResult: MathLayoutResult?
        get() = (resolved.capability as? MathFormulaCapabilityResult.Ready)?.layoutResult

    val failure: MathFormulaCapabilityResult.FallbackRequired?
        get() = resolved.capability as? MathFormulaCapabilityResult.FallbackRequired

    /**
     * Exact canvas geometry for the whole formula or one engine-owned inline fragment, embedded in
     * a host paragraph. The host owns line height, so this reports the formula's true ink extent
     * plus a small breathing [DefaultInlineInkLeadingEm] leading — NOT the math font's full line box.
     * Reporting the font box here propped up every host line that carried a formula even when its
     * ink (e.g. a plain polynomial) fit the body line; see the standalone [ReadyTiqianMath] path,
     * which still fills its own requested line height.
     */
    fun presentationMetrics(fragmentIndex: Int? = null): TiqianMathPresentationMetrics? {
        val result = layoutResult ?: return null
        val leadingPx = DefaultInlineInkLeadingEm * resolved.resolvedFontSizePx
        val plan = if (fragmentIndex == null) {
            MathRenderPlan.unbrokenInkTight(result, leadingPx)
        } else {
            MathRenderPlan.fragmentInkTight(result, fragmentIndex, leadingPx)
        }
        return TiqianMathPresentationMetrics(plan.width, plan.height, plan.firstBaseline)
    }

    /** Presentation metrics for a contiguous fragment group drawn as one inline unit. */
    fun presentationMetrics(fragmentIndices: IntRange): TiqianMathPresentationMetrics? {
        val result = layoutResult ?: return null
        val leadingPx = DefaultInlineInkLeadingEm * resolved.resolvedFontSizePx
        val plan = MathRenderPlan.fragmentRangeInkTight(result, fragmentIndices, leadingPx)
        return TiqianMathPresentationMetrics(plan.width, plan.height, plan.firstBaseline)
    }

    /** Logical inline advance; ink may overhang it. The matching canvas replays without clipping. */
    fun logicalFragmentMetrics(fragmentIndices: IntRange): TiqianMathPresentationMetrics? {
        val result = layoutResult ?: return null
        val plan = MathRenderPlan.fragmentRangeLogical(result, fragmentIndices,
            DefaultInlineInkLeadingEm * resolved.resolvedFontSizePx)
        return TiqianMathPresentationMetrics(plan.width, plan.height, plan.firstBaseline)
    }
}

data class TiqianMathPresentationMetrics(
    val widthPx: Float,
    val heightPx: Float,
    val baselineFromTopPx: Float,
)

/**
 * Measures and preflights a formula once for hosts that need its fragments in their own paragraph
 * layout. Passing the returned object to [TiqianMathFormulaCanvas] replays that exact result.
 */
@Composable
fun rememberTiqianMathFormula(
    source: String,
    mode: MathMode = MathMode.Inline,
    style: TextStyle = LocalTextStyle.current,
    fontSizePx: Float? = null,
    nullDelimiterSpacePx: Float? = null,
    scriptSpacePx: Float? = null,
    delimiterFactor: Int = 901,
    delimiterShortfallPx: Float? = null,
    color: Color = Color.Unspecified,
    fontFace: MathReplayableFontFace? = null,
    textRunProvider: MathTextRunProvider? = null,
    textLocale: String? = null,
    /** Required by explicit equation tags when measuring outside a constrained Compose layout. */
    displayWidthPx: Float? = null,
    softWrapDisplay: Boolean = false,
    authorColorAdapter: MathAuthorColorAdapter? = null,
    /** Effective page color behind the formula; required for author color adaptation. */
    authorColorBackdrop: Color = Color.Unspecified,
): TiqianMathFormula = TiqianMathFormula(
    rememberResolvedFormulaCapability(
        source = source,
        mode = mode,
        style = style,
        fontSizePx = fontSizePx,
        nullDelimiterSpacePx = nullDelimiterSpacePx,
        scriptSpacePx = scriptSpacePx,
        delimiterFactor = delimiterFactor,
        delimiterShortfallPx = delimiterShortfallPx,
        color = color,
        fontFace = fontFace,
        textRunProvider = textRunProvider,
        textLocale = textLocale,
        displayWidthPx = displayWidthPx,
        softWrapDisplay = softWrapDisplay,
        authorColorAdapter = authorColorAdapter,
        authorColorBackdrop = authorColorBackdrop,
    ),
)

/** Replays the whole formula or one premeasured fragment without reparsing or reclassification. */
@Composable
fun TiqianMathFormulaCanvas(
    formula: TiqianMathFormula,
    modifier: Modifier = Modifier,
    fragmentIndex: Int? = null,
) {
    val result = formula.layoutResult ?: return
    // Draw with the same ink-tight geometry presentationMetrics measured, so host embedding keeps
    // measure and paint identical.
    val leadingPx = DefaultInlineInkLeadingEm * formula.resolved.resolvedFontSizePx
    val plan = if (fragmentIndex == null) {
        MathRenderPlan.unbrokenInkTight(result, leadingPx)
    } else {
        MathRenderPlan.fragmentInkTight(result, fragmentIndex, leadingPx)
    }
    FixedTiqianMathPlan(
        plan = plan,
        modifier = modifier,
        color = formula.resolved.color,
        face = formula.resolved.face,
        textRunProvider = formula.resolved.textRunProvider,
    )
}

/** Replays a contiguous group of premeasured fragments as one inline unit. */
@Composable
fun TiqianMathFormulaCanvas(
    formula: TiqianMathFormula,
    fragmentIndices: IntRange,
    modifier: Modifier = Modifier,
) {
    val result = formula.layoutResult ?: return
    val leadingPx = DefaultInlineInkLeadingEm * formula.resolved.resolvedFontSizePx
    FixedTiqianMathPlan(
        plan = MathRenderPlan.fragmentRangeInkTight(result, fragmentIndices, leadingPx),
        modifier = modifier,
        color = formula.resolved.color,
        face = formula.resolved.face,
        textRunProvider = formula.resolved.textRunProvider,
    )
}

/** Replays logical fragment metrics. Negative kerns and ink overhang keep their layout coordinates. */
@Composable
fun TiqianMathLogicalFragmentCanvas(
    formula: TiqianMathFormula,
    fragmentIndices: IntRange,
    modifier: Modifier = Modifier,
) {
    val result = formula.layoutResult ?: return
    FixedTiqianMathPlan(
        plan = MathRenderPlan.fragmentRangeLogical(result, fragmentIndices,
            DefaultInlineInkLeadingEm * formula.resolved.resolvedFontSizePx),
        modifier = modifier,
        color = formula.resolved.color,
        face = formula.resolved.face,
        textRunProvider = formula.resolved.textRunProvider,
    )
}

/**
 * Normal production entry point. Accepted formulas use Tiqian's platform renderer; unsupported or
 * malformed input uses Tiqian's visible diagnostic presentation instead of requiring a second
 * formula renderer from the host.
 */
@Composable
fun TiqianMath(
    source: String,
    modifier: Modifier = Modifier,
    mode: MathMode = MathMode.Inline,
    style: TextStyle = LocalTextStyle.current,
    /** Compatibility override; prefer [style].fontSize so density and fontScale are honored. */
    fontSizePx: Float? = null,
    /** Explicit TeX `\nulldelimiterspace` in layout pixels; null retains the engine policy. */
    nullDelimiterSpacePx: Float? = null,
    /** Explicit TeX `\scriptspace` in layout pixels; null retains the font MATH constant. */
    scriptSpacePx: Float? = null,
    /** TeX `\delimiterfactor` used by content-driven `\left ... \right`. */
    delimiterFactor: Int = 901,
    /** Explicit TeX `\delimitershortfall` in layout pixels; null retains the engine policy. */
    delimiterShortfallPx: Float? = null,
    color: Color = Color.Unspecified,
    softWrap: Boolean = true,
    fontFace: MathReplayableFontFace? = null,
    textRunProvider: MathTextRunProvider? = null,
    textLocale: String? = null,
    /** Observes or controls horizontal overflow for display formulas. */
    displayScrollState: ScrollState? = null,
    /** Content inset inside the display scroll viewport; useful when the host outsets that viewport. */
    displayHorizontalContentInset: Dp = 0.dp,
    /** Adapts author-declared TeX colors to the host theme; see [MathAuthorColorAdapter]. */
    authorColorAdapter: MathAuthorColorAdapter? = null,
    /** Effective page color behind the formula; required for author color adaptation. */
    authorColorBackdrop: Color = Color.Unspecified,
    /** Paints `\tag` equation labels; unspecified inherits the formula color. */
    displayEquationTagColor: Color = Color.Unspecified,
    onMathLayout: (MathLayoutResult) -> Unit = {},
    onMathError: (MathFormulaCapabilityResult.FallbackRequired) -> Unit = {},
) {
    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val displayInsetPx = if (mode == MathMode.Display && constraints.hasBoundedWidth) {
            with(density) { displayHorizontalContentInset.toPx() }
                .coerceIn(0f, constraints.maxWidth / 2f)
        } else {
            0f
        }
        val resolved = rememberResolvedFormulaCapability(
            source,
            mode,
            style,
            fontSizePx,
            nullDelimiterSpacePx,
            scriptSpacePx,
            delimiterFactor,
            delimiterShortfallPx,
            color,
            fontFace,
            textRunProvider,
            textLocale,
            displayWidthPx = constraints.takeIf { mode == MathMode.Display && it.hasBoundedWidth }
                ?.let { (it.maxWidth - displayInsetPx * 2f).coerceAtLeast(1f) },
            softWrapDisplay = softWrap,
            authorColorAdapter = authorColorAdapter,
            authorColorBackdrop = authorColorBackdrop,
        )
        FormulaCapabilityContent(
            resolved = resolved,
            modifier = Modifier,
            softWrap = softWrap,
            displayScrollState = displayScrollState,
            displayHorizontalInsetPx = displayInsetPx,
            displayEquationTagColor = displayEquationTagColor,
            onMathLayout = onMathLayout,
            fallback = { failure ->
                LaunchedEffect(failure) { onMathError(failure) }
                TiqianMathError(
                    failure = failure,
                    modifier = Modifier,
                    style = style,
                    horizontalInsetPx = displayInsetPx,
                )
            },
        )
    }
}

/** Strict dogfood/CI entry: capability failures are deterministic before measure or draw. */
@Composable
fun StrictTiqianMath(
    source: String,
    modifier: Modifier = Modifier,
    mode: MathMode = MathMode.Inline,
    style: TextStyle = LocalTextStyle.current,
    fontSizePx: Float? = null,
    color: Color = Color.Unspecified,
    softWrap: Boolean = true,
    fontFace: MathReplayableFontFace? = null,
    textRunProvider: MathTextRunProvider? = null,
    textLocale: String? = null,
    displayScrollState: ScrollState? = null,
    displayHorizontalContentInset: Dp = 0.dp,
    onMathLayout: (MathLayoutResult) -> Unit = {},
) {
    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val displayInsetPx = if (mode == MathMode.Display && constraints.hasBoundedWidth) {
            with(density) { displayHorizontalContentInset.toPx() }
                .coerceIn(0f, constraints.maxWidth / 2f)
        } else {
            0f
        }
        val resolved = rememberResolvedFormulaCapability(
            source,
            mode,
            style,
            fontSizePx,
            null,
            null,
            901,
            null,
            color,
            fontFace,
            textRunProvider,
            textLocale,
            displayWidthPx = constraints.takeIf { mode == MathMode.Display && it.hasBoundedWidth }
                ?.let { (it.maxWidth - displayInsetPx * 2f).coerceAtLeast(1f) },
            softWrapDisplay = softWrap,
        )
        FormulaCapabilityContent(
            resolved,
            Modifier,
            softWrap,
            onMathLayout,
            fallback = null,
            displayScrollState = displayScrollState,
            displayHorizontalInsetPx = displayInsetPx,
        )
    }
}

/**
 * Optional migration boundary. A host may temporarily own [fallback], but this is not required by
 * Tiqian's steady-state renderer contract.
 */
@Composable
fun TiqianMathOrFallback(
    source: String,
    modifier: Modifier = Modifier,
    mode: MathMode = MathMode.Inline,
    style: TextStyle = LocalTextStyle.current,
    fontSizePx: Float? = null,
    nullDelimiterSpacePx: Float? = null,
    scriptSpacePx: Float? = null,
    delimiterFactor: Int = 901,
    delimiterShortfallPx: Float? = null,
    color: Color = Color.Unspecified,
    softWrap: Boolean = true,
    fontFace: MathReplayableFontFace? = null,
    textRunProvider: MathTextRunProvider? = null,
    textLocale: String? = null,
    displayScrollState: ScrollState? = null,
    displayHorizontalContentInset: Dp = 0.dp,
    onMathLayout: (MathLayoutResult) -> Unit = {},
    fallback: @Composable (MathFormulaCapabilityResult.FallbackRequired) -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val displayInsetPx = if (mode == MathMode.Display && constraints.hasBoundedWidth) {
            with(density) { displayHorizontalContentInset.toPx() }
                .coerceIn(0f, constraints.maxWidth / 2f)
        } else {
            0f
        }
        val resolved = rememberResolvedFormulaCapability(
            source,
            mode,
            style,
            fontSizePx,
            nullDelimiterSpacePx,
            scriptSpacePx,
            delimiterFactor,
            delimiterShortfallPx,
            color,
            fontFace,
            textRunProvider,
            textLocale,
            displayWidthPx = constraints.takeIf { mode == MathMode.Display && it.hasBoundedWidth }
                ?.let { (it.maxWidth - displayInsetPx * 2f).coerceAtLeast(1f) },
            softWrapDisplay = softWrap,
        )
        FormulaCapabilityContent(
            resolved,
            Modifier,
            softWrap,
            onMathLayout,
            fallback,
            displayScrollState,
            displayInsetPx,
        )
    }
}


internal val DefaultMathFontSize = 24.sp
