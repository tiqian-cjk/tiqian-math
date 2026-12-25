package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathHostTextBoxReplayCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MathReplayPreflightTest {
    private val primary = MathFaceId("primary")
    private val other = MathFaceId("other")
    private val missing = MathFaceId("missing")
    private val conflict = MathFaceId("conflict")
    private val ink = MathRect(0f, -8f, 10f, 2f)

    @Test
    fun onlyUniqueOwnershipIsSharedBetweenTheRootAndItsFragments() {
        val root = box(0, listOf(primary, other, missing))
        val fragments = listOf(box(3, listOf(missing, other)), box(5, listOf(primary)), box(6, listOf(other, missing)))
        val result = layout(root, fragments)
        val queried = mutableListOf<MathFaceId>()
        val visited = mutableListOf<Pair<SourceRange, Set<MathFaceId>>>()
        repeat(2) {
            queried.clear()
            visited.clear()
            val issues = result.inspectReplayBoxes(
                hostTextBoxes = null,
                faceOwnership = { id ->
                    queried += id
                    if (id == missing) MathReplayFaceOwnership.Missing else MathReplayFaceOwnership.Unique
                },
            ) { box, _, failures ->
                visited += box.range to failures
                emptyList()
            }
            assertTrue(issues.isEmpty())
            assertEquals(listOf(primary, other, missing, missing, missing), queried)
            assertEquals(listOf(root.range) + fragments.map { it.range }, visited.map { it.first })
            assertEquals(listOf(setOf(missing), setOf(missing), emptySet(), setOf(missing)), visited.map { it.second })
        }
    }

    @Test
    fun constructionHostAndConflictFailuresPrecedeContentAndSortBySource() {
        val host = MathHostTextPlacement(
            MathHostTextRunId("text"), 0f, 0f, 10f, 8f, 2f, ink, SourceRange(3, 4), MathFontWeight.Regular,
        )
        val hostBox = box(3, listOf(conflict)).copy(hostTextRuns = listOf(host))
        val orphan = hostBox.copy(rules = listOf(MathRulePlacement(0f, 0f, 2f, 1f, SourceRange(1, 2), 9)))
        val root = box(6, listOf(missing, conflict))
        val visited = mutableListOf<MathFaceId>()
        var hostCalls = 0
        val catalog = object : MathHostTextBoxReplayCatalog {
            override fun canReplayHostTextBox(runId: MathHostTextRunId): Boolean {
                hostCalls++
                return false
            }
        }
        val result = layout(root, listOf(orphan, hostBox, root))
        val issues = result.inspectReplayBoxes(catalog, { id ->
            visited += id
            if (id == missing) MathReplayFaceOwnership.Missing else MathReplayFaceOwnership.Conflict
        }) { _, _, _ -> error("content was not eligible for replay") }
        assertEquals(1, hostCalls)
        assertEquals(listOf(missing, conflict, missing, conflict), visited)
        assertEquals(
            listOf(
                DiagnosticCode.InvalidConstructionPaintOwnership,
                DiagnosticCode.NonReplayableHostTextRun,
                DiagnosticCode.ReplayFaceOwnershipConflict,
            ),
            issues.map { it.code },
        )
        assertEquals(listOf(1, 3, 7), issues.map { it.range.start })
    }

    private fun box(start: Int, owners: List<MathFaceId>): MathBox = MathBox(
        10f, 8f, 2f, ink,
        owners.mapIndexed { index, id ->
            MathGlyphPlacement(
                1u, 0f, 0f, 10f, ink, 10f, SourceRange(start + index, start + index + 1),
                MathStyle.Text, faceId = id,
            )
        },
        emptyList(), SourceRange(start, start + owners.size),
    )

    private fun layout(root: MathBox, parts: List<MathBox>) = MathLayoutResult(
        source = "abcdefgh",
        mode = MathMode.Inline,
        initialStyle = MathStyle.Text,
        box = root,
        fragments = parts.mapIndexed { i, box ->
            MathInlineFragment(i, box.range, MathAtomClass.Ordinary, box, 0f, 0f, MathGlueAdjustment.Zero, null)
        },
        breakOpportunities = emptyList(),
        diagnostics = emptyList(),
        lineMetrics = MathFormulaLineMetrics(8f, 2f, 0f, 0f, 8f, 2f, 8f, 2f),
        decisions = emptyList(),
        debugDumpRenderer = { "" },
        fontSizePx = 10f,
        resourceLimits = MathResourceLimits.Default,
    )
}
