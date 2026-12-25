package org.tiqian.math.font

import org.tiqian.math.core.MathAlphabet
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFamily
import org.tiqian.math.core.MathFontClass
import org.tiqian.math.core.MathFontFallbackReason
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathHostTextFaceDecision
import org.tiqian.math.core.MathLargeOperatorIdentity
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.MathSymbolIdentity
import org.tiqian.math.core.SourceRange

data class MeasuredMathGlyph(
    val glyphId: UShort,
    val x: Float,
    val advance: Float,
    /** Glyph-local ink before applying the shaping offsets [x] and [baselineOffsetPx]. */
    val inkBounds: MathRect,
    /** UTF-16 cluster offset in the exact backend string passed to the shaper. */
    val textCluster: Int = 0,
    /** Backend shaping offset from the noad baseline; down is positive. */
    val baselineOffsetPx: Float = 0f,
    val faceId: MathFaceId = MathFaceId.LegacySingleFace,
    val fontClass: MathFontClass? = MathFontClass.Serif,
    val requestedWeight: MathFontWeight = MathFontWeight.Regular,
    val resolvedWeight: MathFontWeight = MathFontWeight.Regular,
    /** Present only for MATH-family glyph selection. */
    val fallbackReason: MathFontFallbackReason? = MathFontFallbackReason.RequestedFace,
    /** Present only for host-owned upright text atoms. */
    val hostTextDecision: MathHostTextFaceDecision? = null,
)

data class MeasuredMathRun(
    val glyphs: List<MeasuredMathGlyph>,
    val width: Float,
    val ascent: Float,
    val descent: Float,
    val missingGlyph: Boolean,
    val boundsSource: MathGlyphBoundsSource = MathGlyphBoundsSource.FontReported,
)

/** Local glyph coordinates for the radical's built-in top horizontal stroke. */
data class MathConstructionTopStroke(
    val topPx: Float,
    val bottomPx: Float,
    val rightPx: Float,
) {
    init {
        require(bottomPx >= topPx)
    }
}

sealed interface MathConstructionOutlineEvidence {
    data class Available(
        val topStroke: MathConstructionTopStroke,
        val source: String = "GlyphOutlineCrossSection",
    ) : MathConstructionOutlineEvidence

    data class Unavailable(
        val reason: MathConstructionOutlineUnavailableReason,
    ) : MathConstructionOutlineEvidence
}

enum class MathConstructionOutlineUnavailableReason {
    AdapterDoesNotProvideOutlineEvidence,
    GlyphOutlineUnavailable,
    TopStrokeUnavailable,
    ExpectedSingleGlyphRun,
}

/** Logical shaping result and orthogonal outline evidence are deliberately independent. */
data class MeasuredOutlineConstructionRun(
    val run: MeasuredMathRun,
    val evidence: MathConstructionOutlineEvidence,
    /** General path replay capability, independent from the radical-only top-stroke anchor. */
    val outlineCapability: MathConstructionOutlineCapability = when (evidence) {
        is MathConstructionOutlineEvidence.Available -> MathConstructionOutlineCapability.Replayable
        is MathConstructionOutlineEvidence.Unavailable ->
            MathConstructionOutlineCapability.Unavailable(evidence.reason)
        // is MathConstructionOutlineEvidence.MathConstructionTopStroke -> TODO()
    },
)

sealed interface MathConstructionOutlineCapability {
    data object Replayable : MathConstructionOutlineCapability
    data class Unavailable(val reason: MathConstructionOutlineUnavailableReason) :
        MathConstructionOutlineCapability
}

enum class MathGlyphBoundsSource {
    FontReported,
    Outline,
}

/** Semantic request. No Unicode Mathematical Alphanumeric glyph scalar is stored in the AST. */
data class MathSymbolGlyphRequest(
    val identity: MathSymbolIdentity,
    val family: MathFamily,
    val alphabet: MathAlphabet,
    val style: MathStyle,
    val sourceRange: SourceRange,
)

/** Backend scalar chosen from TeX symbol identity/family/alphabet semantics. */
data class MathBackendScalarSelection(
    val scalar: Int,
    val supported: Boolean,
)

/** Shared semantic resolver used by every platform font adapter. */
fun MathSymbolGlyphRequest.resolveBackendScalar(): MathBackendScalarSelection {
    if (alphabet == MathAlphabet.MathNormal) {
        val scalar = if (family == MathFamily.Letters) {
            org.tiqian.math.core.encodeMathAlphabetScalar(identity.baseScalar, MathAlphabet.Italic)
                ?: identity.baseScalar
        } else {
            identity.baseScalar
        }
        return MathBackendScalarSelection(scalar, supported = true)
    }
    if (alphabet == MathAlphabet.Roman) {
        return MathBackendScalarSelection(identity.baseScalar, supported = true)
    }
    val scalar = org.tiqian.math.core.encodeMathAlphabetScalar(identity.baseScalar, alphabet)
        ?: return MathBackendScalarSelection(identity.baseScalar, supported = false)
    return MathBackendScalarSelection(scalar, supported = true)
}

/** Auditable result of resolving one semantic math symbol against one formula-wide face. */
data class ResolvedMathSymbol(
    val run: MeasuredMathRun,
    val backendScalar: Int,
    val supported: Boolean,
)

/**
 * One-face resolution for a symbol plus a companion glyph required to complete the same atom.
 * The companion may be an overlay, but it can never be taken from a different MATH face.
 */
data class ResolvedMathSymbolWithRequiredGlyph(
    val symbol: ResolvedMathSymbol,
    val requiredScalar: Int,
    val requiredGlyphId: UShort?,
    val owningFaceId: MathFaceId?,
)

/** Semantic request for a TeX op noad in the fixed LargeSymbols family. */
data class MathOperatorGlyphRequest(
    val identity: MathLargeOperatorIdentity,
    val style: MathStyle,
    val sourceRange: SourceRange,
    val resourceLimits: MathResourceLimits,
)

/**
 * The style-shaped run is used for normal operators. [constructionBaseGlyphId] deliberately
 * bypassing `ssty` since MathVariants coverage is keyed by the base large-operator glyph.
 */
data class ResolvedMathOperator(
    val run: MeasuredMathRun,
    val backendScalar: Int,
    val constructionBaseGlyphId: UShort?,
)

/**
 * One shaping result for consecutive compatible Ord noads.
 */
data class ResolvedMathSymbolRun(
    val run: MeasuredMathRun,
    val backendScalars: List<Int>,
    val supported: List<Boolean>,
    val glyphSourceRanges: List<SourceRange>,
) {
    init {
        require(backendScalars.isNotEmpty())
        require(backendScalars.size == supported.size)
        require(run.glyphs.size == glyphSourceRanges.size)
    }
}
