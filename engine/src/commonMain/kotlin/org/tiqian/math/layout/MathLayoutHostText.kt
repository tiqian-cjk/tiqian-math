package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathHostTextBox
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.font.MathTextRunRequest
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.utf16ClusterEnds
import org.tiqian.math.layout.MathLayoutPass.LaidNode
import kotlin.math.max

internal fun MathLayoutPass.layoutText(node: MathText, style: MathStyle): LaidNode {
    val box = layoutTextSegments(node.segments, style, node.range, node.origin)
    val isClauseSeparator = node.isCjkClauseSeparator
    decisionLog.record("TeXEmbeddedText", node.range, capacity = 29) {
        val text = node.text
        putDetail("commandRange", node.commandRange)
        putDetail("contentRange", node.contentRange)
        putDetail("text", text)
        putDetail("origin", node.origin)
        putDetail("segmentCount", node.segments.size)
        putDetail("segmentRequestedWeights", node.segments.joinToString(",") {
            (it.requestedWeight ?: glyphSource.requestedWeight).toString()
        })
        putDetail("spaceCount", text.count { it.isWhitespace() || it == '\u00A0' })
        putDetail("style", style)
        putDetail("fontSizePx", fontSize(style))
        putDetail("shaping", "TextRunNotMathNoadSequence")
        putDetail("measurementPaintSource", if (box.hostTextRuns.isEmpty()) {
            "HostGlyphTextRunProvider"
        } else {
            "HostOpaqueTextBoxReplay"
        })
        putDetail("textLocale", textLocale)
        putDetail("faceIds", box.glyphs.distinctLabels { it.faceId })
        putDetail("requestedWeights", box.glyphs.distinctLabels { it.requestedWeight })
        putDetail("resolvedWeights", box.glyphs.distinctLabels { it.resolvedWeight })
        putDetail("mathFallbackReasons", box.glyphs.distinctLabels { it.fallbackReason })
        putDetail("hostRoles", box.glyphs.distinctLabels { it.hostTextDecision?.hostRole })
        putDetail("hostFontKeys", box.glyphs.distinctLabels { it.hostTextDecision?.fontKey })
        putDetail("hostSelectionReasons", box.glyphs.distinctLabels { it.hostTextDecision?.selectionReason })
        putDetail("hostSubstitutionReasons", box.glyphs.distinctLabels { it.hostTextDecision?.substitutionReason })
        putDetail("hostCapabilityIssues", box.glyphs.distinctLabels { it.hostTextDecision?.capabilityIssue?.code })
        putDetail("hostTextBoxIds", box.hostTextRuns.joinToString(",") { it.runId.value })
        putDetail("baselinePolicy", if (box.hostTextRuns.isEmpty()) {
            "HostRunBaselineWithPerGlyphShapingOffsets"
        } else {
            "HostTextBoxBaseline"
        })
        putDetail("glyphBaselineOffsetsPx", box.glyphs.joinToString(",") { it.baselineY.toString() })
        putDetail("logicalAscentPx", box.ascent)
        putDetail("logicalDescentPx", box.descent)
        putDetail("inkTopPx", box.inkBounds.top)
        putDetail("inkBottomPx", box.inkBounds.bottom)
        putDetail("atomClassPolicy", if (isClauseSeparator) {
            "CjkClauseSeparatorPunctuationAtom"
        } else {
            "HostTextOrdinaryAtom"
        })
    }
    return LaidNode(
        node = node,
        box = box,
        // CjkClauseSeparatorPunctuationAtom: a lone fullwidth clause separator keeps host-text
        // rendering but classifies as Punctuation so it carries a trailing break opportunity.
        atomClass = if (isClauseSeparator) MathAtomClass.Punctuation else MathAtomClass.Ordinary,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

/** Preserve first occurrence and compare the typed values before string conversion. */
private inline fun <T : Any> List<MathGlyphPlacement>.distinctLabels(label: (MathGlyphPlacement) -> T?): String {
    var first: T? = null
    var distinct: MutableSet<T>? = null
    for (glyph in this) {
        val value = label(glyph) ?: continue
        val initial = first
        if (initial == null) {
            first = value
        } else if (initial != value) {
            val labels = distinct ?: linkedSetOf(initial).also { distinct = it }
            labels.add(value)
        }
    }
    return distinct?.joinToString(",") ?: first?.toString().orEmpty()
}

internal fun MathLayoutPass.layoutTextSegments(
    segments: List<MathTextSegment>,
    style: MathStyle,
    range: SourceRange,
    origin: MathTextOrigin? = null,
): MathBox {
    val size = fontSize(style)
    var x = 0f
    var hostLogicalAscent = 0f
    var hostLogicalDescent = 0f
    val placements = mutableListOf<MathGlyphPlacement>()
    val hostTextRuns = mutableListOf<MathHostTextPlacement>()
    segments.forEach { segment ->
        val run = if (origin == null) {
            // Declared operator names remain an operators-family math run, not host prose.
            glyphSource.shapeText(segment.text, size, segment.range)
        } else {
            val provider = textRunProvider
            if (provider == null) {
                diagnostics += MathDiagnostic(
                    DiagnosticCode.MissingTextRunProvider,
                    "Text atom '${segment.text}' requires an injected host MathTextRunProvider",
                    segment.range,
                )
                return@forEach
            }
            hostTextRequests++
            when (val result = provider.shapeTextAtom(
                MathTextRunRequest(
                    text = segment.text,
                    sourceRange = segment.range,
                    fontSizePx = size,
                    requestedWeight = segment.requestedWeight ?: glyphSource.requestedWeight,
                    locale = textLocale,
                    origin = origin,
                ),
            )) {
                is MathTextRunProviderResult.Ready -> result.run
                is MathTextRunProviderResult.ReadyBox -> {
                    validateHostTextBox(segment, result.box)?.let { invalid ->
                        diagnostics += invalid
                        return@forEach
                    }
                    val box = result.box
                    hostLogicalAscent = max(hostLogicalAscent, box.ascent)
                    hostLogicalDescent = max(hostLogicalDescent, box.descent)
                    hostTextRuns += MathHostTextPlacement(
                        runId = box.runId,
                        x = x,
                        baselineY = 0f,
                        width = box.width,
                        ascent = box.ascent,
                        descent = box.descent,
                        inkBounds = box.inkBounds.translated(x, 0f),
                        sourceRange = segment.range,
                        requestedWeight = segment.requestedWeight ?: glyphSource.requestedWeight,
                    )
                    x += box.width
                    return@forEach
                }
                is MathTextRunProviderResult.CapabilityIssue -> {
                    diagnostics += result.issue.asDiagnostic()
                    return@forEach
                }
            }
        }
        if (origin != null) {
            if (!acceptHostTextRun(segment, run)) return@forEach
            hostLogicalAscent = max(hostLogicalAscent, run.ascent)
            hostLogicalDescent = max(hostLogicalDescent, run.descent)
        }
        if (run.missingGlyph) {
            diagnostics += MathDiagnostic(
                DiagnosticCode.MissingGlyph,
                "The selected formula-wide face cannot shape embedded text '${segment.text}'",
                segment.range,
            )
        }
        val clusterEnds = if (segment.text.length == segment.range.length) {
            val glyphs = run.glyphs.iterator()
            utf16ClusterEnds(run.glyphs.size, segment.text.length) { glyphs.next().textCluster }
        } else null
        run.glyphs.forEachIndexed { index, glyph ->
            val host = glyph.hostTextDecision
            val sourceRange = if (clusterEnds == null) segment.range else {
                segment.textClusterSourceRange(glyph.textCluster, clusterEnds[index], host?.sourceRange)
            }
            placements += MathGlyphPlacement(
                glyphId = glyph.glyphId,
                x = x + glyph.x,
                baselineY = glyph.baselineOffsetPx,
                advance = glyph.advance,
                inkBounds = glyph.inkBounds.translated(x + glyph.x, glyph.baselineOffsetPx),
                fontSizePx = size,
                sourceRange = sourceRange,
                style = style,
                faceId = glyph.faceId,
                fontClass = glyph.fontClass,
                requestedWeight = glyph.requestedWeight,
                resolvedWeight = glyph.resolvedWeight,
                fallbackReason = glyph.fallbackReason,
                hostTextDecision = if (host == null || host.sourceRange == sourceRange) host else {
                    host.copy(sourceRange = sourceRange)
                },
            )
        }
        x += run.width
    }
    // Host runs already own their logical metrics. Only operator names (no host origin)
    // need a TeX clean box measured from mathematical glyph outlines.
    val hostMetrics = if (origin == null) null else MathTeXCleanBoxMetrics(
        ascent = hostLogicalAscent,
        descent = hostLogicalDescent,
        policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
        evidence = setOf(MathTeXCleanBoxEvidence.HostTextRunMetrics),
    )
    return geometryExtents(
        width = x,
        glyphs = placements,
        rules = emptyList(),
        range = range,
        hostTextRuns = hostTextRuns,
        completedMetrics = hostMetrics,
    )
}

private fun MathLayoutPass.validateHostTextBox(
    segment: MathTextSegment,
    box: MathHostTextBox,
): MathDiagnostic? {
    fun invalid(message: String) = MathDiagnostic(
        DiagnosticCode.InvalidHostTextRunEvidence,
        message,
        segment.range,
    )
    val bounds = box.inkBounds
    if (!box.width.isFinite() || box.width < 0f ||
        !box.ascent.isFinite() || box.ascent < 0f ||
        !box.descent.isFinite() || box.descent < 0f ||
        !bounds.left.isFinite() || !bounds.top.isFinite() ||
        !bounds.right.isFinite() || !bounds.bottom.isFinite() ||
        bounds.right < bounds.left || bounds.bottom < bounds.top
    ) {
        return invalid("Host text box has invalid logical or ink geometry")
    }
    return null
}

private fun MathLayoutPass.acceptHostTextRun(segment: MathTextSegment, run: MeasuredMathRun): Boolean {
    fun invalid(message: String): Boolean {
        diagnostics += MathDiagnostic(DiagnosticCode.InvalidHostTextRunEvidence, message, segment.range)
        return false
    }
    if (!run.width.isFinite() || run.width < 0f ||
        !run.ascent.isFinite() || run.ascent < 0f ||
        !run.descent.isFinite() || run.descent < 0f
    ) {
        return invalid("Host text run has non-finite or negative logical metrics")
    }
    var mismatchedStart: UShort? = null
    run.glyphs.forEach { glyph ->
        val bounds = glyph.inkBounds
        if (!glyph.x.isFinite() || !glyph.advance.isFinite() || glyph.advance < 0f ||
            !glyph.baselineOffsetPx.isFinite() ||
            !bounds.left.isFinite() || !bounds.top.isFinite() ||
            !bounds.right.isFinite() || !bounds.bottom.isFinite() ||
            bounds.right < bounds.left || bounds.bottom < bounds.top
        ) {
            return invalid("Host text glyph ${glyph.glyphId} has invalid placement or ink metrics")
        }
        if (glyph.textCluster !in segment.text.indices) {
            return invalid("Host text glyph ${glyph.glyphId} has out-of-range UTF-16 cluster ${glyph.textCluster}")
        }
        val host = glyph.hostTextDecision
            ?: return invalid("Host text glyph ${glyph.glyphId} is missing structured face evidence")
        val cluster = host.clusterRangeUtf16
        if (cluster.start != glyph.textCluster || cluster.endExclusive <= cluster.start ||
            cluster.endExclusive > segment.text.length
        ) {
            return invalid("Host text glyph ${glyph.glyphId} has an invalid cluster range $cluster")
        }
        if (host.faceId != glyph.faceId || host.requestedWeight != glyph.requestedWeight ||
            host.resolvedWeight != glyph.resolvedWeight || glyph.fallbackReason != null
        ) {
            return invalid("Host text glyph ${glyph.glyphId} has inconsistent face or weight evidence")
        }
        if (host.sourceRange.start < segment.range.start ||
            host.sourceRange.endExclusive > segment.range.endExclusive || host.sourceRange.isEmpty
        ) {
            return invalid("Host text glyph ${glyph.glyphId} has an out-of-range source mapping")
        }
        host.capabilityIssue?.let {
            diagnostics += it.asDiagnostic()
            return false
        }
        if (mismatchedStart == null && host.sourceRange.start != segment.range.start + glyph.textCluster) {
            mismatchedStart = glyph.glyphId
        }
    }
    // A mismatched start can be remapped at placement. Report it once, only after
    // ruling out any fatal issue in the entire run, including later glyphs.
    mismatchedStart?.let { glyphId ->
        diagnostics += MathDiagnostic(
            DiagnosticCode.InvalidHostTextRunEvidence,
            "Host text glyph $glyphId does not carry a matching structured host face decision",
            segment.range,
        )
    }
    return true
}

private fun MathTextSegment.textClusterSourceRange(
    cluster: Int,
    nextCluster: Int,
    original: SourceRange?,
): SourceRange {
    val start = (range.start + cluster).coerceIn(range.start, range.endExclusive)
    val end = (range.start + nextCluster).coerceIn(start, range.endExclusive)
    if (original != null && original.start == start && original.endExclusive == end) return original
    return SourceRange(start, end)
}
