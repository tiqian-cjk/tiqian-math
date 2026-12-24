package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.MeasuredOutlineConstructionRun
import org.tiqian.math.font.opentype.MathVerticalAssemblyPolicy
import org.tiqian.math.font.opentype.MathVerticalConstruction
import org.tiqian.math.font.opentype.MathVerticalConstructionRequest
import org.tiqian.math.font.opentype.OpenTypeMathException

/** Keep the target evidence and the construction from the same face. */
internal class VerticalConstructionCandidate<T>(
    val measurement: MeasuredOutlineConstructionRun,
    val target: T,
    val construction: MathVerticalConstruction?,
)

/**
 * Use the first face that covers its target, otherwise the first usable base.
 * Visit every eligible face in order: even an unselected attempt can consume
 * extenders or contribute a diagnostic.
 */
internal inline fun <T : Any> MathLayoutPass.selectVerticalCandidate(
    text: String,
    size: Float,
    style: MathStyle,
    range: SourceRange,
    assemblyPolicy: MathVerticalAssemblyPolicy,
    height: (T) -> Float,
    targetFor: (MeasuredMathRun, MathFaceId) -> T?,
): VerticalConstructionCandidate<T>? {
    var best: VerticalConstructionCandidate<T>? = null
    for (measurement in constructionBaseCandidates(text, size, range)) {
        val run = measurement.run
        val glyph = run.glyphs.singleOrNull() ?: continue
        if (run.missingGlyph) continue
        val target = targetFor(run, glyph.faceId) ?: continue
        val construction = selectVerticalConstruction(
            glyph.glyphId, run, height(target), size, style, range, assemblyPolicy,
        )
        if (best == null || (best.construction?.reachesTarget != true && construction?.reachesTarget == true)) {
            best = VerticalConstructionCandidate(measurement, target, construction)
        }
    }
    return best
}

/** One normal-glyph-first entry point shared by operators, radicals, and delimiters. */
internal fun MathLayoutPass.selectVerticalConstruction(
    baseGlyphId: UShort,
    normalRun: MeasuredMathRun,
    targetHeight: Float,
    size: Float,
    style: MathStyle,
    range: SourceRange,
    assemblyPolicy: MathVerticalAssemblyPolicy = MathVerticalAssemblyPolicy.MathMLCoreUniformOverlap,
): MathVerticalConstruction? {
    val resolvedTargetHeight = validatedResolvedDimension(
        sourceText = "verticalConstructionTargetPx",
        resolvedPx = targetHeight,
        range = range,
    ) ?: return null
    val faceId = normalRun.glyphs.singleOrNull()?.faceId ?: glyphSource.faceId
    val mathFont = mathFontForFace(faceId)
    return try {
        mathFont.verticalConstruction(
            request = MathVerticalConstructionRequest(
                baseGlyphId = baseGlyphId,
                targetSizePx = resolvedTargetHeight,
                fontSizePx = size,
                normalGlyphHeightPx = normalRun.glyphs.maxOfOrNull { it.inkBounds.height } ?: 0f,
                normalGlyphAdvanceWidthPx = normalRun.width,
                assemblyPolicy = assemblyPolicy,
                resourceLimits = limitsForNextConstruction(),
            ),
            glyphVerticalExtentPx = { glyphId ->
                measureGlyphOutlineForFace(faceId, glyphId, size, style, range)
                    .glyphs.singleOrNull()?.inkBounds?.height
                    ?: measureGlyphForFace(faceId, glyphId, size, style, range)
                        .let { it.ascent + it.descent }
            },
        ) { glyphId ->
            measureGlyphForFace(faceId, glyphId, size, style, range).width
        }
    } catch (failure: OpenTypeMathException) {
        recordConstructionFailure(failure, range)
        null
    }?.takeIf { consumeConstructionExtenders(it, range) }
}
