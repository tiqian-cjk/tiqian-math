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
    val ownership = ReplayOwnership(faceOwnership)

    fun inspect(box: MathBox): List<MathDiagnostic> {
        val constructions = MathConstructionPaintIndex.forInspection(box)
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
            when (ownership.resolve(glyph.faceId)) {
                MathReplayFaceOwnership.Unique -> Unit
                MathReplayFaceOwnership.Missing -> {
                    if (missing == null) missing = hashSetOf()
                    missing.add(glyph.faceId)
                }
                MathReplayFaceOwnership.Conflict -> return faceConflict(glyph.faceId, glyph.sourceRange)
            }
        }
        for (group in box.constructionPaintGroups) {
            if (ownership.resolve(group.faceId) == MathReplayFaceOwnership.Conflict) {
                return faceConflict(group.faceId, group.sourceRange)
            }
        }
        return inspectContent(box, constructions, missing.orEmpty())
    }

    var diagnostics: MutableSet<MathDiagnostic>? = null
    fun collect(issues: List<MathDiagnostic>) {
        if (issues.isEmpty()) return
        val result = diagnostics ?: linkedSetOf<MathDiagnostic>().also { diagnostics = it }
        result.addAll(issues)
    }
    collect(inspect(box))
    for (fragment in fragments) collect(inspect(fragment.box))
    return diagnostics?.sortedWith(replayDiagnosticOrder).orEmpty()
}

/** Most formulas use one face. Only successful ownership checks survive across boxes. */
private class ReplayOwnership(private val lookup: (MathFaceId) -> MathReplayFaceOwnership) {
    private var primary: MathFaceId? = null
    private var others: MutableSet<MathFaceId>? = null

    fun resolve(id: MathFaceId): MathReplayFaceOwnership {
        if (id == primary || others?.contains(id) == true) return MathReplayFaceOwnership.Unique
        val result = lookup(id)
        if (result == MathReplayFaceOwnership.Unique) {
            if (primary == null) {
                primary = id
            } else {
                val faces = others ?: hashSetOf<MathFaceId>().also { others = it }
                faces.add(id)
            }
        }
        return result
    }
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
