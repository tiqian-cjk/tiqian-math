package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathConstructionOutlineEvidence
import org.tiqian.math.font.MathGlyphBoundsSource
import org.tiqian.math.font.MeasuredOutlineConstructionRun
import org.tiqian.math.font.opentype.MathConstructionKind
import org.tiqian.math.font.opentype.MathVerticalAssemblyPolicy
import org.tiqian.math.font.opentype.MathVerticalConstruction
import org.tiqian.math.font.opentype.OpenTypeMathFont
import org.tiqian.math.layout.MathLayoutPass.LaidNode
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride
import kotlin.math.max

/** Uses the composable TeX box metric produced with the radicand; no content guessing. */
private fun MathLayoutPass.refineRadicalCleanBox(box: MathBox, node: MathRadical): MathBox {
    val clean = box.texCleanBoxMetrics
    val refined = radicalCleanBox(box)
    val exactOutlineBoundsAvailable =
        MathTeXCleanBoxEvidence.FontReportedGlyphBounds !in clean.evidence
    val cleanMinusPaintedInkAbove = clean.ascent - (-box.inkBounds.top).coerceAtLeast(0f)
    val cleanMinusPaintedInkBelow = clean.descent - box.inkBounds.bottom.coerceAtLeast(0f)
    decisionLog.record("TeXRadicalCleanBox", node.radicand.range, capacity = 17) {
        putDetail("policy", clean.policy)
        putDetail("evidence", clean.evidence)
        putDetail("exactGlyphOutlineBoundsAvailable", exactOutlineBoundsAvailable)
        putDetail("logicalAdvanceBeforePx", box.width)
        putDetail("logicalAdvanceAfterPx", refined.width)
        putDetail("logicalAscentBeforePx", box.ascent)
        putDetail("logicalDescentBeforePx", box.descent)
        putDetail("inkTopBeforePx", box.inkBounds.top)
        putDetail("inkBottomBeforePx", box.inkBounds.bottom)
        putDetail("cleanAscentPx", refined.ascent)
        putDetail("cleanDescentPx", refined.descent)
        putDetail("cleanHeightPx", refined.height)
        putDetail("inkTopAfterPx", refined.inkBounds.top)
        putDetail("inkBottomAfterPx", refined.inkBounds.bottom)
        putDetail("cleanMinusPaintedInkAbovePx", cleanMinusPaintedInkAbove)
        putDetail("cleanMinusPaintedInkBelowPx", cleanMinusPaintedInkBelow)
        putDetail("completedChildBoxMetricsPreserved", (clean.policy == MathTeXCleanBoxPolicy.CompletedLayoutBox))
    }
    return refined
}

