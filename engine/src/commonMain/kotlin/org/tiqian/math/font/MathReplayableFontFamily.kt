package org.tiqian.math.font

import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontFallbackReason
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import kotlin.math.abs

/**
 * A view of a platform's loaded MATH faces bound to one requested weight. The platform owns
 * the faces and their lifetime. Keep [faces] in declaration order and unchanged across views.
 */
abstract class MathReplayableFontFamily<F : MathReplayableFontFace> protected constructor(
    protected val faces: Map<MathFaceId, F>,
    final override val requestedWeight: MathFontWeight,
) : MathReplayableFontFace {
    init {
        require(faces.isNotEmpty()) { "a math family needs at least one loaded face" }
        require(faces.all { (id, face) -> id == face.faceId }) { "face ids must match the replay catalog" }
        val fontClass = faces.values.first().fontClass
        require(faces.values.all { it.fontClass == fontClass }) {
            "font fallback cannot silently cross Serif/SansSerif class"
        }
    }

    // Stable sort preserves the declared fallback order among equally close faces.
    private val ordered = faces.values.sortedBy { abs(it.resolvedWeight.cssWeight - requestedWeight.cssWeight) }
    private val primary = ordered.first()

    final override val mathFont get() = primary.mathFont
    final override val faceId get() = primary.faceId
    final override val fontClass get() = primary.fontClass
    final override val resolvedWeight get() = primary.resolvedWeight

    abstract override fun selectWeight(weight: MathFontWeight): MathReplayableFontFace

    final override fun mathFontFor(faceId: MathFaceId) = faces.getValue(faceId).mathFont
    final override fun mathFontForOrNull(faceId: MathFaceId) = faces[faceId]?.mathFont

    final override fun resolveSymbol(request: MathSymbolGlyphRequest, fontSizePx: Float): ResolvedMathSymbol =
        firstAccepted(
            resolve = { it.resolveSymbol(request, fontSizePx) },
            accept = { _, symbol -> !symbol.run.missingGlyph },
            finish = { face, symbol -> symbol.withFaceDecision(reason(face)) },
        )

    final override fun resolveSymbolWithRequiredGlyph(
        request: MathSymbolGlyphRequest,
        requiredScalar: Int,
        fontSizePx: Float,
    ): ResolvedMathSymbolWithRequiredGlyph = firstAccepted(
        resolve = { it.resolveSymbolWithRequiredGlyph(request, requiredScalar, fontSizePx) },
        accept = { _, resolved ->
            resolved.symbol.supported && !resolved.symbol.run.missingGlyph &&
                resolved.owningFaceId != null && resolved.requiredGlyphId != null
        },
        finish = { face, resolved ->
            val symbol = resolved.symbol.withFaceDecision(reason(face))
            if (symbol === resolved.symbol) resolved else resolved.copy(symbol = symbol)
        },
    )

    final override fun resolveSymbols(
        requests: List<MathSymbolGlyphRequest>,
        fontSizePx: Float,
    ): ResolvedMathSymbolRun = firstAccepted(
        resolve = { it.resolveSymbols(requests, fontSizePx) },
        accept = { _, symbols -> !symbols.run.missingGlyph },
        finish = { face, symbols ->
            val run = symbols.run.withFaceDecision(reason(face))
            if (run === symbols.run) symbols else symbols.copy(run = run)
        },
    )

    final override fun resolveOperator(request: MathOperatorGlyphRequest, fontSizePx: Float): ResolvedMathOperator =
        firstAccepted(
            resolve = { it.resolveOperator(request, fontSizePx) },
            accept = { face, resolved -> acceptsOperator(face, resolved, request, fontSizePx) },
            finish = { face, resolved ->
                val reason = if (face.resolvedWeight == requestedWeight) MathFontFallbackReason.RequestedFace
                    else MathFontFallbackReason.MissingMathConstructionInRequestedWeight
                val run = resolved.run.withFaceDecision(reason)
                if (run === resolved.run) resolved else resolved.copy(run = run)
            },
        )

    /** A backend may need additional construction evidence before accepting a display operator. */
    protected open fun acceptsOperator(
        face: F,
        resolved: ResolvedMathOperator,
        request: MathOperatorGlyphRequest,
        fontSizePx: Float,
    ): Boolean = !resolved.run.missingGlyph

    final override fun shape(
        text: String,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredMathRun = firstAccepted(
        resolve = { it.shape(text, fontSizePx, style, sourceRange) },
        accept = { _, run -> !run.missingGlyph },
        finish = { face, run -> run.withFaceDecision(reason(face)) },
    )

    final override fun shapeConstructionBase(
        text: String, fontSizePx: Float, sourceRange: SourceRange,
    ): MeasuredMathRun = firstAccepted(
        resolve = { it.shapeConstructionBase(text, fontSizePx, sourceRange) },
        accept = { _, run -> !run.missingGlyph },
        finish = { face, run -> run.withFaceDecision(reason(face)) },
    )

    final override fun shapeOutlineConstructionBase(
        text: String, fontSizePx: Float, sourceRange: SourceRange,
    ): MeasuredOutlineConstructionRun = firstAccepted(
        resolve = { it.shapeOutlineConstructionBase(text, fontSizePx, sourceRange) },
        accept = { _, construction -> !construction.run.missingGlyph },
        finish = { face, construction -> construction.withFaceDecision(reason(face)) },
    )

    final override fun shapeOutlineConstructionBaseCandidates(
        text: String,
        fontSizePx: Float,
        sourceRange: SourceRange,
    ): List<MeasuredOutlineConstructionRun> = ordered.mapIndexed { index, face ->
        face.shapeOutlineConstructionBase(text, fontSizePx, sourceRange).withFaceDecision(
            if (index == 0) reason(face) else MathFontFallbackReason.MissingMathConstructionInRequestedWeight,
        )
    }

    final override fun measureGlyph(
        glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
    ) = primary.measureGlyph(glyphId, fontSizePx, style, sourceRange).withFaceDecision(reason(primary))

    final override fun measureGlyphForFace(
        faceId: MathFaceId, glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
    ) = faces.getValue(faceId).let { face ->
        face.measureGlyph(glyphId, fontSizePx, style, sourceRange).withFaceDecision(reason(face))
    }

    final override fun measureGlyphOutlineBounds(
        glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
    ) = primary.measureGlyphOutlineBounds(glyphId, fontSizePx, style, sourceRange).withFaceDecision(reason(primary))

    final override fun measureGlyphOutlineBoundsForFace(
        faceId: MathFaceId, glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
    ) = faces.getValue(faceId).let { face ->
        face.measureGlyphOutlineBounds(glyphId, fontSizePx, style, sourceRange).withFaceDecision(reason(face))
    }

    final override fun measureOutlineConstructionGlyph(
        glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
    ) = primary.measureOutlineConstructionGlyph(glyphId, fontSizePx, style, sourceRange)
        .withFaceDecision(reason(primary))

    final override fun measureOutlineConstructionGlyphForFace(
        faceId: MathFaceId, glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
    ) = faces.getValue(faceId).let { face ->
        face.measureOutlineConstructionGlyph(glyphId, fontSizePx, style, sourceRange).withFaceDecision(reason(face))
    }

    /** Keep the primary result for diagnostics when no face satisfies the complete request. */
    private inline fun <T> firstAccepted(
        resolve: (F) -> T,
        accept: (F, T) -> Boolean,
        finish: (F, T) -> T,
    ): T {
        val first = resolve(primary)
        if (!accept(primary, first)) {
            for (index in 1 until ordered.size) {
                val face = ordered[index]
                val result = resolve(face)
                if (accept(face, result)) return finish(face, result)
            }
        }
        return finish(primary, first)
    }

    private fun reason(face: F): MathFontFallbackReason = when {
        face.resolvedWeight == requestedWeight -> MathFontFallbackReason.RequestedFace
        primary.resolvedWeight == requestedWeight -> MathFontFallbackReason.MissingGlyphInRequestedWeight
        else -> MathFontFallbackReason.RequestedWeightUnavailable
    }

    private fun MeasuredMathRun.withFaceDecision(reason: MathFontFallbackReason): MeasuredMathRun {
        if (glyphs.all { it.requestedWeight == requestedWeight && it.fallbackReason == reason }) return this
        return copy(glyphs = glyphs.map { it.copy(requestedWeight = requestedWeight, fallbackReason = reason) })
    }

    private fun ResolvedMathSymbol.withFaceDecision(reason: MathFontFallbackReason): ResolvedMathSymbol {
        val tagged = run.withFaceDecision(reason)
        return if (tagged === run) this else copy(run = tagged)
    }

    private fun MeasuredOutlineConstructionRun.withFaceDecision(
        reason: MathFontFallbackReason,
    ): MeasuredOutlineConstructionRun {
        val tagged = run.withFaceDecision(reason)
        return if (tagged === run) this else copy(run = tagged)
    }
}
