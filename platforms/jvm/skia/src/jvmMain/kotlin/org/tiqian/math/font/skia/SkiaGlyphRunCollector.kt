package org.tiqian.math.font.skia

import org.jetbrains.skia.Point
import org.jetbrains.skia.shaper.RunHandler
import org.jetbrains.skia.shaper.RunInfo

/** Collect one shape call. Skia may split its output into multiple script runs. */
internal class SkiaGlyphRunCollector : RunHandler {
    private var ids = EmptyIds
    private var count = 0
    private var announced = 0
    val glyphIds get() = if (ids.size == count) ids else ids.copyOf(count)
    var xPositions = EmptyPositions
        private set
    var yPositions = EmptyPositions
        private set
    var clusters = EmptyClusters
        private set
    var advance = 0f
        private set

    override fun beginLine() {
        announced = count
    }

    override fun runInfo(info: RunInfo?) {
        announced += info?.glyphCount ?: 0
    }

    override fun commitRunInfo() = Unit
    override fun runOffset(info: RunInfo?): Point = Point(advance, 0f)

    override fun commitRun(
        info: RunInfo?,
        glyphs: ShortArray?,
        positions: Array<Point?>?,
        clusters: IntArray?,
    ) {
        if (info == null || glyphs == null || positions == null) return
        // Prefer the announced size. Only completed runs contribute glyphs to measurement.
        val end = count + glyphs.size
        if (end > ids.size) {
            val capacity = maxOf(end, announced, ids.size * 2)
            ids = ids.copyOf(capacity)
            xPositions = xPositions.copyOf(capacity)
            yPositions = yPositions.copyOf(capacity)
            this.clusters = this.clusters.copyOf(capacity)
        }
        glyphs.copyInto(ids, count)
        for (index in glyphs.indices) {
            val point = positions.getOrNull(index)
            xPositions[count + index] = point?.x ?: advance
            yPositions[count + index] = point?.y ?: 0f
            this.clusters[count + index] = clusters?.getOrNull(index) ?: 0
        }
        count = end
        advance += info.advanceX
    }

    override fun commitLine() = Unit

    private companion object {
        val EmptyIds = ShortArray(0)
        val EmptyPositions = FloatArray(0)
        val EmptyClusters = IntArray(0)
    }
}
