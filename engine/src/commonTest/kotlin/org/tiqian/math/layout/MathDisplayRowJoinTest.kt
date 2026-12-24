package org.tiqian.math.layout

import org.tiqian.math.core.MathDisplayRow
import org.tiqian.math.core.MathDisplayRows
import org.tiqian.math.core.MathNode
import org.tiqian.math.core.SourceRange
import org.tiqian.math.parser.MathMacroDefinition
import org.tiqian.math.parser.MathParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MathDisplayRowJoinTest {
    @Test
    fun longRunsOnlyCopyTheirContentsAfterOverflow() {
        val rows = parseRows("""abc+\\""".repeat(255) + "xyz")
        var interiorReads = 0
        val tracked = rows.map { row ->
            val original = row.body.children
            val trackedChildren = object : AbstractList<MathNode>() {
                override val size get() = original.size
                override fun get(index: Int): MathNode {
                    if (index > 0 && index < lastIndex) interiorReads++
                    return original[index]
                }
            }
            row.copy(body = row.body.copy(children = trackedChildren))
        }
        assertSame(tracked, rejoinOperatorJunctionRows(tracked) { false })
        assertEquals(0, interiorReads)
        val merged = rejoinOperatorJunctionRows(tracked) { true }.single()
        assertEquals(rows.sumOf { it.body.children.size - 2 }, interiorReads)
        assertEquals(rows.flatMap { it.body.children }, merged.body.children)
    }

    @Test
    fun emptyAndDeclarationRowsKeepThePreviousEdgeAndTagsEndTheRun() {
        val rows = parseRows("""a+\\[.2cm]\scriptstyle\rm\\\\b\tag{1}\\[.3cm]+c\\d\\\displaystyle =e""")
        assertEquals(7, rows.size)
        val merged = rejoinOperatorJunctionRows(rows) { candidates ->
            assertEquals(rows.take(4) + rows.drop(5), candidates)
            true
        }
        assertEquals(3, merged.size)
        assertEquals(rows.take(4).flatMap { it.body.children }, merged[0].body.children)
        assertEquals(SourceRange(0, rows[3].body.range.endExclusive), merged[0].body.range)
        assertEquals(SourceRange(0, rows[3].range.endExclusive), merged[0].range)
        assertEquals(rows[3].tag, merged[0].tag)
        assertEquals(rows[3].rowSeparatorRange, merged[0].rowSeparatorRange)
        assertEquals(rows[3].additionalSpacing, merged[0].additionalSpacing)
        assertSame(rows[4], merged[1])
        assertEquals(rows.drop(5).flatMap { it.body.children }, merged[2].body.children)
    }

    @Test
    fun onlyTrailingPunctuationCanJoinAClause() {
        val rows = parseRows("""x\\,y\\a,\\b""")
        val merged = rejoinOperatorJunctionRows(rows) { candidates ->
            assertEquals(rows.drop(2), candidates)
            true
        }
        assertEquals(rows.take(2), merged.take(2))
        assertEquals(3, merged.size)
        rejoinOperatorJunctionRows(rows.take(2)) { error("No junction to probe") }
    }

    @Test
    fun expandedMacroRowsUseStrictSourceCoverageAndFallBackToAllRowsWhenNoneAreCovered() {
        val nested = parseRows("""\nested{z}""", MathMacroDefinition("nested", 1, """a+\\b\\#1"""))
        // Both joined rows share the invocation range. Only the argument is strictly inside it.
        val merged = rejoinOperatorJunctionRows(nested) { candidates ->
            assertEquals(listOf(nested.last()), candidates)
            true
        }
        assertEquals(2, merged.size)
        val shared = parseRows("""\pair\\z""", MathMacroDefinition("pair", 0, """a+\\b"""))
        assertSame(shared, rejoinOperatorJunctionRows(shared) { candidates ->
            assertEquals(shared, candidates)
            false
        })
    }

    private fun parseRows(source: String, vararg macros: MathMacroDefinition): List<MathDisplayRow> {
        val result = MathParser(macros.toList()).parse(source)
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
        return assertIs<MathDisplayRows>(result.root.children.single()).rows
    }
}
