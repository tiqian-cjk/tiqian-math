package org.tiqian.math.font.skia

import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Path
import org.jetbrains.skia.PathOp
import org.jetbrains.skia.Point
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Typeface
import org.jetbrains.skia.shaper.RunHandler
import org.jetbrains.skia.shaper.RunInfo
import org.jetbrains.skia.shaper.Shaper
import org.jetbrains.skia.shaper.ShapingOptions
import org.jetbrains.skia.shaper.TrivialBidiRunIterator
import org.jetbrains.skia.shaper.TrivialFontRunIterator
import org.jetbrains.skia.shaper.TrivialLanguageRunIterator
import org.jetbrains.skia.shaper.TrivialScriptRunIterator
import org.tiqian.math.core.*
import org.tiqian.math.font.MathConstructionOutlineCapability
import org.tiqian.math.font.MathConstructionOutlineEvidence
import org.tiqian.math.font.MathConstructionOutlineUnavailableReason
import org.tiqian.math.font.MathConstructionTopStroke
import org.tiqian.math.font.MathFontFace
import org.tiqian.math.font.MathGlyphBoundsSource
import org.tiqian.math.font.MathOperatorGlyphRequest
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.font.MathSymbolGlyphRequest
import org.tiqian.math.font.MeasuredMathGlyph
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.MeasuredOutlineConstructionRun
import org.tiqian.math.font.ResolvedMathOperator
import org.tiqian.math.font.ResolvedMathSymbol
import org.tiqian.math.font.ResolvedMathSymbolRun
import org.tiqian.math.font.opentype.OpenTypeMathFont
import org.tiqian.math.font.resolveBackendScalar
import org.tiqian.math.layout.MathConstructionPaintIndex
import java.util.LinkedHashMap
import kotlin.math.max

/**
 * Vector-outline classification for one glyph in [SkiaGlyphRenderMode.OutlinePath].
 *
 * Skia's `Font.getPath` returns `null` both for valid zero-contour glyphs (such as space) and for
 * bitmap-only glyphs (such as color emoji). Querying the font's own reported glyph bounds separates
 * genuine blank glyphs from non-outline glyphs without guessing from layout boxes.
 */
sealed interface SkiaGlyphOutline {
    /** Caller-owned non-empty vector outline; callers must close [path] after use. */
    class PathOutline(val path: Path) : SkiaGlyphOutline

    /** Replayable zero-contour glyph whose font-reported bounds are empty; nothing to paint. */
    data object Blank : SkiaGlyphOutline

    /** Unreplayable glyph id or raster-only glyph that has ink bounds without a vector outline. */
    data object Unavailable : SkiaGlyphOutline
}

/**
 * A formula-wide face: one sfnt, one MATH table, and one Skia typeface. There is
 * intentionally no fallback font manager in the shaping path.
 */
interface SkiaReplayFace {
    val faceId: MathFaceId
    val resolvedWeight: MathFontWeight
    fun font(fontSizePx: Float): Font
    fun glyphPath(glyphId: UShort, fontSizePx: Float): Path?
    /** Valid outline-less glyphs such as spaces remain replayable; invalid ids do not. */
    fun canReplayGlyph(glyphId: UShort): Boolean

    fun glyphOutline(glyphId: UShort, fontSizePx: Float): SkiaGlyphOutline {
        if (!canReplayGlyph(glyphId)) return SkiaGlyphOutline.Unavailable
        val path = glyphPath(glyphId, fontSizePx)
        if (path != null) {
            return if (path.isEmpty) {
                path.close()
                SkiaGlyphOutline.Blank
            } else {
                SkiaGlyphOutline.PathOutline(path)
            }
        }
        val bounds = font(fontSizePx).use { it.getBounds(shortArrayOf(glyphId.toShort())).single() }
        return if (bounds.isEmpty) SkiaGlyphOutline.Blank else SkiaGlyphOutline.Unavailable
    }
}

