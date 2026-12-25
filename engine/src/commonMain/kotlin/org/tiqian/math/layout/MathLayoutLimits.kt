package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathConstructionOutlineCapability
import org.tiqian.math.font.MeasuredMathGlyph
import org.tiqian.math.font.MeasuredOutlineConstructionRun
import kotlin.math.floor
import kotlin.math.max

private class OperatorLimitsSemantics(
    val identity: String,
    val declaredPolicy: MathLimitsPolicy,
    val explicit: Boolean,
    val modifierRange: SourceRange?,
    val sideScriptHorizontalPolicy: SideScriptHorizontalPolicy,
    val sideScriptGeometry: String,
)

internal fun MathLayoutPass.layoutOperatorScripts(
    node: MathScripts,
    operator: MathOperator,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val base = layoutOperator(operator, style, alphabetOverride)
    return layoutScriptsWithOperatorLimits(
        node = node,
        base = base,
        semantics = OperatorLimitsSemantics(
            identity = operator.identity.debugName,
            declaredPolicy = operator.limitsPolicy,
            explicit = operator.hasExplicitLimitsPolicy,
            modifierRange = operator.limitsModifierRange,
            sideScriptHorizontalPolicy = SideScriptHorizontalPolicy.XeTeXOperatorNoLimits,
            sideScriptGeometry = "XeTeXMakeOpWidthDeltaPlusSharedSideScriptKernel",
        ),
        style = style,
        alphabetOverride = alphabetOverride,
    )
}

