package org.tiqian.math.font.android

internal data class AndroidMeasuredRunCacheStats(
    val entries: Int,
    val hits: Long,
    val misses: Long,
)

/** Bounded source-independent measurements owned by a single Android face. */
internal class AndroidMeasurementCache<K, V : Any>(
    private val maximumEntries: Int,
) {
    private val entries = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
            size > maximumEntries
    }
    private var hits = 0L
    private var misses = 0L
    private var closed = false

    @Synchronized
    fun getOrPut(key: K, produce: () -> V): V {
        check(!closed) { "Android math font face is closed" }
        entries[key]?.let {
            hits += 1
            return it
        }
        misses += 1
        return produce().also { entries[key] = it }
    }

    @Synchronized
    fun stats(): AndroidMeasuredRunCacheStats = AndroidMeasuredRunCacheStats(entries.size, hits, misses)

    @Synchronized
    fun clear() = entries.clear()

    @Synchronized
    fun close() {
        closed = true
        entries.clear()
    }
}
