package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathGlyphBoundsSource
import org.tiqian.math.font.MathOperatorGlyphRequest
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.opentype.MathConstructionKind
import org.tiqian.math.font.opentype.MathVerticalAssemblyPolicy
import org.tiqian.math.font.opentype.MathVerticalConstruction
import org.tiqian.math.layout.MathLayoutPass.LaidNode
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride
import kotlin.math.max

internal fun MathLayoutPass.layoutOperatorName(
    node: MathOperatorName,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    if (node.origin == MathOperatorNameOrigin.OperatorNameCommand) {
        val textBox = layoutTextSegments(node.nameSegments.orEmpty(), style, node.range)
        decisionLog.record("TeXDeclaredOperatorName", node.range, capacity = 7) {
            putDetail("name", node.name)
            putDetail("origin", node.origin)
            putDetail("nameRange", node.nameRange)
            putDetail("atomClass", MathAtomClass.Operator)
            putDetail("limitsPolicy", node.limitsPolicy)
            putDetail("limitsPolicyExplicit", node.hasExplicitLimitsPolicy)
            putDetail("shaping", "SingleUprightTextRunPerSourceSegment")
        }
        return LaidNode(
            node = node,
            box = textBox,
            atomClass = MathAtomClass.Operator,
            italicCorrectionPx = 0f,
            style = style,
            scriptBaseKind = ScriptBaseKind.CompoundBox,
        )
    }
    val box = layoutBuiltInOperatorWord(node.name, node.commandRange, style, alphabetOverride)
    decisionLog.record("TeXMathOperatorName", node.range, capacity = 6) {
        putDetail("name", node.name)
        putDetail("limitsPolicy", node.limitsPolicy)
        putDetail("limitsPolicyExplicit", node.hasExplicitLimitsPolicy)
        putDetail("commandRange", node.commandRange)
        putDetail("modifierRange", node.limitsModifierRange)
        putDetail("atomClass", MathAtomClass.Operator)
    }
    return LaidNode(
        node = node,
        box = box.copy(range = node.range),
        atomClass = MathAtomClass.Operator,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

/** Upright operators-family word whose generated glyphs all retain the originating command range. */
private fun MathLayoutPass.layoutBuiltInOperatorWord(
    name: String,
    commandRange: SourceRange,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): MathBox {
    val letters = name.map { ch ->
        MathSymbol(
            sourceText = ch.toString(),
            identity = MathSymbolIdentity.LatinLetter(ch),
            atomClass = MathAtomClass.Ordinary,
            family = MathFamily.Operators,
            familyBinding = MathFamilyBinding.Fixed,
            alphabet = MathAlphabet.Roman,
            range = commandRange,
        )
    }
    return layoutList(MathList(letters, commandRange), style, alphabetOverride).laid.box
}

internal fun MathLayoutPass.layoutOperatorNoad(
    node: MathOperatorNoad,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val nucleus = layoutNode(node.nucleus, style, alphabetOverride).completedTeXMathField()
    decisionLog.record("TeXMathOperatorNoad", node.range, capacity = 8) {
        putDetail("commandRange", node.commandRange)
        putDetail("nucleusRange", node.nucleus.range)
        putDetail("limitsPolicy", node.limitsPolicy)
        putDetail("limitsPolicyExplicit", node.hasExplicitLimitsPolicy)
        putDetail("modifierRange", node.limitsModifierRange)
        putDetail("atomClass", MathAtomClass.Operator)
        putDetail("nucleusPolicy", "XeTeXCleanBoxSubMlistCurrentStyle")
        putDetail("italicCorrectionPx", 0f)
    }
    return LaidNode(
        node = node,
        box = nucleus.box.copy(range = node.range),
        atomClass = MathAtomClass.Operator,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

internal fun MathLayoutPass.layoutModulo(
    node: MathModulo,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val size = fontSize(style)
    val mu = size / 18f
    val tight = style.level == MathStyleLevel.Script || style.level == MathStyleLevel.ScriptScript
    val name = layoutBuiltInOperatorWord("mod", node.commandRange, style, alphabetOverride).completedTeXBox()

    fun delimiter(symbol: MathNamedSymbol): MathBox {
        val synthetic = MathSymbol(
            sourceText = when (symbol) {
                MathNamedSymbol.LeftParenthesis -> "("
                MathNamedSymbol.RightParenthesis -> ")"
                else -> error("unexpected modulo delimiter $symbol")
            },
            identity = MathSymbolIdentity.Named(symbol),
            atomClass = if (symbol == MathNamedSymbol.LeftParenthesis) MathAtomClass.Opening else MathAtomClass.Closing,
            family = MathFamily.Operators,
            familyBinding = MathFamilyBinding.Fixed,
            range = node.commandRange,
        )
        return layoutSymbol(synthetic, style, alphabetOverride).box.completedTeXBox()
    }

    val leadingMu: Float
    val trailingMu: Float
    val children = mutableListOf<Pair<MathBox, Float>>()
    var x = 0f
    when (node.kind) {
        MathModuloKind.Binary -> {
            // plain/amsmath cancel the surrounding medmuskip in non-tight styles and leave
            // exactly 5mu on each side. The list kernel still owns Bin classification/breaking.
            leadingMu = if (tight) 5f else 1f
            trailingMu = if (tight) 5f else 1f
            children += name to x
            x += name.width + trailingMu * mu
        }
        MathModuloKind.Plain -> {
            leadingMu = if (style.level == MathStyleLevel.Display) 18f else 12f
            trailingMu = 6f
            children += name to x
            x += name.width + trailingMu * mu
        }
        MathModuloKind.Parenthesized -> {
            leadingMu = if (style.level == MathStyleLevel.Display) 18f else 8f
            trailingMu = 0f
            val left = delimiter(MathNamedSymbol.LeftParenthesis)
            val right = delimiter(MathNamedSymbol.RightParenthesis)
            val argument = layoutNode(checkNotNull(node.argument), style, alphabetOverride)
                .completedTeXMathField().box
            children += left to x
            x += left.width
            children += name to x
            x += name.width + 6f * mu
            children += argument to x
            x += argument.width
            children += right to x
            x += right.width
        }
    }
    val glyphs = mutableListOf<MathGlyphPlacement>()
    val rules = mutableListOf<MathRulePlacement>()
    val hostTextRuns = mutableListOf<MathHostTextPlacement>()
    for ((child, offset) in children) {
        child.glyphs.mapTo(glyphs) { it.translated(offset, 0f) }
        child.rules.mapTo(rules) { it.translated(offset, 0f) }
        child.hostTextRuns.mapTo(hostTextRuns) { it.translated(offset, 0f) }
    }
    val box = geometryExtentsPreservingLogicalChildren(
        width = x,
        glyphs = glyphs,
        rules = rules,
        range = node.range,
        children = children,
        hostTextRuns = hostTextRuns,
        boxOf = { it.first },
        baselineOf = { 0f },
    )
    decisionLog.record("AmsmathModulo", node.range, capacity = 12) {
        putDetail("kind", node.kind)
        putDetail("style", style)
        putDetail("tightSpacingTable", tight)
        putDetail("muPx", mu)
        putDetail("leadingMu", leadingMu)
        putDetail("trailingMu", trailingMu)
        putDetail("nameFamily", MathFamily.Operators)
        putDetail("nameAlphabet", MathAlphabet.Roman)
        putDetail("nameFaceIds", name.glyphs.joinToString(",") { it.faceId.toString() })
        putDetail("argumentRange", node.argument?.range)
        putDetail("atomClass", node.atomClass)
        putDetail("spacingPolicy", when (node.kind) {
            MathModuloKind.Binary -> "PlainTeXBmodFiveMuAfterMedmuskipCancellation"
            MathModuloKind.Plain -> "AmsmathModDisplay18MuText12MuThenSixMu"
            MathModuloKind.Parenthesized -> "AmsmathPmodDisplay18MuText8MuThenSixMuInsideParentheses"
        })
    }
    return LaidNode(
        node = node,
        box = box,
        atomClass = node.atomClass,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
        horizontalKernPx = leadingMu * mu,
    )
}

internal fun MathLayoutPass.layoutBraceNoad(
    node: MathBraceNoad,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val identity = if (node.kind == MathBraceKind.Over) {
        MathAccentIdentity.OverBrace
    } else {
        MathAccentIdentity.UnderBrace
    }
    val accent = layoutAccent(
        MathAccent(
            identity = identity,
            commandRange = node.commandRange,
            base = node.base,
            range = node.range,
        ),
        style,
        alphabetOverride,
    )
    decisionLog.record("TeXBraceOperatorNoad", node.range, capacity = 9) {
        putDetail("kind", node.kind)
        putDetail("commandRange", node.commandRange)
        putDetail("baseRange", node.base.range)
        putDetail("limitsPolicy", node.limitsPolicy)
        putDetail("limitsPolicyExplicit", node.hasExplicitLimitsPolicy)
        putDetail("modifierRange", node.limitsModifierRange)
        putDetail("accentIdentity", identity)
        putDetail("atomClass", MathAtomClass.Operator)
        putDetail("constructionPolicy", "XeTeXGrowingTopOrBottomMathAccentWrappedInLimitsOpNoad")
    }
    return accent.copy(
        node = node,
        box = accent.box.copy(range = node.range),
        atomClass = MathAtomClass.Operator,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

internal fun MathLayoutPass.layoutOperator(
    node: MathOperator,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride? = null,
): LaidNode {
    alphabetOverride?.version?.let { version ->
        diagnostics += MathDiagnostic(
            DiagnosticCode.UnsupportedMathAlphabet,
            "The selected formula-wide math face has no $version LargeSymbols math version for ${node.identity.debugName}",
            node.commandRange,
        )
        decisionLog.record("TeXMathVersionCapability", node.commandRange, capacity = 4) {
            putDetail("version", version)
            putDetail("identity", node.identity.debugName)
            putDetail("family", MathFamily.LargeSymbols)
            putDetail("capability", "UnsupportedNoFormulaWideBoldLargeSymbolsFace")
        }
    }
    val size = fontSize(style)
    val resolved = glyphSource.resolveOperator(
        MathOperatorGlyphRequest(
            identity = node.identity,
            style = style,
            sourceRange = node.commandRange,
            resourceLimits = limitsForNextConstruction(),
        ),
        size,
    )
    val operatorFaceId = resolved.run.glyphs.firstOrNull()?.faceId ?: glyphSource.faceId
    val operatorMathFont = mathFontForFace(operatorFaceId)
    if (resolved.run.missingGlyph) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingGlyph,
            "The selected formula-wide math face has no LargeSymbols glyph for ${node.identity.debugName}",
            node.commandRange,
        )
    }

    // Keep the shaped run's paint bounds. Only native outline geometry participates in make_op.
    val normalGeometryRun = operatorOutlineRun(resolved.run, size, style, node.commandRange)
    val display = style.level == MathStyleLevel.Display && node.identity.growsInDisplayStyle
    val normalGlyphExtent = normalGeometryRun.glyphs.maxOfOrNull { it.inkBounds.height } ?: 0f
    // XeTeX make_op uses the larger of DisplayOperatorMinHeight and 5/4 of the
    // normal native glyph's exact height+depth as the variant-selection target.
    val displayOperatorMinHeight = if (display) {
        operatorMathFont.scaleDesignUnits(operatorMathFont.constants.displayOperatorMinHeight, size)
    } else {
        0f
    }
    val normalGlyphFiveQuarters = if (display) normalGlyphExtent * 5f / 4f else 0f
    val targetHeight = max(displayOperatorMinHeight, normalGlyphFiveQuarters)
    val construction = if (display) {
        resolved.constructionBaseGlyphId?.let {
            selectVerticalConstruction(
                baseGlyphId = it,
                normalRun = normalGeometryRun,
                targetHeight = targetHeight,
                size = size,
                style = style,
                range = node.commandRange,
                assemblyPolicy = MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
            )
        }
    } else {
        null
    }
    val assemblyValidation = construction?.assemblyValidation
        ?: resolved.constructionBaseGlyphId?.let(operatorMathFont::verticalAssemblyValidation)
    val placed = construction?.let { operatorConstructionRun(it, node, style, size, operatorFaceId) }
    val raw = placed?.run ?: resolved.run.verticalGlyphs(node.commandRange, style, size)
    val axisY = -operatorMathFont.scaleDesignUnits(operatorMathFont.constants.axisHeight, size)
    val inkCenterBefore = (raw.boxTop + raw.boxBottom) / 2f
    // Use signed glyph bounds: MathBox extents include the baseline even for a glyph wholly
    // above it. Construction placements already carry outline bounds and their part offsets.
    val geometryTop = if (construction != null) {
        raw.inkTop
    } else {
        normalGeometryRun.glyphs.minOfOrNull { it.inkBounds.top + it.baselineOffsetPx } ?: 0f
    }
    val geometryBottom = if (construction != null) {
        raw.inkBottom
    } else {
        normalGeometryRun.glyphs.maxOfOrNull { it.inkBounds.bottom + it.baselineOffsetPx } ?: 0f
    }
    val hasOutlineGeometry = placed?.hasOutlineBounds
        ?: (normalGeometryRun.boundsSource == MathGlyphBoundsSource.Outline)
    // Backends without outlines retain their existing box-based fallback.
    val outlineCenterBefore = if (hasOutlineGeometry) (geometryTop + geometryBottom) / 2f else inkCenterBefore
    val centerShift = axisY - outlineCenterBefore
    val box = centeredGlyphBox(raw, centerShift, node.range)
    val achievedAdvance = construction?.let {
        operatorMathFont.scaleDesignUnits(it.advanceMeasurement, size)
    } ?: if (hasOutlineGeometry) geometryBottom - geometryTop else raw.boxHeight
    // XeTeX exhausts the variant ladder and keeps the last available glyph when the
    // suggested target is not reached. Unlike radicals and delimiters, this is a complete
    // operator selection, not a missing rendering capability.
    val suggestedTargetReached = !display || achievedAdvance + GEOMETRY_EPSILON_PX >= targetHeight
    val exhaustedVariantLadder = display && !suggestedTargetReached

    val finalGlyphId = when (construction?.kind) {
        MathConstructionKind.BaseGlyph,
        MathConstructionKind.Variant ->
            construction.components.singleOrNull()?.glyphId
        MathConstructionKind.Assembly -> null
        null -> resolved.run.glyphs.lastOrNull()?.glyphId
    }
    val italicCorrectionSource = if (
        construction?.kind == MathConstructionKind.Assembly
    ) {
        "GlyphAssembly"
    } else if (finalGlyphId in operatorMathFont.italicCorrectionDeviceAdjustments) {
        "XeTeXHarfBuzzZeroPpemMathItalicsCorrection"
    } else {
        "MathItalicsCorrectionInfo"
    }
    val italicCorrection = construction?.assemblyItalicCorrection?.let {
        operatorMathFont.scaleDesignUnits(it, size)
    } ?: finalGlyphId?.let {
        operatorMathFont.italicCorrection(it, size)
    } ?: 0f
    decisionLog.record("TeXOperatorNoad", node.range, capacity = 43) {
        putDetail("sourceText", node.sourceText)
        putDetail("commandRange", node.commandRange)
        putDetail("identity", node.identity.debugName)
        putDetail("growsInDisplayStyle", node.identity.growsInDisplayStyle)
        putDetail("atomClass", node.atomClass)
        putDetail("family", node.family)
        putDetail("baseScalar", unicodeLabel(node.identity.baseScalar))
        putDetail("backendScalar", unicodeLabel(resolved.backendScalar))
        putDetail("style", style)
        putDetail("fontSizePx", size)
        putDetail("constructionBaseGlyphId", resolved.constructionBaseGlyphId)
        putDetail("glyphIds", box.glyphs.joinToString(",") { it.glyphId.toString() })
        putDetail("construction", construction?.kind ?: "BaseGlyph")
        putDetail("constructionPolicy", when {
            exhaustedVariantLadder && construction != null ->
                "XeTeXMakeOpLargestAvailableBelowSuggestedTarget"
            exhaustedVariantLadder -> "XeTeXMakeOpNormalGlyphAfterExhaustedVariantLadder"
            else -> construction?.constructionPolicy
        })
        putDetail("assemblyValid", assemblyValidation?.valid)
        putDetail("assemblyInvalidReasons", assemblyValidation?.invalidReasons)
        putDetail("assemblyValidationPolicy", assemblyValidation?.validationPolicy)
        putDetail("assemblySpecificationDivergence", assemblyValidation?.specificationDivergence)
        putDetail("assemblyCheckedConnectionCount", assemblyValidation?.checkedConnectionCount)
        putDetail("displayOperatorMinHeightPx", displayOperatorMinHeight)
        putDetail("normalGlyphExtentPx", normalGlyphExtent)
        putDetail("normalGlyphFiveQuartersPx", normalGlyphFiveQuarters)
        putDetail("variantSelectionTargetPx", targetHeight)
        putDetail("variantSelectionTargetPolicy", "XeTeXMakeOpMaxDisplayOperatorMinHeightAndFiveQuartersNormalGlyph")
        putDetail("achievedAdvancePx", achievedAdvance)
        putDetail("reachesTarget", suggestedTargetReached)
        putDetail("suggestedTargetReached", suggestedTargetReached)
        putDetail("selectionComplete", true)
        putDetail("exhaustedVariantLadder", exhaustedVariantLadder)
        putDetail("axisY", axisY)
        putDetail("inkCenterBefore", inkCenterBefore)
        putDetail("outlineCenterBefore", outlineCenterBefore)
        putDetail("outlineCenterAfter", outlineCenterBefore + centerShift)
        putDetail("normalGlyphBoundsSource", normalGeometryRun.boundsSource)
        putDetail(
            "operatorCenterBoundsSource",
            if (hasOutlineGeometry) MathGlyphBoundsSource.Outline else MathGlyphBoundsSource.FontReported,
        )
        putDetail("centerShiftPx", centerShift)
        putDetail("inkCenterAfter", (box.inkBounds.top + box.inkBounds.bottom) / 2f)
        putDetail("italicCorrectionPx", italicCorrection)
        putDetail("italicCorrectionSource", italicCorrectionSource)
        putDetail(
            "italicCorrectionIgnoredDeviceAdjustment",
            finalGlyphId?.let(operatorMathFont.italicCorrectionDeviceAdjustments::get),
        )
        putDetail("limitsPolicy", node.limitsPolicy)
        putDetail("limitsPolicyExplicit", node.hasExplicitLimitsPolicy)
        putDetail("limitsModifierRange", node.limitsModifierRange)
    }
    return LaidNode(
        node = node,
        box = box,
        atomClass = MathAtomClass.Operator,
        italicCorrectionPx = italicCorrection,
        style = style,
        scriptBaseKind = if (
            (construction?.kind != null && construction.kind != MathConstructionKind.BaseGlyph) ||
            box.glyphs.singleOrNull()?.glyphId in operatorMathFont.extendedShapeGlyphs
        ) {
            ScriptBaseKind.ExtendedShape
        } else {
            ScriptBaseKind.Character
        },
    )
}

/** Refine only geometry, retaining shaping, paint bounds and fallback behavior in the original run. */
private fun MathLayoutPass.operatorOutlineRun(
    run: MeasuredMathRun,
    size: Float,
    style: MathStyle,
    range: SourceRange,
): MeasuredMathRun {
    if (run.glyphs.isEmpty() || run.boundsSource == MathGlyphBoundsSource.Outline) return run
    var boundsSource = MathGlyphBoundsSource.Outline
    val glyphs = run.glyphs.map { glyph ->
        val measured = measureGlyphOutlineForFace(glyph.faceId, glyph.glyphId, size, style, range)
        val outline = measured.glyphs.singleOrNull()
        if (measured.boundsSource == MathGlyphBoundsSource.Outline && outline != null) {
            glyph.copy(inkBounds = outline.inkBounds)
        } else {
            boundsSource = MathGlyphBoundsSource.FontReported
            glyph
        }
    }
    if (boundsSource != MathGlyphBoundsSource.Outline) return run
    return run.copy(
        glyphs = glyphs,
        ascent = glyphs.maxOf { (-(it.inkBounds.top + it.baselineOffsetPx)).coerceAtLeast(0f) },
        descent = glyphs.maxOf { (it.inkBounds.bottom + it.baselineOffsetPx).coerceAtLeast(0f) },
        boundsSource = boundsSource,
    )
}

private fun MathLayoutPass.operatorConstructionRun(
    construction: MathVerticalConstruction,
    node: MathOperator,
    style: MathStyle,
    size: Float,
    faceId: MathFaceId,
): PlacedVerticalConstruction {
    val placed = placeOperatorConstruction(construction, faceId, size, style, node.commandRange)
    decisionLog.record("OpenTypeOperatorConstruction", node.range, capacity = 19) {
        putDetail("kind", construction.kind)
        putDetail("componentGlyphIds", construction.components.joinToString(",") { it.glyphId.toString() })
        putDetail("componentOffsetsDesignUnits", construction.components.joinToString(",") { it.offset.toString() })
        putDetail("advanceMeasurementDesignUnits", construction.advanceMeasurement)
        putDetail("extenderRepetitions", construction.extenderRepetitions)
        putDetail("connectorOverlapsDesignUnits", construction.connectorOverlaps)
        putDetail("assemblyItalicCorrectionDesignUnits", construction.assemblyItalicCorrection)
        putDetail("constructionPolicy", construction.constructionPolicy)
        putDetail("assemblyValid", construction.assemblyValidation?.valid)
        putDetail("assemblyInvalidReasons", construction.assemblyValidation?.invalidReasons)
        putDetail("assemblyValidationPolicy", construction.assemblyValidation?.validationPolicy)
        putDetail("assemblySpecificationDivergence", construction.assemblyValidation?.specificationDivergence)
        putDetail("assemblyCheckedConnectionCount", construction.assemblyValidation?.checkedConnectionCount)
        putDetail("uniformConnectorOverlapDesignUnits", construction.uniformConnectorOverlap)
        putDetail("componentHorizontalOriginsPx", placed.horizontalOrigins())
        putDetail("componentBottomOriginsPx", placed.componentBottomOriginsPx.joinToString(","))
        putDetail("componentBaselineOriginsPx", placed.baselineOrigins())
        putDetail("placementOrigin", placed.placementOrigin)
        putDetail("placementPolicy", placed.placementPolicy)
    }
    return placed
}
