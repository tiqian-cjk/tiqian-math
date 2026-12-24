package org.tiqian.math.font.android

import android.graphics.Path
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathReplayFaceOwnership
import org.tiqian.math.core.SourceRange
import org.tiqian.math.layout.MathFormulaCapabilityCategory
import org.tiqian.math.layout.MathFormulaCapabilityClassifier
import org.tiqian.math.layout.MathLayoutEngine
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class AndroidReplayPreflightTest {
    @Test
    fun successfulPathsAreSizeSpecificAndFailuresKeepEachBoxFirstPlacement() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AndroidMathFontFace.loadLete(context).use { face ->
            val original = MathLayoutEngine(face).layout("x")
            val glyph = original.box.glyphs.single()
            val duplicate = glyph.copy(sourceRange = SourceRange(2, 3))
            val larger = glyph.copy(fontSizePx = glyph.fontSizePx + 1f, sourceRange = SourceRange(4, 5))
            val later = glyph.copy(sourceRange = SourceRange(6, 7))
            val fragment = original.fragments.single()
            val repeated = original.copy(
                source = "x+x+x+x",
                box = original.box.copy(glyphs = listOf(glyph, duplicate, larger)),
                fragments = List(128) { fragment },
            )
            val catalog = CountingFace(face)
            val preflight = AndroidMathFormulaRenderPreflight(catalog)
            assertTrue(preflight.inspect(repeated).isEmpty())
            assertEquals(1, catalog.ownershipChecks)
            assertEquals(1, catalog.faceLookups)
            assertEquals(2, catalog.pathChecks)

            catalog.available = false
            val failed = repeated.copy(
                fragments = listOf(fragment.copy(box = fragment.box.copy(glyphs = listOf(later)))),
            )
            val diagnostics = preflight.inspect(failed)
            assertEquals(listOf(glyph.sourceRange, larger.sourceRange, later.sourceRange), diagnostics.map { it.range })
            assertTrue(diagnostics.all { it.code == DiagnosticCode.MissingGlyphOutlineEvidence })
            assertEquals(2, catalog.ownershipChecks)
            assertEquals(5, catalog.pathChecks)
            val fallback = checkNotNull(MathFormulaCapabilityClassifier.classify(failed, diagnostics))
            assertEquals(MathFormulaCapabilityCategory.GlyphOutlineUnavailable, fallback.reasons.single().category)
        }
    }

    @Test
    fun conflictingReplayFaceTakesPrecedenceOverMissingGlyphPaths() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AndroidMathFontFace.loadLete(context).use { face ->
            val original = MathLayoutEngine(face).layout("x")
            val glyph = original.box.glyphs.single()
            val missing = glyph.copy(faceId = MathFaceId("missing"))
            val conflict = glyph.copy(sourceRange = SourceRange(2, 3))
            val mixed = original.copy(
                source = "x+x",
                box = original.box.copy(glyphs = listOf(missing, conflict)),
                fragments = emptyList(),
            )
            val catalog = combineAndroidReplayCatalogs(face, face)
            val diagnostic = AndroidMathFormulaRenderPreflight(catalog).inspect(mixed).single()
            assertEquals(DiagnosticCode.ReplayFaceOwnershipConflict, diagnostic.code)
            assertEquals(conflict.sourceRange, diagnostic.range)
        }
    }

    private class CountingFace(private val face: AndroidMathFontFace) :
        AndroidReplayFace by face, AndroidReplayCatalog {
        var available = true
        var ownershipChecks = 0
        var faceLookups = 0
        var pathChecks = 0

        override fun replayFaceOwnership(faceId: MathFaceId): MathReplayFaceOwnership {
            ownershipChecks++
            return face.replayFaceOwnership(faceId)
        }

        override fun replayFace(faceId: MathFaceId): AndroidReplayFace? {
            faceLookups++
            return takeIf { it.faceId == faceId }
        }

        override fun constructionFace(faceId: MathFaceId): AndroidMathFontFace? = face.constructionFace(faceId)

        override fun glyphPath(glyphId: UShort, fontSizePx: Float): Path? {
            pathChecks++
            return if (available) face.glyphPath(glyphId, fontSizePx) else null
        }
    }
}
