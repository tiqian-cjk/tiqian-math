package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathConstructionOutlineCapability
import org.tiqian.math.font.MeasuredMathGlyph
import org.tiqian.math.font.MeasuredOutlineConstructionRun
import kotlin.math.floor
import kotlin.math.max

private class AmsmathArrowFaceEvidence(
    val faceId: MathFaceId,
    val head: MeasuredOutlineConstructionRun,
    val relbar: MeasuredOutlineConstructionRun,
)

internal fun MathLayoutPass.layoutExtensibleArrow(
    node: MathExtensibleArrow,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    // Only nested arrows can revisit an earlier measurement. Release their evidence
    // once the enclosing arrow has completed, even inside a long list of siblings.
    val enclosing = arrowMeasurements
    if (enclosing != null) return layoutArrow(node, style, alphabetOverride, enclosing)
    val measurements = ArrowLabelMeasurements()
    arrowMeasurements = measurements
    try {
        return layoutArrow(node, style, alphabetOverride, measurements)
    } finally {
        arrowMeasurements = null
    }
}

private fun MathLayoutPass.layoutArrow(
    node: MathExtensibleArrow,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
    measurements: ArrowLabelMeasurements,
): LaidNode {
    val upperStyle = style.superscript()
    val lowerStyle = style.subscript()
    val upper = layoutNode(node.above, upperStyle, alphabetOverride)
        .completedTeXMathField()
    val lower = node.below?.let { below ->
        layoutNode(below, lowerStyle, alphabetOverride).completedTeXMathField()
    }
    // amsmath measures both labels in a fresh scriptstyle box, even when the arrow itself is
    // nested in Script/ScriptScript. The measurement is not painted and must not leak its
    // decisions or construction ownership into the production result.
    val measuredUpper = measurements.measure(this, node.above, alphabetOverride)
    val measuredLower = node.below?.let { measurements.measure(this, it, alphabetOverride) }
    for (diagnostic in measuredUpper.diagnostics) if (diagnostic !in diagnostics) diagnostics += diagnostic
    for (diagnostic in measuredLower?.diagnostics.orEmpty()) if (diagnostic !in diagnostics) diagnostics += diagnostic

    val arrowStyle = MathStyle.Display
    val arrowSize = fontSize(arrowStyle)
    val measurementMu = fontSize(MathStyle.Script) / TEX_MU_PER_EM
    val measureLeftMu = if (node.identity == MathExtensibleArrowIdentity.Right) 5f else 9f
    val measureRightMu = if (node.identity == MathExtensibleArrowIdentity.Right) 9f else 5f
    val measuredLabelWidth = max(
        measuredUpper.width,
        measuredLower?.width ?: 0f,
    )
    val labelTargetWidth = measuredLabelWidth + (measureLeftMu + measureRightMu) * measurementMu

    val arrowHeadCandidates = constructionBaseCandidates(
        unicodeScalarString(node.identity.arrowHeadScalar), arrowSize, node.commandRange,
    )
    val relbarCandidates = constructionBaseCandidates(AMSMATH_RELBAR, arrowSize, node.commandRange)
    val faceEvidence = arrowHeadCandidates.firstNotNullOfOrNull { head ->
        val headGlyph = head.run.glyphs.singleOrNull()
        if (head.run.missingGlyph || headGlyph == null) return@firstNotNullOfOrNull null
        relbarCandidates.firstOrNull { bar ->
            val barGlyph = bar.run.glyphs.singleOrNull()
            !bar.run.missingGlyph && barGlyph != null && barGlyph.faceId == headGlyph.faceId
        }?.let { bar -> AmsmathArrowFaceEvidence(headGlyph.faceId, head, bar) }
    }
    if (faceEvidence == null) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingGlyph,
            "${node.identity.debugName} requires one math face containing both the arrow head and U+2212 relbar",
            node.commandRange,
        )
        return LaidNode(
            node = node,
            box = emptyBox(node.range),
            atomClass = MathAtomClass.Relation,
            italicCorrectionPx = 0f,
            style = style,
            scriptBaseKind = ScriptBaseKind.CompoundBox,
        )
    }

    val headRun = faceEvidence.head.run
    val relbarRun = faceEvidence.relbar.run
    val headGlyph = headRun.glyphs.single()
    val relbarGlyph = relbarRun.glyphs.single()
    val fillMu = arrowSize / TEX_MU_PER_EM
    val endpointOverlap = 7f * fillMu
    val leaderInnerOverlap = 2f * fillMu
    val leftRun = if (node.identity == MathExtensibleArrowIdentity.Left) headRun else relbarRun
    val rightRun = if (node.identity == MathExtensibleArrowIdentity.Right) headRun else relbarRun
    val leftGlyph = leftRun.glyphs.single()
    val rightGlyph = rightRun.glyphs.single()
    val naturalFillWidth = leftRun.width + rightRun.width - 2f * endpointOverlap
    val leaderBoxWidth = relbarRun.width - 2f * leaderInnerOverlap
    if (naturalFillWidth < 0f || leaderBoxWidth <= 0f) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.InvalidExtensibleArrowFill,
            "${node.identity.debugName} cannot form positive amsmath leader geometry from the selected glyph advances",
            node.commandRange,
        )
    }
    val targetWidth = max(naturalFillWidth.coerceAtLeast(0f), labelTargetWidth)
    val resolvedTargetWidth = validatedResolvedDimension(
        sourceText = "extensibleArrowTargetWidthPx",
        resolvedPx = targetWidth,
        range = node.commandRange,
    ) ?: return LaidNode(
        node = node,
        box = emptyBox(node.range),
        atomClass = MathAtomClass.Relation,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
    val leaderGlueWidth = (resolvedTargetWidth - naturalFillWidth).coerceAtLeast(0f)
    val requestedLeaderCount = if (leaderBoxWidth > 0f) {
        floor((leaderGlueWidth / leaderBoxWidth).toDouble())
    } else {
        0.0
    }
    val requestedLeaderCountLong = if (
        requestedLeaderCount.isFinite() && requestedLeaderCount <= Long.MAX_VALUE.toDouble()
    ) {
        requestedLeaderCount.toLong()
    } else {
        Long.MAX_VALUE
    }
    if (!consumeExtenders(requestedLeaderCountLong, node.commandRange)) {
        return LaidNode(
            node = node,
            box = emptyBox(node.range),
            atomClass = MathAtomClass.Relation,
            italicCorrectionPx = 0f,
            style = style,
            scriptBaseKind = ScriptBaseKind.CompoundBox,
        )
    }
    val leaderCount = requestedLeaderCountLong.toInt()
    val centeredLeaderRemainder = if (leaderCount > 0) {
        (leaderGlueWidth - leaderCount * leaderBoxWidth) / 2f
    } else {
        leaderGlueWidth / 2f
    }
    val leaderGlueStart = leftRun.width - endpointOverlap
    val rightOrigin = resolvedTargetWidth - rightRun.width
    val group = MathConstructionPaintGroup(
        id = nextConstructionPaintGroupId++,
        kind = MathConstructionPaintKind.ExtensibleArrow,
        shapeKind = MathConstructionShapeKind.Assembly,
        sourceRange = node.commandRange,
        outlinePolicy = MathConstructionOutlinePolicy.RequireOutlineUnion,
        faceId = faceEvidence.faceId,
    )
    fun placement(glyph: MeasuredMathGlyph, x: Float): MathGlyphPlacement =
        glyph.place(node.commandRange, arrowStyle, arrowSize, x, 0f, constructionGroupId = group.id)
    val arrowGlyphs = buildList(leaderCount + 2) {
        add(placement(leftGlyph, 0f))
        repeat(leaderCount) { index ->
            val origin = leaderGlueStart + centeredLeaderRemainder + index * leaderBoxWidth - leaderInnerOverlap
            add(placement(relbarGlyph, origin))
        }
        add(placement(rightGlyph, rightOrigin))
    }
    val outlinesReplayable = faceEvidence.head.outlineCapability == MathConstructionOutlineCapability.Replayable &&
        faceEvidence.relbar.outlineCapability == MathConstructionOutlineCapability.Replayable
    if (!outlinesReplayable) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingConstructionOutlineEvidence,
            "The math font adapter cannot replay the complete ${node.identity.debugName} arrow fill",
            node.commandRange,
        )
    }
    // amsmath smashes every relbar vertically. Only the head contributes logical metrics.
    // The full painted union still participates in ink bounds and construction ownership.
    val arrowBox = geometryExtents(
        targetWidth,
        arrowGlyphs,
        emptyList(),
        node.commandRange,
        listOf(group),
        completedMetrics = MathTeXCleanBoxMetrics(
            ascent = headRun.ascent,
            descent = headRun.descent,
            policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
            evidence = setOf(MathTeXCleanBoxEvidence.GlyphOutline),
        ),
    )
    val arrowBase = LaidNode(
        node = node,
        box = arrowBox,
        atomClass = MathAtomClass.Operator,
        italicCorrectionPx = 0f,
        style = arrowStyle,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
    fun paddedLimit(limit: LaidNode?, limitStyle: MathStyle): LaidNode? = limit?.let {
        val threeMu = 3f * fontSize(limitStyle) / TEX_MU_PER_EM
        val leftKern = if (node.identity == MathExtensibleArrowIdentity.Left) threeMu else 0f
        val rightKern = if (node.identity == MathExtensibleArrowIdentity.Right) threeMu else 0f
        it.copy(box = it.box.withHorizontalKerns(leftKern, rightKern))
    }
    val paddedUpper = paddedLimit(upper, upperStyle)
    val paddedLower = paddedLimit(lower, lowerStyle)
    val placement = placeStackedLimits(arrowBase, paddedUpper, paddedLower, style, 0f, node.range)
    decisionLog.record("AmsmathXeTeXExtensibleArrow", node.range, capacity = 54) {
        putDetail("identity", node.identity)
        putDetail("atomClass", node.atomClass)
        putDetail("style", style)
        putDetail("arrowMeasurementStyle", arrowStyle)
        putDetail("labelMeasurementStyle", MathStyle.Script)
        putDetail("upperStyle", upperStyle)
        putDetail("lowerStyle", if (lower == null) null else lowerStyle)
        putDetail("commandRange", node.commandRange)
        putDetail("upperRange", node.above.range)
        putDetail("lowerRange", node.belowRange)
        putDetail("arrowFontSizePx", arrowSize)
        putDetail("faceId", faceEvidence.faceId)
        putDetail("arrowHeadScalar", unicodeLabel(node.identity.arrowHeadScalar))
        putDetail("arrowHeadGlyphId", headGlyph.glyphId)
        putDetail("relbarScalar", "U+2212")
        putDetail("relbarGlyphId", relbarGlyph.glyphId)
        putDetail("measuredUpperWidthPx", measuredUpper.width)
        putDetail("measuredLowerWidthPx", measuredLower?.width)
        putDetail("measuredUpperGlyphs", measuredUpper.glyphs)
        val upperScripts = measuredUpper.scriptPlacements
        val lowerScripts = measuredLower?.scriptPlacements.orEmpty()
        val scripts = when {
            lowerScripts.isEmpty() -> upperScripts
            upperScripts.isEmpty() -> lowerScripts
            else -> upperScripts + lowerScripts
        }
        putDetail("measurementScriptPlacements", scripts.joinToString("|"))
        putDetail("measurementMuPx", measurementMu)
        putDetail("measurementLeftPaddingMu", measureLeftMu)
        putDetail("measurementRightPaddingMu", measureRightMu)
        putDetail("labelTargetWidthPx", labelTargetWidth)
        putDetail("naturalFillWidthPx", naturalFillWidth)
        putDetail("targetWidthPx", targetWidth)
        putDetail("targetPolicy", "AmsmathExtArrowMeasureScriptLabelsAndDisplayArrowFill")
        putDetail("fillMuPx", fillMu)
        putDetail("endpointOverlapMu", 7)
        putDetail("leaderInnerOverlapMu", 2)
        putDetail("leaderBoxWidthPx", leaderBoxWidth)
        putDetail("leaderGlueWidthPx", leaderGlueWidth)
        putDetail("leaderCount", leaderCount)
        putDetail("leaderCenteredRemainderPx", centeredLeaderRemainder)
        val leaders = arrowGlyphs.subList(1, arrowGlyphs.lastIndex)
        putDetail("leaderOriginsPx", leaders.joinToString(",") { it.x.toString() })
        putDetail("rightEndpointOriginPx", rightOrigin)
        putDetail("fillPolicy", "AmsmathArrowfillCLeadersRelbar")
        putDetail("relbarVerticalPolicy", "AmsmathMathSmash")
        putDetail("upperLimitGapMinPx", placement.upperGapMin)
        putDetail("lowerLimitGapMinPx", placement.lowerGapMin)
        putDetail("upperBaselineRiseMinPx", placement.upperBaselineRiseMin)
        putDetail("lowerBaselineDropMinPx", placement.lowerBaselineDropMin)
        putLimitPaddingAndShifts(placement)
        putDetail("upperX", placement.upperX)
        putDetail("lowerX", placement.lowerX)
        putDetail("logicalWidthPx", placement.box.width)
        putDetail("logicalAscentPx", placement.box.ascent)
        putDetail("logicalDescentPx", placement.box.descent)
        putDetail("paintGroupId", group.id)
        putDetail("outlineReplayable", outlinesReplayable)
    }
    return LaidNode(
        node = node,
        box = placement.box,
        atomClass = MathAtomClass.Relation,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}
