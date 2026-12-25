package org.tiqian.math.font.android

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

/** Closes every Android glyph and construction Path before the result can enter Compose draw. */
class AndroidMathFormulaRenderPreflight(
    private val faces: AndroidReplayCatalog,
    private val hostTextBoxes: MathHostTextBoxReplayCatalog? = null,
) : MathFormulaRenderPreflight {
    override fun inspect(layoutResult: MathLayoutResult): List<MathDiagnostic> {
        val checks = ReplayChecks()
        return layoutResult.inspectReplayBoxes(hostTextBoxes, faces::replayFaceOwnership, checks::inspectContent)
    }

    // Never hold platform paths or success evidence beyond this call to inspect.
    private inner class ReplayChecks {
        private val replayFaces = hashMapOf<MathFaceId, AndroidReplayFace>()
        private val verifiedGlyphs = hashSetOf<GlyphKey>()
        // Reuse only the lookup. Neither successful checks nor failures retain it.
        private val lookup = GlyphKey(MathFaceId.LegacySingleFace, 0u, 0)

        private fun hasPath(glyph: MathGlyphPlacement): Boolean {
            val face = replayFaces.getOrPut(glyph.faceId) { faces.replayFace(glyph.faceId) ?: return false }
            return if (face is AndroidMathFontFace) {
                face.hasGlyphPath(glyph.glyphId, glyph.fontSizePx)
            } else {
                face.glyphPath(glyph.glyphId, glyph.fontSizePx) != null
            }
        }

        private fun glyphDiagnostics(box: MathBox, missingGlyphFaces: Set<MathFaceId>): List<MathDiagnostic> {
            // Keep the first failed placement per key in this box, even if a different box
            // already reported that same glyph at another source range.
            var failures: LinkedHashMap<GlyphKey, MathDiagnostic>? = null
            for (glyph in box.glyphs) {
                if (glyph.constructionGroupId != null) continue
                lookup.faceId = glyph.faceId
                lookup.glyphId = glyph.glyphId
                lookup.sizeBits = glyph.fontSizePx.toBits()
                if (lookup in verifiedGlyphs || failures?.containsKey(lookup) == true) continue
                val message = when {
                    glyph.faceId in missingGlyphFaces ->
                        "Android has no replay owner for ${glyph.faceId} glyph ${glyph.glyphId}"
                    hasPath(glyph) -> {
                        verifiedGlyphs += lookup.copy()
                        continue
                    }
                    else -> "Android FreeType path replay is unavailable for ${glyph.faceId} glyph ${glyph.glyphId}"
                }
                if (failures == null) failures = linkedMapOf()
                failures[lookup.copy()] = MathDiagnostic(
                    DiagnosticCode.MissingGlyphOutlineEvidence, message, glyph.sourceRange,
                )
            }
            return failures?.values?.toList().orEmpty()
        }

        fun inspectContent(
            box: MathBox,
            constructions: MathConstructionPaintIndex,
            missingGlyphFaces: Set<MathFaceId>,
        ): List<MathDiagnostic> {
            val glyphDiagnostics = glyphDiagnostics(box, missingGlyphFaces)
            if (glyphDiagnostics.isNotEmpty()) return glyphDiagnostics
            if (box.constructionPaintGroups.isEmpty()) return emptyList()
            return box.constructionPaintGroups.mapNotNull { group ->
                val face = faces.constructionFace(group.faceId)
                    ?: return@mapNotNull MathDiagnostic(
                        code = DiagnosticCode.MissingConstructionOutlineEvidence,
                        message = "Android has no MATH construction face ${group.faceId}",
                        range = group.sourceRange,
                    )
                when (val path = face.constructionPath(constructions, group)) {
                    is AndroidMathConstructionPathResult.Available -> null
                    is AndroidMathConstructionPathResult.Unavailable -> MathDiagnostic(
                        code = DiagnosticCode.MissingConstructionOutlineEvidence,
                        message = buildString {
                            append("Construction paint group ")
                            append(group.id)
                            append(" cannot be replayed by the Android FreeType path backend: ")
                            append(path.reason)
                            path.glyphId?.let { append(" (glyph ").append(it).append(')') }
                        },
                        range = group.sourceRange,
                    )
                }
            }
        }
    }

    private data class GlyphKey(var faceId: MathFaceId, var glyphId: UShort, var sizeBits: Int)
}

fun combineAndroidReplayCatalogs(
    mathCatalog: AndroidReplayCatalog,
    textCatalog: AndroidReplayCatalog?,
): AndroidReplayCatalog = object : AndroidReplayCatalog {
    override fun replayFaceOwnership(faceId: MathFaceId): MathReplayFaceOwnership {
        val math = mathCatalog.replayFace(faceId)
        val text = textCatalog?.replayFace(faceId)
        return when {
            math != null && text != null -> MathReplayFaceOwnership.Conflict
            math != null || text != null -> MathReplayFaceOwnership.Unique
            else -> MathReplayFaceOwnership.Missing
        }
    }

    override fun replayFace(faceId: MathFaceId): AndroidReplayFace? = when (replayFaceOwnership(faceId)) {
        MathReplayFaceOwnership.Unique -> {
            val mathFace = mathCatalog.replayFace(faceId)
            if (mathFace != null) mathFace else textCatalog?.replayFace(faceId)
        }
        MathReplayFaceOwnership.Missing,
        MathReplayFaceOwnership.Conflict,
        -> null
    }

    override fun constructionFace(faceId: MathFaceId): AndroidMathFontFace? =
        mathCatalog.constructionFace(faceId)
}

fun MathReplayableFontFace.androidFormulaCapabilityEngine(
    textRunProvider: MathTextRunProvider? = null,
): MathFormulaCapabilityEngine {
    val mathCatalog = this as? AndroidReplayCatalog
        ?: error("Android capability preflight requires a replayable face catalog")
    val textCatalog = textRunProvider as? AndroidReplayCatalog
    val catalog = combineAndroidReplayCatalogs(mathCatalog, textCatalog)
    return MathFormulaCapabilityEngine(
        pipeline = MathLayoutEngine(this, textRunProvider = textRunProvider),
        renderPreflight = AndroidMathFormulaRenderPreflight(
            catalog,
            textRunProvider as? MathHostTextBoxReplayCatalog,
        ),
    )
}

fun AndroidMathFontFace.formulaCapabilityEngine(): MathFormulaCapabilityEngine = androidFormulaCapabilityEngine(null)

fun AndroidMathFontFamily.formulaCapabilityEngine(): MathFormulaCapabilityEngine = androidFormulaCapabilityEngine(null)
