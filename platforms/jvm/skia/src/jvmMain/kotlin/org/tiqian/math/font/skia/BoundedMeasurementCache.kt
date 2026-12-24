package org.tiqian.math.font.skia

internal data class MathMeasuredRunCacheStats(
    val entries: Int,
    val hits: Long,
    val misses: Long,
)

/** Owns one set of native measurements. Close drains active misses before native release. */
internal class BoundedMeasurementCache<K, V : Any>(
    private val maximumEntries: Int,
    private val closedMessage: String = "Skia math font face is closed",
) {
    private val entries = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
            size > maximumEntries
    }
    private var hits = 0L
    private var misses = 0L
    private var closed = false

    @Synchronized
    fun getOrPut(key: K, retain: Boolean = true, produce: () -> V): V {
        check(!closed) { closedMessage }
        if (retain) entries[key]?.let {
            hits += 1
            return it
        }
        misses += 1
        return produce().also { if (retain) entries[key] = it }
    }

    @Synchronized
    fun stats(): MathMeasuredRunCacheStats = MathMeasuredRunCacheStats(entries.size, hits, misses)

    @Synchronized
    fun close() {
        // A measurement waiting on this lock must not restart native work after teardown.
        closed = true
        entries.clear()
    }
}
