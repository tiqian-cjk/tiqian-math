package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathConstructionOutlineCapability
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.MeasuredOutlineConstructionRun
import org.tiqian.math.font.opentype.MathConstructionKind
import org.tiqian.math.font.opentype.MathVerticalConstruction
import org.tiqian.math.layout.MathLayoutPass.LaidNode
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride
import kotlin.math.max

internal fun MathLayoutPass.layoutFraction(node: MathFraction, style: MathStyle, alphabetOverride: MathAlphabetOverride?): LaidNode {
    val fractionStyle = node.styleOverride?.let(::styleForLevel) ?: style
    val numerator = refineFractionChildBox(
        layoutNode(node.numerator, fractionStyle.fractionNumerator(), alphabetOverride).box,
        node,
        "numerator",
    ).let { if (node.numeratorStrut) applyContinuedFractionNumeratorStrut(it, node, fractionStyle) else it }
    val denominator = refineFractionChildBox(
        layoutNode(node.denominator, fractionStyle.fractionDenominator(), alphabetOverride).box,
        node,
        "denominator",
    )
    val withDelimiters = layoutFractionStack(node, fractionStyle, numerator, denominator)
    decisionLog.record("TeXFractionCommand", node.range, capacity = 9) {
        putDetail("origin", node.origin)
        putDetail("commandRange", node.commandRange)
        putDetail("outerStyle", style)
        putDetail("fractionStyle", fractionStyle)
        putDetail("styleOverride", node.styleOverride)
        putDetail("numeratorAlignment", node.numeratorAlignment)
        putDetail("alignmentRange", node.alignmentRange)
        putDetail("numeratorStrut", node.numeratorStrut)
        putDetail("retainRightNullDelimiterSpace", node.retainRightNullDelimiterSpace)
    }
    return LaidNode(
        node,
        withDelimiters,
        MathAtomClass.Ordinary,
        0f,
        style,
        ScriptBaseKind.CompoundBox,
    )
}

private fun MathLayoutPass.applyContinuedFractionNumeratorStrut(
    box: MathBox,
    node: MathFraction,
    style: MathStyle,
): MathBox {
    val size = fontSize(style)
    val minimumAscent = TEX_ARRAY_STRUT_ASCENT_EM * size
    val minimumDescent = TEX_ARRAY_STRUT_DESCENT_EM * size
    val ascent = max(box.ascent, minimumAscent)
    val descent = max(box.descent, minimumDescent)
    val result = box.copy(
        ascent = ascent,
        descent = descent,
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent = max(box.texCleanBoxMetrics.ascent, minimumAscent),
            descent = max(box.texCleanBoxMetrics.descent, minimumDescent),
            policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
            evidence = box.texCleanBoxMetrics.evidence + MathTeXCleanBoxEvidence.CompletedChildBox,
        ),
    )
    decisionLog.record("AmsmathContinuedFractionNumeratorStrut", node.range, capacity = 11) {
        putDetail("style", style)
        putDetail("fontSizePx", size)
        putDetail("strutAscentEm", TEX_ARRAY_STRUT_ASCENT_EM)
        putDetail("strutDescentEm", TEX_ARRAY_STRUT_DESCENT_EM)
        putDetail("minimumAscentPx", minimumAscent)
        putDetail("minimumDescentPx", minimumDescent)
        putDetail("inputAscentPx", box.ascent)
        putDetail("inputDescentPx", box.descent)
        putDetail("outputAscentPx", result.ascent)
        putDetail("outputDescentPx", result.descent)
        putDetail("policy", "AmsmathCfracTextSizeStrut")
    }
    return result
}

