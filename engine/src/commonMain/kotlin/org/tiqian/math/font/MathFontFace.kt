package org.tiqian.math.font

import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontClass
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.MathStyleLevel
import org.tiqian.math.core.SourceRange
import org.tiqian.math.core.unicodeScalarString
import org.tiqian.math.font.opentype.OpenTypeMathFont

/** OpenType 'ssty' alternates use the same level in cramped and uncramped styles. */
val MathStyle.openTypeScriptLevel: Int
    get() = when (level) {
        MathStyleLevel.Display, MathStyleLevel.Text -> 0
        MathStyleLevel.Script -> 1
        MathStyleLevel.ScriptScript -> 2
    }

/** Platform font adapter. Layout consumes only immutable, replayable evidence. */
interface MathFontFace {
    val mathFont: OpenTypeMathFont
    val faceId: MathFaceId get() = MathFaceId.LegacySingleFace
    val fontClass: MathFontClass get() = MathFontClass.Serif
    val requestedWeight: MathFontWeight get() = MathFontWeight.Regular
    val resolvedWeight: MathFontWeight get() = MathFontWeight.Regular

    /** Binds a family to the requested host weight; legacy single faces retain themselves. */
    fun selectWeight(weight: MathFontWeight): MathFontFace = this

    /** Returns the MATH table that owns [faceId], never one from an unrelated fallback face. */
    fun mathFontFor(faceId: MathFaceId): OpenTypeMathFont = if (faceId == this.faceId) {
        mathFont
    } else {
        error("Face $faceId does not belong to this math font source")
    }

    fun mathFontForOrNull(faceId: MathFaceId): OpenTypeMathFont? =
        if (faceId == this.faceId) mathFont else null

    /** Resolve a single noad in this face. Families may override this for whole-face fallback. */
    fun resolveSymbol(
        request: MathSymbolGlyphRequest,
        fontSizePx: Float,
    ): ResolvedMathSymbol {
        val selection = request.resolveBackendScalar()
        return ResolvedMathSymbol(
            run = shape(
                unicodeScalarString(selection.scalar),
                fontSizePx,
                request.style,
                request.sourceRange,
            ),
            backendScalar = selection.scalar,
            supported = selection.supported,
        )
    }

    /** Selects one face that owns both the base symbol and [requiredScalar]. */
    fun resolveSymbolWithRequiredGlyph(
        request: MathSymbolGlyphRequest,
        requiredScalar: Int,
        fontSizePx: Float,
    ): ResolvedMathSymbolWithRequiredGlyph {
        val symbol = resolveSymbol(request, fontSizePx)
        val glyphs = symbol.run.glyphs
        val owningFaceId = glyphs.firstOrNull()?.faceId?.takeIf { owner -> glyphs.all { it.faceId == owner } }
        return ResolvedMathSymbolWithRequiredGlyph(
            symbol = symbol,
            requiredScalar = requiredScalar,
            requiredGlyphId = owningFaceId?.let { mathFontForOrNull(it) }
                ?.glyphForScalar(requiredScalar, request.style.openTypeScriptLevel),
            owningFaceId = owningFaceId,
        )
    }

    /** The styled operator and the text-style construction base are distinct shaping requests. */
    fun resolveOperator(
        request: MathOperatorGlyphRequest,
        fontSizePx: Float,
    ): ResolvedMathOperator {
        val scalar = request.identity.baseScalar
        val text = unicodeScalarString(scalar)
        return ResolvedMathOperator(
            run = shape(text, fontSizePx, request.style, request.sourceRange),
            backendScalar = scalar,
            constructionBaseGlyphId = shapeConstructionBase(
                text,
                fontSizePx,
                request.sourceRange,
            ).glyphs.singleOrNull()?.glyphId,
        )
    }

    /** Resolve and shape a compatible Ord run in one backend shaping call. */
    fun resolveSymbols(
        requests: List<MathSymbolGlyphRequest>,
        fontSizePx: Float,
    ): ResolvedMathSymbolRun {
        require(requests.isNotEmpty()) { "a symbol run must not be empty" }
        val first = requests.first()
        require(requests.all { it.style == first.style }) { "one shaping run cannot mix math styles" }
        require(requests.all { it.family == first.family && it.alphabet == first.alphabet }) {
            "one shaping run cannot mix math families or alphabets"
        }

        val scalars = ArrayList<Int>(requests.size)
        val supported = ArrayList<Boolean>(requests.size)
        // Index the exact UTF-16 text sent to the backend. Both halves of a surrogate pair
        // belong to the same request, and shaping may reorder or repeat clusters.
        val rangesByOffset = ArrayList<SourceRange>(requests.size)
        val text = buildString(requests.size) {
            for (request in requests) {
                val selection = request.resolveBackendScalar()
                val symbol = unicodeScalarString(selection.scalar)
                append(symbol)
                scalars.add(selection.scalar)
                supported.add(selection.supported)
                repeat(symbol.length) { rangesByOffset.add(request.sourceRange) }
            }
        }
        val lastRange = rangesByOffset.last()
        val coveredRange = SourceRange(first.sourceRange.start, lastRange.endExclusive)
        val run = shape(text, fontSizePx, first.style, coveredRange)
        return ResolvedMathSymbolRun(
            run = run,
            backendScalars = scalars,
            supported = supported,
            glyphSourceRanges = run.glyphs.map { glyph ->
                // Preserve the adapters' last-request fallback for out-of-range clusters.
                rangesByOffset.getOrElse(glyph.textCluster) { lastRange }
            },
        )
    }

