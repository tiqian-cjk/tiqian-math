package org.tiqian.math.font.skia

import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.MathConstructionOutlineCapability
import org.tiqian.math.font.MathConstructionOutlineEvidence
import org.tiqian.math.font.MathConstructionOutlineUnavailableReason
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

class MathFontMeasurementCacheTest {
    @Test
    fun aMissingTopStrokeDoesNotMakeAValidPathUnreplayable() {
        val lete = LeteSansMath.load()
        // With zero rule thickness the sampling zone only touches the top edge of the equals sign.
        val font = lete.copy(constants = lete.constants.copy(radicalRuleThickness = 0))
        SkiaMathFontFace(font).use { face ->
            val glyph = face.shapeConstructionBase("=", 32f, SourceRange(0, 1)).glyphs.single().glyphId
            repeat(2) {
                val measured = face.measureOutlineConstructionGlyph(glyph, 32f, MathStyle.Text, SourceRange(0, 1))
                assertEquals(
                    MathConstructionOutlineUnavailableReason.TopStrokeUnavailable,
                    assertIs<MathConstructionOutlineEvidence.Unavailable>(measured.evidence).reason,
                )
                assertEquals(MathConstructionOutlineCapability.Replayable, measured.outlineCapability)
            }
            assertEquals(MathMeasuredRunCacheStats(1, 1, 1), face.measurementCacheStats().outlineEvidence)
        }
    }

    @Test
    fun concurrentCloseDrainsMeasurementsAndRejectsFurtherRequests() {
        val face = SkiaMathFontFace(LeteSansMath.load())
        val pool = Executors.newFixedThreadPool(4)
        val range = SourceRange(0, 1)
        try {
            val glyph = face.shapeOutlineConstructionBase("√", 32f, range).run.glyphs.single().glyphId
            val start = CyclicBarrier(4)
            val tasks = List(4) { index ->
                Callable<Unit> {
                    start.await(10, TimeUnit.SECONDS)
                    if (index < 2) {
                        face.close()
                    } else {
                        // An in-flight probe may finish before shutdown or observe a closed cache.
                        try {
                            if (index == 2) face.measureOutlineConstructionGlyph(glyph, 33f, MathStyle.Text, range)
                            else face.shapeOutlineConstructionBase("√", 34f, range)
                        } catch (closed: IllegalStateException) {
                            assertEquals("Skia math font face is closed", closed.message)
                        }
                    }
                }
            }
            pool.invokeAll(tasks, 30, TimeUnit.SECONDS).forEach { it.get() }
            val stats = face.measurementCacheStats()
            assertEquals(0, stats.shapedRuns.entries)
            assertEquals(0, stats.glyphMeasurements.entries)
            assertEquals(0, stats.outlineEvidence.entries)
            assertFailsWith<IllegalStateException> { face.shape("", 32f, MathStyle.Text, SourceRange.Empty) }
            assertFailsWith<IllegalStateException> { face.measureGlyph(glyph, 32f, MathStyle.Text, range) }
        } finally {
            pool.shutdownNow()
            face.close()
        }
    }

