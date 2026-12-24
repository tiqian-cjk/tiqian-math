package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathConstructionOutlineEvidence
import org.tiqian.math.font.MathConstructionOutlineUnavailableReason
import org.tiqian.math.font.MathConstructionTopStroke
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.MeasuredOutlineConstructionRun
import org.tiqian.math.font.opentype.MathConstructionKind
import org.tiqian.math.font.opentype.MathVerticalConstruction

internal data class PlacedVerticalConstruction(
    val width: Float,
    val glyphs: List<MathGlyphPlacement>,
    val boxAscentPx: Float,
    val boxDescentPx: Float,
    val topStrokeEvidence: MathConstructionOutlineEvidence.Available?,
    val outlineEvidenceFailure: MathConstructionOutlineUnavailableReason?,
    val componentHorizontalOriginsPx: List<Float>,
    val componentBottomOriginsPx: List<Float>,
    val componentBaselineOriginsPx: List<Float>,
    val placementOrigin: String,
    val placementPolicy: String,
)

internal class MeasuredVerticalConstruction(
    val components: List<MeasuredOutlineConstructionRun>,
    val placement: PlacedVerticalConstruction,
)

/**
 * The selected construction already accounts for every extender. Its face, size, style and
 * source range are fixed here, so repeated glyphs share only the unpositioned measurement.
 * Keep each component's offset and outline evidence in the original bottom-to-top order.
 */
internal fun MathLayoutPass.measureAndPlaceVerticalConstruction(
    construction: MathVerticalConstruction,
    faceId: MathFaceId,
    size: Float,
    style: MathStyle,
    sourceRange: SourceRange,
    centerComponentsHorizontally: Boolean,
): MeasuredVerticalConstruction {
    val components = construction.components
    val byGlyph = if (components.size > 1) HashMap<UShort, MeasuredOutlineConstructionRun>() else null
    val measurements = components.map { component ->
        val id = component.glyphId
        byGlyph?.get(id)
            ?: measureConstructionGlyphForFace(faceId, id, size, style, sourceRange).also { byGlyph?.put(id, it) }
    }
    val placement = placeVerticalConstruction(
        construction = construction,
        measurements = measurements,
        runOf = { it.run },
        evidenceOf = { it.evidence },
        size = size,
        style = style,
        sourceRange = sourceRange,
        centerComponentsHorizontally = centerComponentsHorizontally,
    )
    return MeasuredVerticalConstruction(measurements, placement)
}

/** Operators only require outline bounds. Sampling a radical top stroke here is unnecessary. */
internal fun MathLayoutPass.placeOperatorConstruction(
    construction: MathVerticalConstruction,
    faceId: MathFaceId,
    size: Float,
    style: MathStyle,
    sourceRange: SourceRange,
): PlacedVerticalConstruction = placeVerticalConstruction(
    construction = construction,
    measurements = construction.components.map {
        measureGlyphOutlineForFace(faceId, it.glyphId, size, style, sourceRange)
    },
    runOf = { it },
    evidenceOf = { null },
    size = size,
    style = style,
    sourceRange = sourceRange,
    centerComponentsHorizontally = false,
)

/**
 * A vertical assembly keeps one font-space x origin for every part, as required by the
 * OpenType orthogonal alignment contract. MathML Core's bottom-to-top advance coordinate
 * is converted independently to each glyph baseline; no per-part LSB cancellation is
 * allowed. A ready-made variant retains normal baseline shaping.
 */