/** Consumes the child's already completed TeX box; no flattened-ink reconstruction. */
private fun MathLayoutPass.refineFractionChildBox(box: MathBox, node: MathFraction, role: String): MathBox {
    val clean = box.texCleanBoxMetrics
    val refined = if (box.ascent.compareTo(clean.ascent) == 0 && box.descent.compareTo(clean.descent) == 0) {
        box
    } else {
        box.copy(ascent = clean.ascent, descent = clean.descent)
    }
    decisionLog.record("TeXFractionChildBoxMetrics", node.range, capacity = 14) {
        putDetail("role", role)
        putDetail("policy", "CompletedChildTeXCleanBoxMetrics")
        putDetail("cleanBoxPolicy", clean.policy)
        putDetail("cleanBoxEvidence", clean.evidence)
        putDetail("logicalAdvanceBeforePx", box.width)
        putDetail("logicalAdvanceAfterPx", refined.width)
        putDetail("inkTopBeforePx", box.inkBounds.top)
        putDetail("inkBottomBeforePx", box.inkBounds.bottom)
        putDetail("inkTopAfterPx", refined.inkBounds.top)
        putDetail("inkBottomAfterPx", refined.inkBounds.bottom)
        putDetail("completedAscentBeforePx", box.ascent)
        putDetail("completedDescentBeforePx", box.descent)
        putDetail("cleanAscentPx", clean.ascent)
        putDetail("cleanDescentPx", clean.descent)
    }
    return refined
}

private fun MathLayoutPass.fractionWidthWithNullDelimiters(width: Float, node: MathFraction): Float {
    val rightSpace = if (node.retainRightNullDelimiterSpace) nullDelimiterSpacePx else 0f
    decisionLog.record("TeXFractionNullDelimiters", node.range, capacity = 5) {
        putDetail("leftSpacePx", nullDelimiterSpacePx)
        putDetail("rightSpacePx", rightSpace)
        putDetail("parameter", "nullDelimiterSpacePx")
        putDetail("styleInvariant", true)
        putDetail("rightSpacePolicy", if (node.retainRightNullDelimiterSpace) {
            "TeXFractionNullDelimiterSpace"
        } else {
            "AmsmathCfracTrailingNullDelimiterSpaceCancellation"
        })
    }
    return width + nullDelimiterSpacePx + rightSpace
}

