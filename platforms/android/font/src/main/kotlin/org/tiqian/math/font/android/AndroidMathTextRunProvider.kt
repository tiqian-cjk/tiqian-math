package org.tiqian.math.font.android

import android.graphics.Path
import org.tiqian.math.core.*
import org.tiqian.math.font.MathGlyphBoundsSource
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.font.MathTextRunRequest
import org.tiqian.math.font.MeasuredMathGlyph
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.restrictedStandaloneTextCapabilityIssue

/** API 23+ host-text adapter whose primary typeface comes from caller-supplied font bytes. */
class AndroidMathTextRunProvider private constructor(
    private val replay: TextReplayFace,
) : MathTextRunProvider, AndroidReplayCatalog, AutoCloseable {
    val faceId get() = replay.faceId

    override fun shapeTextAtom(request: MathTextRunRequest): MathTextRunProviderResult =
        restrictedStandaloneTextCapabilityIssue(request)?.let(MathTextRunProviderResult::CapabilityIssue)
            ?: MathTextRunProviderResult.Ready(replay.shape(request))
    override fun replayFace(faceId: MathFaceId): AndroidReplayFace? = replay.takeIf { it.faceId == faceId }
    override fun constructionFace(faceId: MathFaceId): AndroidMathFontFace? = null
    override fun close() = replay.close()

    internal fun measurementCacheStats(): AndroidMeasuredRunCacheStats = replay.measurements.stats()

    companion object {
        fun fromBytes(
            faceId: MathFaceId,
            fontBytes: ByteArray,
            resolvedWeight: MathFontWeight = MathFontWeight.Regular,
        ): AndroidMathTextRunProvider = AndroidMathTextRunProvider(TextReplayFace(faceId, fontBytes, resolvedWeight))
    }

    private class TextReplayFace(
        override val faceId: MathFaceId,
        bytes: ByteArray,
        override val resolvedWeight: MathFontWeight,
    ) : AndroidReplayFace, AutoCloseable {
        private val lock = Any()
        val measurements = AndroidTextMeasurements(createReplayTypeface(bytes.copyOf()))
        private val paths = NativeGlyphPathCache(512)
        private val textByGlyph = LinkedHashMap<UShort, String>()
        private val glyphByText = LinkedHashMap<String, UShort>()
        private var nextGlyphId = 1

        fun shape(request: MathTextRunRequest): MeasuredMathRun = synchronized(lock) {
            val glyphId = glyphByText.getOrPut(request.text) {
                check(nextGlyphId <= 0xFFFF) { "Android standalone text replay registry is full" }
                nextGlyphId++.toUShort().also { textByGlyph[it] = request.text }
            }
            val geometry = measurements.geometry(glyphId, request.text, request.fontSizePx)
            val glyph = MeasuredMathGlyph(
                glyphId = glyphId,
                x = 0f,
                advance = geometry.width,
                inkBounds = geometry.bounds,
                textCluster = 0,
                faceId = faceId,
                fontClass = null,
                requestedWeight = request.requestedWeight,
                resolvedWeight = resolvedWeight,
                fallbackReason = null,
                hostTextDecision = MathHostTextFaceDecision(
                    sourceRange = request.sourceRange,
                    clusterRangeUtf16 = SourceRange(0, request.text.length),
                    hostRole = request.origin.name,
                    faceId = faceId,
                    fontKey = faceId.value,
                    requestedWeight = request.requestedWeight,
                    resolvedWeight = resolvedWeight,
                    // `ExplicitStandaloneSingleFace`: this path shapes with the caller's single
                    // explicit face only — no Android fallback participates (missing glyphs are
                    // reported, not substituted) — matching the Skia backend's decision name.
                    selectionReason = "ExplicitStandaloneSingleFace",
                    substitutionReason = if (request.requestedWeight == resolvedWeight) null
                        else "RequestedWeightUnavailableInExplicitFace",
                ),
            )
            MeasuredMathRun(
                glyphs = listOf(glyph),
                width = geometry.width,
                ascent = (-geometry.bounds.top).coerceAtLeast(0f),
                descent = geometry.bounds.bottom.coerceAtLeast(0f),
                missingGlyph = geometry.missingGlyph,
                boundsSource = MathGlyphBoundsSource.Outline,
            )
        }

        override fun glyphPath(glyphId: UShort, fontSizePx: Float): Path? = synchronized(lock) {
            paths.get(glyphId, fontSizePx)?.let(::Path) ?: run {
                val text = textByGlyph[glyphId] ?: return@synchronized null
                val path = measurements.replayPath(text, fontSizePx)
                paths.put(glyphId, fontSizePx, path)
                Path(path)
            }
        }

        override fun close() {
            synchronized(lock) {
                textByGlyph.clear()
                glyphByText.clear()
                measurements.clear()
                paths.clear()
            }
        }
    }
}