private inline fun <T> MathLayoutPass.placeVerticalConstruction(
    construction: MathVerticalConstruction,
    measurements: List<T>,
    runOf: (T) -> MeasuredMathRun,
    evidenceOf: (T) -> MathConstructionOutlineEvidence?,
    size: Float,
    style: MathStyle,
    sourceRange: SourceRange,
    centerComponentsHorizontally: Boolean,
): PlacedVerticalConstruction {
    val width = construction.orthogonalAdvancePx
    val assembly = construction.kind == MathConstructionKind.Assembly
    val horizontalOrigins = ArrayList<Float>(measurements.size)
    val bottomOrigins = ArrayList<Float>(if (assembly) measurements.size else 0)
    val baselineOrigins = ArrayList<Float>(measurements.size)
    val placements = ArrayList<MathGlyphPlacement>(measurements.size)
    var topStrokeEvidence: MathConstructionOutlineEvidence.Available? = null
    var outlineEvidenceFailure: MathConstructionOutlineUnavailableReason? = null
    construction.components.forEachIndexed { index, component ->
        val measurement = measurements[index]
        val run = runOf(measurement)
        val componentFont = run.glyphs.firstOrNull()?.faceId?.let(glyphSource::mathFontFor) ?: glyphSource.mathFont
        val componentBottomY = -componentFont.scaleDesignUnits(component.offset, size)
        if (assembly) bottomOrigins += componentBottomY
        val runOriginX = when {
            assembly -> 0f
            centerComponentsHorizontally -> (width - run.width) / 2f
            else -> 0f
        }
        val runBaselineY = if (assembly) {
            val glyph = run.glyphs.singleOrNull()
            if (glyph == null) 0f else componentBottomY - glyph.inkBounds.bottom
        } else {
            0f
        }
        when (val evidence = evidenceOf(measurement)) {
            is MathConstructionOutlineEvidence.Unavailable -> {
                if (outlineEvidenceFailure == null) outlineEvidenceFailure = evidence.reason
            }
            is MathConstructionOutlineEvidence.Available -> {
                val top = evidence.topStroke.topPx + runBaselineY
                val best = topStrokeEvidence
                if (best == null || top.compareTo(best.topStroke.topPx) < 0) {
                    topStrokeEvidence = evidence.copy(
                        topStroke = MathConstructionTopStroke(
                            topPx = top,
                            bottomPx = evidence.topStroke.bottomPx + runBaselineY,
                            rightPx = evidence.topStroke.rightPx + runOriginX,
                        ),
                    )
                }
            }
            null -> Unit
        }
        run.glyphs.forEach { glyph ->
            val componentX = when {
                assembly -> glyph.x
                centerComponentsHorizontally -> (width - run.width) / 2f + glyph.x
                else -> glyph.x
            }
            val baselineY = if (assembly) {
                componentBottomY - glyph.inkBounds.bottom
            } else {
                0f
            }
            horizontalOrigins += componentX
            baselineOrigins += baselineY
            placements += MathGlyphPlacement(
                glyphId = glyph.glyphId,
                x = componentX,
                baselineY = baselineY,
                advance = glyph.advance,
                inkBounds = glyph.inkBounds.translated(componentX, baselineY),
                fontSizePx = size,
                sourceRange = sourceRange,
                style = style,
                faceId = glyph.faceId,
                fontClass = glyph.fontClass,
                requestedWeight = glyph.requestedWeight,
                resolvedWeight = glyph.resolvedWeight,
                fallbackReason = glyph.fallbackReason,
            )
        }
    }
    val constructionInkTop = placements.minOfOrNull { it.inkBounds.top } ?: 0f
    val constructionInkBottom = placements.maxOfOrNull { it.inkBounds.bottom } ?: 0f
    return PlacedVerticalConstruction(
        width = width,
        glyphs = placements,
        boxAscentPx = (-constructionInkTop).coerceAtLeast(0f),
        boxDescentPx = constructionInkBottom.coerceAtLeast(0f),
        topStrokeEvidence = if (outlineEvidenceFailure == null) topStrokeEvidence else null,
        outlineEvidenceFailure = outlineEvidenceFailure,
        componentHorizontalOriginsPx = horizontalOrigins,
        componentBottomOriginsPx = bottomOrigins,
        componentBaselineOriginsPx = baselineOrigins,
        placementOrigin = if (assembly) "shared-font-x/bottom" else "normal-glyph-baseline",
        placementPolicy = if (assembly) {
            "MathMLCore5.3.1SharedFontOriginBottom"
        } else {
            "NormalGlyphShaping"
        },
    )
}
