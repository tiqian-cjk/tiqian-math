package org.tiqian.math.font.skia

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathReplayFaceOwnership
import org.tiqian.math.font.MathFormulaRenderPreflight
import org.tiqian.math.font.MathHostTextBoxReplayCatalog
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.layout.MathConstructionPaintIndex
import org.tiqian.math.layout.MathFormulaCapabilityEngine
import org.tiqian.math.layout.MathLayoutEngine
import org.tiqian.math.layout.inspectReplayBoxes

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
        val checks = ReplayChecks()
        return layoutResult.inspectReplayBoxes(hostTextBoxes, faces::replayFaceOwnership, checks::inspectContent)
    }

    // Never hold platform paths or success evidence beyond this call to inspect.
    private inner class ReplayChecks {
        private val replayFaces = hashMapOf<MathFaceId, SkiaReplayFace>()
        private val verifiedGlyphs = hashSetOf<GlyphKey>()
        // Reuse only the lookup. Entries kept by the set are independent snapshots.
        private val lookup = GlyphKey(MathFaceId.LegacySingleFace, 0u, 0)

        private fun canReplay(glyph: MathGlyphPlacement): Boolean {
            // Text blobs require a valid glyph id at any size. A path is size-specific.
            lookup.faceId = glyph.faceId
            lookup.glyphId = glyph.glyphId
            lookup.sizeBits = if (glyphMode == SkiaGlyphRenderMode.OutlinePath) glyph.fontSizePx.toBits() else 0
            if (lookup in verifiedGlyphs) return true
            val face = replayFaces.getOrPut(glyph.faceId) { faces.replayFace(glyph.faceId) ?: return false }
            when (glyphMode) {
                SkiaGlyphRenderMode.TextBlob -> if (!face.canReplayGlyph(glyph.glyphId)) return false
                SkiaGlyphRenderMode.OutlinePath -> {
                    when (val outline = face.glyphOutline(glyph.glyphId, glyph.fontSizePx)) {
                        is SkiaGlyphOutline.PathOutline -> outline.path.close()
                        SkiaGlyphOutline.Blank -> Unit
                        SkiaGlyphOutline.Unavailable -> return false
                    }
                }
            }
            verifiedGlyphs += lookup.copy()
            return true
        }

        fun inspectContent(
            box: MathBox,
            constructions: MathConstructionPaintIndex,
            missingGlyphFaces: Set<MathFaceId>,
        ): List<MathDiagnostic> {
            if (missingGlyphFaces.isNotEmpty()) {
                val missingReplay = box.glyphs.first { it.faceId in missingGlyphFaces }
                return listOf(MathDiagnostic(
                    DiagnosticCode.MissingGlyphOutlineEvidence,
                    "No Skia replay catalog owns text/math face ${missingReplay.faceId}",
                    missingReplay.sourceRange,
                ))
            }
            for (glyph in box.glyphs) {
                if (glyph.constructionGroupId != null || canReplay(glyph)) continue
                val message = when (glyphMode) {
                    SkiaGlyphRenderMode.TextBlob -> "Skia replay face ${glyph.faceId} cannot replay glyph ${glyph.glyphId}"
                    SkiaGlyphRenderMode.OutlinePath ->
                        "Skia replay face ${glyph.faceId} has no vector outline for glyph ${glyph.glyphId}"
                }
                return listOf(MathDiagnostic(DiagnosticCode.MissingGlyphOutlineEvidence, message, glyph.sourceRange))
            }
            if (box.constructionPaintGroups.isEmpty()) return emptyList()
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

    private data class GlyphKey(var faceId: MathFaceId, var glyphId: UShort, var sizeBits: Int)
}

fun combineSkiaReplayCatalogs(
    mathCatalog: SkiaReplayCatalog,
    textCatalog: SkiaReplayCatalog?,
): SkiaReplayCatalog = object : SkiaReplayCatalog {
    // Resolve both catalogs once for this request. Neither a face nor its ownership
    // is retained between queries, so changes in a supplied catalog remain visible.
    private inline fun <T> resolve(
        faceId: MathFaceId,
        result: (MathReplayFaceOwnership, SkiaReplayFace?) -> T,
    ): T {
        val math = mathCatalog.replayFace(faceId)
        val text = textCatalog?.replayFace(faceId)
        return when {
            math != null && text != null -> result(MathReplayFaceOwnership.Conflict, null)
            math == null && text == null -> result(MathReplayFaceOwnership.Missing, null)
            else -> result(MathReplayFaceOwnership.Unique, math ?: text)
        }
    }

    override fun replayFaceOwnership(faceId: MathFaceId): MathReplayFaceOwnership =
        resolve(faceId) { ownership, _ -> ownership }

    override fun replayFace(faceId: MathFaceId): SkiaReplayFace? =
        resolve(faceId) { _, face -> face }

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
