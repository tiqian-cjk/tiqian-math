package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathReplayFaceOwnership
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.MathHostTextBoxReplayCatalog

/**
 * Runs common replay checks on the whole formula and each independently replayable fragment.
 * The catalog must be stable for one inspection. Only unique ownership is shared across boxes.
 *
 * Each box checks construction membership, opaque host runs and face conflicts in that order.
 * [inspectContent] then checks platform glyphs and outlines. Missing glyph faces are reported
 * separately so a backend can diagnose either the first placement or all affected glyphs.
 */
fun MathLayoutResult.inspectReplayBoxes(
    hostTextBoxes: MathHostTextBoxReplayCatalog?,
    faceOwnership: (MathFaceId) -> MathReplayFaceOwnership,
    inspectContent: (
        box: MathBox,
        constructions: MathConstructionPaintIndex,
        missingGlyphFaces: Set<MathFaceId>,
    ) -> List<MathDiagnostic>,
): List<MathDiagnostic> {
    val uniqueFaces = hashSetOf<MathFaceId>()
    fun ownership(id: MathFaceId): MathReplayFaceOwnership {
        if (id in uniqueFaces) return MathReplayFaceOwnership.Unique
        val ownership = faceOwnership(id)
        if (ownership == MathReplayFaceOwnership.Unique) uniqueFaces += id
        return ownership
    }

    fun inspect(box: MathBox): List<MathDiagnostic> {
        val constructions = MathConstructionPaintIndex(box)
        val invalid = constructions.ownershipDiagnostics()
        if (invalid.isNotEmpty()) return invalid

        for (run in box.hostTextRuns) {
            if (hostTextBoxes?.canReplayHostTextBox(run.runId) != true) return listOf(MathDiagnostic(
                DiagnosticCode.NonReplayableHostTextRun,
                "No host text replay catalog owns host text box ${run.runId}",
                run.sourceRange,
            ))
        }

        // A conflict later in this box takes precedence over an earlier missing face.
        var missing: MutableSet<MathFaceId>? = null
        for (glyph in box.glyphs) {
            when (ownership(glyph.faceId)) {
                MathReplayFaceOwnership.Unique -> Unit
                MathReplayFaceOwnership.Missing -> {
                    if (missing == null) missing = hashSetOf()
                    missing.add(glyph.faceId)
                }
                MathReplayFaceOwnership.Conflict -> return faceConflict(glyph.faceId, glyph.sourceRange)
            }
        }
        for (group in box.constructionPaintGroups) {
            if (ownership(group.faceId) == MathReplayFaceOwnership.Conflict) {
                return faceConflict(group.faceId, group.sourceRange)
            }
        }
        return inspectContent(box, constructions, missing.orEmpty())
    }

    val diagnostics = linkedSetOf<MathDiagnostic>()
    diagnostics += inspect(box)
    for (fragment in fragments) diagnostics += inspect(fragment.box)
    return diagnostics.sortedWith(replayDiagnosticOrder)
}

private fun faceConflict(id: MathFaceId, range: SourceRange) = listOf(MathDiagnostic(
    DiagnosticCode.ReplayFaceOwnershipConflict,
    "Both the MATH catalog and host text catalog claim replay face $id",
    range,
))

private val replayDiagnosticOrder = compareBy<MathDiagnostic>(
    { it.range.start },
    { it.range.endExclusive },
    { it.code.name },
    { it.message },
)
