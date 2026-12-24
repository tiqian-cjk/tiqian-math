package org.tiqian.math.font.skia

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathReplayFaceOwnership
import org.tiqian.math.font.MathFormulaRenderPreflight
import org.tiqian.math.font.MathHostTextBoxReplayCatalog
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.layout.MathConstructionPaintIndex
import org.tiqian.math.layout.MathFormulaCapabilityEngine
import org.tiqian.math.layout.MathLayoutEngine

/** Closes every glyph and construction path needed by unbroken and broken replay before drawing. */
class SkiaMathFormulaRenderPreflight(
    private val faces: SkiaReplayCatalog,
    private val hostTextBoxes: MathHostTextBoxReplayCatalog? = null,
    private val glyphMode: SkiaGlyphRenderMode = SkiaGlyphRenderMode.TextBlob,
) : MathFormulaRenderPreflight {
    constructor(
        faces: SkiaReplayCatalog,
        hostTextBoxes: MathHostTextBoxReplayCatalog? = null,
    ) : this(faces, hostTextBoxes, SkiaGlyphRenderMode.TextBlob)

    override fun inspect(layoutResult: MathLayoutResult): List<MathDiagnostic> {
        val boxes = buildList {
            add(layoutResult.box)
            layoutResult.fragments.forEach { add(it.box) }
        }
        return boxes.flatMap(::inspectBox)
            .distinctBy { listOf(it.code, it.message, it.range, it.severity) }
            .sortedWith(compareBy(
                { it.range.start },
                { it.range.endExclusive },
                { it.code.name },
                { it.message },
            ))
    }

    private fun inspectBox(box: MathBox): List<MathDiagnostic> {
        val constructions = MathConstructionPaintIndex(box)
        val ownershipDiagnostics = constructions.ownershipDiagnostics()
        if (ownershipDiagnostics.isNotEmpty()) return ownershipDiagnostics

        val missingHostText = box.hostTextRuns.firstOrNull {
            hostTextBoxes?.canReplayHostTextBox(it.runId) != true
        }
        if (missingHostText != null) return listOf(MathDiagnostic(
            DiagnosticCode.NonReplayableHostTextRun,
            "No host text replay catalog owns host text box ${missingHostText.runId}",
            missingHostText.sourceRange,
        ))

        val conflictingReplay = box.glyphs.firstOrNull {
            faces.replayFaceOwnership(it.faceId) == MathReplayFaceOwnership.Conflict
        }
        val conflictingGroup = box.constructionPaintGroups.firstOrNull {
            faces.replayFaceOwnership(it.faceId) == MathReplayFaceOwnership.Conflict
        }
        if (conflictingReplay != null || conflictingGroup != null) return listOf(MathDiagnostic(
            DiagnosticCode.ReplayFaceOwnershipConflict,
            "Both the MATH catalog and host text catalog claim replay face " +
                (conflictingReplay?.faceId ?: conflictingGroup?.faceId),
            conflictingReplay?.sourceRange ?: checkNotNull(conflictingGroup).sourceRange,
        ))
        val missingReplay = box.glyphs.firstOrNull {
            faces.replayFaceOwnership(it.faceId) == MathReplayFaceOwnership.Missing
        }
        if (missingReplay != null) return listOf(MathDiagnostic(
            DiagnosticCode.MissingGlyphOutlineEvidence,
            "No Skia replay catalog owns text/math face ${missingReplay.faceId}",
            missingReplay.sourceRange,
        ))
        when (glyphMode) {
            SkiaGlyphRenderMode.TextBlob -> {
                val invalidReplay = box.glyphs.firstOrNull { glyph ->
                    glyph.constructionGroupId == null &&
                        faces.replayFace(glyph.faceId)?.canReplayGlyph(glyph.glyphId) != true
                }
                if (invalidReplay != null) return listOf(MathDiagnostic(
                    DiagnosticCode.MissingGlyphOutlineEvidence,
                    "Skia replay face ${invalidReplay.faceId} cannot replay glyph ${invalidReplay.glyphId}",
                    invalidReplay.sourceRange,
                ))
            }
            SkiaGlyphRenderMode.OutlinePath -> {
                val unoutlined = box.glyphs
                    .filter { it.constructionGroupId == null }
                    .distinctBy { Triple(it.faceId, it.glyphId, it.fontSizePx) }
                    .firstOrNull { glyph ->
                        when (val outline = faces.replayFace(glyph.faceId)?.glyphOutline(glyph.glyphId, glyph.fontSizePx)) {
                            is SkiaGlyphOutline.PathOutline -> {
                                outline.path.close()
                                false
                            }
                            SkiaGlyphOutline.Blank -> false
                            null, SkiaGlyphOutline.Unavailable -> true
                        }
                    }
                if (unoutlined != null) return listOf(MathDiagnostic(
                    DiagnosticCode.MissingGlyphOutlineEvidence,
                    "Skia replay face ${unoutlined.faceId} has no vector outline for glyph ${unoutlined.glyphId}",
                    unoutlined.sourceRange,
                ))
            }
        }
        return box.constructionPaintGroups.mapNotNull { group ->
            val constructionFace = faces.constructionFace(group.faceId)
                ?: return@mapNotNull MathDiagnostic(
                    DiagnosticCode.MissingConstructionOutlineEvidence,
                    "No replayable Skia MATH face owns construction group ${group.id} (${group.faceId})",
                    group.sourceRange,
                )
            when (val outline = constructionFace.constructionOutline(constructions, group)) {
                is MathConstructionOutlineResult.Available -> null
                is MathConstructionOutlineResult.Unavailable -> MathDiagnostic(
                    code = DiagnosticCode.MissingConstructionOutlineEvidence,
                    message = buildString {
                        append("Construction paint group ")
                        append(group.id)
                        append(" cannot be replayed by the selected Skia math face: ")
                        append(outline.reason)
                        outline.glyphId?.let { append(" (glyph ").append(it).append(')') }
                    },
                    range = group.sourceRange,
                )
            }
        }
    }

}

