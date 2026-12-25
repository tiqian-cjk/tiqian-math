package org.tiqian.math.layout

import org.tiqian.math.core.*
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

internal fun DecisionFields.putLimitPaddingAndShifts(placement: StackedLimitsPlacement) {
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

/** Each present limit carries its own baseline and offset, in the same coordinates used for paint. */
internal class StackedLimitsPlacement(
    val box: MathBox,
    private val base: LayoutChild,
    private val upper: LayoutChild?,
    private val lower: LayoutChild?,
    val upperGapMin: Float,
    val upperBaselineRiseMin: Float,
    val lowerGapMin: Float,
    val lowerBaselineDropMin: Float,
    val upperOuterPadding: Float,
    val lowerOuterPadding: Float,
    val halfItalicCorrection: Float,
) {
    val logicalWidth: Float get() = box.width
    val baseX: Float get() = base.x
    val upperX: Float? get() = upper?.x
    val lowerX: Float? get() = lower?.x
    val upperShift: Float? get() = upper?.let { -it.baseline }
    val lowerShift: Float? get() = lower?.baseline
    val actualUpperGap: Float? get() = upper?.let { -it.baseline - base.box.ascent - it.box.descent }
    val actualUpperRise: Float? get() = upper?.let { -it.baseline - base.box.ascent }
    val actualLowerGap: Float? get() = lower?.let { it.baseline - base.box.descent - it.box.ascent }
    val actualLowerDrop: Float? get() = lower?.let { it.baseline - base.box.descent }
}

internal fun MathLayoutPass.placeStackedLimits(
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
    val halfItalicCorrection = italicCorrectionPx / 2f
    val logicalWidth = maxOf(base.box.width, upper?.box?.width ?: 0f, lower?.box?.width ?: 0f)
    fun centered(box: MathBox): Float = (logicalWidth - box.width) / 2f
    val nucleus = LayoutChild(base.box, centered(base.box))
    val above = upper?.box?.let { box ->
        val shift = base.box.ascent + max(upperBaselineRiseMin, box.descent + upperGapMin)
        LayoutChild(box, centered(box) + halfItalicCorrection, -shift)
    }
    val below = lower?.box?.let { box ->
        val shift = base.box.descent + max(lowerBaselineDropMin, box.ascent + lowerGapMin)
        LayoutChild(box, centered(box) - halfItalicCorrection, shift)
    }
    val children = buildList(3) {
        add(nucleus)
        if (above != null) add(above)
        if (below != null) add(below)
    }
    val unpadded = composeChildren(logicalWidth, range, children)
    val clean = unpadded.texCleanBoxMetrics
    // composeChildren has already recorded the completed child evidence in paint order.
    val box = unpadded.copy(
        ascent = unpadded.ascent + upperOuterPadding,
        descent = unpadded.descent + lowerOuterPadding,
        texCleanBoxMetrics = clean.copy(
            ascent = clean.ascent + upperOuterPadding,
            descent = clean.descent + lowerOuterPadding,
        ),
    )
    return StackedLimitsPlacement(
        box = box,
        base = nucleus,
        upper = above,
        lower = below,
        upperGapMin = upperGapMin,
        upperBaselineRiseMin = upperBaselineRiseMin,
        lowerGapMin = lowerGapMin,
        lowerBaselineDropMin = lowerBaselineDropMin,
        upperOuterPadding = upperOuterPadding,
        lowerOuterPadding = lowerOuterPadding,
        halfItalicCorrection = halfItalicCorrection,
    )
}