/** Shared OpenType MATH vertical kernel for barred fractions and ruleless binomial stacks. */
private fun MathLayoutPass.layoutFractionStack(
    node: MathFraction,
    style: MathStyle,
    numerator: MathBox,
    denominator: MathBox,
): MathBox {
    val display = style.level == MathStyleLevel.Display
    val contentWidth = max(numerator.width, denominator.width)
    val numeratorX = when (node.numeratorAlignment) {
        MathFractionAlignment.Center -> (contentWidth - numerator.width) / 2f
        MathFractionAlignment.Left -> 0f
        MathFractionAlignment.Right -> contentWidth - numerator.width
    }
    val denominatorX = (contentWidth - denominator.width) / 2f
    val axisY = -scale(constants.axisHeight, style)
    val numeratorShift: Float
    val denominatorShift: Float
    val rule: MathRulePlacement?

    if (node.kind == FractionKind.Barred) {
        val thickness = scale(constants.fractionRuleThickness, style)
        val ruleTop = axisY - thickness / 2f
        val ruleBottom = axisY + thickness / 2f
        val initialNumeratorShift = scale(
            if (display) constants.fractionNumeratorDisplayStyleShiftUp else constants.fractionNumeratorShiftUp,
            style,
        )
        val initialDenominatorShift = scale(
            if (display) constants.fractionDenominatorDisplayStyleShiftDown else constants.fractionDenominatorShiftDown,
            style,
        )
        val numeratorGap = scale(
            if (display) constants.fractionNumDisplayStyleGapMin else constants.fractionNumeratorGapMin,
            style.fractionNumerator(),
        )
        val denominatorGap = scale(
            if (display) constants.fractionDenomDisplayStyleGapMin else constants.fractionDenominatorGapMin,
            style.fractionDenominator(),
        )
        numeratorShift = max(initialNumeratorShift, numerator.descent + numeratorGap - ruleTop)
        denominatorShift = max(initialDenominatorShift, denominator.ascent + denominatorGap + ruleBottom)
        val actualNumeratorGap = ruleTop - (-numeratorShift + numerator.descent)
        val actualDenominatorGap = (denominatorShift - denominator.ascent) - ruleBottom
        rule = MathRulePlacement(0f, ruleTop, contentWidth, ruleBottom, node.range)
        decisionLog.record("OpenTypeMathFractionStack", node.range, capacity = 14) {
            putDetail("kind", "barred")
            putDetail("style", style)
            putDetail("axisPx", -axisY)
            putDetail("ruleThicknessPx", thickness)
            putDetail("numeratorShiftPx", numeratorShift)
            putDetail("denominatorShiftPx", denominatorShift)
            putDetail("numeratorGapMinPx", numeratorGap)
            putDetail("denominatorGapMinPx", denominatorGap)
            putDetail("gapConstantScalePolicy", "XeTeXPostCleanBoxChildMathFontSize")
            putDetail("actualNumeratorGapPx", actualNumeratorGap)
            putDetail("actualDenominatorGapPx", actualDenominatorGap)
            putDetail("numeratorAlignment", node.numeratorAlignment)
            putDetail("numeratorX", numeratorX)
            putDetail("denominatorX", denominatorX)
        }
    } else {
        // TeX Rule 15c uses num1 in display and num3 otherwise, together with denom1/2,
        // then enforces stack clearance. XeTeX's same-OTF trace maps that asymmetry to
        // FractionNumeratorDisplayStyleShiftUp in display, StackTopShiftUp otherwise,
        // and the corresponding FractionDenominator shift. OpenType's generic
        // StackTopDisplay/StackBottom shifts do not reproduce TeX's `\atop` box.
        val initialNumeratorShift = scale(
            if (display) constants.fractionNumeratorDisplayStyleShiftUp else constants.stackTopShiftUp,
            style,
        )
        val initialDenominatorShift = scale(
            if (display) constants.fractionDenominatorDisplayStyleShiftDown else constants.fractionDenominatorShiftDown,
            style,
        )
        val minimumGap = scale(
            if (display) constants.stackDisplayStyleGapMin else constants.stackGapMin,
            style.fractionDenominator(),
        )
        val actualGap = (initialDenominatorShift - denominator.ascent) -
            (-initialNumeratorShift + numerator.descent)
        val missingGap = (minimumGap - actualGap).coerceAtLeast(0f)
        numeratorShift = initialNumeratorShift + missingGap / 2f
        denominatorShift = initialDenominatorShift + missingGap / 2f
        val finalGap = (denominatorShift - denominator.ascent) - (-numeratorShift + numerator.descent)
        rule = null
        decisionLog.record("OpenTypeMathFractionStack", node.range, capacity = 12) {
            putDetail("kind", "ruleless")
            putDetail("style", style)
            putDetail("numeratorShiftPx", numeratorShift)
            putDetail("denominatorShiftPx", denominatorShift)
            putDetail("gapMinPx", minimumGap)
            putDetail("gapConstantScalePolicy", "XeTeXPostCleanBoxChildMathFontSize")
            putDetail("symmetricGapCorrectionPx", missingGap / 2f)
            putDetail("actualGapPx", finalGap)
            putDetail("shiftPolicy", "TeXRule15cNum1Num3Denom1Denom2WithOpenTypeStackGap")
            putDetail("numeratorAlignment", node.numeratorAlignment)
            putDetail("numeratorX", numeratorX)
            putDetail("denominatorX", denominatorX)
        }
    }

    fun placeStack(width: Float, insetX: Float? = null): MathBox {
        val bar = if (insetX == null) rule else rule?.translated(insetX, 0f)
        return composeChildren(
            width = width,
            range = node.range,
            children = listOf(
                LayoutChild(numerator, numeratorX, -numeratorShift, insetX),
                LayoutChild(denominator, denominatorX, denominatorShift, insetX),
            ),
            trailingRules = listOfNotNull(bar),
        )
    }

    // A primitive \choose owns its real delimiters. LaTeX's \binom instead wraps
    // a fraction with null delimiters and reports coverage of the original stack.
    val hasNullDelimiters = node.origin != MathFractionOrigin.GeneralizedChoose
    if (node.hasParentheses) {
        val stack = placeStack(contentWidth)
        val noad = if (hasNullDelimiters) {
            composeChildren(
                fractionWidthWithNullDelimiters(contentWidth, node),
                node.range,
                listOf(LayoutChild(stack, nullDelimiterSpacePx)),
            )
        } else {
            stack
        }
        return addFractionParentheses(noad, stack, node, style)
    }
    // No delimiter needs an independent stack. Horizontal insets do not affect the
    // logical child baselines, so place directly in the final noad.
    return if (hasNullDelimiters) {
        placeStack(fractionWidthWithNullDelimiters(contentWidth, node), nullDelimiterSpacePx)
    } else {
        placeStack(contentWidth)
    }
}