internal fun MathLayoutPass.layoutRadical(
    node: MathRadical,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val radicandStyle = style.cramped()
    val radicand = refineRadicalCleanBox(
        layoutNode(node.radicand, radicandStyle, alphabetOverride).box,
        node,
    )
    val degreeStyle = MathStyle.ScriptScript
    val degree = node.degree?.let { layoutNode(it, degreeStyle, alphabetOverride).box }
    val size = fontSize(style)
    data class RadicalFaceCandidate(
        val measurement: MeasuredOutlineConstructionRun,
        val faceId: MathFaceId,
        val mathFont: OpenTypeMathFont,
        val gapMin: Float,
        val ruleThickness: Float,
        val extraAscender: Float,
        val targetHeight: Float,
        val baseBox: MathBox,
        val construction: MathVerticalConstruction?,
    )
    val faceCandidates = constructionBaseCandidates(
        RADICAL_SIGN,
        size,
        node.commandRange,
    ).mapNotNull { measurement ->
        val run = measurement.run
        val glyph = run.glyphs.singleOrNull() ?: return@mapNotNull null
        if (run.missingGlyph) return@mapNotNull null
        val faceMathFont = mathFontForFace(glyph.faceId)
        val faceConstants = faceMathFont.constants
        val candidateGap = faceMathFont.scaleDesignUnits(
            if (style.level == MathStyleLevel.Display) {
                faceConstants.radicalDisplayStyleVerticalGap
            } else {
                faceConstants.radicalVerticalGap
            },
            size,
        )
        val candidateRule = faceMathFont.scaleDesignUnits(faceConstants.radicalRuleThickness, size)
        val candidateExtra = faceMathFont.scaleDesignUnits(faceConstants.radicalExtraAscender, size)
        val candidateTarget = radicand.height + candidateGap + candidateRule
        val candidateBox = measuredRunBox(run, node.commandRange, style, size)
        RadicalFaceCandidate(
            measurement,
            glyph.faceId,
            faceMathFont,
            candidateGap,
            candidateRule,
            candidateExtra,
            candidateTarget,
            candidateBox,
            selectVerticalConstruction(
                baseGlyphId = glyph.glyphId,
                normalRun = run,
                targetHeight = candidateTarget,
                size = size,
                style = style,
                range = node.commandRange,
                assemblyPolicy = MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
            ),
        )
    }
    val selectedFace = faceCandidates.firstOrNull { it.construction?.reachesTarget == true }
        ?: faceCandidates.firstOrNull()
    val baseMeasurement = selectedFace?.measurement
        ?: glyphSource.shapeOutlineConstructionBase(RADICAL_SIGN, size, node.commandRange)
    val baseRun = baseMeasurement.run
    val constructionFaceId = selectedFace?.faceId
        ?: baseRun.glyphs.singleOrNull()?.faceId
        ?: glyphSource.faceId
    val constructionMathFont = selectedFace?.mathFont ?: mathFontForFace(constructionFaceId)
    val constructionConstants = constructionMathFont.constants
    val baseGlyphId = baseRun.glyphs.singleOrNull()?.glyphId
    if (baseRun.missingGlyph || baseGlyphId == null) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingGlyph,
            "The selected formula-wide math face has no radical sign glyph",
            node.commandRange,
        )
    }

    val gapMin = selectedFace?.gapMin ?: constructionMathFont.scaleDesignUnits(
        if (style.level == MathStyleLevel.Display) constructionConstants.radicalDisplayStyleVerticalGap
        else constructionConstants.radicalVerticalGap,
        size,
    )
    val ruleThickness = selectedFace?.ruleThickness
        ?: constructionMathFont.scaleDesignUnits(constructionConstants.radicalRuleThickness, size)
    val extraAscender = selectedFace?.extraAscender
        ?: constructionMathFont.scaleDesignUnits(constructionConstants.radicalExtraAscender, size)
    // XeTeX make_radical selects the delimiter from clean_box height + depth. A leaf native
    // math glyph contributes its exact glyph bbox to that box, while a compound nucleus
    // contributes the already-completed logical box (including an inner radical's reserve).
    // The painted subtree ink union is deliberately not a substitute for clean_box.
    val targetHeight = selectedFace?.targetHeight ?: radicand.height + gapMin + ruleThickness
    val baseRadical = selectedFace?.baseBox ?: measuredRunBox(baseRun, node.commandRange, style, size)
    val baseGlyphHeight = baseRadical.inkBounds.height
    val construction = selectedFace?.construction ?: baseGlyphId?.let {
        selectVerticalConstruction(it, baseRun, targetHeight, size, style, node.commandRange,
            MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue)
    }
    val baseGlyphCoversTarget = construction?.kind == MathConstructionKind.BaseGlyph
    val measuredConstruction = construction?.let {
        measureAndPlaceVerticalConstruction(
            construction = it,
            faceId = constructionFaceId,
            size = size,
            style = style,
            sourceRange = node.commandRange,
            centerComponentsHorizontally = false,
        )
    }
    val placedConstruction = measuredConstruction?.placement
    val constructionMeasurements = measuredConstruction?.components
    val assemblyValidation = construction?.assemblyValidation
        ?: baseGlyphId?.let(constructionMathFont::verticalAssemblyValidation)
    val assemblyTable = baseGlyphId?.let {
        constructionMathFont.verticalConstructions[it]?.assembly
    }
    val achievedAdvance = construction?.let {
        constructionMathFont.scaleDesignUnits(it.advanceMeasurement, size)
    } ?: baseGlyphHeight
    val constructionExcess = (achievedAdvance - targetHeight).coerceAtLeast(0f)
    val actualClearance = gapMin + constructionExcess / 2f
    val rawRadical = if (placedConstruction == null) {
        baseRadical
    } else {
        geometryExtents(
            placedConstruction.width,
            placedConstruction.glyphs,
            emptyList(),
            node.commandRange,
        )
    }
    val radicalGlyphAscent = when (construction?.kind) {
        // GlyphAssembly advance is the nominal stretch/selection extent. Its actual box
        // ascent comes from the union of the same outlines that the renderer paints and can
        // protrude beyond that nominal extent. Selection advance and paint bounds stay
        // separate; the latter anchors the radical's top stroke to the rule top.
        MathConstructionKind.Assembly -> placedConstruction!!.boxAscentPx
        MathConstructionKind.BaseGlyph,
        MathConstructionKind.Variant -> constructionMeasurements!!.single().run.ascent
        null -> baseRun.ascent
    }
    val radicalGlyphDescent = when (construction?.kind) {
        MathConstructionKind.Assembly -> placedConstruction!!.boxDescentPx
        MathConstructionKind.BaseGlyph,
        MathConstructionKind.Variant -> constructionMeasurements!!.single().run.descent
        null -> baseRun.descent
    }
    val radicalGlyphBlockSize = radicalGlyphAscent + radicalGlyphDescent
    val componentBoundsSources = constructionMeasurements?.map { it.run.boundsSource }?.distinct()
    val radicalBoundsSources = componentBoundsSources ?: listOf(baseRun.boundsSource)
    val allRadicalBoundsAreOutline = radicalBoundsSources.isNotEmpty() &&
        radicalBoundsSources.all { it == MathGlyphBoundsSource.Outline }
    val radicalLogicalAdvancePolicy = if (construction?.kind == MathConstructionKind.Assembly) {
        "MathAssemblyOrthogonalAdvanceAllPartRecords"
    } else {
        "MeasuredMathRunLogicalWidthIndependentOfBoundsSource"
    }
    val topStrokeEvidence = if (construction == null) {
        baseMeasurement.evidence as? MathConstructionOutlineEvidence.Available
    } else {
        placedConstruction?.topStrokeEvidence
    }
    val outlineEvidenceFailure = if (construction == null) {
        (baseMeasurement.evidence as? MathConstructionOutlineEvidence.Unavailable)?.reason
    } else {
        placedConstruction?.outlineEvidenceFailure
    }
    val outlineEvidenceAvailable = topStrokeEvidence != null
    val topStroke = topStrokeEvidence?.topStroke
    val constructionLabel = construction?.kind?.toString() ?: "Unavailable"
    val selectionStep = when (construction?.kind) {
        MathConstructionKind.BaseGlyph -> "NormalGlyphHeight"
        MathConstructionKind.Variant -> "MathGlyphVariantRecord"
        MathConstructionKind.Assembly -> "GlyphAssembly"
        null -> "NoCoveringConstruction"
    }
    if (!baseGlyphCoversTarget && construction == null) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingMathConstruction,
            "The radical sign has no MATH construction covering ${targetHeight}px",
            node.commandRange,
        )
    } else if (!construction.reachesTarget) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MathVariantTooShort,
            "The radical MATH construction does not cover the required radicand height",
            node.commandRange,
            DiagnosticSeverity.Warning,
        )
    }
    if (!outlineEvidenceAvailable) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingConstructionOutlineEvidence,
            "The math font adapter cannot provide replayable radical top-stroke outline evidence: " +
                outlineEvidenceFailure,
            node.commandRange,
        )
    }

    // XeTeX make_radical adds half of the selected delimiter's positive nominal excess to
    // the minimum clearance, then shifts the delimiter box by -(clean height + clearance).
    // Outline top-stroke evidence remains a paint-only anchor below.
    val ruleBottomInB = -radicand.ascent - actualClearance
    val ruleTopInB = ruleBottomInB - ruleThickness
    val radicalTopStrokeTopPx = topStroke?.topPx ?: -radicalGlyphAscent
    val radicalTopStrokeBottomPx = topStroke?.bottomPx ?: (-radicalGlyphAscent + ruleThickness)
    val radicalTopStrokeRightPx = topStroke?.rightPx ?: rawRadical.width
    val radicalBaselineInB = ruleTopInB - radicalTopStrokeTopPx
    val radicalInkTopInB = radicalBaselineInB + rawRadical.inkBounds.top
    // Tectonic 0.17.0/XeTeX rewrites the OpenType delimiter box to height=rule and
    // depth=nominalAdvance-rule, shifts it by ruleBottom, and builds overbar as
    // kern(rule), rule(rule), kern(clearance), cleanBox. This is the TeX logical box;
    // painted outline overhang remains solely in MathBox visual bounds.
    val texDelimiterBoxHeight = ruleThickness
    val texDelimiterBoxDepth = (achievedAdvance - ruleThickness).coerceAtLeast(0f)
    val texDelimiterBoxShift = ruleBottomInB
    val texDelimiterAscentInB = (texDelimiterBoxHeight - texDelimiterBoxShift).coerceAtLeast(0f)
    val texDelimiterDescentInB = (texDelimiterBoxDepth + texDelimiterBoxShift).coerceAtLeast(0f)
    val overbarLeadingReserve = ruleThickness
    val overbarAscentInB = radicand.ascent + actualClearance + ruleThickness + overbarLeadingReserve
    val unindexedAscent = max(overbarAscentInB, texDelimiterAscentInB)
    val unindexedDescent = max(radicand.descent, texDelimiterDescentInB).coerceAtLeast(0f)
    val actualGap = -radicand.ascent - ruleBottomInB
    val radicandXInB = rawRadical.width
    val constructionPaintGroup = MathConstructionPaintGroup(
        id = nextConstructionPaintGroupId++,
        kind = MathConstructionPaintKind.Radical,
        shapeKind = when (construction?.kind) {
            MathConstructionKind.Assembly -> MathConstructionShapeKind.Assembly
            MathConstructionKind.Variant -> MathConstructionShapeKind.Variant
            MathConstructionKind.BaseGlyph, null -> MathConstructionShapeKind.BaseGlyph
        },
        sourceRange = node.commandRange,
        outlinePolicy = MathConstructionOutlinePolicy.RequireOutlineUnion,
        faceId = constructionFaceId,
    )
    val ruleInB = MathRulePlacement(
        left = radicalTopStrokeRightPx,
        top = ruleTopInB,
        right = radicandXInB + radicand.width,
        bottom = ruleBottomInB,
        sourceRange = node.commandRange,
        constructionGroupId = constructionPaintGroup.id,
    )
    val unindexedBox = radicalBodyBox(
        sign = rawRadical,
        signBaseline = radicalBaselineInB,
        radicand = radicand,
        bar = ruleInB,
        group = constructionPaintGroup,
        ascent = unindexedAscent,
        descent = unindexedDescent,
        range = node.range,
    )

    // unicode-math's XeTeX root wrapper supplies signed MATH kerns and raises the degree by
    // (height(B) - depth(B)) * RadicalDegreeBottomRaisePercent. Horizontal TeX clamping is
    // independent and remains unchanged.
    val kernBeforeDegree = if (degree == null) 0f else constructionMathFont.scaleDesignUnits(
        constructionConstants.radicalKernBeforeDegree,
        size,
    )
    val kernAfterDegree = if (degree == null) 0f else constructionMathFont.scaleDesignUnits(
        constructionConstants.radicalKernAfterDegree,
        size,
    )
    val degreeHorizontalPlacement = degree?.let {
        resolveRadicalDegreeHorizontalPlacement(
            degreeWidthPx = it.width,
            kernBeforeDegreePx = kernBeforeDegree,
            kernAfterDegreePx = kernAfterDegree,
        )
    }
    val adjustedKernAfterDegree = degreeHorizontalPlacement?.adjustedKernAfterDegreePx ?: 0f
    val degreeX = degreeHorizontalPlacement?.degreeX
    val unindexedX = degreeHorizontalPlacement?.radicalX ?: 0f
    val logicalWidth = unindexedX + unindexedBox.width
    val degreeRaisePercent = constructionConstants.radicalDegreeBottomRaisePercent
    val degreeRaiseReferencePx = if (degree == null) null else unindexedBox.ascent - unindexedBox.descent
    val degreeRaisePx = if (degree == null) {
        null
    } else {
        degreeRaiseReferencePx!! * degreeRaisePercent / 100f
    }
    val degreeBaselineY = if (degree == null) {
        null
    } else {
        -degreeRaisePx!!
    }
    val shiftedRadicalInk = rawRadical.inkBounds.translated(0f, radicalBaselineInB).translated(unindexedX, 0f)
    val shiftedRadicandInk = radicand.inkBounds.translated(radicandXInB, 0f).translated(unindexedX, 0f)
    val coversRadicandBottom =
        shiftedRadicalInk.bottom + GEOMETRY_EPSILON_PX >= shiftedRadicandInk.bottom
    if (!coversRadicandBottom) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MathVariantTooShort,
            "The radical construction does not visually cover the radicand depth",
            node.commandRange,
            DiagnosticSeverity.Warning,
        )
    }
    val box = if (degree == null) {
        unindexedBox
    } else {
        composeChildren(
            width = logicalWidth,
            range = node.range,
            children = listOf(
                LayoutChild(unindexedBox, unindexedX),
                LayoutChild(degree, checkNotNull(degreeX), checkNotNull(degreeBaselineY)),
            ),
        )
    }
    val rule = if (degree == null) unindexedBox.rules.last() else ruleInB.translated(unindexedX, 0f)
    val radicalX = unindexedX
    val radicandX = unindexedX + radicandXInB
    val degreeLogicalBottomY = if (degree == null) null else degreeBaselineY!! + degree.descent
    val degreeInkBottomY = degree?.let { it.inkBounds.bottom + checkNotNull(degreeBaselineY) }

    decisionLog.record("TeXRadicalNoad", node.range, capacity = 10) {
        putDetail("sourceText", node.sourceText)
        putDetail("commandRange", node.commandRange)
        putDetail("degreeRange", node.degreeRange)
        putDetail("radicandRange", node.radicand.range)
        putDetail("atomClass", node.atomClass)
        putDetail("style", style)
        putDetail("radicandStyle", radicandStyle)
        putDetail("degreeStyle", if (degree == null) null else degreeStyle)
        putDetail("scriptBaseKind", ScriptBaseKind.CompoundBox)
        putDetail("italicCorrectionPx", 0f)
    }
    decisionLog.record("OpenTypeRadicalConstruction", node.commandRange, capacity = 54) {
        putDetail("baseGlyphId", baseGlyphId)
        putDetail("constructionFaceId", constructionFaceId)
        putDetail("fontClass", baseRun.glyphs.firstOrNull()?.fontClass)
        putDetail("requestedWeight", baseRun.glyphs.firstOrNull()?.requestedWeight)
        putDetail("resolvedWeight", baseRun.glyphs.firstOrNull()?.resolvedWeight)
        putDetail("fallbackReason", baseRun.glyphs.firstOrNull()?.fallbackReason)
        putDetail("construction", constructionLabel)
        putDetail("componentGlyphIds", construction?.components?.joinToString(",") { it.glyphId.toString() })
        putDetail("componentOffsetsDesignUnits", construction?.components?.joinToString(",") { it.offset.toString() })
        putDetail("connectorOverlapsDesignUnits", construction?.connectorOverlaps)
        putDetail("extenderRepetitions", construction?.extenderRepetitions)
        putDetail("assemblyMinimumConnectorOverlapDesignUnits", assemblyTable?.minimumConnectorOverlap)
        putDetail("assemblySourcePartRecords", assemblyTable?.parts?.joinToString(";") {
            "${it.glyphId}:${it.startConnectorLength}:${it.endConnectorLength}:" +
                "${it.fullAdvance}:${it.extender}"
        })
        putDetail("constructionPolicy", (construction?.constructionPolicy ?: if (assemblyValidation?.valid == false) {
            "MathMLCore5.3.2FailureAfterInvalidAssembly"
        } else null))
        putDetail("assemblyValid", assemblyValidation?.valid)
        putDetail("assemblyInvalidReasons", assemblyValidation?.invalidReasons)
        putDetail("assemblyValidationPolicy", assemblyValidation?.validationPolicy)
        putDetail("assemblySpecificationDivergence", assemblyValidation?.specificationDivergence)
        putDetail("assemblyCheckedConnectionCount", assemblyValidation?.checkedConnectionCount)
        putDetail("uniformConnectorOverlapDesignUnits", construction?.uniformConnectorOverlap)
        putDetail("assemblyNaturalAdvanceDesignUnits", construction?.assemblyNaturalAdvance)
        putDetail("assemblyStretchCapacityDesignUnits", construction?.assemblyStretchCapacity)
        putDetail("assemblyAppliedStretchDesignUnits", construction?.assemblyAppliedStretch)
        putDetail("assemblyGlyphExtentsDesignUnits", construction?.assemblyGlyphExtents)
        putDetail("assemblyMaximumConnectorOverlapsDesignUnits", construction?.assemblyMaximumConnectorOverlaps)
        putDetail("assemblyMinimumConnectorOverlapsDesignUnits", construction?.assemblyMinimumConnectorOverlaps)
        putDetail("orthogonalAdvancePx", construction?.orthogonalAdvancePx)
        putDetail("selectionStep", selectionStep)
        putDetail("selectionPolicy", "MathMLCore5.3.2NormalGlyphFirst")
        putDetail("targetMetric", "TeXCleanBoxHeightPlusGapAndRule")
        putDetail("cleanBoxPolicy", "XeTeXMakeRadicalCleanBoxCrampedStyle")
        putDetail("cleanRadicandAscentPx", radicand.ascent)
        putDetail("cleanRadicandDescentPx", radicand.descent)
        putDetail("cleanRadicandHeightPx", radicand.height)
        putDetail("radicandInkHeightPx", radicand.inkBounds.height)
        putDetail("radicandLogicalHeightPx", radicand.height)
        putDetail("baseGlyphHeightPx", baseGlyphHeight)
        putDetail("baseGlyphBoundsSource", baseRun.boundsSource)
        putDetail("componentBoundsSources", componentBoundsSources)
        putDetail("baseOutlineEvidence", baseMeasurement.evidence.evidenceLabel())
        putDetail("componentOutlineEvidences", constructionMeasurements?.map { it.evidence.evidenceLabel() })
        putDetail("baseGlyphCoversTarget", baseGlyphCoversTarget)
        putDetail("targetHeightPx", targetHeight)
        putDetail("achievedAdvancePx", achievedAdvance)
        putDetail("reachesTarget", (achievedAdvance + GEOMETRY_EPSILON_PX >= targetHeight))
        putDetail("constructionBoxAscentPx", placedConstruction?.boxAscentPx)
        putDetail("constructionBoxDescentPx", placedConstruction?.boxDescentPx)
        putDetail("constructionBoxHeightPx", placedConstruction?.let { it.boxAscentPx + it.boxDescentPx })
        putDetail("constructionExtentPolicy", if (construction?.kind == MathConstructionKind.Assembly) {
            if (allRadicalBoundsAreOutline) {
                "NominalAdvanceForSelectionActualPlacedOutlineBoundsForBox"
            } else {
                "NominalAdvanceForSelectionReportedBoundsFallbackForBox"
            }
        } else {
            if (allRadicalBoundsAreOutline) "ShapedOutlineBounds" else "ShapedReportedBoundsFallback"
        })
        putDetail("componentBottomOriginsPx", placedConstruction?.componentBottomOriginsPx?.joinToString(","))
        putDetail("componentBaselineOriginsPx", placedConstruction?.componentBaselineOriginsPx?.joinToString(","))
        putDetail("componentHorizontalOriginsPx", placedConstruction?.componentHorizontalOriginsPx?.joinToString(","))
        putDetail("placementOrigin", (placedConstruction?.placementOrigin ?: "normal-glyph-baseline"))
        putDetail("placementPolicy", (placedConstruction?.placementPolicy ?: "NormalGlyphShaping"))
    }
    decisionLog.record("OpenTypeMathRadical", node.range, capacity = 85) {
        putDetail("style", style)
        putDetail("radicandStyle", radicandStyle)
        putDetail("degreeStyle", if (degree == null) null else degreeStyle)
        putDetail("unindexedBoxPolicy", "XeTeXMakeRadicalCleanBoxNominalDelimiterAndOverbar")
        putDetail("degreePlacementPolicy", if (degree == null) {
            null
        } else {
            "UnicodeMathXeTeXRootHeightMinusDepthRaise"
        })
        putDetail("degreePlacementSpecificationDivergence", if (degree == null) {
            null
        } else {
            "unicode-math-xetex-r@@t;NotLuaTeXOrMathMLBlockSizeMapping"
        })
        putDetail("radicalVerticalGapPx", gapMin)
        putDetail("minimumRadicalGapPx", gapMin)
        putDetail("constructionExcessPx", constructionExcess)
        putDetail("constructionExcessMetric", "SelectedOpenTypeConstructionAdvanceMinusStretchTarget")
        putDetail("clearancePolicy", "MinimumGapPlusHalfPositiveConstructionExcess")
        putDetail(
            "clearanceSpecificationDivergence",
            "TeXMakeRadicalClearanceWithOpenTypeConstructionAdvance;NotMathMLCore3.3.3.2Clearance",
        )
        putDetail("actualRadicalGapPx", actualGap)
        putDetail("radicalRuleThicknessPx", ruleThickness)
        putDetail("radicalExtraAscenderPx", extraAscender)
        putDetail("radicalExtraAscenderUsed", false)
        putDetail("overbarLeadingReservePx", overbarLeadingReserve)
        putDetail("overbarLeadingReservePolicy", "XeTeXOverbarLeadingRuleThickness")
        putDetail(
            "overbarLeadingReserveSpecificationDivergence",
            "Tectonic0.17.0DoesNotConsumeOpenTypeMATH.RadicalExtraAscender",
        )
        putDetail("radicalKernBeforeDegreePx", kernBeforeDegree)
        putDetail("radicalKernAfterDegreePx", kernAfterDegree)
        putDetail("usedRadicalKernBeforeDegreePx", degreeHorizontalPlacement?.rawKernBeforeDegreePx)
        putDetail("radicalDegreeAfterKernClampLowerBoundPx", degreeHorizontalPlacement?.afterKernClampLowerBoundPx)
        putDetail("adjustedRadicalKernAfterDegreePx", adjustedKernAfterDegree)
        putDetail("degreeHorizontalPlacementPolicy", if (degree == null) {
            null
        } else {
            "TeXMakeRadicalSignedBeforeAndWidthPlusBeforeAfterClamp"
        })
        putDetail("radicalDegreeBottomRaisePercent", degreeRaisePercent)
        putDetail("degreeRaiseReferencePx", degreeRaiseReferencePx)
        putDetail("degreeRaiseReferenceAscentPx", if (degree == null) null else unindexedBox.ascent)
        putDetail("degreeRaiseReferenceDescentPx", if (degree == null) null else unindexedBox.descent)
        putDetail("degreeRaiseReferenceMetric", if (degree == null) {
            null
        } else {
            "UnindexedRadicalBoxHeightMinusDepth"
        })
        putDetail("degreeRaiseReferencePolicy", if (degree == null) {
            null
        } else {
            "unicode-math-xetex-r@@t-times-OpenTypeMATH.RadicalDegreeBottomRaisePercent"
        })
        putDetail("radicalGlyphAscentPx", radicalGlyphAscent)
        putDetail("radicalGlyphDescentPx", radicalGlyphDescent)
        putDetail("radicalGlyphBlockSizePx", radicalGlyphBlockSize)
        putDetail("radicalGlyphBoxMetricSource", if (construction?.kind == MathConstructionKind.Assembly) {
            if (allRadicalBoundsAreOutline) "PlacedAssemblyOutlineBounds" else "PlacedAssemblyReportedBoundsFallback"
        } else {
            if (allRadicalBoundsAreOutline) {
                "ShapedConstructionOutlineBounds"
            } else {
                "ShapedConstructionReportedBoundsFallback"
            }
        })
        putDetail("radicalGlyphBoundsSources", radicalBoundsSources)
        putDetail("radicalBoxAdvancePx", rawRadical.width)
        putDetail("radicalLogicalAdvancePolicy", radicalLogicalAdvancePolicy)
        putDetail("radicalPaintOriginY", radicalBaselineInB)
        putDetail("radicalTopStrokeEvidence", (topStrokeEvidence?.evidenceLabel()
            ?: "Unavailable($outlineEvidenceFailure)"))
        putDetail("radicalTopStrokeEvidenceSource", topStrokeEvidence?.source)
        putDetail("radicalTopStrokeEvidenceFailure", outlineEvidenceFailure)
        putDetail("radicalTopStrokeTopPx", radicalTopStrokeTopPx)
        putDetail("radicalTopStrokeBottomPx", radicalTopStrokeBottomPx)
        putDetail("radicalTopStrokeRightPx", radicalTopStrokeRightPx)
        putDetail("overbarAnchorPolicy", if (outlineEvidenceAvailable) {
            "FontAdapterTopStrokeTopAndRight"
        } else if (allRadicalBoundsAreOutline) {
            "SelectedConstructionOutlineBoundsAndLogicalAdvanceFallback"
        } else {
            "ReportedBoundsAndLogicalAdvanceFallback"
        })
        putDetail("overbarThicknessSource", "OpenTypeMATH.RadicalRuleThickness")
        putDetail("overbarLeftPolicy", if (outlineEvidenceAvailable) {
            "FontAdapterTopStrokeRight"
        } else {
            "RadicalBoxAdvanceFallback"
        })
        putDetail("targetHeightPx", targetHeight)
        putDetail("achievedAdvancePx", achievedAdvance)
        putDetail("texDelimiterBoxHeightPx", texDelimiterBoxHeight)
        putDetail("texDelimiterBoxDepthPx", texDelimiterBoxDepth)
        putDetail("texDelimiterBoxShiftPx", texDelimiterBoxShift)
        putDetail("texDelimiterContributedAscentPx", texDelimiterAscentInB)
        putDetail("texDelimiterContributedDescentPx", texDelimiterDescentInB)
        putDetail("radicandAscentPx", radicand.ascent)
        putDetail("radicandDescentPx", radicand.descent)
        putDetail("unindexedAscentPx", unindexedBox.ascent)
        putDetail("unindexedDescentPx", unindexedBox.descent)
        putDetail("unindexedBlockSizePx", unindexedBox.height)
        putDetail("unindexedX", unindexedX)
        putDetail("degreeWidthPx", degree?.width)
        putDetail("degreeAscentPx", degree?.ascent)
        putDetail("degreeDescentPx", degree?.descent)
        putDetail("degreeRaisePx", degreeRaisePx)
        putDetail("degreeBaselineY", degreeBaselineY)
        putDetail("degreeLogicalBottomY", degreeLogicalBottomY)
        putDetail("degreeInkBottomY", degreeInkBottomY)
        putDetail("degreeX", degreeX)
        putDetail("radicalX", radicalX)
        putDetail("radicandX", radicandX)
        putDetail("radicandWidthPx", radicand.width)
        putDetail("radicalInkTopPx", shiftedRadicalInk.top)
        putDetail("radicalInkBottomPx", shiftedRadicalInk.bottom)
        putDetail("radicandInkTopPx", shiftedRadicandInk.top)
        putDetail("radicandInkBottomPx", shiftedRadicandInk.bottom)
        putDetail("coversRadicandBottom", coversRadicandBottom)
        putDetail("ruleLeft", rule.left)
        putDetail("ruleTop", rule.top)
        putDetail("ruleRight", rule.right)
        putDetail("ruleBottom", rule.bottom)
        putDetail("logicalWidthPx", logicalWidth)
        putDetail("visualLeftPx", box.visualLeft)
        putDetail("visualRightPx", box.visualRight)
        putDetail("reservedTopPx", -unindexedBox.ascent)
    }
    return LaidNode(
        node = node,
        box = box,
        atomClass = MathAtomClass.Ordinary,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

/** Complete TeX's unindexed box B once. Only the radical sign and bar share the new paint group. */
private fun MathLayoutPass.radicalBodyBox(
    sign: MathBox,
    signBaseline: Float,
    radicand: MathBox,
    bar: MathRulePlacement,
    group: MathConstructionPaintGroup,
    ascent: Float,
    descent: Float,
    range: SourceRange,
): MathBox {
    // B is already in the formula coordinate system for an ordinary root. Apply the
    // origin to the sign and bar here so a zero offset also normalizes signed zero.
    val radicandX = sign.width + 0f
    val signY = signBaseline + 0f
    val glyphs = ArrayList<MathGlyphPlacement>(sign.glyphs.size + radicand.glyphs.size)
    sign.glyphs.mapTo(glyphs) { it.translated(0f, signY, group.id) }
    radicand.glyphs.mapTo(glyphs) { it.translated(radicandX, 0f) }
    val rules = ArrayList<MathRulePlacement>(radicand.rules.size + 1)
    radicand.rules.mapTo(rules) { it.translated(radicandX, 0f) }
    rules.add(bar.translated(0f, 0f))
    val painted = geometryExtents(
        width = radicandX + radicand.width,
        glyphs = glyphs,
        rules = rules,
        range = range,
        constructionPaintGroups = listOf(group) + radicand.constructionPaintGroups,
        hostTextRuns = radicand.hostTextRuns.map { it.translated(radicandX, 0f) },
    )
    return painted.copy(
        ascent = ascent,
        descent = descent,
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent = ascent,
            descent = descent,
            policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
            evidence = buildSet {
                addAll(painted.texCleanBoxMetrics.evidence)
                add(MathTeXCleanBoxEvidence.CompletedChildBox)
            },
        ),
    )
}