    @Test
    fun outlineEvidenceIsSharedWithoutReplacingTheCurrentMeasurement() {
        SkiaMathFontFace(LeteSansMath.load()).use { face ->
            val range = SourceRange(0, 1)
            val later = SourceRange(8, 9)
            val first = face.shapeOutlineConstructionBase("√", 32f, range)
            val glyph = first.run.glyphs.single().glyphId
            val repeated = face.shapeOutlineConstructionBase("√", 32f, later)
            val measured = face.measureOutlineConstructionGlyph(glyph, 32f, MathStyle.Script, later)

            assertIs<MathConstructionOutlineEvidence.Available>(first.evidence)
            assertSame(first.evidence, repeated.evidence)
            assertSame(first.evidence, measured.evidence)
            assertSame(face.measureGlyphOutlineBounds(glyph, 32f, MathStyle.Text, range), measured.run)
            assertEquals(MathConstructionOutlineCapability.Replayable, measured.outlineCapability)
            assertEquals(MathMeasuredRunCacheStats(1, 2, 1), face.measurementCacheStats().outlineEvidence)

            val adjacentSize = Float.fromBits(32f.toRawBits() + 1)
            face.measureOutlineConstructionGlyph(glyph, adjacentSize, MathStyle.Text, range)
            face.shapeOutlineConstructionBase("(", 32f, range)
            val blank = face.shapeOutlineConstructionBase(" ", 32f, range)
            val multiple = face.shapeOutlineConstructionBase("√√", 32f, SourceRange(0, 2))
            assertEquals(
                MathConstructionOutlineUnavailableReason.GlyphOutlineUnavailable,
                assertIs<MathConstructionOutlineEvidence.Unavailable>(blank.evidence).reason,
            )
            assertEquals(
                MathConstructionOutlineUnavailableReason.ExpectedSingleGlyphRun,
                assertIs<MathConstructionOutlineEvidence.Unavailable>(multiple.evidence).reason,
            )
            assertEquals(MathMeasuredRunCacheStats(3, 2, 3), face.measurementCacheStats().outlineEvidence)
        }
    }

    @Test
    fun concurrentProbesShareOneResultAndEvictionAndCloseReleaseEntries() {
        val face = SkiaMathFontFace(LeteSansMath.load())
        val pool = Executors.newFixedThreadPool(4)
        val range = SourceRange(0, 1)
        try {
            val glyph = face.shapeConstructionBase("√", 32f, range).glyphs.single().glyphId
            fun probe(size: Float) = face.measureOutlineConstructionGlyph(glyph, size, MathStyle.Text, range)
            val tasks = List(32) { Callable { probe(32f) } }
            val results = pool.invokeAll(tasks, 30, TimeUnit.SECONDS).map { it.get() }
            for (result in results) assertSame(results.first().evidence, result.evidence)
            assertEquals(MathMeasuredRunCacheStats(1, 31, 1), face.measurementCacheStats().outlineEvidence)

            for (offset in 1..512) probe(Float.fromBits(32f.toRawBits() + offset))
            assertEquals(results.first(), probe(32f))
            assertEquals(MathMeasuredRunCacheStats(512, 31, 514), face.measurementCacheStats().outlineEvidence)
        } finally {
            pool.shutdownNow()
            face.close()
        }
        assertEquals(0, face.measurementCacheStats().outlineEvidence.entries)
        assertFailsWith<IllegalStateException> { face.shapeOutlineConstructionBase("√", 32f, range) }
    }

    @Test
    fun cachesSourceIndependentShapingAndGlyphMetricsByStyleSizeAndBoundsPolicy() {
        SkiaMathFontFace(LeteSansMath.load()).use { face ->
            val first = face.shape("x+y", 32f, MathStyle.Text, SourceRange(0, 3))
            val repeated = face.shape("x+y", 32f, MathStyle.Text, SourceRange(20, 23))
            assertSame(first, repeated, "source ownership is attached by layout, not font measurement")

            face.shape("x+y", 32f, MathStyle.Script, SourceRange(0, 3))
            val glyphId = first.glyphs.first().glyphId
            val measured = face.measureGlyph(glyphId, 32f, MathStyle.Text, SourceRange(0, 1))
            val repeatedMeasurement = face.measureGlyph(glyphId, 32f, MathStyle.Script, SourceRange(8, 9))
            assertSame(measured, repeatedMeasurement, "a resolved glyph id is independent of source and ssty")
            face.measureGlyphOutlineBounds(glyphId, 32f, MathStyle.Text, SourceRange(0, 1))
            face.measureGlyphOutlineBounds(glyphId, 32f, MathStyle.Text, SourceRange(8, 9))

            val stats = face.measurementCacheStats()
            assertEquals(2, stats.shapedRuns.entries)
            assertEquals(1, stats.shapedRuns.hits)
            assertEquals(2, stats.shapedRuns.misses)
            assertEquals(2, stats.glyphMeasurements.entries)
            assertEquals(2, stats.glyphMeasurements.hits)
            assertEquals(2, stats.glyphMeasurements.misses)
        }
    }
}
