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

    private class Entry(
        val face: MathFaceId,
        val glyph: UShort,
        val sizeBits: Int,
        val style: MathStyle,
        val run: MeasuredMathRun,
    )

    // A small formula can visit the same few glyphs at every enclosing box. Keep the
    // first occupant of each slot and fall back to exact keys for all collisions.
    private val direct = arrayOfNulls<Entry>(16)
    private var collisions: HashMap<Key, MeasuredMathRun>? = null
    private val lookup = Key(MathFaceId.LegacySingleFace, 0u, 0, MathStyle.Text)

    fun measure(
        faceId: MathFaceId,
        glyphId: UShort,
        size: Float,
        style: MathStyle,
        range: SourceRange,
    ): MeasuredMathRun {
        val bits = size.toRawBits()
        val slot = (glyphId.toInt() xor style.ordinal xor (bits ushr 20)) and direct.lastIndex
        val entry = direct[slot]
        if (entry != null) {
            if (entry.glyph == glyphId && entry.sizeBits == bits && entry.style == style && entry.face == faceId) {
                return entry.run
            }
            collisions?.let { map ->
                lookup.face = faceId
                lookup.glyph = glyphId
                lookup.sizeBits = bits
                lookup.style = style
                map[lookup]?.let { return it }
            }
        }

        val run = if (faceId == source.faceId) {
            source.measureGlyphOutlineBounds(glyphId, size, style, range)
        } else {
            source.measureGlyphOutlineBoundsForFace(faceId, glyphId, size, style, range)
        }
        // An adapter may itself request a measurement. Recheck the slot and never use
        // the shared lookup key after the callback, including on a nested collision.
        if (direct[slot] == null) {
            direct[slot] = Entry(faceId, glyphId, bits, style, run)
        } else {
            val map = collisions ?: HashMap<Key, MeasuredMathRun>().also { collisions = it }
            map[Key(faceId, glyphId, bits, style)] = run
        }
        return run
    }
}
