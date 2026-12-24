package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.opentype.MathKernCorner
import org.tiqian.math.layout.MathLayoutPass.LaidNode
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride

internal fun MathLayoutPass.layoutScripts(node: MathScripts, style: MathStyle, alphabetOverride: MathAlphabetOverride?): LaidNode =
    layoutScriptsWithBase(node, layoutNode(node.base, style, alphabetOverride), style, alphabetOverride)

internal fun MathLayoutPass.layoutScriptsWithBase(
    node: MathScripts,
    rawBase: LaidNode,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
    horizontalPolicy: SideScriptHorizontalPolicy = SideScriptHorizontalPolicy.OrdinaryNucleus,
): LaidNode {
    val base = rawBase.withNativeOutlineBoxForSideScriptPlacement()
    val superscript = node.superscript
        ?.let { layoutNode(it, style.superscript(), alphabetOverride) }
        ?.withNativeOutlineBoxForSideScriptPlacement()
    val subscript = node.subscript
        ?.let { layoutNode(it, style.subscript(), alphabetOverride) }
        ?.withNativeOutlineBoxForSideScriptPlacement()
    val standardSuperscriptShift = scale(
        if (style.cramped) constants.superscriptShiftUpCramped else constants.superscriptShiftUp,
        style,
    )
    val standardSubscriptShift = scale(constants.subscriptShiftDown, style)
    val appliesBaselineDrop = base.scriptBaseKind != ScriptBaseKind.Character
    val baseVerticalMetrics = base.box.texCleanSideScriptVerticalMetrics()
    val superscriptVerticalMetrics = superscript?.box?.texCleanSideScriptVerticalMetrics()
    val subscriptVerticalMetrics = subscript?.box?.texCleanSideScriptVerticalMetrics()
    val verticalConstraints = SideScriptVerticalConstraints(
        superscriptShiftUpPx = standardSuperscriptShift,
        subscriptShiftDownPx = standardSubscriptShift,
        superscriptBottomMinPx = scale(constants.superscriptBottomMin, style),
        superscriptBaselineDropMaxPx = scale(constants.superscriptBaselineDropMax, style.superscript()),
        subscriptTopMaxPx = scale(constants.subscriptTopMax, style),
        subscriptBaselineDropMinPx = scale(constants.subscriptBaselineDropMin, style.subscript()),
        subSuperscriptGapMinPx = scale(constants.subSuperscriptGapMin, style),
        superscriptBottomMaxWithSubscriptPx = scale(constants.superscriptBottomMaxWithSubscript, style),
    )
    val verticalPlacement = resolveSideScriptVerticalPlacement(
        base = baseVerticalMetrics,
        superscript = superscriptVerticalMetrics,
        subscript = subscriptVerticalMetrics,
        appliesBaselineDrop = appliesBaselineDrop,
        constraints = verticalConstraints,
    )
    val superscriptShift = verticalPlacement.superscriptShiftPx
    val subscriptShift = verticalPlacement.subscriptShiftPx

    val superscriptKern = superscript?.let { superscriptMathKern(base, it, superscriptShift, node.range) } ?: 0f
    val subscriptKern = subscript?.let { subscriptMathKern(base, it, subscriptShift, node.range) } ?: 0f
    // XeTeX appends the fixed `\scriptspace` to each completed script field. Adding the
    // same fixed amount after the maximum script edge is algebraically identical and avoids
    // duplicating logical padding when both scripts are present.
    val spaceAfterScript = scriptSpacePx
    val superscriptFieldWidth = superscript?.completedTeXScriptFieldWidth()
    val subscriptFieldWidth = subscript?.completedTeXScriptFieldWidth()
    val horizontalPlacement = resolveSideScriptHorizontalPlacement(
        baseWidthPx = base.box.width,
        italicCorrectionPx = base.italicCorrectionPx,
        superscriptWidthPx = superscriptFieldWidth,
        subscriptWidthPx = subscriptFieldWidth,
        superscriptKernPx = superscriptKern,
        subscriptKernPx = subscriptKern,
        spaceAfterScriptPx = spaceAfterScript,
        policy = horizontalPolicy,
    )
    val superscriptX = horizontalPlacement.superscriptXPx
    val subscriptX = horizontalPlacement.subscriptXPx
    val upper = superscript?.box
    val lower = subscript?.box
    val width = horizontalPlacement.logicalWidthPx
    decisionLog.scriptPlacement(node.range, capacity = 76) {
        putDetail("style", style)
        putDetail("superscriptStyle", superscript?.style)
        putDetail("subscriptStyle", subscript?.style)
        putDetail("superscriptShiftPx", superscriptShift)
        putDetail("subscriptShiftPx", subscriptShift)
        putDetail("superscriptKernPx", superscriptKern)
        putDetail("subscriptKernPx", subscriptKern)
        putDetail("horizontalPlacementPolicy", horizontalPlacement.policy)
        putDetail("baseOriginalLogicalWidthPx", horizontalPlacement.originalBaseWidthPx)
        putDetail("superscriptLogicalWidthPx", superscriptFieldWidth)
        putDetail("subscriptLogicalWidthPx", subscriptFieldWidth)
        putDetail("superscriptTerminalItalicCorrectionPx", superscript?.italicCorrectionPx?.coerceAtLeast(0f))
        putDetail("subscriptTerminalItalicCorrectionPx", subscript?.italicCorrectionPx?.coerceAtLeast(0f))
        putDetail("childLogicalAdvancePolicy", "XeTeXCleanScriptFieldIncludingTerminalItalicCorrection")
        putDetail("italicCorrectionDeltaPx", horizontalPlacement.italicCorrectionDeltaPx)
        putDetail("operatorWidthReductionPx", horizontalPlacement.operatorWidthReductionPx)
        putDetail("nucleusLogicalWidthPx", horizontalPlacement.nucleusLogicalWidthPx)
        putDetail("superscriptItalicDeltaPx", horizontalPlacement.superscriptItalicDeltaPx)
        putDetail("superscriptXPx", superscriptX)
        putDetail("subscriptXPx", subscriptX)
        putDetail("logicalWidthPx", width)
        putDetail("spaceAfterScriptPx", spaceAfterScript)
        putDetail("spaceAfterScriptPolicy", scriptSpacePolicy)
        putDetail("baseKind", base.scriptBaseKind)
        putDetail("superscriptKind", superscript?.scriptBaseKind)
        putDetail("subscriptKind", subscript?.scriptBaseKind)
        putDetail("baselineDropApplied", appliesBaselineDrop)
        putDetail("verticalPlacementMetricPolicy", "XeTeXNativeGlyphOutlineOrCompletedChildBoxForOrdinarySideScripts")
        putDetail("logicalReservePolicy", "ExactOutlinePlacementWithCompletedChildBoxes")
        putDetail("baseLogicalAscentPx", baseVerticalMetrics.logicalAscentPx)
        putDetail("baseLogicalDescentPx", baseVerticalMetrics.logicalDescentPx)
        putDetail("baseInkTopPx", baseVerticalMetrics.inkTopPx)
        putDetail("baseInkBottomPx", baseVerticalMetrics.inkBottomPx)
        putDetail("baseInkAscentPx", baseVerticalMetrics.inkAscentPx)
        putDetail("baseInkDescentPx", baseVerticalMetrics.inkDescentPx)
        putDetail("basePaintedInkTopPx", base.box.inkBounds.top)
        putDetail("basePaintedInkBottomPx", base.box.inkBounds.bottom)
        putDetail("superscriptLogicalAscentPx", superscriptVerticalMetrics?.logicalAscentPx)
        putDetail("superscriptLogicalDescentPx", superscriptVerticalMetrics?.logicalDescentPx)
        putDetail("superscriptInkTopPx", superscriptVerticalMetrics?.inkTopPx)
        putDetail("superscriptInkBottomPx", superscriptVerticalMetrics?.inkBottomPx)
        putDetail("superscriptInkAscentPx", superscriptVerticalMetrics?.inkAscentPx)
        putDetail("superscriptInkDescentPx", superscriptVerticalMetrics?.inkDescentPx)
        putDetail("superscriptPaintedInkTopPx", upper?.inkBounds?.top)
        putDetail("superscriptPaintedInkBottomPx", upper?.inkBounds?.bottom)
        putDetail("subscriptLogicalAscentPx", subscriptVerticalMetrics?.logicalAscentPx)
        putDetail("subscriptLogicalDescentPx", subscriptVerticalMetrics?.logicalDescentPx)
        putDetail("subscriptInkTopPx", subscriptVerticalMetrics?.inkTopPx)
        putDetail("subscriptInkBottomPx", subscriptVerticalMetrics?.inkBottomPx)
        putDetail("subscriptInkAscentPx", subscriptVerticalMetrics?.inkAscentPx)
        putDetail("subscriptInkDescentPx", subscriptVerticalMetrics?.inkDescentPx)
        putDetail("subscriptPaintedInkTopPx", lower?.inkBounds?.top)
        putDetail("subscriptPaintedInkBottomPx", lower?.inkBounds?.bottom)
        putDetail("standardSuperscriptShiftUpPx", standardSuperscriptShift)
        putDetail("standardSubscriptShiftDownPx", standardSubscriptShift)
        putDetail("superscriptBottomMinPx", verticalConstraints.superscriptBottomMinPx)
        putDetail("superscriptBaselineDropMaxPx", verticalConstraints.superscriptBaselineDropMaxPx)
        putDetail("superscriptBaselineDropStyle", style.superscript())
        putDetail("subscriptTopMaxPx", verticalConstraints.subscriptTopMaxPx)
        putDetail("subscriptBaselineDropMinPx", verticalConstraints.subscriptBaselineDropMinPx)
        putDetail("subscriptBaselineDropStyle", style.subscript())
        putDetail("subSuperscriptGapMinPx", verticalConstraints.subSuperscriptGapMinPx)
        putDetail("superscriptBottomMaxWithSubscriptPx", verticalConstraints.superscriptBottomMaxWithSubscriptPx)
        putDetail("superscriptShiftBeforePairGapPx", verticalPlacement.superscriptShiftBeforePairGapPx)
        putDetail("subscriptShiftBeforePairGapPx", verticalPlacement.subscriptShiftBeforePairGapPx)
        putDetail("pairGapBeforeAdjustmentPx", verticalPlacement.pairGapBeforeAdjustmentPx)
        putDetail("pairGapDeficitPx", verticalPlacement.pairGapDeficitPx)
        putDetail("superscriptPairGapMovePx", verticalPlacement.superscriptPairGapMovePx)
        putDetail("subscriptPairGapMovePx", verticalPlacement.subscriptPairGapMovePx)
        putDetail("finalInkGapPx", verticalPlacement.finalInkGapPx)
        putDetail("superscriptInkBottomAfterShiftPx", superscriptVerticalMetrics?.let {
            -superscriptShift + it.inkBottomPx
        })
        putDetail("subscriptInkTopAfterShiftPx", subscriptVerticalMetrics?.let {
            subscriptShift + it.inkTopPx
        })
        putDetail("texCleanBoxPlacementPolicy", "SamePlacementAsPaintedGlyphs")
        putDetail("texCleanBoxSuperscriptShiftPx", superscriptShift)
        putDetail("texCleanBoxSubscriptShiftPx", subscriptShift)
        putDetail("boxKernPolicy", "single-glyph-corners-else-zero")
    }
    val scriptBox = composeChildren(
        width,
        node.range,
        buildList {
            add(LayoutChild(base.box))
            upper?.let { add(LayoutChild(it, checkNotNull(superscriptX), -superscriptShift)) }
            lower?.let { add(LayoutChild(it, checkNotNull(subscriptX), subscriptShift)) }
        },
    )
    return LaidNode(
        node = node,
        box = scriptBox,
        atomClass = base.atomClass,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

private fun MathLayoutPass.superscriptMathKern(
    base: LaidNode,
    script: LaidNode,
    shift: Float,
    range: SourceRange,
): Float {
    if (base.scriptBaseKind == ScriptBaseKind.CompoundBox || script.scriptBaseKind == ScriptBaseKind.CompoundBox) {
        decision("OpenTypeMathKern", range, "kind" to "superscript", "strategy" to "box-zero", "kernPx" to 0f)
        return 0f
    }
    val baseGlyph = base.box.singleGlyphOrNull()
    val scriptGlyph = script.box.singleGlyphOrNull()
    if (baseGlyph == null || scriptGlyph == null) {
        decision("OpenTypeMathKern", range, "kind" to "superscript", "strategy" to "box-zero", "kernPx" to 0f)
        return 0f
    }
    if (baseGlyph.faceId != scriptGlyph.faceId) {
        decision("OpenTypeMathKern", range, "kind" to "superscript", "strategy" to "cross-face-zero", "kernPx" to 0f)
        return 0f
    }
    val mathFont = mathFontForFaceOrNull(baseGlyph.faceId) ?: return 0f
    val first = mathFont.mathKern(
        baseGlyph.glyphId,
        MathKernCorner.TopRight,
        shift - script.box.inkBounds.bottom,
        baseGlyph.fontSizePx,
    ) + mathFont.mathKern(
        scriptGlyph.glyphId,
        MathKernCorner.BottomLeft,
        -script.box.inkBounds.bottom,
        scriptGlyph.fontSizePx,
    )
    val second = mathFont.mathKern(
        baseGlyph.glyphId,
        MathKernCorner.TopRight,
        -base.box.inkBounds.top,
        baseGlyph.fontSizePx,
    ) + mathFont.mathKern(
        scriptGlyph.glyphId,
        MathKernCorner.BottomLeft,
        -shift - base.box.inkBounds.top,
        scriptGlyph.fontSizePx,
    )
    val kern = minOf(first, second)
    decision(
        "OpenTypeMathKern",
        range,
        "kind" to "superscript",
        "strategy" to "two-correction-heights",
        "candidate1Px" to first,
        "candidate2Px" to second,
        "kernPx" to kern,
    )
    return kern
}

private fun MathLayoutPass.subscriptMathKern(
    base: LaidNode,
    script: LaidNode,
    shift: Float,
    range: SourceRange,
): Float {
    if (base.scriptBaseKind == ScriptBaseKind.CompoundBox || script.scriptBaseKind == ScriptBaseKind.CompoundBox) {
        decision("OpenTypeMathKern", range, "kind" to "subscript", "strategy" to "box-zero", "kernPx" to 0f)
        return 0f
    }
    val baseGlyph = base.box.singleGlyphOrNull()
    val scriptGlyph = script.box.singleGlyphOrNull()
    if (baseGlyph == null || scriptGlyph == null) {
        decision("OpenTypeMathKern", range, "kind" to "subscript", "strategy" to "box-zero", "kernPx" to 0f)
        return 0f
    }
    if (baseGlyph.faceId != scriptGlyph.faceId) {
        decision("OpenTypeMathKern", range, "kind" to "subscript", "strategy" to "cross-face-zero", "kernPx" to 0f)
        return 0f
    }
    val mathFont = mathFontForFaceOrNull(baseGlyph.faceId) ?: return 0f
    val first = mathFont.mathKern(
        baseGlyph.glyphId,
        MathKernCorner.BottomRight,
        -shift - script.box.inkBounds.top,
        baseGlyph.fontSizePx,
    ) + mathFont.mathKern(
        scriptGlyph.glyphId,
        MathKernCorner.TopLeft,
        -script.box.inkBounds.top,
        scriptGlyph.fontSizePx,
    )
    val second = mathFont.mathKern(
        baseGlyph.glyphId,
        MathKernCorner.BottomRight,
        -base.box.inkBounds.bottom,
        baseGlyph.fontSizePx,
    ) + mathFont.mathKern(
        scriptGlyph.glyphId,
        MathKernCorner.TopLeft,
        shift - base.box.inkBounds.bottom,
        scriptGlyph.fontSizePx,
    )
    val kern = minOf(first, second)
    decision(
        "OpenTypeMathKern",
        range,
        "kind" to "subscript",
        "strategy" to "two-correction-heights",
        "candidate1Px" to first,
        "candidate2Px" to second,
        "kernPx" to kern,
    )
    return kern
}
