package org.tiqian.math.layout

import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathRect
import org.tiqian.math.core.SourceRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MathTableColumnWidthsTest {
    @Test
    fun sparseColumnsScanEachRowAndPresentCellOnce() {
        val widths = listOf(1.125f, 3.5f, 2.25f, 8.125f)
        val cells = widths.map(::box)
        var rowReads = 0
        var cellReads = 0
        val rows = object : AbstractList<List<MathBox>>() {
            override val size = 512
            override fun get(index: Int): List<MathBox> {
                rowReads++
                return object : AbstractList<MathBox>() {
                    override val size = if (index == 1) cells.size else 1
                    override fun get(index: Int): MathBox {
                        cellReads++
                        return cells[if (size == 1) 1 else index]
                    }
                }
            }
        }

        val actual = tableColumnWidths(rows, 4096)
        assertEquals(4096, actual.size)
        assertEquals(listOf(3.5f, 3.5f, 2.25f, 8.125f), actual.take(4))
        assertTrue(actual.drop(4).all { it == 0f })
        assertEquals(rows.size, rowReads)
        assertEquals(rows.size - 1 + cells.size, cellReads)
    }

    @Test
    fun presentWidthsMatchTheColumnWiseMaximumIncludingSignedZero() {
        val rows = listOf(listOf(box(-0f), box(-0f)), listOf(box(-0f)))
        val expected = List(3) { column -> rows.maxOf { it.getOrNull(column)?.width ?: 0f } }
        assertEquals(expected.map { it.toRawBits() }, tableColumnWidths(rows, 3).map { it.toRawBits() })
    }

    @Test
    fun emptyRowsAndDeclaredColumnsDoNotInventWidths() {
        assertEquals(listOf(0f, 0f), tableColumnWidths(emptyList(), 2))
        assertEquals(emptyList(), tableColumnWidths(listOf(emptyList()), 0))
        val rows = listOf(emptyList(), listOf(box(1.5f), box(0f)), listOf(box(0.75f)))
        assertEquals(listOf(1.5f, 0f, 0f), tableColumnWidths(rows, 3))
    }

    private fun box(width: Float) =
        MathBox(width, 0f, 0f, MathRect(0f, 0f, width, 0f), emptyList(), emptyList(), SourceRange.Empty)
}
