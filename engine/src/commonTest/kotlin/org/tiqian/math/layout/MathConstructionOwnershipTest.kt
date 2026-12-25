package org.tiqian.math.layout

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathConstructionOutlinePolicy
import org.tiqian.math.core.MathConstructionPaintGroup
import org.tiqian.math.core.MathConstructionPaintKind
import org.tiqian.math.core.MathConstructionShapeKind
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathGlyphPlacement
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.MathRulePlacement
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class MathConstructionOwnershipTest {
    private val ink = MathRect(0f, -8f, 10f, 2f)
    private val box = MathBox(10f, 8f, 2f, ink, emptyList(), emptyList(), SourceRange(0, 20))

    @Test
    fun ordinaryBoxesShareAnIndexButUndeclaredReferencesAreStillInspected() {
        val empty = MathConstructionPaintIndex.forInspection(box)
        val ordinary = box.copy(glyphs = listOf(glyph(null, 1)), rules = listOf(rule(null, 2)))
        assertSame(empty, MathConstructionPaintIndex.forInspection(ordinary))
        assertEquals(emptyList(), empty.ownershipDiagnostics())
        val broken = listOf(
            ordinary.copy(glyphs = ordinary.glyphs + glyph(7, 3)),
            ordinary.copy(rules = ordinary.rules + rule(8, 4)),
            ordinary.copy(constructionPaintGroups = listOf(group(9))),
        )
        for (invalid in broken) {
            val expected = MathConstructionPaintIndex(invalid).ownershipDiagnostics()
            assertEquals(1, expected.size)
            assertEquals(expected, MathConstructionPaintIndex.forInspection(invalid).ownershipDiagnostics())
            assertEquals(expected, invalid.constructionPaintOwnershipDiagnostics())
        }
    }

    @Test
    fun interleavedPlacementsRetainReplayOrderAndRulesCanReferenceAGroupAlone() {
        val grouped = box.copy(
            glyphs = listOf(glyph(7, 8), glyph(2, 3), glyph(null, 9), glyph(7, 1)),
            rules = listOf(rule(7, 8), rule(3, 5), rule(null, 3), rule(7, 1)),
            constructionPaintGroups = listOf(group(3), group(7), group(2)),
        )
        val index = MathConstructionPaintIndex(grouped)
        index.checkGroupIds()
        assertEquals(emptyList(), index.ownershipDiagnostics())
        assertEquals(listOf(glyph(7, 8), glyph(7, 1)), index.glyphs(7))
        assertEquals(listOf(rule(7, 8), rule(7, 1)), index.rules(7))
        assertEquals(emptyList(), index.glyphs(3))
        assertEquals(emptyList(), index.rules(2))
    }

    @Test
    fun declarationsPrecedeOrphansWithStableGroupOrderAndCoveringRanges() {
        val invalid = box.copy(
            constructionPaintGroups = listOf(group(8), group(3), group(3).copy(sourceRange = SourceRange(6, 9))),
            glyphs = listOf(glyph(8, 4, "B"), glyph(7, 1), glyph(8, 8, "A"), glyph(8, 2, "B"), glyph(8, 19)),
            rules = listOf(rule(7, 10), rule(2, 5)),
        )
        val diagnostics = invalid.constructionPaintOwnershipDiagnostics()
        assertEquals(List(5) { DiagnosticCode.InvalidConstructionPaintOwnership }, diagnostics.map { it.code })
        assertEquals(
            listOf(
                "group 3 is declared 2 times",
                "group 3 is declared but has no glyph or rule placements",
                "group 8 owns face owner but references glyphs from B, A",
                "group 2 is referenced by glyph or rule placements but is not declared",
                "group 7 is referenced by glyph or rule placements but is not declared",
            ).map { "$ConstructionOwnershipPolicy: $it" },
            diagnostics.map { it.message },
        )
        assertEquals(
            listOf(SourceRange(3, 9), SourceRange(3, 9), SourceRange(2, 9), SourceRange(5, 6), SourceRange(1, 11)),
            diagnostics.map { it.range },
        )
    }

    @Test
    fun orphanedRuleIsDetectedEvenWithoutDeclarationsOrGlyphs() {
        val index = MathConstructionPaintIndex(box.copy(rules = listOf(rule(3, 1))))
        assertEquals(SourceRange(1, 2), index.ownershipDiagnostics().single().range)
        assertFailsWith<IllegalStateException> { index.checkGroupIds() }
    }

    @Test
    fun replayChecksIdCoverageWhilePreflightAlsoChecksDuplicatesAndOwners() {
        val duplicate = box.copy(
            constructionPaintGroups = listOf(group(4), group(4).copy(faceId = MathFaceId("other"))),
            glyphs = listOf(glyph(4, 1, "other")),
        )
        val repeated = MathConstructionPaintIndex(duplicate)
        repeated.checkGroupIds()
        assertEquals(
            listOf(
                "$ConstructionOwnershipPolicy: group 4 is declared 2 times",
                "$ConstructionOwnershipPolicy: group 4 owns face owner but references glyphs from other",
            ),
            repeated.ownershipDiagnostics().map { it.message },
        )

        // Two declarations and two referenced IDs, but the second ID has no declaration.
        val orphan = MathConstructionPaintIndex(duplicate.copy(rules = listOf(rule(6, 7))))
        assertFailsWith<IllegalStateException> { orphan.checkGroupIds() }
        assertEquals(
            "$ConstructionOwnershipPolicy: group 6 is referenced by glyph or rule placements but is not declared",
            orphan.ownershipDiagnostics().last().message,
        )
    }

    @Test
    fun validGroupDeclarationsAreReadOnceAcrossPreflightAndReplay() {
        var reads = 0
        val groups = object : AbstractList<MathConstructionPaintGroup>() {
            override val size = 128
            override fun get(index: Int): MathConstructionPaintGroup {
                reads++
                return group(size - index)
            }
        }
        val index = MathConstructionPaintIndex(box.copy(
            constructionPaintGroups = groups,
            glyphs = List(groups.size) { glyph(it + 1, it) },
        ))
        repeat(2) {
            index.checkGroupIds()
            assertEquals(emptyList(), index.ownershipDiagnostics())
        }
        assertEquals(groups.size, reads)
    }

    private fun group(id: Int) = MathConstructionPaintGroup(
        id, MathConstructionPaintKind.Radical, MathConstructionShapeKind.Assembly,
        SourceRange(id, id + 1), MathConstructionOutlinePolicy.RequireOutlineUnion, MathFaceId("owner"),
    )

    private fun glyph(id: Int?, offset: Int, face: String = "owner") = MathGlyphPlacement(
        1u, 0f, 0f, 10f, ink, 10f, SourceRange(offset, offset + 1), MathStyle.Text, id, MathFaceId(face),
    )

    private fun rule(id: Int?, offset: Int) =
        MathRulePlacement(0f, -8f, 10f, -7f, SourceRange(offset, offset + 1), id)
}
