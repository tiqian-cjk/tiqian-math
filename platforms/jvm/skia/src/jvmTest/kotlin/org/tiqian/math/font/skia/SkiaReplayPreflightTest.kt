package org.tiqian.math.font.skia

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathConstructionOutlinePolicy
import org.tiqian.math.core.MathConstructionPaintGroup
import org.tiqian.math.core.MathConstructionPaintKind
import org.tiqian.math.core.MathConstructionShapeKind
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathReplayFaceOwnership
import org.tiqian.math.core.SourceRange
import org.tiqian.math.layout.MathFormulaCapabilityCategory
import org.tiqian.math.layout.MathFormulaCapabilityClassifier
import org.tiqian.math.layout.MathLayoutEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SkiaReplayPreflightTest {
    @Test
    fun changingTheLookupDoesNotInvalidateEarlierGlyphOrSizeChecks() {
        SkiaMathFontFace(LeteSansMath.load()).use { face ->
            val source = MathLayoutEngine(face).layout("abc")
            val originals = source.box.glyphs
            assertEquals(3, originals.map { it.glyphId }.distinct().size)
            val sizes = listOf(13f, 24f, Float.fromBits(24f.toRawBits() + 1))
            val positions = sizes.flatMap { size -> originals.map { it.copy(fontSizePx = size) } }
            val result = source.copy(
                box = source.box.copy(glyphs = positions + positions.reversed() + positions),
                fragments = source.fragments + source.fragments.reversed(),
            )
            for (mode in SkiaGlyphRenderMode.entries) {
                val catalog = CountingFace(face)
                val preflight = SkiaMathFormulaRenderPreflight(catalog, glyphMode = mode)
                assertEquals(emptyList(), preflight.inspect(result))
                val count = if (mode == SkiaGlyphRenderMode.TextBlob) originals.size else positions.size
                assertEquals(count, catalog.glyphChecks)
                assertEquals(1, catalog.faceLookups)
                assertEquals(emptyList(), preflight.inspect(result))
                assertEquals(2 * count, catalog.glyphChecks)
            }
        }
    }

    @Test
    fun wholeFormulaAndFragmentsShareOnlySuccessfulChecksWithinOneInspection() {
        SkiaMathFontFace(LeteSansMath.load()).use { face ->
            val original = MathLayoutEngine(face).layout("x")
            val glyph = original.box.glyphs.single()
            val larger = glyph.copy(fontSizePx = glyph.fontSizePx + 1f)
            val fragment = original.fragments.single()
            val repeated = original.copy(
                box = original.box.copy(glyphs = listOf(glyph, larger)),
                fragments = List(128) { fragment },
            )
            for (mode in SkiaGlyphRenderMode.entries) {
                val catalog = CountingFace(face)
                val preflight = SkiaMathFormulaRenderPreflight(catalog, glyphMode = mode)
                assertTrue(preflight.inspect(repeated).isEmpty())
                assertEquals(1, catalog.ownershipChecks)
                assertEquals(1, catalog.faceLookups)
                val expected = if (mode == SkiaGlyphRenderMode.TextBlob) 1 else 2
                assertEquals(expected, catalog.glyphChecks)

                catalog.available = false
                val later = glyph.copy(sourceRange = SourceRange(2, 3))
                val failed = original.copy(
                    source = "x+x",
                    fragments = listOf(fragment.copy(box = fragment.box.copy(glyphs = listOf(later)))),
                )
                val diagnostics = preflight.inspect(failed)
                assertEquals(listOf(glyph.sourceRange, later.sourceRange), diagnostics.map { it.range })
                assertTrue(diagnostics.all { it.code == DiagnosticCode.MissingGlyphOutlineEvidence })
                assertEquals(2, catalog.ownershipChecks)
                assertEquals(expected + 2, catalog.glyphChecks)
                val fallback = checkNotNull(MathFormulaCapabilityClassifier.classify(failed, diagnostics))
                assertEquals(MathFormulaCapabilityCategory.GlyphOutlineUnavailable, fallback.reasons.single().category)
            }
        }
    }

    @Test
    fun glyphIdsAreFaceSpecificAndConflictsOutrankEarlierMissingFaces() {
        SkiaMathFontFace(LeteSansMath.load()).use { face ->
            val original = MathLayoutEngine(face).layout("x")
            val glyph = original.box.glyphs.single()
            val other = object : SkiaReplayFace by face {
                override val faceId = MathFaceId("other")
                override fun canReplayGlyph(glyphId: UShort) = false
            }
            val text = object : SkiaReplayCatalog by face {
                override fun replayFace(faceId: MathFaceId) = other.takeIf { it.faceId == faceId }
            }
            val later = glyph.copy(faceId = other.faceId, sourceRange = SourceRange(2, 3))
            val mixed = original.copy(
                source = "x+x",
                box = original.box.copy(glyphs = listOf(glyph, later)),
                fragments = emptyList(),
            )
            val preflight = SkiaMathFormulaRenderPreflight(combineSkiaReplayCatalogs(face, text))
            val failure = preflight.inspect(mixed).single()
            assertEquals(DiagnosticCode.MissingGlyphOutlineEvidence, failure.code)
            assertEquals(later.sourceRange, failure.range)

            val conflicting = SkiaMathFormulaRenderPreflight(combineSkiaReplayCatalogs(face, face))
            val reversed = mixed.copy(box = mixed.box.copy(glyphs = listOf(later, glyph)))
            val conflict = conflicting.inspect(reversed).single()
            assertEquals(DiagnosticCode.ReplayFaceOwnershipConflict, conflict.code)
            assertEquals(glyph.sourceRange, conflict.range)
        }
    }

    @Test
    fun aVerifiedStandaloneGlyphCannotVouchForAFragmentConstruction() {
        SkiaMathFontFace(LeteSansMath.load()).use { face ->
            val original = MathLayoutEngine(face).layout("x")
            val fragment = original.fragments.single()
            val group = MathConstructionPaintGroup(
                id = 4,
                kind = MathConstructionPaintKind.Radical,
                shapeKind = MathConstructionShapeKind.BaseGlyph,
                sourceRange = fragment.sourceRange,
                outlinePolicy = MathConstructionOutlinePolicy.RequireOutlineUnion,
                faceId = face.faceId,
            )
            val grouped = fragment.box.copy(
                glyphs = listOf(fragment.box.glyphs.single().copy(constructionGroupId = group.id)),
                constructionPaintGroups = listOf(group),
            )
            val layout = original.copy(fragments = listOf(fragment.copy(box = grouped)))
            val diagnostic = SkiaMathFormulaRenderPreflight(CountingFace(face)).inspect(layout).single()
            assertEquals(DiagnosticCode.MissingConstructionOutlineEvidence, diagnostic.code)
            assertEquals(group.sourceRange, diagnostic.range)
        }
    }

    @Test
    fun combinedCatalogReadsEachProviderOncePerQueryAndObservesChanges() {
        SkiaMathFontFace(LeteSansMath.load()).use { face ->
            class Provider(val candidate: SkiaReplayFace) : SkiaReplayCatalog by face {
                var ownsFace = false
                var reads = 0
                override fun replayFace(faceId: MathFaceId): SkiaReplayFace? {
                    reads++
                    return candidate.takeIf { ownsFace && faceId == it.faceId }
                }
            }
            val math = Provider(face)
            val text = Provider(object : SkiaReplayFace by face {})
            val combined = combineSkiaReplayCatalogs(math, text)
            fun checkResolution(expected: MathReplayFaceOwnership, replay: SkiaReplayFace?) {
                val previous = math.reads
                assertEquals(expected, combined.replayFaceOwnership(face.faceId))
                assertEquals(previous + 1, math.reads)
                assertEquals(previous + 1, text.reads)
                assertSame(replay, combined.replayFace(face.faceId))
                assertEquals(previous + 2, math.reads)
                assertEquals(previous + 2, text.reads)
            }
            checkResolution(MathReplayFaceOwnership.Missing, null)
            math.ownsFace = true
            checkResolution(MathReplayFaceOwnership.Unique, math.candidate)
            text.ownsFace = true
            checkResolution(MathReplayFaceOwnership.Conflict, null)
            math.ownsFace = false
            checkResolution(MathReplayFaceOwnership.Unique, text.candidate)
        }
    }

    private class CountingFace(private val face: SkiaMathFontFace) : SkiaReplayFace by face, SkiaReplayCatalog {
        var available = true
        var ownershipChecks = 0
        var faceLookups = 0
        var glyphChecks = 0

        override fun replayFaceOwnership(faceId: MathFaceId): MathReplayFaceOwnership {
            ownershipChecks++
            return face.replayFaceOwnership(faceId)
        }

        override fun replayFace(faceId: MathFaceId): SkiaReplayFace? {
            faceLookups++
            return takeIf { it.faceId == faceId }
        }

        override fun constructionFace(faceId: MathFaceId): SkiaMathFontFace? = null

        override fun canReplayGlyph(glyphId: UShort): Boolean {
            glyphChecks++
            return available && face.canReplayGlyph(glyphId)
        }

        override fun glyphOutline(glyphId: UShort, fontSizePx: Float): SkiaGlyphOutline {
            glyphChecks++
            return if (available) face.glyphOutline(glyphId, fontSizePx) else SkiaGlyphOutline.Unavailable
        }
    }
}
