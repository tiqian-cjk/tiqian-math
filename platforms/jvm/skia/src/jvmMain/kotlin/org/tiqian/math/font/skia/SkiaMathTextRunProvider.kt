package org.tiqian.math.font.skia

import org.jetbrains.skia.*
import org.jetbrains.skia.shaper.*
import org.tiqian.math.core.*
import org.tiqian.math.font.MathGlyphBoundsSource
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.font.MathTextRunRequest
import org.tiqian.math.font.MeasuredMathGlyph
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.restrictedStandaloneTextCapabilityIssue
import org.tiqian.math.font.utf16ClusterEnds
import kotlin.math.max

/** Explicit standalone/provider-test adapter. It owns one host-selected text face, not fallback. */
class SkiaMathTextRunProvider private constructor(
    private val replay: TextReplayFace,
) : MathTextRunProvider, SkiaReplayCatalog, AutoCloseable {
    val faceId get() = replay.faceId

    override fun shapeTextAtom(request: MathTextRunRequest): MathTextRunProviderResult =
        restrictedStandaloneTextCapabilityIssue(request)?.let(MathTextRunProviderResult::CapabilityIssue)
            ?: MathTextRunProviderResult.Ready(replay.shape(request))

    override fun replayFace(faceId: MathFaceId): SkiaReplayFace? = replay.takeIf { it.faceId == faceId }
    override fun constructionFace(faceId: MathFaceId): SkiaMathFontFace? = null
    override fun close() = replay.close()

    internal fun measurementCacheStats(): MathMeasuredRunCacheStats = replay.measurements.stats()

    companion object {
        fun fromBytes(
            faceId: MathFaceId,
            fontBytes: ByteArray,
            resolvedWeight: MathFontWeight = MathFontWeight.Regular,
        ): SkiaMathTextRunProvider = SkiaMathTextRunProvider(TextReplayFace(faceId, fontBytes, resolvedWeight))
    }

    private class TextReplayFace(
        override val faceId: MathFaceId,
        bytes: ByteArray,
        override val resolvedWeight: MathFontWeight,
    ) : SkiaReplayFace, AutoCloseable {
        private val typeface: Typeface
        private val shaper = Shaper.makeShaperDrivenWrapper()
        val measurements = BoundedMeasurementCache<TextShapeKey, TextShape>(
            maximumEntries = 128,
            closedMessage = "Skia text provider is closed",
        )
        private var closed = false

        init {
            val data = Data.makeFromBytes(bytes.copyOf())
            try {
                typeface = requireNotNull(FontMgr.default.makeFromData(data)) { "Skia rejected text provider $faceId" }
            } finally {
                data.close()
            }
        }

        fun shape(request: MathTextRunRequest): MeasuredMathRun {
            if (request.text.isEmpty()) return MeasuredMathRun(emptyList(), 0f, 0f, 0f, false)
            val language = request.locale ?: "und"
            val key = TextShapeKey(request.text, request.fontSizePx.toRawBits(), language)
            // Keep a bounded working set of short labels. Large runs still use the same
            // serialized shaper but neither their text nor their geometry is retained.
            val shape = measurements.getOrPut(key, retain = request.text.length <= 128 && language.length <= 64) {
                measure(request.text, request.fontSizePx, language)
            }
            return shape.bind(request, faceId, resolvedWeight)
        }

        private fun measure(text: String, fontSizePx: Float, language: String): TextShape {
            val font = font(fontSizePx)
            return try {
                val collector = SkiaGlyphRunCollector()
                shaper.shape(
                    text,
                    TrivialFontRunIterator(text, font),
                    TrivialBidiRunIterator(text, 0),
                    HbIcuScriptRunIterator(text),
                    TrivialLanguageRunIterator(text, language),
                    ShapingOptions.DEFAULT,
                    Float.MAX_VALUE,
                    collector,
                )
                val ids = collector.glyphIds
                val widths = font.getWidths(ids)
                val clusterEnds = utf16ClusterEnds(ids.size, text.length) { collector.clusters[it] }
                // One shaper call uses a single typeface and size. Share only the local ink
                // bounds, never a native path or the glyph's source and position evidence.
                val inkById = HashMap<Short, MathRect>()
                var fallbackBounds: Array<Rect>? = null
                var right = Float.NEGATIVE_INFINITY
                var ascent = Float.NEGATIVE_INFINITY
                var descent = Float.NEGATIVE_INFINITY
                var missing = false
                val glyphs = Array(ids.size) { index ->
                    val id = ids[index]
                    val inkBounds = inkById.getOrPut(id) {
                        val bounds = font.getPath(id)?.use { if (it.isEmpty) null else it.computeTightBounds() }
                            ?: (fallbackBounds ?: font.getBounds(ids).also { fallbackBounds = it })[index]
                        MathRect(bounds.left, bounds.top, bounds.right, bounds.bottom)
                    }
                    val x = collector.xPositions[index]
                    val y = collector.yPositions[index]
                    right = max(right, x + widths[index])
                    ascent = max(ascent, -(inkBounds.top + y))
                    descent = max(descent, inkBounds.bottom + y)
                    if (id.toInt() == 0) missing = true
                    TextGlyph(
                        id.toUShort(), x, y, widths[index], inkBounds,
                        SourceRange(collector.clusters[index], clusterEnds[index]),
                    )
                }
                return TextShape(
                    glyphs, max(collector.advance, if (glyphs.isEmpty()) 0f else right),
                    ascent.coerceAtLeast(0f), descent.coerceAtLeast(0f), missing,
                )
            } finally {
                font.close()
            }
        }

        override fun font(fontSizePx: Float) = Font(typeface, fontSizePx).apply { isSubpixel = true }
        override fun glyphPath(glyphId: UShort, fontSizePx: Float): Path? = font(fontSizePx).use {
            it.getPath(glyphId.toShort())
        }
        override fun canReplayGlyph(glyphId: UShort): Boolean =
            glyphId.toInt() != 0 && glyphId.toInt() < typeface.glyphsCount

        @Synchronized
        override fun close() {
            if (closed) return
            closed = true
            measurements.close()
            shaper.close()
            typeface.close()
        }
    }
}

