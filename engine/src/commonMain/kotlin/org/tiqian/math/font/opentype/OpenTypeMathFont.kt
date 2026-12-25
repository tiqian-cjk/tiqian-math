package org.tiqian.math.font.opentype

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathResourceLimits
import kotlin.math.abs

data class OpenTypeMathFont(
    val bytes: ByteArray,
    val unitsPerEm: Int,
    val lineMetrics: OpenTypeLineMetrics,
    /** OS/2.sxHeight in design units when the font provides the version-2 metric. */
    val xHeight: Int? = null,
    val constants: OpenTypeMathConstants,
    val italicCorrections: Map<UShort, Int>,
    val italicCorrectionDeviceAdjustments: Map<UShort, MathDeviceAdjustment> = emptyMap(),
    val unsupportedItalicCorrectionVariationAdjustments: Set<UShort> = emptySet(),
    val extendedShapeGlyphs: Set<UShort>,
    val mathKernInfo: Map<UShort, MathGlyphKernInfo>,
    val verticalConstructions: Map<UShort, MathGlyphConstruction>,
    val topAccentAttachments: Map<UShort, Int> = emptyMap(),
    val topAccentAttachmentDeviceAdjustments: Map<UShort, MathDeviceAdjustment> = emptyMap(),
    val unsupportedTopAccentAttachmentVariationAdjustments: Set<UShort> = emptySet(),
    val horizontalConstructions: Map<UShort, MathGlyphConstruction> = emptyMap(),
    /** Unicode scalar to the font's base cmap glyph. */
    val characterGlyphs: Map<Int, UShort> = emptyMap(),
    /** Base glyph to ordered OpenType `ssty` alternates (feature values 1, 2, ...). */
    val scriptStyleAlternates: Map<UShort, List<UShort>> = emptyMap(),
) {
    fun scaleDesignUnits(value: Int, fontSizePx: Float): Float = value * fontSizePx / unitsPerEm

    fun scaleDesignUnits(value: Float, fontSizePx: Float): Float = value * fontSizePx / unitsPerEm

    fun glyphForScalar(scalar: Int, scriptStyleLevel: Int = 0): UShort? {
        val base = characterGlyphs[scalar] ?: return null
        if (scriptStyleLevel <= 0) return base
        val alternates = scriptStyleAlternates[base].orEmpty()
        return alternates.getOrNull(scriptStyleLevel - 1) ?: alternates.lastOrNull() ?: base
    }

    fun italicCorrection(glyphId: UShort, fontSizePx: Float): Float {
        if (glyphId in unsupportedItalicCorrectionVariationAdjustments) {
            throw OpenTypeMathException(
                DiagnosticCode.UnsupportedMathDeviceAdjustment,
                "MathItalicsCorrectionInfo[$glyphId] requires an unsupported VariationIndex adjustment",
            )
        }
        return scaleDesignUnits(italicCorrections[glyphId] ?: 0, fontSizePx)
    }

    fun mathKern(
        glyphId: UShort,
        corner: MathKernCorner,
        correctionHeightPx: Float,
        fontSizePx: Float,
    ): Float {
        val table = mathKernInfo[glyphId]?.table(corner) ?: return 0f
        val heightDesignUnits = correctionHeightPx * unitsPerEm / fontSizePx
        return scaleDesignUnits(table.valueAt(heightDesignUnits), fontSizePx)
    }

    fun topAccentAttachment(
        glyphId: UShort,
        fontSizePx: Float,
        fallbackAdvancePx: Float,
    ): Float {
        if (glyphId in unsupportedTopAccentAttachmentVariationAdjustments) {
            throw OpenTypeMathException(
                DiagnosticCode.UnsupportedMathDeviceAdjustment,
                "MathTopAccentAttachment[$glyphId] requires an unsupported VariationIndex adjustment",
            )
        }
        return topAccentAttachments[glyphId]?.let { scaleDesignUnits(it, fontSizePx) }
            ?: fallbackAdvancePx / 2f
    }

    fun horizontalConstruction(
        request: MathHorizontalConstructionRequest,
        glyphGrowthExtentPx: (UShort) -> Float,
        glyphOrthogonalExtentPx: (UShort) -> Float,
    ): MathVerticalConstruction? {
        val resourceLimits = request.resourceLimits
        val target = resolvedConstructionDesignUnits(
            valuePx = request.targetSizePx,
            fontSizePx = request.fontSizePx,
            resourceLimits = resourceLimits,
            label = "horizontal construction target",
        )
        val normalGlyphAdvance = resolvedConstructionDesignUnits(
            valuePx = request.normalGlyphWidthPx,
            fontSizePx = request.fontSizePx,
            resourceLimits = resourceLimits,
            label = "horizontal normal glyph width",
        )
        val construction = horizontalConstructions[request.baseGlyphId] ?: return null
        val firstAtOrAbove = construction.variants.indexOfFirst { it.advanceMeasurement >= target }
        if (firstAtOrAbove >= 0) {
            // XeTeX make_math_accent keeps the largest variant whose advance does not exceed
            // the clean nucleus width. The first wider variant terminates the search without
            // being selected.
            val candidate = construction.variants[firstAtOrAbove]
            val variant = if (candidate.advanceMeasurement <= target) candidate else {
                construction.variants.getOrNull(firstAtOrAbove - 1)
            }
            if (variant == null || variant.glyphId == request.baseGlyphId) {
                return MathVerticalConstruction(
                    kind = MathConstructionKind.BaseGlyph,
                    components = listOf(MathGlyphComponent(request.baseGlyphId, 0f)),
                    advanceMeasurement = normalGlyphAdvance,
                    reachesTarget = request.normalGlyphWidthPx >= request.targetSizePx,
                    constructionPolicy = "XeTeXMathAccentNormalGlyphBeforeFirstWiderVariant",
                    orthogonalAdvancePx = request.normalGlyphOrthogonalExtentPx,
                )
            }
            return MathVerticalConstruction(
                kind = MathConstructionKind.Variant,
                components = listOf(MathGlyphComponent(variant.glyphId, 0f)),
                advanceMeasurement = variant.advanceMeasurement.toFloat(),
                reachesTarget = variant.advanceMeasurement >= target,
                constructionPolicy = "XeTeXMathAccentLargestVariantNotWiderThanNucleus",
                orthogonalAdvancePx = glyphOrthogonalExtentPx(variant.glyphId),
            )
        }
        val assembly = construction.assembly
        val validation = assembly?.let(::validateAssembly)
        if (assembly != null && validation?.valid == true) {
            return assembleXeTeX(
                assembly = assembly,
                validation = validation,
                target = target,
                fontSizePx = request.fontSizePx,
                glyphVerticalExtentPx = glyphGrowthExtentPx,
                glyphAdvanceWidthPx = glyphOrthogonalExtentPx,
                resourceLimits = resourceLimits,
            ).copy(
                constructionPolicy = "Tectonic0.17.0XeTeXHorizontalAccentAssemblyStretchGlue",
            )
        }
        val last = construction.variants.lastOrNull() ?: return null
        return MathVerticalConstruction(
            kind = MathConstructionKind.Variant,
            components = listOf(MathGlyphComponent(last.glyphId, 0f)),
            advanceMeasurement = last.advanceMeasurement.toFloat(),
            reachesTarget = last.advanceMeasurement >= target,
            assemblyValidation = validation,
            constructionPolicy = if (validation?.valid == false) {
                "XeTeXMathAccentLastVariantAfterInvalidAssembly"
            } else {
                "XeTeXMathAccentLastVariantWithoutAssembly"
            },
            orthogonalAdvancePx = glyphOrthogonalExtentPx(last.glyphId),
        )
    }

    fun verticalConstruction(
        request: MathVerticalConstructionRequest,
        glyphVerticalExtentPx: ((UShort) -> Float)? = null,
        glyphAdvanceWidthPx: (UShort) -> Float,
    ): MathVerticalConstruction? {
        val resourceLimits = request.resourceLimits
        val target = resolvedConstructionDesignUnits(
            valuePx = request.targetSizePx,
            fontSizePx = request.fontSizePx,
            resourceLimits = resourceLimits,
            label = "vertical construction target",
        )
        val normalGlyphAdvance = resolvedConstructionDesignUnits(
            valuePx = request.normalGlyphHeightPx,
            fontSizePx = request.fontSizePx,
            resourceLimits = resourceLimits,
            label = "vertical normal glyph height",
        )
        if (request.normalGlyphHeightPx >= request.targetSizePx) {
            return MathVerticalConstruction(
                kind = MathConstructionKind.BaseGlyph,
                components = listOf(MathGlyphComponent(request.baseGlyphId, 0f)),
                advanceMeasurement = normalGlyphAdvance,
                reachesTarget = true,
                constructionPolicy = "MathMLCore5.3.2NormalGlyph",
                orthogonalAdvancePx = request.normalGlyphAdvanceWidthPx,
            )
        }
        val construction = verticalConstructions[request.baseGlyphId] ?: return null
        construction.variants.firstOrNull { it.advanceMeasurement >= target }?.let { variant ->
            return MathVerticalConstruction(
                MathConstructionKind.Variant,
                listOf(MathGlyphComponent(variant.glyphId, 0f)),
                variant.advanceMeasurement.toFloat(),
                reachesTarget = true,
                constructionPolicy = "MathMLCore5.3.2Variant",
                orthogonalAdvancePx = glyphAdvanceWidthPx(variant.glyphId),
            )
        }
        val assembly = construction.assembly
        val assemblyValidation = assembly?.let(::validateAssembly)
        if (assembly != null && assemblyValidation?.valid == true) {
            return when (request.assemblyPolicy) {
                MathVerticalAssemblyPolicy.MathMLCoreUniformOverlap ->
                    assemble(
                        assembly,
                        assemblyValidation,
                        target,
                        glyphAdvanceWidthPx,
                        resourceLimits,
                    )
                MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue ->
                    assembleXeTeX(
                        assembly = assembly,
                        validation = assemblyValidation,
                        target = target,
                        fontSizePx = request.fontSizePx,
                        glyphVerticalExtentPx = checkNotNull(glyphVerticalExtentPx) {
                            "XeTeX assembly requires exact glyph vertical extents"
                        },
                        glyphAdvanceWidthPx = glyphAdvanceWidthPx,
                        resourceLimits = resourceLimits,
                    )
            }
        }
        val last = construction.variants.lastOrNull() ?: return null
        return MathVerticalConstruction(
            MathConstructionKind.Variant,
            listOf(MathGlyphComponent(last.glyphId, 0f)),
            last.advanceMeasurement.toFloat(),
            reachesTarget = last.advanceMeasurement >= target,
            assemblyValidation = assemblyValidation,
            constructionPolicy = if (assemblyValidation?.valid == false) {
                "MathMLCore5.3.2LastVariantAfterInvalidAssembly"
            } else {
                "MathMLCore5.3.2LastVariant"
            },
            orthogonalAdvancePx = glyphAdvanceWidthPx(last.glyphId),
        )
    }

    /**
     * Checks whether a selection plan exists within the request budget, without materializing
     * assembly parts.
     */
    fun verticalConstructionAvailable(request: MathVerticalConstructionRequest): Boolean {
        val resourceLimits = request.resourceLimits
        val target = resolvedConstructionDesignUnits(
            valuePx = request.targetSizePx,
            fontSizePx = request.fontSizePx,
            resourceLimits = resourceLimits,
            label = "vertical construction target",
        )
        resolvedConstructionDesignUnits(
            valuePx = request.normalGlyphHeightPx,
            fontSizePx = request.fontSizePx,
            resourceLimits = resourceLimits,
            label = "vertical normal glyph height",
        )
        if (request.normalGlyphHeightPx >= request.targetSizePx) return true

        val construction = verticalConstructions[request.baseGlyphId] ?: return false
        if (construction.variants.any { it.advanceMeasurement >= target }) return true

        val assembly = construction.assembly
        val validation = assembly?.let(::validateAssembly)
        if (assembly != null && validation?.valid == true) {
            when (request.assemblyPolicy) {
                MathVerticalAssemblyPolicy.MathMLCoreUniformOverlap ->
                    mathMlExtenderRepetitions(assembly, validation, target, resourceLimits)
                MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue ->
                    xeTeXExtenderRepetitions(assembly, validation, target, resourceLimits)
            }
            return true
        }
        return false
    }

    fun verticalAssemblyValidation(baseGlyphId: UShort): MathGlyphAssemblyValidation? =
        verticalConstructions[baseGlyphId]?.assembly?.let(::validateAssembly)

    /** Iterate the selected records in font order without materializing the expanded part list. */
    private inline fun MathGlyphAssembly.forEachSelectedPart(
        repetitions: Int,
        action: (MathGlyphAssemblyPart, Int) -> Unit,
    ) {
        for (part in parts) {
            val count = if (part.extender) repetitions else 1
            if (count > 0) action(part, count)
        }
    }

    private fun assemble(
        assembly: MathGlyphAssembly,
        validation: MathGlyphAssemblyValidation,
        target: Float,
        glyphAdvanceWidthPx: (UShort) -> Float,
        resourceLimits: MathResourceLimits,
    ): MathVerticalConstruction {
        check(validation.valid)
        val rMin = mathMlExtenderRepetitions(assembly, validation, target, resourceLimits)
        val componentCount = validation.nonExtenderCount + validation.extenderCount * rMin
        check(componentCount > 0)

        // MathML Core 5.3.1 o_max is uniform. A repeated part contributes one
        // connector maximum against itself, regardless of how many times it repeats.
        var zeroOverlapSize = 0
        var previous: MathGlyphAssemblyPart? = null
        var connectorLimit = Int.MAX_VALUE
        assembly.forEachSelectedPart(rMin) { part, count ->
            zeroOverlapSize += part.fullAdvance * count
            previous?.let { lower ->
                connectorLimit = minOf(connectorLimit, lower.endConnectorLength, part.startConnectorLength)
            }
            if (count > 1) {
                connectorLimit = minOf(connectorLimit, part.endConnectorLength, part.startConnectorLength)
            }
            previous = part
        }
        val oMax = if (componentCount == 1) {
            0f
        } else {
            val theoretical = (zeroOverlapSize.toFloat() - target) / (componentCount - 1)
            minOf(theoretical, connectorLimit.toFloat()).coerceAtLeast(assembly.minimumConnectorOverlap.toFloat())
        }
        val overlaps = List(componentCount - 1) { oMax }
        val components = ArrayList<MathGlyphComponent>(componentCount)
        var actualAdvance = 0f
        assembly.forEachSelectedPart(rMin) { part, count ->
            repeat(count) {
                components += MathGlyphComponent(part.glyphId, actualAdvance)
                actualAdvance += if (components.size < componentCount) {
                    part.fullAdvance - oMax
                } else {
                    part.fullAdvance.toFloat()
                }
            }
        }
        return MathVerticalConstruction(
            MathConstructionKind.Assembly,
            components,
            actualAdvance,
            reachesTarget = actualAdvance + ASSEMBLY_REACH_EPSILON_DESIGN_UNITS >= target,
            connectorOverlaps = overlaps,
            extenderRepetitions = rMin,
            assemblyItalicCorrection = assembly.italicCorrection,
            assemblyValidation = validation,
            constructionPolicy = "MathMLCore5.3.1UniformOverlap",
            uniformConnectorOverlap = oMax,
            // MathML Core 5.3.1 defines the vertical assembly's orthogonal width from
            // every part record, including an extender skipped when rMin is zero.
            orthogonalAdvancePx = assembly.parts.maxOf { glyphAdvanceWidthPx(it.glyphId) },
        )
    }

    /**
     * Replays Tectonic 0.17.0/XeTeX `build_opentype_assembly`: extender repetition is selected
     * from OpenType full advances at minimum overlap, then TeX glue starts at each connection's
     * maximum overlap and stretches toward the font minimum. The completed vbox therefore uses
     * exact native-glyph height/depth rather than treating `fullAdvance` as a glyph bbox.
     */
    private fun assembleXeTeX(
        assembly: MathGlyphAssembly,
        validation: MathGlyphAssemblyValidation,
        target: Float,
        fontSizePx: Float,
        glyphVerticalExtentPx: (UShort) -> Float,
        glyphAdvanceWidthPx: (UShort) -> Float,
        resourceLimits: MathResourceLimits,
    ): MathVerticalConstruction {
        check(validation.valid)
        val repetitions = xeTeXExtenderRepetitions(
            assembly = assembly,
            validation = validation,
            target = target,
            resourceLimits = resourceLimits,
        )

        val componentCount = validation.nonExtenderCount + validation.extenderCount * repetitions
        check(componentCount > 0)
        val connectorCount = componentCount - 1
        val glyphExtents = ArrayList<Float>(componentCount)
        val maximumOverlaps = ArrayList<Float>(connectorCount)
        val minimumOverlaps = ArrayList<Float>(connectorCount)
        var previousEndConnector = 0f
        var extentSum = 0f
        var maximumOverlapSum = 0f
        var capacity = 0.0
        assembly.forEachSelectedPart(repetitions) { part, count ->
            // Repetitions of one record use the same glyph at the same size. Keep
            // separate records independent, even if their glyph IDs coincide.
            val extent = resolvedConstructionDesignUnits(
                valuePx = glyphVerticalExtentPx(part.glyphId),
                fontSizePx = fontSizePx,
                resourceLimits = resourceLimits,
                label = "assembly glyph extent",
            )
            // Preserve both Float sums in component order. The stretch differences
            // are computed in Float, then accumulated in Double as in XeTeX replay.
            repeat(count) {
                if (glyphExtents.isNotEmpty()) {
                    val maximum = minOf(part.startConnectorLength.toFloat(), previousEndConnector)
                    val minimum = minOf(maximum, assembly.minimumConnectorOverlap.toFloat())
                    maximumOverlaps += maximum
                    minimumOverlaps += minimum
                    maximumOverlapSum += maximum
                    capacity += (maximum - minimum).toDouble()
                }
                glyphExtents += extent
                extentSum += extent
                previousEndConnector = part.endConnectorLength.toFloat()
            }
        }
        val naturalAdvance = extentSum - maximumOverlapSum
        val stretchCapacity = capacity.toFloat()
        val appliedStretch = (target - naturalAdvance).coerceIn(0f, stretchCapacity)
        val glueRatio = if (stretchCapacity > 0f) appliedStretch / stretchCapacity else 0f
        val actualOverlaps = ArrayList<Float>(connectorCount)
        val components = ArrayList<MathGlyphComponent>(componentCount)
        var offset = 0f
        assembly.forEachSelectedPart(repetitions) { part, count ->
            repeat(count) {
                val index = components.size
                components += MathGlyphComponent(part.glyphId, offset)
                if (index < connectorCount) {
                    val maximum = maximumOverlaps[index]
                    val overlap = maximum - glueRatio * (maximum - minimumOverlaps[index])
                    actualOverlaps += overlap
                    offset += glyphExtents[index] - overlap
                }
            }
        }
        val actualAdvance = naturalAdvance + appliedStretch
        return MathVerticalConstruction(
            kind = MathConstructionKind.Assembly,
            components = components,
            advanceMeasurement = actualAdvance,
            reachesTarget = actualAdvance + ASSEMBLY_REACH_EPSILON_DESIGN_UNITS >= target,
            connectorOverlaps = actualOverlaps,
            extenderRepetitions = repetitions,
            assemblyItalicCorrection = assembly.italicCorrection,
            assemblyValidation = validation,
            constructionPolicy = "Tectonic0.17.0XeTeXBuildOpenTypeAssemblyStretchGlue",
            uniformConnectorOverlap = null,
            orthogonalAdvancePx = assembly.parts.maxOf { glyphAdvanceWidthPx(it.glyphId) },
            assemblyNaturalAdvance = naturalAdvance,
            assemblyStretchCapacity = stretchCapacity,
            assemblyAppliedStretch = appliedStretch,
            assemblyGlyphExtents = glyphExtents,
            assemblyMaximumConnectorOverlaps = maximumOverlaps,
            assemblyMinimumConnectorOverlaps = minimumOverlaps,
        )
    }

    private companion object {
        const val ASSEMBLY_REACH_EPSILON_DESIGN_UNITS = 0.01f
    }

    private fun resolvedConstructionDesignUnits(
        valuePx: Float,
        fontSizePx: Float,
        resourceLimits: MathResourceLimits,
        label: String,
    ): Float {
        if (
            !valuePx.isFinite() || valuePx < 0f ||
            valuePx > resourceLimits.maximumResolvedDimensionPx ||
            !fontSizePx.isFinite() || fontSizePx <= 0f ||
            fontSizePx > resourceLimits.maximumResolvedDimensionPx
        ) {
            throw OpenTypeMathException(
                DiagnosticCode.InvalidResolvedDimension,
                "$label is outside the finite resource dimension range",
            )
        }
        val resolved = valuePx * unitsPerEm / fontSizePx
        val maximumDesignUnits = resourceLimits.maximumResolvedDimensionPx * unitsPerEm
        if (!resolved.isFinite() || abs(resolved) > maximumDesignUnits) {
            throw OpenTypeMathException(
                DiagnosticCode.InvalidResolvedDimension,
                "$label resolved to $resolved design units, exceeding finite limit $maximumDesignUnits",
            )
        }
        return resolved
    }
}

class OpenTypeMathException(
    val diagnosticCode: DiagnosticCode,
    message: String,
    internal val resourceActual: Long? = null,
) : IllegalArgumentException(message)
