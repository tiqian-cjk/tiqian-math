package org.tiqian.math.font

/**
 * Returns each glyph's exclusive UTF-16 cluster end in glyph order. Several glyphs may
 * share one cluster and visual order may differ from logical order. Storage depends on
 * the number of glyphs, even for sparse runs in a long source string.
 */
inline fun utf16ClusterEnds(glyphCount: Int, textLength: Int, clusterAt: (Int) -> Int): IntArray {
    val offsets = IntArray(glyphCount) { clusterAt(it) }
    var ascending = true
    var descending = true
    for (i in 1 until glyphCount) {
        if (offsets[i] < offsets[i - 1]) ascending = false
        if (offsets[i] > offsets[i - 1]) descending = false
    }
    // Some legacy math adapters also supply out-of-range starts. In that case keep
    // the text end as a normal boundary and let the caller apply its mapping policy.
    val last = if (ascending) offsets.lastOrNull() else offsets.firstOrNull()
    if ((!ascending && !descending) || (last != null && last > textLength)) {
        val boundaries = offsets.toMutableSet()
        boundaries.add(textLength)
        val sorted = boundaries.sorted()
        for (i in offsets.indices) {
            offsets[i] = sorted.getOrElse(sorted.binarySearch(offsets[i]) + 1) { textLength }
        }
        return offsets
    }

    // Visit the greatest logical offset first. Replace starts in place only after
    // remembering the next distinct boundary, including across repeated clusters.
    var previous = textLength
    var end = textLength
    for (i in if (ascending) offsets.lastIndex downTo 0 else offsets.indices) {
        val start = offsets[i]
        if (start != previous) {
            end = previous
            previous = start
        }
        offsets[i] = end
    }
    return offsets
}