private data class TextShapeKey(val text: String, val sizeBits: Int, val language: String)

private class TextGlyph(
    val id: UShort,
    val x: Float,
    val y: Float,
    val advance: Float,
    val ink: MathRect,
    val cluster: SourceRange,
)

/** Shaping uses a fixed typeface. Weight selection, role and absolute offsets belong to the caller. */
private class TextShape(
    private val glyphs: Array<TextGlyph>,
    private val width: Float,
    private val ascent: Float,
    private val descent: Float,
    private val missing: Boolean,
) {
    fun bind(request: MathTextRunRequest, faceId: MathFaceId, resolvedWeight: MathFontWeight): MeasuredMathRun {
        val start = request.sourceRange.start
        val substitution = if (request.requestedWeight == resolvedWeight) null
            else "RequestedWeightUnavailableInExplicitFace"
        val placements = glyphs.map { glyph ->
            val cluster = glyph.cluster
            MeasuredMathGlyph(
                glyphId = glyph.id,
                x = glyph.x,
                baselineOffsetPx = glyph.y,
                advance = glyph.advance,
                inkBounds = glyph.ink,
                textCluster = cluster.start,
                faceId = faceId,
                fontClass = null,
                requestedWeight = request.requestedWeight,
                resolvedWeight = resolvedWeight,
                fallbackReason = null,
                hostTextDecision = MathHostTextFaceDecision(
                    sourceRange = SourceRange(start + cluster.start, start + cluster.endExclusive),
                    clusterRangeUtf16 = cluster,
                    hostRole = request.origin.name,
                    faceId = faceId,
                    fontKey = faceId.value,
                    requestedWeight = request.requestedWeight,
                    resolvedWeight = resolvedWeight,
                    selectionReason = "ExplicitStandaloneSingleFace",
                    substitutionReason = substitution,
                ),
            )
        }
        return MeasuredMathRun(placements, width, ascent, descent, missing, MathGlyphBoundsSource.Outline)
    }
}