fun combineSkiaReplayCatalogs(
    mathCatalog: SkiaReplayCatalog,
    textCatalog: SkiaReplayCatalog?,
): SkiaReplayCatalog = object : SkiaReplayCatalog {
    override fun replayFaceOwnership(faceId: MathFaceId): MathReplayFaceOwnership {
        val math = mathCatalog.replayFace(faceId)
        val text = textCatalog?.replayFace(faceId)
        return when {
            math != null && text != null -> MathReplayFaceOwnership.Conflict
            math != null || text != null -> MathReplayFaceOwnership.Unique
            else -> MathReplayFaceOwnership.Missing
        }
    }

    override fun replayFace(faceId: MathFaceId): SkiaReplayFace? = when (replayFaceOwnership(faceId)) {
        MathReplayFaceOwnership.Unique -> {
            val mathFace = mathCatalog.replayFace(faceId)
            if (mathFace != null) mathFace else textCatalog?.replayFace(faceId)
        }
        MathReplayFaceOwnership.Missing,
        MathReplayFaceOwnership.Conflict,
        -> null
    }

    override fun constructionFace(faceId: MathFaceId): SkiaMathFontFace? =
        mathCatalog.constructionFace(faceId)
}

fun MathReplayableFontFace.formulaCapabilityEngine(
    textRunProvider: MathTextRunProvider? = null,
): MathFormulaCapabilityEngine = formulaCapabilityEngine(textRunProvider, SkiaGlyphRenderMode.TextBlob)

fun MathReplayableFontFace.formulaCapabilityEngine(
    textRunProvider: MathTextRunProvider?,
    glyphMode: SkiaGlyphRenderMode,
): MathFormulaCapabilityEngine {
    val mathCatalog = this as? SkiaReplayCatalog ?: error("Skia math face is not replayable")
    val textCatalog = textRunProvider as? SkiaReplayCatalog
    val catalog = combineSkiaReplayCatalogs(mathCatalog, textCatalog)
    return MathFormulaCapabilityEngine(
        pipeline = MathLayoutEngine(this, textRunProvider = textRunProvider),
        renderPreflight = SkiaMathFormulaRenderPreflight(
            faces = catalog,
            hostTextBoxes = textRunProvider as? MathHostTextBoxReplayCatalog,
            glyphMode = glyphMode,
        ),
    )
}
