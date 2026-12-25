package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.*
import org.tiqian.math.font.opentype.OpenTypeMathFont
import org.tiqian.math.parser.MathParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class MathListSpacingTest {
    @Test
    fun repeatedBoundariesShareImmutableSpacingButKeepTheirOwnDecisions() {
        val pass = newPass()
        val items = pass.layoutList(MathParser().parse("x+y+z").root, MathStyle.Text).items
        val decisions = pass.decisions.filter { it.name == "TeXMathAtomSpacing" }
        assertEquals((1..4).map { SourceRange(it, it + 1) }, decisions.map { it.range })
        assertSame(items[1].glueBefore, items[3].glueBefore)
        assertSame(decisions[0].details, decisions[2].details)
        assertSame(decisions[1].details, decisions[3].details)
        assertEquals("Binary", decisions[1].details["left"])
        assertEquals("Ordinary", decisions[1].details["right"])
        val details = decisions[0].details
        assertEquals(
            listOf(
                "left" to "Ordinary", "right" to "Binary", "style" to "Text",
                "table" to "display-text", "kind" to "Medium",
                "naturalPx" to 4f.toString(), "minimumPx" to 0f.toString(), "maximumPx" to 6f.toString(),
                "priority" to "BinaryOperator",
            ),
            details.toList(),
        )
        assertFails { (details as MutableMap<String, String>)["left"] = "changed" }
        assertEquals("Ordinary", decisions[2].details["left"])
    }

    @Test
    fun spacingFollowsTheFullStyleAndActiveSizeAndSurvivesProbeRollback() {
        val pass = newPass()
        fun spacing(style: MathStyle) =
            pass.atomGlue(MathAtomClass.Ordinary, MathAtomClass.Relation, style, SourceRange(1, 2))

        val normal = pass.probeLayout { spacing(MathStyle.Text) }
        assertEquals(0, pass.decisions.size)
        val large = pass.withUserSizeScale(1.5f) { spacing(MathStyle.Text) }
        val cramped = spacing(MathStyle.TextCramped)
        val display = spacing(MathStyle.Display)
        assertSame(normal, spacing(MathStyle.Text))
        assertEquals(5f, normal.naturalPx)
        assertEquals(7.5f, large.naturalPx)
        assertEquals(normal, cramped)
        assertEquals(normal, display)
        assertEquals(
            listOf("Text", "TextCramped", "Display", "Text"),
            pass.decisions.map { it.details.getValue("style") },
        )
        assertEquals(large.naturalPx.toString(), pass.decisions.first().details["naturalPx"])
        assertEquals(normal.naturalPx.toString(), pass.decisions.last().details["naturalPx"])
        val other = newPass()
        other.atomGlue(MathAtomClass.Ordinary, MathAtomClass.Relation, MathStyle.Text, SourceRange.Empty)
        assertNotSame(pass.decisions.last().details, other.decisions.single().details)
    }

    @Test
    fun foldedSpacesKeepGlueOwnershipAndFinalIndicesWhileSignedKernsStaySeparate() {
        val pass = newPass()
        val list = MathParser().parse("""x+\,\,y=\!z+\,w""").root
        val horizontal = pass.layoutList(list, MathStyle.Text)
        val decisionMark = pass.decisions.size
        val fragments = pass.inlineFragments(horizontal)
        assertEquals((0..7).toList(), fragments.map { it.index })
        val breaks = fragments.mapNotNull { it.breakAfter }
        assertEquals(listOf(1, 3, 6), breaks.map { it.afterFragmentIndex })
        assertEquals(listOf(6, 8, 14), breaks.map { it.sourceOffset })
        assertEquals(SourceRange(1, 6), fragments[1].sourceRange)
        assertEquals(SourceRange(11, 14), fragments[6].sourceRange)
        // Two spaces retain the first one's fixed glue. A single space inherits the pair glue.
        assertEquals(
            MathGlueAdjustment(MathGlueKind.None, 10f, 6f, 12f, 4f, 2f, MathAdjustmentPriority.None),
            fragments[1].trailingGlue,
        )
        assertEquals(
            MathGlueAdjustment(MathGlueKind.Medium, 7f, 3f, 9f, 4f, 2f, MathAdjustmentPriority.BinaryOperator),
            fragments[6].trailingGlue,
        )
        for (boundary in breaks) {
            assertEquals(fragments[boundary.afterFragmentIndex].trailingGlue, boundary.discardedTrailingGlue)
        }
        assertEquals(MathGlueAdjustment.Zero, fragments[3].trailingGlue)
        assertEquals(SourceRange(8, 10), fragments[4].sourceRange)
        assertEquals(-3f, fragments[4].leadingKernPx)
        assertEquals(5f, fragments[4].trailingGlue.naturalPx)
        val folds = pass.decisions.drop(decisionMark)
        assertEquals(List(3) { "OperatorTrailingExplicitGlue" }, folds.map { it.name })
        assertEquals(listOf(SourceRange(2, 4), SourceRange(4, 6), SourceRange(12, 14)), folds.map { it.range })
        assertEquals(listOf("1", "1", "11"), folds.map { it.details.getValue("ownerSourceStart") })
    }

    @Test
    fun onlyDeclarationsAndAlphabetScopesMaterializeNewLists() {
        val pass = newPass()
        val flat = MathParser().parse("x+z").root
        val unchanged = pass.resolveListScopes(flat, MathStyle.Text, null)
        assertSame(flat.children, unchanged.nodes)
        assertSame(unchanged.scopeAt(0), unchanged.scopeAt(2))

        val source = """ab\Large\color{red}\mathrm{c\scriptstyle d\mathbf{e\color{blue}f}g}hi\small"""
        val scoped = pass.resolveListScopes(MathParser().parse(source).root, MathStyle.Text, null)
        assertEquals("abcdefghi", scoped.nodes.joinToString("") {
            source.substring(it.range.start, it.range.endExclusive)
        })
        assertSame(scoped.scopeAt(0), scoped.scopeAt(1))
        assertSame(scoped.scopeAt(3), scoped.scopeAt(6))
        assertSame(scoped.scopeAt(7), scoped.scopeAt(8))
        assertEquals(MathStyle.Script, scoped.scopeAt(4).style)
        assertEquals(MathStyle.Text, scoped.scopeAt(7).style)
        assertEquals(MathPaintColor(0, 0, 255), scoped.scopeAt(5).paintColor)
        assertEquals(MathPaintColor(255, 0, 0), scoped.scopeAt(7).paintColor)
        assertEquals(scoped.scopeAt(2).sizeScale, scoped.scopeAt(8).sizeScale)
        assertEquals(null, scoped.scopeAt(8).alphabetOverride)
        assertEquals(0, pass.resolveListScopes(
            MathParser().parse("""\scriptscriptstyle\small""").root, MathStyle.Text, null,
        ).nodes.size)
    }

    @Test
    fun explicitSpacesReuseOnlyTheMatchingPayloadAndValidateEveryOccurrence() {
        val pass = MathLayoutPass(
            SpacingFace, null, MathResourceLimits.Default.copy(maximumResolvedDimensionPx = 4f),
        ).apply { baseFontSizePx = 18f }
        fun space(offset: Int, command: String = "\\,", mu: Float = 3f) =
            pass.layoutExplicitSpace(MathExplicitSpace(command, mu, SourceRange(offset, offset + 2)), MathStyle.Text)

        val first = space(0)
        val second = space(2)
        assertEquals(3f, first.box.width)
        assertEquals(SourceRange(2, 4), second.box.range)
        assertSame(first.box.texCleanBoxMetrics, second.box.texCleanBoxMetrics)
        assertEquals(MathTeXCleanBoxPolicy.CompletedLayoutBox, first.box.texCleanBoxMetrics.policy)
        assertSame(pass.decisions[0].details, pass.decisions[1].details)
        assertEquals(3f, space(4, "\\thinspace").box.width)
        assertEquals("\\thinspace", pass.decisions.last().details["command"])
        assertEquals(-3f, space(6, "\\!", -3f).horizontalKernPx)
        pass.withUserSizeScale(2f) {
            assertEquals(0f, space(8).box.width)
            assertEquals(0f, space(10).box.width)
        }
        assertEquals(listOf(SourceRange(8, 10), SourceRange(10, 12)), pass.diagnostics.map { it.range })
        assertEquals(6f.toString(), pass.decisions.last().details["advancePx"])
        assertEquals(0f.toString(), pass.decisions.last().details["acceptedAdvancePx"])
        assertSame(pass.decisions[4].details, pass.decisions[5].details)
        assertNotSame(pass.decisions[1].details, pass.decisions[5].details)
        assertEquals(3f, space(12).box.width)
        assertSame(pass.decisions[0].details, pass.decisions.last().details)
    }

    private fun newPass() = MathLayoutPass(SpacingFace, null, MathResourceLimits.Default).apply {
        baseFontSizePx = 18f // One mu is one pixel.
    }

    // Fixed advances without glyphs keep these list tests independent of font data and italic corrections.
    private object SpacingFace : MathFontFace {
        override fun resolveSymbol(request: MathSymbolGlyphRequest, fontSizePx: Float) =
            ResolvedMathSymbol(MeasuredMathRun(emptyList(), 8f, 0f, 0f, false), request.identity.baseScalar, true)

        override val mathFont: OpenTypeMathFont get() = error("unused")
        override fun resolveOperator(request: MathOperatorGlyphRequest, fontSizePx: Float): ResolvedMathOperator =
            error("unused")

        override fun shape(
            text: String, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
        ): MeasuredMathRun = error("unused")

        override fun measureGlyph(
            glyphId: UShort, fontSizePx: Float, style: MathStyle, sourceRange: SourceRange,
        ): MeasuredMathRun = error("unused")
    }
}
