package org.tiqian.math.font.skia

import org.jetbrains.skia.Point
import org.jetbrains.skia.shaper.RunInfo
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class SkiaGlyphRunCollectorTest {
    @Test
    fun scriptRunsAppendCoordinatesAndClustersInReplayOrder() {
        val collector = SkiaGlyphRunCollector()
        val first = RunInfo(0L, 0, 17.25f, 0f, 2, 0, 2)
        val second = RunInfo(0L, 0, 4.5f, 0f, 2, 2, 1)
        collector.beginLine()
        collector.runInfo(first)
        collector.runInfo(second)
        collector.commitRunInfo()
        val ids = shortArrayOf(9, 11)
        val clusters = intArrayOf(0, 1)
        collector.commitRun(first, ids, arrayOf(Point(0f, 1f), Point(8.75f, -2f)), clusters)
        // Native run callbacks may reuse their input buffers.
        ids[0] = 12
        ids[1] = 13
        clusters.fill(2)
        assertEquals(17.25f, collector.runOffset(second).x)
        collector.commitRun(second, ids, arrayOf(null, Point(19f, 0.5f)), clusters)
        collector.commitLine()
        assertContentEquals(shortArrayOf(9, 11, 12, 13), collector.glyphIds)
        assertContentEquals(floatArrayOf(0f, 8.75f, 17.25f, 19f), collector.xPositions)
        assertContentEquals(floatArrayOf(1f, -2f, 0f, 0.5f), collector.yPositions)
        assertContentEquals(intArrayOf(0, 1, 2, 2), collector.clusters)
        assertEquals(21.75f, collector.advance)
    }

    @Test
    fun onlyCommittedGlyphsReachTheFont() {
        val collector = SkiaGlyphRunCollector()
        val info = RunInfo(0L, 0, 7f, 0f, 2, 0, 2)
        collector.beginLine()
        collector.runInfo(info)
        collector.commitRunInfo()
        collector.commitRun(info, shortArrayOf(3), arrayOf(Point(0f, 0f)), null)
        collector.commitRun(info, null, null, null)
        collector.commitLine()
        assertContentEquals(shortArrayOf(3), collector.glyphIds)
        assertEquals(0, collector.clusters.first())
        assertEquals(7f, collector.advance)
    }
}
