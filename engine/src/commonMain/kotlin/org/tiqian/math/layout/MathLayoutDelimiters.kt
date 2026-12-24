package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathConstructionOutlineCapability
import org.tiqian.math.font.opentype.MathConstructionKind
import org.tiqian.math.font.opentype.MathVerticalAssemblyPolicy
import org.tiqian.math.layout.MathLayoutPass.DelimiterTargetEvidence
import org.tiqian.math.layout.MathLayoutPass.LaidNode
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride

internal fun MathLayoutPass.layoutDelimited(
    node: MathDelimited,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val segments = mutableListOf<MathList>()
    val middles = mutableListOf<MathMiddleDelimiter>()
    var segmentStart = node.body.range.start
    var pending = mutableListOf<MathNode>()
    fun finishSegment(endExclusive: Int) {
        val range = if (pending.isEmpty()) {
            SourceRange(segmentStart, segmentStart)
        } else {
            pending.first().range.cover(pending.last().range)
        }
        segments += MathList(pending.toList(), range)
        pending = mutableListOf()
        segmentStart = endExclusive
    }
    node.body.children.forEach { child ->
        if (child is MathMiddleDelimiter) {
            finishSegment(child.range.start)
            middles += child
            segmentStart = child.range.endExclusive
        } else {
            pending += child
        }
    }
    finishSegment(node.body.range.endExclusive)

    val segmentLayouts = segments.map { segment ->
        layoutList(segment, style, alphabetOverride)
    }
    val segmentTrailingPaintColors = segments.map { segment ->
        segment.children.filterIsInstance<MathColorDeclaration>().lastOrNull()?.color
    }
    val innerCleanAscent = segmentLayouts.maxOfOrNull { it.laid.box.texCleanBoxMetrics.ascent } ?: 0f
    val innerCleanDescent = segmentLayouts.maxOfOrNull { it.laid.box.texCleanBoxMetrics.descent } ?: 0f
    val delimiterSize = fontSize(style)
    val axisHeight = glyphSource.mathFont.scaleDesignUnits(constants.axisHeight, delimiterSize)
    val distanceBelowAxis = innerCleanDescent + axisHeight
    val distanceAboveAxis = innerCleanAscent - axisHeight
    val maxAxisDistance = maxOf(distanceBelowAxis, distanceAboveAxis).coerceAtLeast(0f)
    val factorTarget = maxAxisDistance * delimiterFactor / 500f
    val shortfallTarget = 2f * maxAxisDistance - delimiterShortfallPx
    val target = maxOf(factorTarget, shortfallTarget).coerceAtLeast(0f)
    val targetEvidence = DelimiterTargetEvidence(
        innerCleanAscentPx = innerCleanAscent,
        innerCleanDescentPx = innerCleanDescent,
        axisHeightPx = axisHeight,
        maxAxisDistancePx = maxAxisDistance,
        factor = delimiterFactor,
        shortfallPx = delimiterShortfallPx,
        factorTargetPx = factorTarget,
        shortfallTargetPx = shortfallTarget,
        targetPx = target,
    )

    val left = layoutDelimiter(node.left, style, targetEvidence)
    val middleLayouts = middles.mapIndexed { index, middle ->
        layoutDelimiter(middle.delimiter, style, targetEvidence).let { box ->
            segmentTrailingPaintColors[index]?.let(box::withInheritedPaintColor) ?: box
        }
    }
    val right = layoutDelimiter(node.right, style, targetEvidence).let { box ->
        segmentTrailingPaintColors.lastOrNull()?.let(box::withInheritedPaintColor) ?: box
    }
    val delimiterBoxes = buildList(middleLayouts.size + 2) {
        add(left)
        addAll(middleLayouts)
        add(right)
    }
    val completedAscent = maxOf(
        innerCleanAscent,
        delimiterBoxes.maxOfOrNull { it.ascent } ?: 0f,
    )
    val completedDescent = maxOf(
        innerCleanDescent,
        delimiterBoxes.maxOfOrNull { it.descent } ?: 0f,
    )
    val children = ArrayList<LayoutChild>(delimiterBoxes.size + segmentLayouts.size)
    var x = 0f
    fun append(box: MathBox) {
        children.add(LayoutChild(box, x))
        x += box.width
    }
    append(left)
    segmentLayouts.forEachIndexed { index, segment ->
        append(segment.laid.box)
        middleLayouts.getOrNull(index)?.let(::append)
    }
    append(right)
    val paintedGeometry = children.placeChildren { glyphs, rules, hosts ->
        geometryExtents(
            width = x,
            glyphs = glyphs,
            rules = rules,
            range = node.range,
            constructionPaintGroups = buildList {
                for (child in children) {
                    val groups = child.box.constructionPaintGroups
                    if (groups.isNotEmpty()) addAll(groups)
                }
            },
            hostTextRuns = hosts,
        )
    }
    val box = paintedGeometry.copy(
        ascent = completedAscent,
        descent = completedDescent,
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent = completedAscent,
            descent = completedDescent,
            policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
            evidence = buildSet {
                addAll(paintedGeometry.texCleanBoxMetrics.evidence)
                for (segment in segmentLayouts) addAll(segment.laid.box.texCleanBoxMetrics.evidence)
                for (delimiter in delimiterBoxes) addAll(delimiter.texCleanBoxMetrics.evidence)
                add(MathTeXCleanBoxEvidence.CompletedChildBox)
            },
        ),
    )
    decisionLog.record("TeXContentDrivenDelimitedGroup", node.range, capacity = 22) {
        putDetail("atomClass", MathAtomClass.Inner)
        putDetail("sizePolicy", node.sizePolicy)
        putDetail("innerCleanAscentPx", innerCleanAscent)
        putDetail("innerCleanDescentPx", innerCleanDescent)
        putDetail("axisHeightPx", axisHeight)
        putDetail("maxAxisDistancePx", maxAxisDistance)
        putDetail("delimiterFactor", delimiterFactor)
        putDetail("delimiterShortfallPx", delimiterShortfallPx)
        putDetail("factorTargetPx", factorTarget)
        putDetail("shortfallTargetPx", shortfallTarget)
        putDetail("targetPx", target)
        putDetail("middleCount", middles.size)
        putDetail("groupBreakPolicy", "UnbreakableContentDrivenFencedInnerNoad")
        putDetail("internalBreaksExported", false)
        putDetail("packingPolicy", "TeXLeftMiddleRightNoInternalMathGlue")
        putDetail("delimiterPaintStatePolicy", "XeTeXColorStateCoversFollowingMiddleOrRightDelimiterOnly")
        putDetail("completedBoxPolicy", "XeTeXCompletedDelimiterNoadMaxOfInnerCleanAndDelimiterLogicalExtents")
        putDetail("completedLogicalAscentPx", completedAscent)
        putDetail("completedLogicalDescentPx", completedDescent)
        putDetail("logicalAdvancePx", box.width)
        putDetail("cleanAscentPx", box.texCleanBoxMetrics.ascent)
        putDetail("cleanDescentPx", box.texCleanBoxMetrics.descent)
    }
    return LaidNode(
        node = node,
        box = box,
        atomClass = MathAtomClass.Inner,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

/**
 * Replays amsmath's `\bBigg@`: the request is measured in a fresh textstyle math list,
 * independently of both the surrounding style and surrounding content. Each candidate math
 * face derives the request from its own exact `(` glyph box so fallback never mixes MATH
 * metrics or construction ownership across faces.
 */
internal fun MathLayoutPass.layoutFixedDelimiter(
    node: MathFixedDelimiter,
    entryStyle: MathStyle,
): LaidNode {
    val measurementStyle = MathStyle.Text
    val measurementSize = fontSize(measurementStyle)
    val mathStrutCandidates = constructionBaseCandidates("(", measurementSize, node.range)
    val targetsByFace = mathStrutCandidates.mapNotNull { measurement ->
        val glyph = measurement.run.glyphs.singleOrNull() ?: return@mapNotNull null
        if (measurement.run.missingGlyph) return@mapNotNull null
        val mathFont = mathFontForFace(glyph.faceId)
        val mathStrutAscent = (-glyph.inkBounds.top).coerceAtLeast(0f)
        val mathStrutDescent = glyph.inkBounds.bottom.coerceAtLeast(0f)
        val bigSize = AMSMATH_BIG_SIZE_SCALE * (mathStrutAscent + mathStrutDescent)
        val requestedExtent = node.size.amsmathFactor * bigSize
        val axisHeight = mathFont.scaleDesignUnits(mathFont.constants.axisHeight, measurementSize)
        val vcenterAscent = requestedExtent / 2f + axisHeight
        val vcenterDescent = (requestedExtent / 2f - axisHeight).coerceAtLeast(0f)
        val maxAxisDistance = requestedExtent / 2f
        val factorTarget = requestedExtent * delimiterFactor / 1000f
        val shortfallTarget = requestedExtent - delimiterShortfallPx
        glyph.faceId to DelimiterTargetEvidence(
            innerCleanAscentPx = vcenterAscent,
            innerCleanDescentPx = vcenterDescent,
            axisHeightPx = axisHeight,
            maxAxisDistancePx = maxAxisDistance,
            factor = delimiterFactor,
            shortfallPx = delimiterShortfallPx,
            factorTargetPx = factorTarget,
            shortfallTargetPx = shortfallTarget,
            targetPx = maxOf(factorTarget, shortfallTarget).coerceAtLeast(0f),
            targetPolicy = "AmsmathFixedVCenterThenXeTeXDelimiterFactorShortfall",
            fixedSize = node.size,
            amsmathFactor = node.size.amsmathFactor,
            mathStrutAscentPx = mathStrutAscent,
            mathStrutDescentPx = mathStrutDescent,
            bigSizePx = bigSize,
            requestedExtentPx = requestedExtent,
            vcenterAscentPx = vcenterAscent,
            vcenterDescentPx = vcenterDescent,
        )
    }.toMap()
    val fallbackTarget = targetsByFace[glyphSource.faceId]
        ?: targetsByFace.values.firstOrNull()
        ?: DelimiterTargetEvidence(
            innerCleanAscentPx = 0f,
            innerCleanDescentPx = 0f,
            axisHeightPx = 0f,
            maxAxisDistancePx = 0f,
            factor = delimiterFactor,
            shortfallPx = delimiterShortfallPx,
            factorTargetPx = 0f,
            shortfallTargetPx = 0f,
            targetPx = 0f,
            targetPolicy = "AmsmathFixedVCenterUnavailableMathStrut",
            fixedSize = node.size,
            amsmathFactor = node.size.amsmathFactor,
        )
    if (targetsByFace.isEmpty()) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingGlyph,
            "The selected formula-wide math face has no exact ( glyph for amsmath fixed delimiter sizing",
            node.range,
        )
    }
    val delimiterBox = layoutDelimiter(
        spec = node.delimiter,
        style = measurementStyle,
        target = fallbackTarget,
        decisionName = "TeXFixedSizeDelimiter",
        groupBreakPolicy = "SingleFixedSizeDelimiterAtom",
        invisibleAdvancePx = 0f,
        targetForFace = targetsByFace::get,
        extraDecisionDetails = {
            putDetail("entryStyle", entryStyle)
            putDetail("measurementStyle", measurementStyle)
            putDetail("role", node.role)
            putDetail("atomClass", node.atomClass)
            putDetail("contentDriven", false)
        },
    )
    val selectedFaceId = delimiterBox.glyphs.firstOrNull()?.faceId
    val selectedTarget = selectedFaceId?.let(targetsByFace::get) ?: fallbackTarget
    val completedAscent = maxOf(delimiterBox.ascent, selectedTarget.vcenterAscentPx ?: 0f)
    val completedDescent = maxOf(delimiterBox.descent, selectedTarget.vcenterDescentPx ?: 0f)
    val box = delimiterBox.copy(
        ascent = completedAscent,
        descent = completedDescent,
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent = completedAscent,
            descent = completedDescent,
            policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
            evidence = delimiterBox.texCleanBoxMetrics.evidence + MathTeXCleanBoxEvidence.CompletedChildBox,
        ),
    )
    decisionLog.record("AmsmathFixedDelimiterNoad", node.range, capacity = 21) {
        putDetail("command", node.size.commandStem)
        putDetail("role", node.role)
        putDetail("atomClass", node.atomClass)
        putDetail("entryStyle", entryStyle)
        putDetail("measurementStyle", measurementStyle)
        putDetail("measurementFontSizePx", measurementSize)
        putDetail("constructionFaceId", selectedFaceId)
        putDetail("mathStrutAscentPx", selectedTarget.mathStrutAscentPx)
        putDetail("mathStrutDescentPx", selectedTarget.mathStrutDescentPx)
        putDetail("bigSizeScale", AMSMATH_BIG_SIZE_SCALE)
        putDetail("bigSizePx", selectedTarget.bigSizePx)
        putDetail("amsmathFactor", node.size.amsmathFactor)
        putDetail("requestedExtentPx", selectedTarget.requestedExtentPx)
        putDetail("vcenterAscentPx", selectedTarget.vcenterAscentPx)
        putDetail("vcenterDescentPx", selectedTarget.vcenterDescentPx)
        putDetail("targetPx", selectedTarget.targetPx)
        putDetail("targetPolicy", selectedTarget.targetPolicy)
        putDetail("logicalAdvancePx", box.width)
        putDetail("logicalAscentPx", box.ascent)
        putDetail("logicalDescentPx", box.descent)
        putDetail("contentDriven", false)
    }
    return LaidNode(
        node = node,
        box = box,
        atomClass = node.atomClass,
        italicCorrectionPx = 0f,
        style = entryStyle,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

internal fun MathLayoutPass.layoutDelimiter(
    spec: MathDelimiterSpec,
    style: MathStyle,
    target: DelimiterTargetEvidence,
    decisionName: String = "TeXContentDrivenDelimiter",
    groupBreakPolicy: String = "UnbreakableContentDrivenFencedInnerNoad",
    invisibleAdvancePx: Float = nullDelimiterSpacePx,
    targetForFace: ((MathFaceId) -> DelimiterTargetEvidence?)? = null,
    extraDecisionDetails: (DecisionFields.() -> Unit)? = null,
): MathBox {
    val identity = spec.identity
    if (identity == null || identity == MathDelimiterIdentity.Invisible) {
        val nullSpace = if (identity == MathDelimiterIdentity.Invisible) invisibleAdvancePx else 0f
        decisionLog.record(decisionName, spec.range, capacity = 29) {
            putDelimiterTarget(spec, null, style, fontSize(style), target)
            putDetail("delimitedSubFormulaMinHeightUsed", false)
            putDetail("construction", "None")
            putDetail("glyphIds", "")
            putDetail("componentOffsetsDesignUnits", "")
            putDetail("achievedAdvancePx", 0f)
            putDetail("centerShiftPx", 0f)
            putDetail("logicalAdvancePx", 0f)
            putDetail("nullDelimiterSpacePx", nullSpace)
            putDetail("packedAdvancePx", nullSpace)
            putDetail("capability", if (identity == MathDelimiterIdentity.Invisible) {
                "SupportedInvisibleDelimiter"
            } else {
                "UnsupportedDelimiterRecovery"
            })
            putDetail("fallback", false)
            putDetail("groupBreakPolicy", groupBreakPolicy)
            extraDecisionDetails?.invoke(this)
        }
        return emptyBox(spec.range).copy(width = nullSpace)
    }

    val size = fontSize(style)
    val text = unicodeScalarString(checkNotNull(identity.scalar))
    val selectedDelimiter = selectVerticalCandidate<DelimiterTargetEvidence>(
        text, size, style, spec.range,
        MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
        height = { it.targetPx },
        targetFor = { _, face -> if (targetForFace == null) target else targetForFace(face) },
    )
    val baseMeasurement = selectedDelimiter?.measurement
        ?: glyphSource.shapeOutlineConstructionBase(text, size, spec.range)
    val effectiveTarget = selectedDelimiter?.target
        ?: baseMeasurement.run.glyphs.singleOrNull()?.faceId?.let { targetForFace?.invoke(it) }
        ?: target
    val baseRun = baseMeasurement.run
    val constructionFaceId = baseRun.glyphs.singleOrNull()?.faceId ?: glyphSource.faceId
    val constructionMathFont = mathFontForFace(constructionFaceId)
    val baseGlyphId = baseRun.glyphs.singleOrNull()?.glyphId
    if (baseRun.missingGlyph || baseGlyphId == null) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingGlyph,
            "The selected formula-wide math face has no ${identity.debugName} delimiter glyph",
            spec.delimiterRange,
        )
    }
    val construction = selectedDelimiter?.construction ?: baseGlyphId?.let {
        selectVerticalConstruction(
            baseGlyphId = it,
            normalRun = baseRun,
            targetHeight = effectiveTarget.targetPx,
            size = size,
            style = style,
            range = spec.range,
            assemblyPolicy = MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
        )
    }
    val measuredConstruction = construction?.let {
        measureAndPlaceVerticalConstruction(
            construction = it,
            faceId = constructionFaceId,
            size = size,
            style = style,
            sourceRange = spec.range,
            centerComponentsHorizontally = false,
        )
    }
    val placed = measuredConstruction?.placement
    val baseBox = measuredRunBox(baseRun, spec.range, style, size)
    val rawBox = if (placed == null) {
        baseBox
    } else {
        geometryExtents(placed.width, placed.glyphs, emptyList(), spec.range)
    }
    val achievedAdvance = construction?.let {
        constructionMathFont.scaleDesignUnits(it.advanceMeasurement, size)
    } ?: rawBox.inkBounds.height
    val axisY = -effectiveTarget.axisHeightPx
    val centeringAscent = if (construction?.kind == MathConstructionKind.Assembly) {
        achievedAdvance
    } else {
        (-rawBox.inkBounds.top).coerceAtLeast(0f)
    }
    val centeringDescent = if (construction?.kind == MathConstructionKind.Assembly) {
        0f
    } else {
        rawBox.inkBounds.bottom.coerceAtLeast(0f)
    }
    val centerShift = (centeringAscent - centeringDescent) / 2f - effectiveTarget.axisHeightPx
    val shiftedGlyphs = rawBox.glyphs.map { glyph ->
        glyph.copy(
            baselineY = glyph.baselineY + centerShift,
            inkBounds = glyph.inkBounds.translated(0f, centerShift),
        )
    }
    val outlineMeasurements = measuredConstruction?.components ?: listOf(baseMeasurement)
    val outlineAvailable = outlineMeasurements.isNotEmpty() &&
        outlineMeasurements.all { it.outlineCapability == MathConstructionOutlineCapability.Replayable }
    if (!outlineAvailable && shiftedGlyphs.isNotEmpty()) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingConstructionOutlineEvidence,
            "The math font adapter cannot provide replayable outline evidence for ${identity.debugName}",
            spec.range,
        )
    }
    val paintGroup = shiftedGlyphs.takeIf { it.isNotEmpty() }?.let {
        MathConstructionPaintGroup(
            id = nextConstructionPaintGroupId++,
            kind = MathConstructionPaintKind.Delimiter,
            shapeKind = when (construction?.kind) {
                MathConstructionKind.Assembly -> MathConstructionShapeKind.Assembly
                MathConstructionKind.Variant -> MathConstructionShapeKind.Variant
                MathConstructionKind.BaseGlyph, null -> MathConstructionShapeKind.BaseGlyph
            },
            sourceRange = spec.range,
            outlinePolicy = MathConstructionOutlinePolicy.RequireOutlineUnion,
            faceId = constructionFaceId,
        )
    }
    val groupedGlyphs = shiftedGlyphs.map { glyph ->
        glyph.copy(constructionGroupId = paintGroup?.id)
    }
    val visual = geometryExtents(
        width = rawBox.width,
        glyphs = groupedGlyphs,
        rules = emptyList(),
        range = spec.range,
        constructionPaintGroups = listOfNotNull(paintGroup),
    )
    val logicalAscent = if (construction?.kind == MathConstructionKind.Assembly) {
        (achievedAdvance - centerShift).coerceAtLeast(0f)
    } else {
        visual.ascent
    }
    val logicalDescent = if (construction?.kind == MathConstructionKind.Assembly) {
        centerShift.coerceAtLeast(0f)
    } else {
        visual.descent
    }
    val box = visual.copy(
        ascent = logicalAscent,
        descent = logicalDescent,
        texCleanBoxMetrics = MathTeXCleanBoxMetrics(
            ascent = logicalAscent,
            descent = logicalDescent,
            policy = MathTeXCleanBoxPolicy.CompletedLayoutBox,
            evidence = visual.texCleanBoxMetrics.evidence,
        ),
    )
    val reachesTarget = achievedAdvance + GEOMETRY_EPSILON_PX >= effectiveTarget.targetPx
    if (construction == null && !reachesTarget) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingMathConstruction,
            "${identity.debugName} has no MATH construction covering ${effectiveTarget.targetPx}px",
            spec.range,
        )
    } else if (construction != null && !construction.reachesTarget) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MathVariantTooShort,
            "${identity.debugName} MATH construction does not reach the TeX delimiter target",
            spec.range,
            DiagnosticSeverity.Warning,
        )
    }
    val assemblyValidation = construction?.assemblyValidation
        ?: baseGlyphId?.let(constructionMathFont::verticalAssemblyValidation)
    decisionLog.record(decisionName, spec.range, capacity = 60) {
        putDelimiterTarget(spec, unicodeLabel(checkNotNull(identity.scalar)), style, size, effectiveTarget)
        putDetail("fixedSize", effectiveTarget.fixedSize)
        putDetail("amsmathFactor", effectiveTarget.amsmathFactor)
        putDetail("mathStrutAscentPx", effectiveTarget.mathStrutAscentPx)
        putDetail("mathStrutDescentPx", effectiveTarget.mathStrutDescentPx)
        putDetail("bigSizePx", effectiveTarget.bigSizePx)
        putDetail("requestedExtentPx", effectiveTarget.requestedExtentPx)
        putDetail("vcenterAscentPx", effectiveTarget.vcenterAscentPx)
        putDetail("vcenterDescentPx", effectiveTarget.vcenterDescentPx)
        putDetail("delimitedSubFormulaMinHeightUsed", false)
        putDetail("baseGlyphId", baseGlyphId)
        putDetail("constructionFaceId", constructionFaceId)
        putDetail("fontClass", baseRun.glyphs.firstOrNull()?.fontClass)
        putDetail("requestedWeight", baseRun.glyphs.firstOrNull()?.requestedWeight)
        putDetail("resolvedWeight", baseRun.glyphs.firstOrNull()?.resolvedWeight)
        putDetail("fallbackReason", baseRun.glyphs.firstOrNull()?.fallbackReason)
        putDetail("construction", construction?.kind ?: "NormalGlyphFallback")
        putDetail("constructionPolicy", construction?.constructionPolicy)
        putDetail("glyphIds", groupedGlyphs.joinToString(",") { it.glyphId.toString() })
        putDetail("componentOffsetsDesignUnits", construction?.components?.joinToString(",") { it.offset.toString() })
        putDetail("componentBaselineOriginsPx", placed?.componentBaselineOriginsPx?.joinToString(","))
        putDetail("componentBottomOriginsPx", placed?.componentBottomOriginsPx?.joinToString(","))
        putDetail("componentHorizontalOriginsPx", placed?.componentHorizontalOriginsPx?.joinToString(","))
        putDetail("connectorOverlapsDesignUnits", construction?.connectorOverlaps)
        putDetail("extenderRepetitions", construction?.extenderRepetitions)
        putDetail("achievedAdvancePx", achievedAdvance)
        putDetail("reachesTarget", reachesTarget)
        putDetail("centeringMetric", if (construction?.kind == MathConstructionKind.Assembly) {
            "XeTeXAssemblyNominalAdvance"
        } else {
            "ExactGlyphBoundingBox"
        })
        putDetail("centerShiftPx", centerShift)
        putDetail("logicalAdvancePx", box.width)
        putDetail("logicalAscentPx", box.ascent)
        putDetail("logicalDescentPx", box.descent)
        putDetail("inkTopPx", box.inkBounds.top)
        putDetail("inkBottomPx", box.inkBounds.bottom)
        putDetail("outlineEvidence", outlineMeasurements.joinToString(",") { it.evidence.evidenceLabel() })
        putDetail("outlineCapability", outlineMeasurements.joinToString(",") { it.outlineCapability.toString() })
        putDetail("capability", if (outlineAvailable) "ReplayableOutlineUnion" else "OutlineEvidenceUnavailable")
        putDetail("fallback", construction == null)
        putDetail("assemblyValid", assemblyValidation?.valid)
        putDetail("assemblyInvalidReasons", assemblyValidation?.invalidReasons)
        putDetail("assemblyValidationPolicy", assemblyValidation?.validationPolicy)
        putDetail("assemblySpecificationDivergence", assemblyValidation?.specificationDivergence)
        putDetail("assemblyPolicy", MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue)
        putDetail("groupBreakPolicy", groupBreakPolicy)
        extraDecisionDetails?.invoke(this)
    }
    return box
}

private fun DecisionFields.putDelimiterTarget(
    spec: MathDelimiterSpec,
    scalar: String?,
    style: MathStyle,
    size: Float,
    target: DelimiterTargetEvidence,
) {
    putDetail("sourceSpelling", spec.sourceText)
    putDetail("commandRange", spec.commandRange)
    putDetail("delimiterRange", spec.delimiterRange)
    putDetail("scalar", scalar)
    putDetail("identity", spec.identity?.debugName ?: "unsupported")
    putDetail("side", spec.side)
    putDetail("style", style)
    putDetail("fontSizePx", size)
    putDetail("innerCleanAscentPx", target.innerCleanAscentPx)
    putDetail("innerCleanDescentPx", target.innerCleanDescentPx)
    putDetail("axisHeightPx", target.axisHeightPx)
    putDetail("delimiterFactor", target.factor)
    putDetail("delimiterShortfallPx", target.shortfallPx)
    putDetail("factorTargetPx", target.factorTargetPx)
    putDetail("shortfallTargetPx", target.shortfallTargetPx)
    putDetail("targetPx", target.targetPx)
    putDetail("targetPolicy", target.targetPolicy)
}
