package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathSymbolGlyphRequest
import org.tiqian.math.font.MeasuredMathGlyph
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.ResolvedMathSymbol
import kotlin.test.*

class SymbolResolutionDecisionsTest {
    private val symbol = MathSymbol(
        "x", MathSymbolIdentity.LatinLetter('x'), MathAtomClass.Ordinary, MathFamily.Letters,
        MathFamilyBinding.Variable, range = SourceRange(0, 1),
    )
    private val glyph = MeasuredMathGlyph(4u, 0f, 8f, MathRect(0f, -8f, 8f, 0f), faceId = MathFaceId("a"))

    private fun SymbolResolutionDecisions.resolve(
        node: MathSymbol = symbol,
        glyphs: List<MeasuredMathGlyph> = listOf(glyph),
        alphabet: MathAlphabet = node.alphabet,
        scalar: Int = 'x'.code,
        correction: Float = 0f,
    ) = record(
        node,
        MathSymbolGlyphRequest(node.identity, node.family, alphabet, MathStyle.Text, node.range),
        ResolvedMathSymbol(MeasuredMathRun(glyphs, 8f, 8f, 0f, false), scalar, true),
        correction,
    )

    @Test
    fun onlyTheImmutableFieldsAreSharedWithinOnePass() {
        val decisions = SymbolResolutionDecisions()
        val first = decisions.resolve()
        val later = decisions.resolve(symbol.copy(range = SourceRange(2, 3)), listOf(glyph.copy()))
        assertSame(first.details, later.details)
        assertEquals(SourceRange(0, 1), first.range)
        assertEquals(SourceRange(2, 3), later.range)
        assertNotSame(first.details, SymbolResolutionDecisions().resolve().details)
        assertEquals(18, first.details.size)
        assertEquals("U+0078", first.details["baseScalar"])
        assertEquals("4", first.details["glyphIds"])
        assertFails {
            @Suppress("UNCHECKED_CAST")
            (later.details as MutableMap<String, String>)["faceIds"] = "mutated"
        }
        assertEquals("a", first.details["faceIds"])
    }

    @Test
    fun changesInSelectionOrRunShapeKeepTheirOwnEvidence() {
        val decisions = SymbolResolutionDecisions()
        decisions.resolve()
        val other = glyph.copy(glyphId = 9u, faceId = MathFaceId("b"), resolvedWeight = MathFontWeight.Bold)
        assertEquals("Bold", decisions.resolve(glyphs = listOf(other)).details["resolvedWeight"])
        assertEquals("Bold", decisions.resolve(alphabet = MathAlphabet.Bold).details["resolvedAlphabet"])
        assertEquals("U+1D465", decisions.resolve(scalar = 0x1D465).details["backendScalar"])
        assertEquals("0.5", decisions.resolve(correction = 0.5f).details["italicCorrectionPx"])
        val compound = decisions.resolve(glyphs = listOf(glyph, other)).details
        assertEquals("4,9", compound["glyphIds"])
        assertEquals("a,b", compound["faceIds"])
        assertEquals("Regular", compound["resolvedWeight"])
        val empty = decisions.resolve(glyphs = emptyList()).details
        assertEquals("", empty["glyphIds"])
        assertEquals("null", empty["resolvedWeight"])
    }
}