interface SkiaReplayCatalog {
    fun replayFace(faceId: MathFaceId): SkiaReplayFace?
    fun constructionFace(faceId: MathFaceId): SkiaMathFontFace?
    fun replayFaceOwnership(faceId: MathFaceId): MathReplayFaceOwnership =
        if (replayFace(faceId) == null) MathReplayFaceOwnership.Missing else MathReplayFaceOwnership.Unique
}

class SkiaMathFontFace(
    override val mathFont: OpenTypeMathFont,
    override val faceId: MathFaceId = MathFaceId.LegacySingleFace,
    override val fontClass: MathFontClass = MathFontClass.Serif,
    override val resolvedWeight: MathFontWeight = MathFontWeight.Regular,
    override val requestedWeight: MathFontWeight = resolvedWeight,
) : MathReplayableFontFace, SkiaReplayFace, SkiaReplayCatalog, AutoCloseable {
    val typeface: Typeface
    private val shaper = Shaper.makeShaperDrivenWrapper()
    private val constructionOutlineCache = MathConstructionOutlineCache(this)
    private val shapedRunCache = BoundedMeasurementCache<ShapeCacheKey, MeasuredMathRun>(MAX_SHAPED_RUN_CACHE_ENTRIES)
    private val glyphMeasurementCache =
        BoundedMeasurementCache<GlyphMeasurementCacheKey, MeasuredMathRun>(MAX_GLYPH_MEASUREMENT_CACHE_ENTRIES)
    private val outlineBoundsCache = BoundedMeasurementCache<Short, Rect>(MAX_GLYPH_MEASUREMENT_CACHE_ENTRIES)

    init {
        val data = Data.makeFromBytes(mathFont.bytes)
        try {
            typeface = requireNotNull(FontMgr.default.makeFromData(data)) {
                "Skia could not create a typeface from the supplied OpenType math font"
            }
        } finally {
            data.close()
        }
    }

    // A resolved glyph has one outline in this face. Cache its bounds independently of the
    // requested pixel size, including the absence of an outline for spaces and bitmap glyphs.
    private val designFont = Font(typeface, mathFont.unitsPerEm.toFloat())

    private fun outlineBoundsEm(glyphId: Short): Rect = outlineBoundsCache.getOrPut(glyphId) {
        designFont.getPath(glyphId)?.use { path ->
            if (path.isEmpty) null else path.computeTightBounds().inEm(mathFont.unitsPerEm)
        } ?: Rect.makeWH(0f, 0f)
    }

    override fun resolveSymbol(
        request: MathSymbolGlyphRequest,
        fontSizePx: Float,
    ): ResolvedMathSymbol {
        val selection = request.resolveBackendScalar()
        return ResolvedMathSymbol(
            run = shape(
                unicodeScalarString(selection.scalar),
                fontSizePx,
                request.style,
                request.sourceRange,
            ),
            backendScalar = selection.scalar,
            supported = selection.supported,
        )
    }

    override fun resolveOperator(
        request: MathOperatorGlyphRequest,
        fontSizePx: Float,
    ): ResolvedMathOperator {
        val backendScalar = request.identity.baseScalar
        val backendText = unicodeScalarString(backendScalar)
        return ResolvedMathOperator(
            run = shape(backendText, fontSizePx, request.style, request.sourceRange),
            backendScalar = backendScalar,
            constructionBaseGlyphId = shapeConstructionBase(
                backendText,
                fontSizePx,
                request.sourceRange,
            ).glyphs.singleOrNull()?.glyphId,
        )
    }

    override fun resolveSymbols(
        requests: List<MathSymbolGlyphRequest>,
        fontSizePx: Float,
    ): ResolvedMathSymbolRun {
        require(requests.isNotEmpty()) { "a symbol run must not be empty" }
        require(requests.all { it.style == requests.first().style }) {
            "one shaping run cannot mix math styles"
        }
        require(requests.all {
            it.family == requests.first().family && it.alphabet == requests.first().alphabet
        }) {
            "one shaping run cannot mix math families or alphabets"
        }
        val selections = requests.map { it.resolveBackendScalar() }
        val spans = buildList {
            var utf16Offset = 0
            selections.zip(requests).forEach { (selection, request) ->
                val backendText = unicodeScalarString(selection.scalar)
                add(BackendTextSpan(utf16Offset, utf16Offset + backendText.length, request.sourceRange))
                utf16Offset += backendText.length
            }
        }
        val backendText = selections.joinToString("") { unicodeScalarString(it.scalar) }
        val run = shape(backendText, fontSizePx, requests.first().style, requests.coveredRange())
        val sourceRanges = run.glyphs.map { glyph ->
            spans.firstOrNull { glyph.textCluster in it.startUtf16 until it.endUtf16 }?.sourceRange
                ?: spans.last().sourceRange
        }
        return ResolvedMathSymbolRun(
            run = run,
            backendScalars = selections.map { it.scalar },
            supported = selections.map { it.supported },
            glyphSourceRanges = sourceRanges,
        )
    }

    override fun shape(
        text: String,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredMathRun = shapeWithBoundsSource(
        text,
        fontSizePx,
        style,
        MathGlyphBoundsSource.FontReported,
    )

    override fun shapeOutlineConstructionBase(
        text: String,
        fontSizePx: Float,
        sourceRange: SourceRange,
    ): MeasuredOutlineConstructionRun = outlineConstructionRun(
        run = shapeWithBoundsSource(
            text,
            fontSizePx,
            MathStyle.Text,
            MathGlyphBoundsSource.Outline,
        ),
        fontSizePx = fontSizePx,
    )

    private fun shapeWithBoundsSource(
        text: String,
        fontSizePx: Float,
        style: MathStyle,
        boundsSource: MathGlyphBoundsSource,
    ): MeasuredMathRun {
        if (text.isEmpty()) return MeasuredMathRun(emptyList(), 0f, 0f, 0f, false)
        val key = ShapeCacheKey(text, fontSizePx.toRawBits(), style.level, boundsSource)
        return shapedRunCache.getOrPut(key) {
            val font = font(fontSizePx)
            try {
                val collector = GlyphCollector()
                val features = when (style.level) {
                    MathStyleLevel.Script -> "ssty=1"
                    MathStyleLevel.ScriptScript -> "ssty=2"
                    MathStyleLevel.Display, MathStyleLevel.Text -> null
                }
                shaper.shape(
                    text,
                    TrivialFontRunIterator(text, font),
                    TrivialBidiRunIterator(text, 0),
                    TrivialScriptRunIterator(text, "Zmth"),
                    TrivialLanguageRunIterator(text, "und"),
                    features?.let { ShapingOptions.DEFAULT.withFeatures(it) } ?: ShapingOptions.DEFAULT,
                    Float.MAX_VALUE,
                    collector,
                )
                measuredRun(
                    font,
                    collector.glyphIds.toShortArray(),
                    collector.xPositions.toFloatArray(),
                    collector.clusters.toIntArray(),
                    collector.advance,
                    boundsSource,
                )
            } finally {
                font.close()
            }
        }
    }

    override fun measureGlyph(
        glyphId: UShort,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredMathRun = measureGlyphWithBoundsSource(
        glyphId,
        fontSizePx,
        MathGlyphBoundsSource.FontReported,
    )

    override fun measureGlyphOutlineBounds(
        glyphId: UShort,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredMathRun = measureGlyphWithBoundsSource(
        glyphId,
        fontSizePx,
        MathGlyphBoundsSource.Outline,
    )

    override fun measureOutlineConstructionGlyph(
        glyphId: UShort,
        fontSizePx: Float,
        style: MathStyle,
        sourceRange: SourceRange,
    ): MeasuredOutlineConstructionRun = outlineConstructionRun(
        run = measureGlyphWithBoundsSource(
            glyphId,
            fontSizePx,
            MathGlyphBoundsSource.Outline,
        ),
        fontSizePx = fontSizePx,
    )

    private fun measureGlyphWithBoundsSource(
        glyphId: UShort,
        fontSizePx: Float,
        boundsSource: MathGlyphBoundsSource,
    ): MeasuredMathRun {
        val key = GlyphMeasurementCacheKey(glyphId, fontSizePx.toRawBits(), boundsSource)
        return glyphMeasurementCache.getOrPut(key) {
            val font = font(fontSizePx)
            try {
                val ids = shortArrayOf(glyphId.toShort())
                measuredRun(
                    font,
                    ids,
                    floatArrayOf(0f),
                    intArrayOf(0),
                    font.getWidths(ids).single(),
                    boundsSource,
                )
            } finally {
                font.close()
            }
        }
    }

    /**
     * Math layout retains fractional design-space advances. Without subpixel positioning Skia's
     * shaper quantizes [RunInfo.advanceX] to whole device pixels even though the selected glyph's
     * OpenType advance remains fractional, which moves following noads at phase-dependent sizes.
     */
    override fun font(fontSizePx: Float): Font = Font(typeface, fontSizePx).apply {
        isSubpixel = true
    }

    override fun glyphPath(glyphId: UShort, fontSizePx: Float): Path? = font(fontSizePx).use { font ->
        font.getPath(glyphId.toShort())
    }

    override fun canReplayGlyph(glyphId: UShort): Boolean =
        glyphId.toInt() != 0 && glyphId.toInt() < typeface.glyphsCount

    override fun replayFace(faceId: MathFaceId): SkiaReplayFace? = if (faceId == this.faceId) this else null

    override fun constructionFace(faceId: MathFaceId): SkiaMathFontFace? = if (faceId == this.faceId) this else null

    fun constructionOutline(
        box: MathBox,
        group: MathConstructionPaintGroup,
    ): MathConstructionOutlineResult = constructionOutline(MathConstructionPaintIndex(box), group)

    internal fun constructionOutline(
        index: MathConstructionPaintIndex,
        group: MathConstructionPaintGroup,
    ): MathConstructionOutlineResult = constructionOutlineCache.outline(index, group)

    fun constructionOutlineCacheStats(): MathConstructionOutlineCacheStats = constructionOutlineCache.stats()

    internal fun measurementCacheStats(): SkiaMathMeasurementCacheStats = SkiaMathMeasurementCacheStats(
        shapedRuns = shapedRunCache.stats(),
        glyphMeasurements = glyphMeasurementCache.stats(),
    )

    private fun measuredRun(
        font: Font,
        glyphIds: ShortArray,
        xPositions: FloatArray,
        clusters: IntArray,
        runAdvance: Float,
        boundsSource: MathGlyphBoundsSource,
    ): MeasuredMathRun {
        val size = font.size
        val widths = font.getWidths(glyphIds)
        val reportedBounds = if (boundsSource == MathGlyphBoundsSource.FontReported) font.getBounds(glyphIds) else null
        var usedReportedBounds = false
        val glyphs = glyphIds.indices.map { glyphIndex ->
            val glyphId = glyphIds[glyphIndex]
            val outline = outlineBoundsEm(glyphId)
            val bound = when {
                outline.isEmpty -> {
                    usedReportedBounds = true
                    val reported = reportedBounds?.get(glyphIndex) ?: font.getBounds(shortArrayOf(glyphId)).single()
                    MathRect(reported.left, reported.top, reported.right, reported.bottom)
                }
                reportedBounds == null -> outline.atSize(size)
                else -> outline.paintBounds(size, reportedBounds[glyphIndex])
            }
            MeasuredMathGlyph(
                glyphId = glyphId.toUShort(),
                x = xPositions.getOrElse(glyphIndex) { widths.take(glyphIndex).sum() },
                baselineOffsetPx = 0f,
                advance = widths[glyphIndex],
                inkBounds = bound,
                textCluster = clusters.getOrElse(glyphIndex) { 0 },
                faceId = faceId,
                fontClass = fontClass,
                requestedWeight = requestedWeight,
                resolvedWeight = resolvedWeight,
            )
        }
        val ascent = glyphs.maxOfOrNull { (-it.inkBounds.top).coerceAtLeast(0f) } ?: 0f
        val descent = glyphs.maxOfOrNull { it.inkBounds.bottom.coerceAtLeast(0f) } ?: 0f
        val glyphAdvanceWidth = glyphs.maxOfOrNull { it.x + it.advance } ?: 0f
        return MeasuredMathRun(
            glyphs = glyphs,
            width = max(runAdvance, glyphAdvanceWidth),
            ascent = ascent,
            descent = descent,
            missingGlyph = glyphIds.any { it.toInt() == 0 },
            boundsSource = if (usedReportedBounds) MathGlyphBoundsSource.FontReported else boundsSource,
        )
    }

    private fun outlineConstructionRun(
        run: MeasuredMathRun,
        fontSizePx: Float,
    ): MeasuredOutlineConstructionRun {
        val glyph = run.glyphs.singleOrNull()
            ?: return MeasuredOutlineConstructionRun(
                run,
                MathConstructionOutlineEvidence.Unavailable(
                    MathConstructionOutlineUnavailableReason.ExpectedSingleGlyphRun,
                ),
            )
        if (run.boundsSource != MathGlyphBoundsSource.Outline) {
            return MeasuredOutlineConstructionRun(
                run,
                MathConstructionOutlineEvidence.Unavailable(
                    MathConstructionOutlineUnavailableReason.GlyphOutlineUnavailable,
                ),
            )
        }
        var replayable = false
        val evidence = font(fontSizePx).use { skiaFont ->
            val outline = skiaFont.getPath(glyph.glyphId.toShort())
            if (outline == null || outline.isEmpty) {
                outline?.close()
                MathConstructionOutlineEvidence.Unavailable(
                    MathConstructionOutlineUnavailableReason.GlyphOutlineUnavailable,
                )
            } else {
                replayable = true
                try {
                    outline.topStrokeEvidence(fontSizePx, glyph.x)
                } finally {
                    outline.close()
                }
            }
        }
        return MeasuredOutlineConstructionRun(
            run,
            evidence,
            if (replayable) {
                MathConstructionOutlineCapability.Replayable
            } else {
                MathConstructionOutlineCapability.Unavailable(
                    MathConstructionOutlineUnavailableReason.GlyphOutlineUnavailable,
                )
            },
        )
    }

    private fun Path.topStrokeEvidence(
        fontSizePx: Float,
        glyphX: Float,
    ): MathConstructionOutlineEvidence {
        val designUnitPx = fontSizePx / mathFont.unitsPerEm
        val ruleThicknessPx = mathFont.scaleDesignUnits(mathFont.constants.radicalRuleThickness, fontSizePx)
        val bounds = computeTightBounds()
        val topZone = intersect(
            Rect.makeLTRB(
                bounds.left - designUnitPx,
                bounds.top - designUnitPx,
                bounds.right + designUnitPx,
                bounds.top + RADICAL_TOP_STROKE_ZONE_RULE_MULTIPLIER * ruleThicknessPx,
            ),
        ) ?: return MathConstructionOutlineEvidence.Unavailable(
            MathConstructionOutlineUnavailableReason.TopStrokeUnavailable,
        )
        topZone.use { zone ->
            if (zone.isEmpty) {
                return MathConstructionOutlineEvidence.Unavailable(
                    MathConstructionOutlineUnavailableReason.TopStrokeUnavailable,
                )
            }
            val right = zone.computeTightBounds().right
            val crossSection = intersect(
                Rect.makeLTRB(
                    right - RADICAL_TOP_STROKE_SAMPLE_INNER_INSET_DESIGN_UNITS * designUnitPx,
                    bounds.top - designUnitPx,
                    right - RADICAL_TOP_STROKE_SAMPLE_OUTER_INSET_DESIGN_UNITS * designUnitPx,
                    bounds.top + RADICAL_TOP_STROKE_ZONE_RULE_MULTIPLIER * ruleThicknessPx,
                ),
            ) ?: return MathConstructionOutlineEvidence.Unavailable(
                MathConstructionOutlineUnavailableReason.TopStrokeUnavailable,
            )
            crossSection.use { cross ->
                if (cross.isEmpty) {
                    return MathConstructionOutlineEvidence.Unavailable(
                        MathConstructionOutlineUnavailableReason.TopStrokeUnavailable,
                    )
                }
                val crossBounds = cross.computeTightBounds()
                return MathConstructionOutlineEvidence.Available(
                    MathConstructionTopStroke(
                        topPx = crossBounds.top,
                        bottomPx = crossBounds.bottom,
                        rightPx = right + glyphX,
                    ),
                )
            }
        }
    }

    private fun Path.intersect(rectangle: Rect): Path? {
        val probe = Path.Rect(rectangle)
        return try {
            Path.makeCombining(this, probe, PathOp.INTERSECT)
        } finally {
            probe.close()
        }
    }

    override fun close() {
        shapedRunCache.clear()
        glyphMeasurementCache.clear()
        outlineBoundsCache.clear()
        designFont.close()
        constructionOutlineCache.close()
        shaper.close()
        typeface.close()
    }

    private class GlyphCollector : RunHandler {
        val glyphIds = mutableListOf<Short>()
        val xPositions = mutableListOf<Float>()
        val clusters = mutableListOf<Int>()
        var advance: Float = 0f
            private set
        private var penX = 0f

        override fun beginLine() = Unit
        override fun runInfo(info: RunInfo?) = Unit
        override fun commitRunInfo() = Unit
        override fun runOffset(info: RunInfo?): Point = Point(penX, 0f)

        override fun commitRun(
            info: RunInfo?,
            glyphs: ShortArray?,
            positions: Array<Point?>?,
            clusters: IntArray?,
        ) {
            if (info == null || glyphs == null || positions == null) return
            glyphs.forEachIndexed { glyphIndex, glyphId ->
                glyphIds += glyphId
                xPositions += (positions.getOrNull(glyphIndex)?.x ?: penX)
                this.clusters += clusters?.getOrElse(glyphIndex) { 0 } ?: 0
            }
            penX += info.advanceX
            advance = penX
        }

        override fun commitLine() = Unit
    }

    private data class BackendTextSpan(
        val startUtf16: Int,
        val endUtf16: Int,
        val sourceRange: SourceRange,
    )

    private fun List<MathSymbolGlyphRequest>.coveredRange(): SourceRange =
        SourceRange(first().sourceRange.start, last().sourceRange.endExclusive)
}

internal data class SkiaMathMeasurementCacheStats(
    val shapedRuns: MathMeasuredRunCacheStats,
    val glyphMeasurements: MathMeasuredRunCacheStats,
)

internal data class MathMeasuredRunCacheStats(
    val entries: Int,
    val hits: Long,
    val misses: Long,
)

private data class ShapeCacheKey(
    val text: String,
    val fontSizeBits: Int,
    val styleLevel: MathStyleLevel,
    val boundsSource: MathGlyphBoundsSource,
)

private data class GlyphMeasurementCacheKey(
    val glyphId: UShort,
    val fontSizeBits: Int,
    val boundsSource: MathGlyphBoundsSource,
)

private class BoundedMeasurementCache<K, V : Any>(
    private val maximumEntries: Int,
) {
    private val entries = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
            size > maximumEntries
    }
    private var hits = 0L
    private var misses = 0L

    @Synchronized
    fun getOrPut(key: K, produce: () -> V): V {
        entries[key]?.let {
            hits += 1
            return it
        }
        misses += 1
        return produce().also { entries[key] = it }
    }

    @Synchronized
    fun stats(): MathMeasuredRunCacheStats = MathMeasuredRunCacheStats(entries.size, hits, misses)

    @Synchronized
    fun clear() = entries.clear()
}

private const val MAX_SHAPED_RUN_CACHE_ENTRIES = 256
private const val MAX_GLYPH_MEASUREMENT_CACHE_ENTRIES = 512

/** MATH-rule-relative search zone for the radical's built-in horizontal top stroke. */
private const val RADICAL_TOP_STROKE_ZONE_RULE_MULTIPLIER = 2f

/** Cross-section window just inside the stroke's outline-derived right endpoint. */
private const val RADICAL_TOP_STROKE_SAMPLE_INNER_INSET_DESIGN_UNITS = 5f
private const val RADICAL_TOP_STROKE_SAMPLE_OUTER_INSET_DESIGN_UNITS = 3f