private fun MathLayoutPass.addFractionParentheses(
    fractionNoad: MathBox,
    stack: MathBox,
    node: MathFraction,
    style: MathStyle,
): MathBox {
    val generalizedChoose = node.origin == MathFractionOrigin.GeneralizedChoose
    val delimiterSourceRange = if (generalizedChoose) node.commandRange else node.range
    val targetReferenceSize = fontSize(style)
    val targetEmFactor = if (generalizedChoose) null else when (style.level) {
        MathStyleLevel.Display -> LATEX_XETEX_GENFRAC_DISPLAY_DELIMITER_EM
        MathStyleLevel.Text -> LATEX_XETEX_GENFRAC_TEXT_DELIMITER_EM
        MathStyleLevel.Script -> LATEX_XETEX_GENFRAC_SCRIPT_DELIMITER_EM
        MathStyleLevel.ScriptScript -> LATEX_XETEX_GENFRAC_SCRIPT_SCRIPT_DELIMITER_EM
    }
    val delimitedSubFormulaMinHeightPx = scale(constants.delimitedSubFormulaMinHeight, style)
    val chooseNonDisplayTargetPx = 1.5f * targetReferenceSize
    val targetHeight = if (generalizedChoose) {
        if (style.level == MathStyleLevel.Display) {
            delimitedSubFormulaMinHeightPx
        } else {
            minOf(chooseNonDisplayTargetPx, delimitedSubFormulaMinHeightPx)
        }
    } else {
        targetReferenceSize * checkNotNull(targetEmFactor)
    }
    val chooseTargetParameter = if (!generalizedChoose) null else if (style.level == MathStyleLevel.Display) {
        "delim1"
    } else {
        "delim2"
    }
    val delimitedSubFormulaMinHeightUsed = generalizedChoose &&
        (style.level == MathStyleLevel.Display || delimitedSubFormulaMinHeightPx <= chooseNonDisplayTargetPx)

    // LaTeX2e's XeTeX genfrac fallback creates each delimiter in an inner text-style
    // formula around a style-selected, zero-width vcenter. The OpenType MATH table has
    // no fraction delim1/delim2 constants, so these named fallback factors are the same
    // ones used by amsmath (2.39/1/1.45/1.35 em). This is deliberately separate from
    // the content-driven \left/\right policy and from DelimitedSubFormulaMinHeight.
    // XeTeX's primitive fraction noad asks var_delimiter at cur_size: display/text use
    // the text math font, while script and scriptscript use their corresponding math font.
    // LaTeX2e's \binom XeTeX fallback instead builds its delimiters in an inner text-style box.
    val delimiterStyle = if (generalizedChoose) style else MathStyle.Text
    val delimiterFontSize = fontSize(delimiterStyle)
    val axisY = -scale(constants.axisHeight, delimiterStyle)

    fun construction(baseRun: MeasuredMathRun): MathVerticalConstruction? {
        val baseGlyphId = baseRun.glyphs.singleOrNull()?.glyphId
        val selected = baseGlyphId?.let {
            selectVerticalConstruction(
                baseGlyphId = it,
                normalRun = baseRun,
                targetHeight = targetHeight,
                size = delimiterFontSize,
                style = delimiterStyle,
                range = delimiterSourceRange,
            )
        }
        return selected
    }

    fun chooseDelimiter(text: String): Pair<MeasuredOutlineConstructionRun, MathVerticalConstruction?> {
        val candidates = constructionBaseCandidates(text, delimiterFontSize, delimiterSourceRange)
            .filter { !it.run.missingGlyph && it.run.glyphs.size == 1 }
            .map { it to construction(it.run) }
        return candidates.firstOrNull { it.second?.reachesTarget == true }
            ?: candidates.firstOrNull()
            ?: (glyphSource.shapeOutlineConstructionBase(text, delimiterFontSize, delimiterSourceRange) to null)
    }
    val (leftBaseMeasurement, leftConstruction) = chooseDelimiter("(")
    val (rightBaseMeasurement, rightConstruction) = chooseDelimiter(")")
    listOf("left" to leftConstruction, "right" to rightConstruction).forEach { (side, selected) ->
        if (selected == null) {
            diagnostics += MathDiagnostic(
                DiagnosticCode.MissingMathConstruction,
                "The $side parenthesis has no MATH construction covering ${targetHeight}px",
                delimiterSourceRange,
            )
        }
    }
    fun delimiterBox(
        side: String,
        construction: MathVerticalConstruction?,
        baseMeasurement: MeasuredOutlineConstructionRun,
    ): MathBox {
        val baseRun = baseMeasurement.run
        val baseGlyphId = baseRun.glyphs.singleOrNull()?.glyphId
        val delimiterFaceId = baseRun.glyphs.singleOrNull()?.faceId ?: glyphSource.faceId
        val delimiterMathFont = mathFontForFace(delimiterFaceId)
        val assemblyValidation = construction?.assemblyValidation
            ?: baseGlyphId?.let(delimiterMathFont::verticalAssemblyValidation)
        val measuredConstruction = construction?.let {
            measureAndPlaceVerticalConstruction(
                construction = it,
                faceId = delimiterFaceId,
                size = delimiterFontSize,
                style = delimiterStyle,
                sourceRange = delimiterSourceRange,
                centerComponentsHorizontally = true,
            )
        }
        val placedConstruction = measuredConstruction?.placement
        val rawPlacements = if (placedConstruction == null) {
            baseRun.glyphs.map { glyph ->
                MathGlyphPlacement(
                    glyphId = glyph.glyphId,
                    x = glyph.x,
                    baselineY = glyph.baselineOffsetPx,
                    advance = glyph.advance,
                    inkBounds = glyph.inkBounds.translated(glyph.x, glyph.baselineOffsetPx),
                    fontSizePx = delimiterFontSize,
                    sourceRange = delimiterSourceRange,
                    style = delimiterStyle,
                    faceId = glyph.faceId,
                    fontClass = glyph.fontClass,
                    requestedWeight = glyph.requestedWeight,
                    resolvedWeight = glyph.resolvedWeight,
                    fallbackReason = glyph.fallbackReason,
                )
            }
        } else {
            placedConstruction.glyphs
        }
        val inkTop = rawPlacements.minOfOrNull { it.inkBounds.top } ?: 0f
        val inkBottom = rawPlacements.maxOfOrNull { it.inkBounds.bottom } ?: 0f
        val centerShift = axisY - (inkTop + inkBottom) / 2f
        val shiftedPlacements = rawPlacements.map { placement ->
            placement.copy(
                baselineY = placement.baselineY + centerShift,
                inkBounds = placement.inkBounds.translated(0f, centerShift),
            )
        }
        val outlineMeasurements = measuredConstruction?.components ?: listOf(baseMeasurement)
        val outlineAvailable = outlineMeasurements.isNotEmpty() &&
            outlineMeasurements.all { it.outlineCapability == MathConstructionOutlineCapability.Replayable }
        if (generalizedChoose && !outlineAvailable && shiftedPlacements.isNotEmpty()) {
            diagnostics += MathDiagnostic(
                DiagnosticCode.MissingConstructionOutlineEvidence,
                "The math font adapter cannot replay the $side parenthesis construction",
                delimiterSourceRange,
            )
        }
        val paintGroup = shiftedPlacements.takeIf { generalizedChoose && it.isNotEmpty() }?.let {
            MathConstructionPaintGroup(
                id = nextConstructionPaintGroupId++,
                kind = MathConstructionPaintKind.Delimiter,
                shapeKind = when (construction?.kind) {
                    MathConstructionKind.Assembly -> MathConstructionShapeKind.Assembly
                    MathConstructionKind.Variant -> MathConstructionShapeKind.Variant
                    MathConstructionKind.BaseGlyph, null -> MathConstructionShapeKind.BaseGlyph
                },
                sourceRange = delimiterSourceRange,
                outlinePolicy = MathConstructionOutlinePolicy.RequireOutlineUnion,
                faceId = delimiterFaceId,
            )
        }
        val placements = shiftedPlacements.map { placement ->
            placement.copy(constructionGroupId = paintGroup?.id)
        }
        val advance = placedConstruction?.width ?: baseRun.width
        val box = geometryExtents(
            advance,
            placements,
            emptyList(),
            delimiterSourceRange,
            constructionPaintGroups = listOfNotNull(paintGroup),
        )
        val achievedAdvance = construction?.let {
            delimiterMathFont.scaleDesignUnits(it.advanceMeasurement, delimiterFontSize)
        } ?: baseRun.ascent + baseRun.descent
        val inkHeight = box.inkBounds.height
        val coversStackTop = box.inkBounds.top <= stack.inkBounds.top + GEOMETRY_EPSILON_PX
        val coversStackBottom = box.inkBounds.bottom + GEOMETRY_EPSILON_PX >= stack.inkBounds.bottom
        if ((construction != null && !construction.reachesTarget) ||
            achievedAdvance + GEOMETRY_EPSILON_PX < targetHeight
        ) {
            diagnostics += MathDiagnostic(
                DiagnosticCode.MathVariantTooShort,
                "$side parenthesis construction does not cover the ${if (generalizedChoose) "\\choose" else "binomial"} target",
                delimiterSourceRange,
                DiagnosticSeverity.Warning,
            )
        }
        decisionLog.record(
            if (generalizedChoose) "GeneralizedChooseDelimiter" else "BinomialDelimiter",
            node.range,
            capacity = 43,
        ) {
            putDetail("side", side)
            putDetail("style", style)
            putDetail("delimiterStyle", delimiterStyle)
            putDetail("baseGlyphId", baseGlyphId)
            putDetail("construction", construction?.kind ?: "BaseGlyph")
            putDetail("fractionOrigin", node.origin)
            putDetail("targetPolicy", if (generalizedChoose) {
                "XeTeXPrimitiveFractionDelim1Delim2OpenTypeMapping"
            } else {
                "LaTeX2eXeTeXGenfracFixedStyleTarget"
            })
            putDetail("targetSource", if (generalizedChoose) {
                "xetex-math.c-make_fraction-and-xetex-XeTeXOTMath.cpp-get_native_mathsy_param"
            } else {
                "amsmath-genfrac-XeTeX-fallback-no-OpenType-delim1-delim2"
            })
            putDetail("targetEmFactor", targetEmFactor)
            putDetail("chooseTargetParameter", chooseTargetParameter)
            putDetail("delimitedSubFormulaMinHeightPx", delimitedSubFormulaMinHeightPx)
            putDetail("chooseNonDisplayTargetPx", if (generalizedChoose) chooseNonDisplayTargetPx else null)
            putDetail("targetReferenceFontSizePx", targetReferenceSize)
            putDetail("delimiterFontSizePx", delimiterFontSize)
            putDetail("delimiterAxisPolicy", if (generalizedChoose) {
                "XeTeXCurrentMathSizeVarDelimiterAxis"
            } else {
                "InnerTextStyleVarDelimiterAxis"
            })
            putDetail("axisY", axisY)
            putDetail("boundsSource", outlineMeasurements.joinToString(",") { it.run.boundsSource.toString() })
            putDetail("outlineEvidenceAvailable", outlineAvailable)
            putDetail("constructionPaintGroupId", paintGroup?.id)
            putDetail("delimitedSubFormulaMinHeightUsed", delimitedSubFormulaMinHeightUsed)
            putDetail("targetPx", targetHeight)
            putDetail("achievedAdvancePx", achievedAdvance)
            putDetail("reachesTarget", achievedAdvance + GEOMETRY_EPSILON_PX >= targetHeight)
            putDetail("inkHeightPx", inkHeight)
            putDetail("stackTopPx", stack.inkBounds.top)
            putDetail("stackBottomPx", stack.inkBounds.bottom)
            putDetail("delimiterTopPx", box.inkBounds.top)
            putDetail("delimiterBottomPx", box.inkBounds.bottom)
            putDetail("stackCoverageRequired", false)
            putDetail("coversStackTop", coversStackTop)
            putDetail("coversStackBottom", coversStackBottom)
            putDetail("extenderRepetitions", construction?.extenderRepetitions)
            putDetail("connectorOverlaps", construction?.connectorOverlaps)
            putDetail("placementOrigin", placedConstruction?.placementOrigin ?: "normal-glyph-baseline")
            putDetail("placementPolicy", placedConstruction?.placementPolicy ?: "NormalGlyphShaping")
            putDetail("constructionPolicy", construction?.constructionPolicy ?: if (assemblyValidation?.valid == false) {
                "MathMLCore5.3.2FailureAfterInvalidAssembly"
            } else null)
            putDetail("assemblyValid", assemblyValidation?.valid)
            putDetail("assemblyInvalidReasons", assemblyValidation?.invalidReasons)
            putDetail("assemblyValidationPolicy", assemblyValidation?.validationPolicy)
            putDetail("assemblySpecificationDivergence", assemblyValidation?.specificationDivergence)
            putDetail("assemblyCheckedConnectionCount", assemblyValidation?.checkedConnectionCount)
            putDetail("uniformConnectorOverlapDesignUnits", construction?.uniformConnectorOverlap)
            putDetail("orthogonalAdvancePx", construction?.orthogonalAdvancePx)
        }
        return box
    }

    val leftBox = delimiterBox("left", leftConstruction, leftBaseMeasurement)
    val rightBox = delimiterBox("right", rightConstruction, rightBaseMeasurement)
    if (generalizedChoose) {
        // A primitive \choose fraction noad owns real left/right delimiters directly; unlike
        // LaTeX's genfrac wrapper, there are no synthetic null delimiters or cancellation kerns.
        val stackX = leftBox.width
        val rightX = stackX + stack.width
        decisionLog.record("TeXGeneralizedChooseFractionNoadPacking", node.range, capacity = 9) {
            putDetail("leftDelimiterX", 0f)
            putDetail("leftDelimiterAdvancePx", leftBox.width)
            putDetail("stackX", stackX)
            putDetail("stackAdvancePx", stack.width)
            putDetail("rightDelimiterX", rightX)
            putDetail("rightDelimiterAdvancePx", rightBox.width)
            putDetail("totalAdvancePx", (rightX + rightBox.width))
            putDetail("nullDelimiterSpaceUsed", false)
            putDetail("policy", "XeTeXPrimitiveFractionRealDelimiterPacking")
        }
        return composeChildren(
            rightX + rightBox.width, node.range,
            listOf(LayoutChild(leftBox), LayoutChild(stack, stackX), LayoutChild(rightBox, rightX)),
        )
    }
    // The primitive fraction noad contains a null delimiter box on both sides. LaTeX2e's
    // XeTeX genfrac wrapper places real delimiters outside it and cancels those two spaces
    // with explicit negative kerns. The visible stack therefore starts at leftBox.width and
    // the right delimiter starts at leftBox.width + stack.width; ink never changes advance.
    val fractionNoadX = leftBox.width - nullDelimiterSpacePx
    val stackX = fractionNoadX + nullDelimiterSpacePx
    val rightX = fractionNoadX + fractionNoad.width - nullDelimiterSpacePx
    decisionLog.record("TeXBinomialFractionNoadPacking", node.range, capacity = 14) {
        putDetail("leftDelimiterX", 0f)
        putDetail("leftDelimiterAdvancePx", leftBox.width)
        putDetail("leftNullDelimiterSpacePx", nullDelimiterSpacePx)
        putDetail("leftCancellationKernPx", -nullDelimiterSpacePx)
        putDetail("fractionNoadX", fractionNoadX)
        putDetail("fractionNoadAdvancePx", fractionNoad.width)
        putDetail("stackX", stackX)
        putDetail("stackAdvancePx", stack.width)
        putDetail("rightNullDelimiterSpacePx", nullDelimiterSpacePx)
        putDetail("rightCancellationKernPx", -nullDelimiterSpacePx)
        putDetail("rightDelimiterX", rightX)
        putDetail("rightDelimiterAdvancePx", rightBox.width)
        putDetail("totalAdvancePx", (rightX + rightBox.width))
        putDetail("policy", "TeXFractionNullDelimiterCancellationNoInkCollisionKern")
    }
    return composeChildren(
        rightX + rightBox.width, node.range,
        listOf(LayoutChild(leftBox), LayoutChild(fractionNoad, fractionNoadX), LayoutChild(rightBox, rightX)),
    )
}
