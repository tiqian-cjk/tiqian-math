package org.tiqian.math.conformance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.tiqian.math.core.MathPaintLayer
import org.tiqian.math.core.MathRulePaintRole
import org.tiqian.math.layout.MathLayoutEngine

class FramePlacementTest {
    @Test
    fun nestedFramesPlaceTheContentOnceAndPreserveCommandSpecificRuleOrder() {
        val source = """\boxed{\bbox[#CAF,2px,border:1px solid red]{\rule{4px}{3px}}}"""
        conformanceBackend.openLeteFace().use { face ->
            val result = MathLayoutEngine(face).layout(source)
            assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString())
            val box = result.box
            val rules = box.rules
            assertEquals(10, rules.size)
            val fill = rules.first()
            assertEquals(MathPaintLayer.Background, fill.paintLayer)
            assertEquals(MathRulePaintRole.BackgroundFill, fill.paintRole)
            assertEquals(List(4) { MathRulePaintRole.Border }, rules.subList(1, 5).map { it.paintRole })
            assertEquals(fill.top, rules[1].top)
            assertEquals(fill.bottom, rules[2].bottom)
            assertEquals(fill.left, rules[3].left)
            assertEquals(fill.right, rules[4].right)

            val content = rules[5]
            assertEquals(source.indexOf("\\rule"), content.sourceRange.start)
            assertEquals(3f + fill.left, content.left)
            assertEquals(7f + fill.left, content.right)
            assertEquals(-3f, content.top)
            assertEquals(0f, content.bottom)

            val outer = rules.takeLast(4)
            assertTrue(outer.all { it.sourceRange.start == 0 && it.paintRole == MathRulePaintRole.MathRule })
            assertEquals(-box.ascent, outer[0].top)
            assertEquals(box.descent, outer[1].bottom)
            assertEquals(0f, outer[2].left)
            assertEquals(box.width, outer[3].right)
        }
    }
}