    fun shape(
        text: String,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredMathRun

    /** Text-mode shaping: current math style changes size, never the `ssty` math glyph feature. */
    fun shapeText(
        text: String,
        fontSizePx: Float,
        sourceRange: SourceRange,
    ): MeasuredMathRun = shape(text, fontSizePx, MathStyle.Text, sourceRange)

    fun measureGlyph(
        glyphId: UShort,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredMathRun

    /**
     * Measures one already-resolved glyph with replayable outline bounds when the adapter can
     * provide them. Logical advance remains the same as [measureGlyph].
     */
    fun measureGlyphOutlineBounds(
        glyphId: UShort,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredMathRun = measureGlyph(glyphId, fontSizePx, style, sourceRange)

    fun measureGlyphForFace(
        faceId: MathFaceId,
        glyphId: UShort,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredMathRun {
        require(faceId == this.faceId) { "Glyph $glyphId belongs to $faceId, not ${this.faceId}" }
        return measureGlyph(glyphId, fontSizePx, style, sourceRange)
    }

    fun measureGlyphOutlineBoundsForFace(
        faceId: MathFaceId,
        glyphId: UShort,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredMathRun {
        require(faceId == this.faceId) { "Glyph $glyphId belongs to $faceId, not ${this.faceId}" }
        return measureGlyphOutlineBounds(glyphId, fontSizePx, style, sourceRange)
    }

    /**
     * Returns logical measurement plus independent outline evidence for semantic construction
     * painting. Backends without replayable outlines retain [measureGlyph]'s measurement and
     * explicitly return [MathConstructionOutlineEvidence.Unavailable].
     */
    fun measureOutlineConstructionGlyph(
        glyphId: UShort,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredOutlineConstructionRun = MeasuredOutlineConstructionRun(
        run = measureGlyph(glyphId, fontSizePx, style, sourceRange),
        evidence = MathConstructionOutlineEvidence.Unavailable(
            MathConstructionOutlineUnavailableReason.AdapterDoesNotProvideOutlineEvidence,
        ),
    )

    fun measureOutlineConstructionGlyphForFace(
        faceId: MathFaceId,
        glyphId: UShort,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredOutlineConstructionRun {
        require(faceId == this.faceId) { "Construction glyph $glyphId belongs to $faceId" }
        return measureOutlineConstructionGlyph(glyphId, fontSizePx, style, sourceRange)
    }

    /**
     * Resolves the Unicode base glyph used as the key in MathVariants coverage.
     * This deliberately bypasses `ssty` while retaining the requested size.
     */
    fun shapeConstructionBase(
        text: String,
        fontSizePx: Float,
        sourceRange: SourceRange,
    ): MeasuredMathRun = shape(text, fontSizePx, MathStyle.Text, sourceRange)

    /** Outline-replay counterpart to [shapeConstructionBase]. */
    fun shapeOutlineConstructionBase(
        text: String,
        fontSizePx: Float,
        sourceRange: SourceRange,
    ): MeasuredOutlineConstructionRun = MeasuredOutlineConstructionRun(
        run = shapeConstructionBase(text, fontSizePx, sourceRange),
        evidence = MathConstructionOutlineEvidence.Unavailable(
            MathConstructionOutlineUnavailableReason.AdapterDoesNotProvideOutlineEvidence,
        ),
    )

    /** Ordered whole-face candidates. Layout may only select construction parts from one entry. */
    fun shapeOutlineConstructionBaseCandidates(
        text: String,
        fontSizePx: Float,
        sourceRange: SourceRange,
    ): List<MeasuredOutlineConstructionRun> =
        listOf(shapeOutlineConstructionBase(text, fontSizePx, sourceRange))
}

/** Math face whose platform module can preflight and replay every accepted placement. */
interface MathReplayableFontFace : MathFontFace {
    override fun selectWeight(weight: MathFontWeight): MathReplayableFontFace = this
}
