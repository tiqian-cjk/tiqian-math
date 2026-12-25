package org.tiqian.math.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import org.tiqian.math.core.*

class MathLayoutFieldsTest {
    private val box = MathBox(
        width = 6f,
        ascent = 4f,
        descent = 1f,
        inkBounds = MathRect(-2f, -3f, 8f, 2f),
        glyphs = emptyList(),
        rules = emptyList(),
        range = SourceRange.Empty,
    )
    private val field = LaidNode(
        MathList(emptyList(), box.range), box, MathAtomClass.Ordinary,
        0f, MathStyle.Text, ScriptBaseKind.CompoundBox,
    )

    @Test
    fun completionRetainsPaintAndConsumesTheTerminalItalicCorrectionOnce() {
        val raw = field.copy(box = box.copy(ascent = 7f, descent = 3f), italicCorrectionPx = 1.5f)
        val completed = raw.completedTeXMathField()
        assertEquals(7.5f, raw.completedTeXScriptFieldWidth())
        assertEquals(field.copy(box = box.copy(width = 7.5f)), completed)
        assertSame(box.inkBounds, completed.box.inkBounds)
        assertSame(completed, completed.completedTeXMathField())

        val negative = field.copy(italicCorrectionPx = -1.5f).completedTeXMathField()
        assertEquals(field, negative)
        assertSame(box, negative.box)
        assertSame(field, field.completedTeXMathField())
    }

    @Test
    fun copyingCleanMetricsPreservesOneBitDifferencesAndSignedZero() {
        val ascent = Float.fromBits(box.ascent.toRawBits() + 1)
        val clean = box.texCleanBoxMetrics.copy(ascent = ascent, descent = -0f)
        val raw = box.copy(width = -0f, descent = 0f, texCleanBoxMetrics = clean)
        val completed = raw.completedTeXBox()
        assertEquals(ascent.toRawBits(), completed.ascent.toRawBits())
        assertEquals((-0f).toRawBits(), completed.descent.toRawBits())
        assertEquals((-0f).toRawBits(), completed.width.toRawBits())
        // clean_box adds the correction before clearing it. -0 + -0 and -0 + 0 differ.
        val negative = field.copy(box = raw, italicCorrectionPx = -0f).completedTeXMathField()
        assertEquals((-0f).toRawBits(), negative.box.width.toRawBits())
        assertEquals(0f.toRawBits(), negative.italicCorrectionPx.toRawBits())
        val positive = field.copy(box = raw, italicCorrectionPx = 0f).completedTeXMathField()
        assertEquals(0f.toRawBits(), positive.box.width.toRawBits())
    }
}
