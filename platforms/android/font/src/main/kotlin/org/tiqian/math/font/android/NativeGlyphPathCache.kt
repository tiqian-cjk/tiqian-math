package org.tiqian.math.font.android

import android.graphics.Path

/** All access is serialized by the owning face, including the reusable lookup. */
internal class NativeGlyphPathCache(private val maximumEntries: Int) {
    private val paths = object : LinkedHashMap<GlyphPathKey, Path>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<GlyphPathKey, Path>?): Boolean =
            size > maximumEntries
    }

    private val lookup = GlyphPathKey(0u, 0f)

    fun get(glyphId: UShort, fontSizePx: Float): Path? {
        lookup.glyphId = glyphId
        lookup.fontSizePx = fontSizePx
        return paths[lookup]
    }

    fun put(glyphId: UShort, fontSizePx: Float, path: Path) {
        paths[GlyphPathKey(glyphId, fontSizePx)] = path
    }

    fun clear() = paths.clear()
}

private data class GlyphPathKey(var glyphId: UShort, var fontSizePx: Float)
