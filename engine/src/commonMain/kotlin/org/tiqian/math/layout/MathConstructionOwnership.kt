package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathConstructionPaintGroup
import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.core.SourceRange

/** Renderer-independent exact ownership rule for semantic construction paint groups. */
fun MathBox.constructionPaintOwnershipDiagnostics(): List<MathDiagnostic> =
    MathConstructionPaintIndex.forInspection(this).ownershipDiagnostics()

/**
 * Groups placements once per box during preflight or replay. Both outline union and path cache
 * identity depend on the original order of each group's glyphs and rules. Index references
 * independently of declarations so even a box with no declared groups can have orphaned ink.
 */
class MathConstructionPaintIndex private constructor(
    private val groups: List<MathConstructionPaintGroup>,
    glyphs: List<MathGlyphPlacement>,
    rules: List<MathRulePlacement>,
) {
    constructor(box: MathBox) : this(box.constructionPaintGroups, box.glyphs, box.rules)

    internal companion object {
        private val empty = MathConstructionPaintIndex(emptyList(), emptyList(), emptyList())

        /** Only boxes with neither declarations nor references can share an empty index. */
        fun forInspection(box: MathBox): MathConstructionPaintIndex {
            if (box.constructionPaintGroups.isNotEmpty() ||
                box.glyphs.any { it.constructionGroupId != null } ||
                box.rules.any { it.constructionGroupId != null }
            ) return MathConstructionPaintIndex(box)
            return empty
        }
    }

    private class Placements {
        // A variant or a radical bar is commonly the only item in its list.
        val glyphs = ArrayList<MathGlyphPlacement>(0)
        val rules = ArrayList<MathRulePlacement>(0)
        var declaration: MathConstructionPaintGroup? = null
    }

    private val references: Map<Int, Placements>
    private val exactIds: Boolean

    init {
        // Ordinary fragments have no construction ink. Still scan for undeclared references.
        var index: MutableMap<Int, Placements>? = null
        for (glyph in glyphs) {
            val id = glyph.constructionGroupId ?: continue
            if (index == null) index = mutableMapOf()
            index.getOrPut(id) { Placements() }.glyphs += glyph
        }
        for (rule in rules) {
            val id = rule.constructionGroupId ?: continue
            if (index == null) index = mutableMapOf()
            index.getOrPut(id) { Placements() }.rules += rule
        }
        references = index.orEmpty()

        // Bind the first declaration to the existing bucket. Duplicate declarations
        // do not affect the ID set checked by replay, but preflight must reject them.
        var matched = 0
        var missingPlacement = false
        for (group in groups) {
            val bucket = references[group.id]
            if (bucket == null) {
                missingPlacement = true
            } else if (bucket.declaration == null) {
                bucket.declaration = group
                matched++
            }
        }
        exactIds = !missingPlacement && matched == references.size
    }

    fun glyphs(groupId: Int): List<MathGlyphPlacement> = references[groupId]?.glyphs.orEmpty()

    fun rules(groupId: Int): List<MathRulePlacement> = references[groupId]?.rules.orEmpty()

    /** Replay checks the id sets only. Full validation, including face ownership, runs in preflight. */
    fun checkGroupIds() {
        check(exactIds) {
            val known = groups.mapTo(mutableSetOf()) { it.id }
            "Construction paint ownership mismatch: known=$known referenced=${references.keys}"
        }
    }

    fun ownershipDiagnostics(): List<MathDiagnostic> {
        if (exactIds && groups.size == references.size) {
            for (bucket in references.values) {
                val owner = checkNotNull(bucket.declaration).faceId
                if (bucket.glyphs.any { it.faceId != owner }) return invalidOwnershipDiagnostics()
            }
            return emptyList()
        }
        return invalidOwnershipDiagnostics()
    }

    /** Only malformed boxes need per-ID declaration lists and sorted, covering diagnostics. */
    private fun invalidOwnershipDiagnostics(): List<MathDiagnostic> {
        val declarations = groups.groupBy { it.id }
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
