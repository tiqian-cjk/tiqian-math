package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathConstructionOutlineEvidence
import org.tiqian.math.font.MathConstructionOutlineUnavailableReason
import org.tiqian.math.font.MathConstructionTopStroke
import org.tiqian.math.font.MathGlyphBoundsSource
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.MeasuredOutlineConstructionRun
import org.tiqian.math.font.opentype.MathConstructionKind
import org.tiqian.math.font.opentype.MathVerticalConstruction

internal class PlacedVerticalConstruction(
    val run: VerticalGlyphRun,
    val hasOutlineBounds: Boolean,
    val topStrokeEvidence: MathConstructionOutlineEvidence.Available?,
    val outlineEvidenceFailure: MathConstructionOutlineUnavailableReason?,
    val componentBottomOriginsPx: List<Float>,
    val placementOrigin: String,
    val placementPolicy: String,
) {
    val boxAscentPx: Float get() = (-run.inkTop).coerceAtLeast(0f)
    val boxDescentPx: Float get() = run.inkBottom.coerceAtLeast(0f)

    // Baseline and horizontal origins are already stored in the placements.
    fun horizontalOrigins(): String = run.glyphs.joinToString(",") { it.x.toString() }
    fun baselineOrigins(): String = run.glyphs.joinToString(",") { it.baselineY.toString() }
}

internal enum class VerticalConstructionRole { Radical, Delimiter, FractionParenthesis }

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
    role: VerticalConstructionRole,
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
        evidenceOf = { if (role == VerticalConstructionRole.Radical) it.evidence else null },
        size = size,
        style = style,
        sourceRange = sourceRange,
        centerComponentsHorizontally = role == VerticalConstructionRole.FractionParenthesis,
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
    val bottomOrigins = if (assembly && decisionLog.recording) ArrayList<Float>(measurements.size) else null
    val placements = ArrayList<MathGlyphPlacement>(measurements.size)
    var hasOutlineBounds = true
    var topStrokeEvidence: MathConstructionOutlineEvidence.Available? = null
    var outlineEvidenceFailure: MathConstructionOutlineUnavailableReason? = null
    construction.components.forEachIndexed { index, component ->
        val measurement = measurements[index]
        val run = runOf(measurement)
        if (run.boundsSource != MathGlyphBoundsSource.Outline) hasOutlineBounds = false
        val componentBottomY = if (assembly) {
            val font = run.glyphs.firstOrNull()?.faceId?.let(glyphSource::mathFontFor) ?: glyphSource.mathFont
            -font.scaleDesignUnits(component.offset, size)
        } else 0f
        bottomOrigins?.add(componentBottomY)
        val runOriginX = when {
            assembly -> 0f
            centerComponentsHorizontally -> (width - run.width) / 2f
            else -> 0f
        }
        when (val evidence = evidenceOf(measurement)) {
            is MathConstructionOutlineEvidence.Unavailable -> {
                if (outlineEvidenceFailure == null) outlineEvidenceFailure = evidence.reason
            }
            is MathConstructionOutlineEvidence.Available -> {
                val glyph = if (assembly) run.glyphs.singleOrNull() else null
                val runBaselineY = if (glyph == null) 0f else componentBottomY - glyph.inkBounds.bottom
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
            val componentX = if (!assembly && centerComponentsHorizontally) runOriginX + glyph.x else glyph.x
            val baselineY = if (assembly) {
                componentBottomY - glyph.inkBounds.bottom
            } else {
                0f
            }
            placements += glyph.place(sourceRange, style, size, componentX, baselineY)
        }
    }
    return PlacedVerticalConstruction(
        run = VerticalGlyphRun(width, placements),
        hasOutlineBounds = hasOutlineBounds,
        topStrokeEvidence = if (outlineEvidenceFailure == null) topStrokeEvidence else null,
        outlineEvidenceFailure = outlineEvidenceFailure,
        componentBottomOriginsPx = bottomOrigins.orEmpty(),
        placementOrigin = if (assembly) "shared-font-x/bottom" else "normal-glyph-baseline",
        placementPolicy = if (assembly) {
            "MathMLCore5.3.1SharedFontOriginBottom"
        } else {
            "NormalGlyphShaping"
        },
    )
}
