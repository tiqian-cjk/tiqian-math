package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.core.SourceRange

/** Renderer-independent exact ownership rule for semantic construction paint groups. */
fun MathBox.constructionPaintOwnershipDiagnostics(): List<MathDiagnostic> =
    MathConstructionPaintIndex(this).ownershipDiagnostics()

/**
 * Groups placements once per box during preflight or replay. Both outline union and path cache
 * identity depend on the original order of each group's glyphs and rules. Index references
 * independently of declarations so even a box with no declared groups can have orphaned ink.
 */
class MathConstructionPaintIndex(box: MathBox) {
    private class Placements {
        val glyphs = mutableListOf<MathGlyphPlacement>()
        val rules = mutableListOf<MathRulePlacement>()
    }

    private val groups = box.constructionPaintGroups
    private val references: Map<Int, Placements>

    init {
        // Ordinary fragments have no construction ink. Still scan for undeclared references.
        var index: MutableMap<Int, Placements>? = null
        for (glyph in box.glyphs) {
            val id = glyph.constructionGroupId ?: continue
            if (index == null) index = mutableMapOf()
            index.getOrPut(id) { Placements() }.glyphs += glyph
        }
        for (rule in box.rules) {
            val id = rule.constructionGroupId ?: continue
            if (index == null) index = mutableMapOf()
            index.getOrPut(id) { Placements() }.rules += rule
        }
        references = index.orEmpty()
    }

    fun glyphs(groupId: Int): List<MathGlyphPlacement> = references[groupId]?.glyphs.orEmpty()

    fun rules(groupId: Int): List<MathRulePlacement> = references[groupId]?.rules.orEmpty()

    /** Replay checks the id sets only. Full validation, including face ownership, runs in preflight. */
    fun checkGroupIds() {
        if (groups.isEmpty() && references.isEmpty()) return
        val known = groups.mapTo(mutableSetOf()) { it.id }
        check(known == references.keys) {
            "Construction paint ownership mismatch: known=$known referenced=${references.keys}"
        }
    }

    fun ownershipDiagnostics(): List<MathDiagnostic> {
        if (groups.isEmpty() && references.isEmpty()) return emptyList()
        val declarations = groups.groupBy { it.id }
        // Keep the order of diagnostics stable without sorting every valid construction.
        val invalid = mutableListOf<Pair<Int, MathDiagnostic>>()
        for ((groupId, declared) in declarations) {
            if (declared.size > 1) {
                invalid += groupId to ownershipDiagnostic(
                    "group $groupId is declared ${declared.size} times",
                    declared.map { it.sourceRange }.coveringRange(),
                )
            }
            val placements = references[groupId]
            if (placements == null) {
                invalid += groupId to ownershipDiagnostic(
                    "group $groupId is declared but has no glyph or rule placements",
                    declared.map { it.sourceRange }.coveringRange(),
                )
                continue
            }
            val declaredFace = declared.first().faceId
            if (placements.glyphs.all { it.faceId == declaredFace }) continue
            val foreignGlyphs = placements.glyphs.filter { it.faceId != declaredFace }
            invalid += groupId to ownershipDiagnostic(
                "group $groupId owns face $declaredFace but references glyphs from " +
                    foreignGlyphs.map { it.faceId }.distinct().joinToString(),
                foreignGlyphs.map { it.sourceRange }.coveringRange(),
            )
        }
        if (invalid.isEmpty() && declarations.size == references.size) return emptyList()
        val diagnostics = invalid.sortedBy { it.first }.mapTo(mutableListOf()) { it.second }
        for (groupId in references.keys.filterNot { it in declarations }.sorted()) {
            val placements = references.getValue(groupId)
            val ranges = placements.glyphs.mapTo(mutableListOf()) { it.sourceRange }
            placements.rules.mapTo(ranges) { it.sourceRange }
            diagnostics += ownershipDiagnostic(
                "group $groupId is referenced by glyph or rule placements but is not declared",
                ranges.coveringRange(),
            )
        }
        return diagnostics
    }
}

private fun ownershipDiagnostic(detail: String, range: SourceRange): MathDiagnostic = MathDiagnostic(
    code = DiagnosticCode.InvalidConstructionPaintOwnership,
    message = "$ConstructionOwnershipPolicy: $detail",
    range = range,
)

private fun List<SourceRange>.coveringRange(): SourceRange =
    reduce { covered, range -> covered.cover(range) }

const val ConstructionOwnershipPolicy = "ConstructionPaintOwnershipExactIdSet"
