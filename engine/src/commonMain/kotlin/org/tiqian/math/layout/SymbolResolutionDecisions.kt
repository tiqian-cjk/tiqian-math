package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathSymbolGlyphRequest
import org.tiqian.math.font.MeasuredMathGlyph
import org.tiqian.math.font.ResolvedMathSymbol

/**
 * Shares only the formatted evidence within one layout pass. Every noad still resolves
 * against its own source range, and even identical source text can select a different face.
 */
internal class SymbolResolutionDecisions {
    private val fields = HashMap<Key, Map<String, String>>()

    fun record(
        node: MathSymbol,
        request: MathSymbolGlyphRequest,
        resolved: ResolvedMathSymbol,
        italicCorrection: Float,
    ): MathLayoutDecision {
        val glyphs = resolved.run.glyphs
        val key = Key(
            node.sourceText, node.identity, node.atomClass, node.familyBinding, node.family, node.alphabet,
            request.family, request.alphabet, resolved.backendScalar, glyphs.firstOrNull(), italicCorrection,
        )
        // A multi-glyph run also reports the subsequent IDs and faces. Never retain a
        // provider-owned list or conflate two runs that merely share the first glyph.
        val details = if (glyphs.size > 1) {
            key.format(
                glyphs.joinToString(",") { it.glyphId.toString() },
                glyphs.joinToString(",") { it.faceId.toString() },
            )
        } else {
            fields.getOrPut(key) { key.format() }
        }
        return MathLayoutDecision("TeXMathSymbolResolution", node.range, details)
    }

    private data class Key(
        val sourceText: String,
        val identity: MathSymbolIdentity,
        val atomClass: MathAtomClass,
        val familyBinding: MathFamilyBinding,
        val declaredFamily: MathFamily,
        val declaredAlphabet: MathAlphabet,
        val resolvedFamily: MathFamily,
        val resolvedAlphabet: MathAlphabet,
        val backendScalar: Int,
        val first: MeasuredMathGlyph?,
        val italicCorrection: Float,
    ) {
        fun format(
            glyphIds: String = first?.glyphId?.toString().orEmpty(),
            faceIds: String = first?.faceId?.toString().orEmpty(),
        ): Map<String, String> = buildMap(18) {
            put("sourceText", sourceText)
            put("identity", identity.debugName)
            put("baseScalar", unicodeLabel(identity.baseScalar))
            put("atomClass", atomClass.toString())
            put("familyBinding", familyBinding.toString())
            put("declaredFamily", declaredFamily.toString())
            put("declaredAlphabet", declaredAlphabet.toString())
            put("resolvedFamily", resolvedFamily.toString())
            put("resolvedAlphabet", resolvedAlphabet.toString())
            put("backendScalar", unicodeLabel(backendScalar))
            put("glyphIds", glyphIds)
            put("faceIds", faceIds)
            put("fontClass", first?.fontClass.toString())
            put("requestedWeight", first?.requestedWeight.toString())
            put("resolvedWeight", first?.resolvedWeight.toString())
            put("fallbackReason", first?.fallbackReason.toString())
            put("italicCorrectionPx", italicCorrection.toString())
            put("shaping", "single-noad")
        }
    }
}
