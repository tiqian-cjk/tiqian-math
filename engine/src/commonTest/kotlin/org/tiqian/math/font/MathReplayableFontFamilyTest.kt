package org.tiqian.math.font

import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontFallbackReason
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathLargeOperatorIdentity
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathResourceLimits
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.opentype.OpenTypeMathFont
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class MathReplayableFontFamilyTest {
    private val range = SourceRange(0, 1)

    @Test
    fun matchingWeightKeepsDeclarationOrderAndSkipsUnusedFacesAfterBinding() {
        val regular = ProbeFace("regular", MathFontWeight.Regular)
        val first = ProbeFace("bold-first", MathFontWeight.Bold)
        val second = ProbeFace("bold-second", MathFontWeight.Bold)
        val family = ProbeFamily(listOf(regular, first, second).associateBy { it.faceId }, MathFontWeight.Bold)
        val unusedWeightReads = regular.weightReads + second.weightReads

        repeat(50) {
            assertSame(first.run, family.shape("x", 20f, MathStyle.Text, range))
        }
        assertEquals(unusedWeightReads, regular.weightReads + second.weightReads)
        assertEquals(0, regular.shapeCalls + second.shapeCalls)

        val candidates = family.shapeOutlineConstructionBaseCandidates("(", 20f, range)
        assertEquals(listOf(first, second, regular).map { it.faceId }, candidates.map { it.run.glyphs.single().faceId })
        assertEquals(MathFontFallbackReason.RequestedFace, candidates.first().run.glyphs.single().fallbackReason)
        for (candidate in candidates.drop(1)) {
            val glyph = candidate.run.glyphs.single()
            assertEquals(MathFontWeight.Bold, glyph.requestedWeight)
            assertEquals(MathFontFallbackReason.MissingMathConstructionInRequestedWeight, glyph.fallbackReason)
        }
    }

    @Test
    fun failedSearchReturnsTheOriginalPrimaryResultWithoutReshaping() {
        val regular = ProbeFace("regular", MathFontWeight.Regular, missing = true)
        val bold = ProbeFace("bold", MathFontWeight.Bold, missing = true)
        val family = ProbeFamily(listOf(regular, bold).associateBy { it.faceId }, MathFontWeight.Bold)
        assertSame(bold.run, family.shape("?", 20f, MathStyle.Text, range))
        assertEquals(1, bold.shapeCalls)
        assertEquals(1, regular.shapeCalls)
    }

    @Test
    fun operatorEvidenceAndUnavailableWeightsRetainDistinctFallbackReasons() {
        val regular = ProbeFace("regular", MathFontWeight.Regular)
        val bold = ProbeFace("bold", MathFontWeight.Bold, supportsDisplayOperator = false)
        val family = ProbeFamily(listOf(regular, bold).associateBy { it.faceId }, MathFontWeight.Bold)
        val request = MathOperatorGlyphRequest(
            MathLargeOperatorIdentity.Sum, MathStyle.Display, range, MathResourceLimits.Default,
        )
        val glyph = family.resolveOperator(request, 20f).run.glyphs.single()
        assertEquals(regular.faceId, glyph.faceId)
        assertEquals(MathFontWeight.Bold, glyph.requestedWeight)
        assertEquals(MathFontFallbackReason.MissingMathConstructionInRequestedWeight, glyph.fallbackReason)
        assertSame(bold.run, family.resolveOperator(request.copy(style = MathStyle.Text), 20f).run)

        val single = ProbeFamily(mapOf(regular.faceId to regular), MathFontWeight.Bold)
        val text = single.shape("x", 20f, MathStyle.Text, range).glyphs.single()
        assertEquals(MathFontFallbackReason.RequestedWeightUnavailable, text.fallbackReason)
        val operator = single.resolveOperator(request, 20f).run.glyphs.single()
        assertEquals(MathFontFallbackReason.MissingMathConstructionInRequestedWeight, operator.fallbackReason)
        assertSame(regular.run, single.selectWeight(MathFontWeight.Regular).shape("x", 20f, MathStyle.Text, range))
    }

    private class ProbeFamily(
        faces: Map<MathFaceId, ProbeFace>,
        weight: MathFontWeight,
    ) : MathReplayableFontFamily<ProbeFace>(faces, weight) {
        override fun selectWeight(weight: MathFontWeight): ProbeFamily = ProbeFamily(faces, weight)

        override fun acceptsOperator(
            face: ProbeFace,
            resolved: ResolvedMathOperator,
            request: MathOperatorGlyphRequest,
            fontSizePx: Float,
        ) = super.acceptsOperator(face, resolved, request, fontSizePx) &&
            (request.style != MathStyle.Display || face.supportsDisplayOperator)
    }

    private class ProbeFace(
        id: String,
        private val weight: MathFontWeight,
        missing: Boolean = false,
        val supportsDisplayOperator: Boolean = true,
    ) : MathReplayableFontFace {
        override val faceId = MathFaceId(id)
        var shapeCalls = 0
        var weightReads = 0
        override val resolvedWeight: MathFontWeight get() {
            weightReads++
            return weight
        }
        val run = MeasuredMathRun(
            listOf(
                MeasuredMathGlyph(
                    1u, 0f, 1f, MathRect(0f, -1f, 1f, 0f),
                    faceId = faceId, requestedWeight = weight, resolvedWeight = weight,
                ),
            ),
            1f, 1f, 0f, missingGlyph = missing,
        )

        override fun shape(text: String, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange): MeasuredMathRun {
            shapeCalls++
            return run
        }

        override fun resolveOperator(request: MathOperatorGlyphRequest, fontSizePx: Float) =
            ResolvedMathOperator(run, request.identity.baseScalar, 1u)

        override val mathFont: OpenTypeMathFont get() = error("unused")
        override fun resolveSymbol(request: MathSymbolGlyphRequest, fontSizePx: Float): ResolvedMathSymbol =
            error("unused")

        override fun resolveSymbols(
            requests: List<MathSymbolGlyphRequest>, fontSizePx: Float,
        ): ResolvedMathSymbolRun = error("unused")

        override fun measureGlyph(glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange) = run
    }
}
