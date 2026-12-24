package org.tiqian.math.layout

import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.MathFontFace
import org.tiqian.math.font.MeasuredMathRun

/** Owned by one layout pass. A glyph can be visited again at every enclosing box. */
internal class GlyphOutlineMeasurements(private val source: MathFontFace) {
    private data class Key(
        var face: MathFaceId,
        var glyph: UShort,
        var sizeBits: Int,
        var style: MathStyle,
    )

    private val runs = HashMap<Key, MeasuredMathRun>()
    // Only this lookup key is mutable in use. The map receives a distinct snapshot on a miss.
    private val lookup = Key(MathFaceId.LegacySingleFace, 0u, 0, MathStyle.Text)

    fun measure(
        faceId: MathFaceId,
        glyphId: UShort,
        size: Float,
        style: MathStyle,
        range: SourceRange,
    ): MeasuredMathRun {
        lookup.face = faceId
        lookup.glyph = glyphId
        lookup.sizeBits = size.toRawBits()
        lookup.style = style
        runs[lookup]?.let { return it }

        // Snapshot before calling the backend, which may itself request another measurement.
        val key = lookup.copy()
        val run = if (faceId == source.faceId) {
            source.measureGlyphOutlineBounds(glyphId, size, style, range)
        } else {
            source.measureGlyphOutlineBoundsForFace(faceId, glyphId, size, style, range)
        }
        runs[key] = run
        return run
    }
}