internal fun MathLayoutPass.layoutOperatorNameScripts(
    node: MathScripts,
    operator: MathOperatorName,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode = layoutScriptsWithOperatorLimits(
    node = node,
    base = layoutOperatorName(operator, style, alphabetOverride),
    semantics = OperatorLimitsSemantics(
        identity = "operator-name:${operator.name}",
        declaredPolicy = operator.limitsPolicy,
        explicit = operator.hasExplicitLimitsPolicy,
        modifierRange = operator.limitsModifierRange,
        sideScriptHorizontalPolicy = SideScriptHorizontalPolicy.OrdinaryNucleus,
        sideScriptGeometry = "UprightOperatorNamePlusSharedSideScriptKernel",
    ),
    style = style,
    alphabetOverride = alphabetOverride,
)

internal fun MathLayoutPass.layoutOperatorNoadScripts(
    node: MathScripts,
    operator: MathOperatorNoad,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode = layoutScriptsWithOperatorLimits(
    node = node,
    base = layoutOperatorNoad(operator, style, alphabetOverride),
    semantics = OperatorLimitsSemantics(
        identity = "mathop",
        declaredPolicy = operator.limitsPolicy,
        explicit = operator.hasExplicitLimitsPolicy,
        modifierRange = operator.limitsModifierRange,
        sideScriptHorizontalPolicy = SideScriptHorizontalPolicy.OrdinaryNucleus,
        sideScriptGeometry = "XeTeXSubMlistOperatorPlusSharedSideScriptKernel",
    ),
    style = style,
    alphabetOverride = alphabetOverride,
)

internal fun MathLayoutPass.layoutBraceNoadScripts(
    node: MathScripts,
    brace: MathBraceNoad,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode = layoutScriptsWithOperatorLimits(
    node = node,
    base = layoutBraceNoad(brace, style, alphabetOverride),
    semantics = OperatorLimitsSemantics(
        identity = "${brace.kind.name.lowercase()}brace",
        declaredPolicy = brace.limitsPolicy,
        explicit = brace.hasExplicitLimitsPolicy,
        modifierRange = brace.limitsModifierRange,
        sideScriptHorizontalPolicy = SideScriptHorizontalPolicy.OrdinaryNucleus,
        sideScriptGeometry = "XeTeXBraceAccentOperatorPlusSharedSideScriptKernel",
    ),
    style = style,
    alphabetOverride = alphabetOverride,
)

private fun MathLayoutPass.layoutScriptsWithOperatorLimits(
    node: MathScripts,
    base: LaidNode,
    semantics: OperatorLimitsSemantics,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val effectivePolicy = when (semantics.declaredPolicy) {
        MathLimitsPolicy.Limits -> MathLimitsPolicy.Limits
        MathLimitsPolicy.NoLimits -> MathLimitsPolicy.NoLimits
        MathLimitsPolicy.Auto -> if (style.level == MathStyleLevel.Display) {
            MathLimitsPolicy.Limits
        } else {
            MathLimitsPolicy.NoLimits
        }
    }
    decisionLog.record("TeXOperatorLimitsPolicy", node.range, capacity = 9) {
        val reason = when {
            semantics.explicit -> "explicit-postfix-modifier"
            semantics.declaredPolicy == MathLimitsPolicy.Auto && style.level == MathStyleLevel.Display -> "auto-display"
            semantics.declaredPolicy == MathLimitsPolicy.Auto -> "auto-non-display"
            else -> "plain-tex-operator-default"
        }
        putDetail("identity", semantics.identity)
        putDetail("declaredPolicy", semantics.declaredPolicy)
        putDetail("effectivePolicy", effectivePolicy)
        putDetail("explicit", semantics.explicit)
        putDetail("modifierRange", semantics.modifierRange)
        putDetail("style", style)
        putDetail("reason", reason)
        putDetail("upperPresent", node.superscript != null)
        putDetail("lowerPresent", node.subscript != null)
    }
    return if (effectivePolicy == MathLimitsPolicy.Limits) {
        layoutStackedOperatorLimits(node, base, style, alphabetOverride)
    } else {
        decisionLog.record("TeXOperatorSideScripts", node.range, capacity = 6) {
            putDetail("identity", semantics.identity)
            putDetail("style", style)
            putDetail("geometry", semantics.sideScriptGeometry)
            putDetail("italicCorrectionDeltaPx", base.italicCorrectionPx)
            putDetail("subscriptPresent", node.subscript != null)
            putDetail("makeOpWidthReductionPx", if (node.subscript != null) base.italicCorrectionPx else 0f)
        }
        layoutScriptsWithBase(
            node,
            base,
            style,
            alphabetOverride,
            semantics.sideScriptHorizontalPolicy,
        )
    }
}

private fun DecisionFields.putLimitConstraints(placement: StackedLimitsPlacement) {
    putDetail("upperLimitGapMinPx", placement.upperGapMin)
    putDetail("upperLimitBaselineRiseMinPx", placement.upperBaselineRiseMin)
    putDetail("lowerLimitGapMinPx", placement.lowerGapMin)
    putDetail("lowerLimitBaselineDropMinPx", placement.lowerBaselineDropMin)
}

private fun DecisionFields.putLimitPaddingAndShifts(placement: StackedLimitsPlacement) {
    putDetail("upperOuterPaddingPx", placement.upperOuterPadding)
    putDetail("lowerOuterPaddingPx", placement.lowerOuterPadding)
    putDetail("outerLimitPaddingPolicy", "XeTeXBigOpSpacing5FromOpenTypeMATHStackGapMin")
    putDetail("upperShiftPx", placement.upperShift)
    putDetail("lowerShiftPx", placement.lowerShift)
}

private fun MathLayoutPass.layoutStackedOperatorLimits(
    node: MathScripts,
    rawBase: LaidNode,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val base = rawBase.withBox(rawBase.box.completedTeXBox())
    val upper = node.superscript
        ?.let { layoutNode(it, style.superscript(), alphabetOverride) }
        ?.completedTeXMathField()
    val lower = node.subscript
        ?.let { layoutNode(it, style.subscript(), alphabetOverride) }
        ?.completedTeXMathField()
    val placement = placeStackedLimits(base, upper, lower, style, base.italicCorrectionPx, node.range)
    decisionLog.record("OpenTypeMathOperatorLimits", node.range, capacity = 27) {
        putDetail("style", style)
        putDetail("upperStyle", upper?.style)
        putDetail("lowerStyle", lower?.style)
        putLimitConstraints(placement)
        putLimitPaddingAndShifts(placement)
        putDetail("actualUpperGapPx", placement.actualUpperGap)
        putDetail("actualUpperBaselineRisePx", placement.actualUpperRise)
        putDetail("actualLowerGapPx", placement.actualLowerGap)
        putDetail("actualLowerBaselineDropPx", placement.actualLowerDrop)
        putDetail("operatorItalicCorrectionPx", base.italicCorrectionPx)
        putDetail("upperCenterOffsetPx", placement.halfItalicCorrection)
        putDetail("lowerCenterOffsetPx", -placement.halfItalicCorrection)
        putDetail("logicalWidthPx", placement.logicalWidth)
        putDetail("logicalWidthPolicy", "max-unskewed-operator-and-limits")
        putDetail("operatorWidthPx", base.box.width)
        putDetail("upperWidthPx", upper?.box?.width)
        putDetail("lowerWidthPx", lower?.box?.width)
        putDetail("operatorX", placement.baseX)
        putDetail("upperX", placement.upperX)
        putDetail("lowerX", placement.lowerX)
    }
    return LaidNode(
        node = node,
        box = placement.box,
        atomClass = MathAtomClass.Operator,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

internal fun MathLayoutPass.layoutOverUnder(
    node: MathOverUnder,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val base = layoutNode(node.base, style, alphabetOverride)
        .let { it.withBox(it.box.completedTeXBox()) }
    val annotationStyle = when (node.kind) {
        MathOverUnderKind.Underset -> style.subscript()
        MathOverUnderKind.Overset, MathOverUnderKind.StackRel -> style.superscript()
    }
    val annotation = layoutNode(node.annotation, annotationStyle, alphabetOverride)
        .completedTeXMathField()
    val upper = annotation.takeIf { node.kind != MathOverUnderKind.Underset }
    val lower = annotation.takeIf { node.kind == MathOverUnderKind.Underset }
    // amsmath overset/underset suppress operator slant; stackrel retains TeX mathop skew.
    val italicCorrection = if (node.kind == MathOverUnderKind.StackRel) base.italicCorrectionPx else 0f
    val placement = placeStackedLimits(base, upper, lower, style, italicCorrection, node.range)
    decisionLog.record("TeXOverUnderNoad", node.range, capacity = 25) {
        putDetail("kind", node.kind)
        putDetail("atomClass", node.atomClass)
        putDetail("style", style)
        putDetail("annotationStyle", annotationStyle)
        putDetail("commandRange", node.commandRange)
        putDetail("baseRange", node.base.range)
        putDetail("annotationRange", node.annotation.range)
        putLimitConstraints(placement)
        putLimitPaddingAndShifts(placement)
        putDetail("actualUpperGapPx", placement.actualUpperGap)
        putDetail("actualLowerGapPx", placement.actualLowerGap)
        putDetail("baseItalicCorrectionPx", base.italicCorrectionPx)
        putDetail("usedItalicCorrectionPx", italicCorrection)
        putDetail("logicalWidthPx", placement.logicalWidth)
        putDetail("baseX", placement.baseX)
        putDetail("annotationX", placement.upperX ?: placement.lowerX)
        putDetail("geometryKernel", "OpenTypeMathUpperLowerLimitConstants")
        putDetail("baseShiftPolicy", if (node.kind == MathOverUnderKind.StackRel) {
            "TeXMathOpRelationBase"
        } else {
            "AmsmathSuppressBaseShift"
        })
    }
    return LaidNode(
        node = node,
        box = placement.box,
        atomClass = node.atomClass,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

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
    val arrowInkBox = geometryExtents(
        targetWidth,
        arrowGlyphs,
        emptyList(),
        node.commandRange,
        listOf(group),
    )
    // amsmath smashes every relbar vertically; only the terminal arrow head contributes the
    // nucleus height/depth. Painted relbar ink remains in inkBounds and in the semantic union.
    val arrowBox = arrowInkBox.copy(
        ascent = headRun.ascent,
        descent = headRun.descent,
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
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

private class StackedLimitsPlacement(
    val box: MathBox,
    val base: LaidNode,
    val upper: LaidNode?,
    val lower: LaidNode?,
    val upperGapMin: Float,
    val upperBaselineRiseMin: Float,
    val lowerGapMin: Float,
    val lowerBaselineDropMin: Float,
    val upperOuterPadding: Float,
    val lowerOuterPadding: Float,
    val upperShift: Float?,
    val lowerShift: Float?,
    val halfItalicCorrection: Float,
    val logicalWidth: Float,
    val baseX: Float,
    val upperX: Float?,
    val lowerX: Float?,
) {
    val actualUpperGap: Float?
        get() = upper?.let { upperShift!! - base.box.ascent - it.box.descent }
    val actualUpperRise: Float?
        get() = upperShift?.minus(base.box.ascent)
    val actualLowerGap: Float?
        get() = lower?.let { lowerShift!! - base.box.descent - it.box.ascent }
    val actualLowerDrop: Float?
        get() = lowerShift?.minus(base.box.descent)
}

private fun MathLayoutPass.placeStackedLimits(
    base: LaidNode,
    upper: LaidNode?,
    lower: LaidNode?,
    style: MathStyle,
    italicCorrectionPx: Float,
    range: SourceRange,
): StackedLimitsPlacement {
    val upperGapMin = scale(constants.upperLimitGapMin, style)
    val upperBaselineRiseMin = scale(constants.upperLimitBaselineRiseMin, style)
    val lowerGapMin = scale(constants.lowerLimitGapMin, style)
    val lowerBaselineDropMin = scale(constants.lowerLimitBaselineDropMin, style)
    // XeTeX maps legacy `big_op_spacing5` to OpenType MATH StackGapMin. This is
    // logical padding outside the top/bottom limit, not a translation of painted content.
    val outerLimitPadding = scale(constants.stackGapMin, style)
    val upperOuterPadding = if (upper == null) 0f else outerLimitPadding
    val lowerOuterPadding = if (lower == null) 0f else outerLimitPadding
    val upperShift = upper?.let {
        base.box.ascent + max(upperBaselineRiseMin, it.box.descent + upperGapMin)
    }
    val lowerShift = lower?.let {
        base.box.descent + max(lowerBaselineDropMin, it.box.ascent + lowerGapMin)
    }
    val halfItalicCorrection = italicCorrectionPx / 2f
    val logicalWidth = maxOf(base.box.width, upper?.box?.width ?: 0f, lower?.box?.width ?: 0f)
    val baseX = (logicalWidth - base.box.width) / 2f
    val upperX = upper?.let { (logicalWidth - it.box.width) / 2f + halfItalicCorrection }
    val lowerX = lower?.let { (logicalWidth - it.box.width) / 2f - halfItalicCorrection }
    val unpaddedBox = composeChildren(
        logicalWidth,
        range,
        buildList {
            add(LayoutChild(base.box, baseX))
            upper?.let { add(LayoutChild(it.box, checkNotNull(upperX), -checkNotNull(upperShift))) }
            lower?.let { add(LayoutChild(it.box, checkNotNull(lowerX), checkNotNull(lowerShift))) }
        },
    )
    val box = unpaddedBox.copy(
        ascent = unpaddedBox.ascent + upperOuterPadding,
        descent = unpaddedBox.descent + lowerOuterPadding,
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent = unpaddedBox.texCleanBoxMetrics.ascent + upperOuterPadding,
            descent = unpaddedBox.texCleanBoxMetrics.descent + lowerOuterPadding,
            policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
            evidence = unpaddedBox.texCleanBoxMetrics.evidence + MathTeXCleanBoxEvidence.CompletedChildBox,
        ),
    )
    return StackedLimitsPlacement(
        box = box,
        base = base,
        upper = upper,
        lower = lower,
        upperGapMin = upperGapMin,
        upperBaselineRiseMin = upperBaselineRiseMin,
        lowerGapMin = lowerGapMin,
        lowerBaselineDropMin = lowerBaselineDropMin,
        upperOuterPadding = upperOuterPadding,
        lowerOuterPadding = lowerOuterPadding,
        upperShift = upperShift,
        lowerShift = lowerShift,
        halfItalicCorrection = halfItalicCorrection,
        logicalWidth = logicalWidth,
        baseX = baseX,
        upperX = upperX,
        lowerX = lowerX,
    )
}
