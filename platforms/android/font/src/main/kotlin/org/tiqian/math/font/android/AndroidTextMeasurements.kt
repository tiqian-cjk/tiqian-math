package org.tiqian.math.font.android

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import org.tiqian.math.core.MathRect

internal class AndroidTextGeometry(val width: Float, val bounds: MathRect, val missingGlyph: Boolean)

/**
 * Used under the standalone face lock. Only strings registered by that face may be
 * measured here. A registered id always represents the same UTF-16 string.
 */
internal class AndroidTextMeasurements(typeface: Typeface) {
    private data class Key(val glyphId: UShort, val sizeBits: Int)
    private class Coverage(val scalar: Int, val sizeBits: Int, val available: Boolean)

    private val entries = AndroidMeasurementCache<Key, AndroidTextGeometry>(maximumEntries = 256)
    private val coverage = arrayOfNulls<Coverage>(256)
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = typeface
        isSubpixelText = true
    }
    private val outline = Path()
    private val bounds = RectF()

    fun geometry(glyphId: UShort, text: String, size: Float): AndroidTextGeometry {
        if (text.length > 128) return measure(text, size, Path())
        return entries.getOrPut(Key(glyphId, size.toRawBits())) { measure(text, size, outline) }
    }

    /** Return an independent path for the replay cache. Never share the measurement scratch path. */
    fun replayPath(text: String, size: Float): Path {
        paint.textSize = size
        return Path().also { paint.getTextPath(text, 0, text.length, 0f, 0f, it) }
    }

    private fun measure(text: String, size: Float, path: Path): AndroidTextGeometry {
        paint.textSize = size
        val width = paint.getRunAdvance(text, 0, text.length, 0, text.length, false, text.length)
        path.rewind()
        paint.getTextPath(text, 0, text.length, 0f, 0f, path)
        val ink = if (path.isEmpty) {
            MathRect(0f, 0f, 0f, 0f)
        } else {
            path.computeBounds(bounds, true)
            MathRect(bounds.left, bounds.top, bounds.right, bounds.bottom)
        }
        return AndroidTextGeometry(width, ink, hasMissingGlyph(text, size.toRawBits()))
    }

    /** Different labels often share most of their scalars even when no whole string repeats. */
    private fun hasMissingGlyph(text: String, sizeBits: Int): Boolean {
        var offset = 0
        while (offset < text.length) {
            val scalar = Character.codePointAt(text, offset)
            val index = (scalar xor (sizeBits ushr 15)) and coverage.lastIndex
            val entry = coverage[index]
            val available = if (entry != null && entry.scalar == scalar && entry.sizeBits == sizeBits) {
                entry.available
            } else {
                val found = paint.hasGlyph(String(Character.toChars(scalar)))
                coverage[index] = Coverage(scalar, sizeBits, found)
                found
            }
            if (!available) return true
            offset += Character.charCount(scalar)
        }
        return false
    }

    fun stats(): AndroidMeasuredRunCacheStats = entries.stats()

    fun clear() {
        entries.clear()
        coverage.fill(null)
        outline.reset()
    }
}
