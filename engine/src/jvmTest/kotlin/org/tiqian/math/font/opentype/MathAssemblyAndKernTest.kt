package org.tiqian.math.font.opentype

import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathResourceLimits
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MathAssemblyAndKernTest {
    @Test
    fun extenderLimitIsCheckedBeforeAssemblyMaterialization() {
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to construction(withExtender = true)),
        )
        val limits = MathResourceLimits.Default.copy(maximumExtenderCount = 1)

        assertNotNull(font.testVerticalConstruction(220f, resourceLimits = limits))
        val zeroBudgetFailure = assertFailsWith<OpenTypeMathException> {
            font.testVerticalConstruction(
                220f,
                resourceLimits = limits.copy(maximumExtenderCount = 0),
            )
        }
        assertEquals(DiagnosticCode.ExtenderCountLimitExceeded, zeroBudgetFailure.diagnosticCode)
        assertEquals(1L, zeroBudgetFailure.resourceActual)
        val failure = assertFailsWith<OpenTypeMathException> {
            font.testVerticalConstruction(Float.MAX_VALUE, resourceLimits = limits)
        }
        assertEquals(DiagnosticCode.InvalidResolvedDimension, failure.diagnosticCode)

        val extenderFailure = assertFailsWith<OpenTypeMathException> {
            font.testVerticalConstruction(260f, resourceLimits = limits)
        }
        assertEquals(DiagnosticCode.ExtenderCountLimitExceeded, extenderFailure.diagnosticCode)

        val xeTeXFailure = assertFailsWith<OpenTypeMathException> {
            font.testVerticalConstruction(
                target = 260f,
                assemblyPolicy = MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
                resourceLimits = limits,
            )
        }
        assertEquals(DiagnosticCode.ExtenderCountLimitExceeded, xeTeXFailure.diagnosticCode)

        assertNotNull(
            font.testVerticalConstruction(
                target = 240f,
                assemblyPolicy = MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
                resourceLimits = limits,
            ),
        )
        val oneOverXeTeXFailure = assertFailsWith<OpenTypeMathException> {
            font.testVerticalConstruction(
                target = 241f,
                assemblyPolicy = MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
                resourceLimits = limits,
            )
        }
        assertEquals(DiagnosticCode.ExtenderCountLimitExceeded, oneOverXeTeXFailure.diagnosticCode)
        assertEquals(2L, oneOverXeTeXFailure.resourceActual)
    }

    @Test
    fun nonMaterializingAvailabilityCheckUsesTheRequestBudget() {
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to construction(withExtender = true)),
        )
        val request = MathVerticalConstructionRequest(
            baseGlyphId = TEST_GLYPH,
            targetSizePx = 220f,
            fontSizePx = 1000f,
            normalGlyphHeightPx = 0f,
            normalGlyphAdvanceWidthPx = 20f,
            resourceLimits = MathResourceLimits.Default.copy(maximumExtenderCount = 1),
        )

        assertTrue(font.verticalConstructionAvailable(request))
        val failure = assertFailsWith<OpenTypeMathException> {
            font.verticalConstructionAvailable(
                request.copy(
                    resourceLimits = request.resourceLimits.copy(maximumExtenderCount = 0),
                ),
            )
        }
        assertEquals(DiagnosticCode.ExtenderCountLimitExceeded, failure.diagnosticCode)
        assertEquals(1L, failure.resourceActual)
    }

    @Test
    fun xetexRepetitionLimitIsResolvedBeforeQuadraticSearchOrMaterialization() {
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to construction(withExtender = true)),
        )
        val limits = MathResourceLimits.Default.copy(
            maximumExtenderCount = 10_000,
            maximumResolvedDimensionPx = 600_000f,
        )

        val failure = assertCompletesWithinOneSecond {
            assertFailsWith<OpenTypeMathException> {
                font.testVerticalConstruction(
                    target = 500_191f,
                    assemblyPolicy = MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
                    resourceLimits = limits,
                )
            }
        }

        assertEquals(DiagnosticCode.ExtenderCountLimitExceeded, failure.diagnosticCode)
        assertEquals(10_001L, failure.resourceActual)
    }

    @Test
    fun mathKernIntervalsUseTheOpenTypeCorrectionHeightBoundaries() {
        val table = MathKernTable(listOf(-100, 300), listOf(11, 22, 33))
        assertEquals(11, table.valueAt(-101f))
        assertEquals(22, table.valueAt(-100f))
        assertEquals(22, table.valueAt(299.9f))
        assertEquals(33, table.valueAt(300f))
    }

    @Test
    fun assemblyStartsWithoutExtendersThenAddsEqualGrowthRounds() {
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to construction(withExtender = true)),
        )
        val noExtender = font.testVerticalConstruction(170f)!!
        assertEquals(0, noExtender.extenderRepetitions)
        assertEquals(2, noExtender.components.size)
        assertNear(170f, noExtender.advanceMeasurement)

        val oneRound = font.testVerticalConstruction(220f)!!
        assertEquals(1, oneRound.extenderRepetitions)
        assertEquals(3, oneRound.components.size)
        assertEquals(73, oneRound.assemblyItalicCorrection)
        assertEqualOverlaps(oneRound.connectorOverlaps)
        assertNear(220f, oneRound.advanceMeasurement)

        val multipleRounds = font.testVerticalConstruction(260f)!!
        assertEquals(2, multipleRounds.extenderRepetitions)
        assertEquals(4, multipleRounds.components.size)
        assertEqualOverlaps(multipleRounds.connectorOverlaps)
        assertNear(260f, multipleRounds.advanceMeasurement)
    }

    @Test
    fun assemblyWithoutExtendersIsInvalidAndCannotBeSelected() {
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to construction(withExtender = false)),
        )
        val validation = assertNotNull(font.verticalAssemblyValidation(TEST_GLYPH))
        assertFalse(validation.valid)
        assertTrue(MathGlyphAssemblyInvalidReason.NoExtender in validation.invalidReasons)
        assertNull(font.testVerticalConstruction(170f))
    }

    @Test
    fun invalidAssembliesCompletePromptlyAndFallbackToTheLastVariant() {
        val invalidFixtures = listOf(
            MathGlyphAssemblyInvalidReason.NoExtender to MathGlyphAssembly(
                parts = listOf(
                    MathGlyphAssemblyPart(10u, 10, 20, 100, false),
                    MathGlyphAssemblyPart(12u, 20, 10, 100, false),
                ),
                minimumConnectorOverlap = 10,
            ),
            MathGlyphAssemblyInvalidReason.NonPositiveExtenderGrowth to MathGlyphAssembly(
                parts = listOf(MathGlyphAssemblyPart(11u, 10, 10, 10, true)),
                minimumConnectorOverlap = 10,
            ),
            MathGlyphAssemblyInvalidReason.ConnectorShorterThanMinimumOverlap to MathGlyphAssembly(
                parts = listOf(
                    MathGlyphAssemblyPart(10u, 10, 20, 100, false),
                    MathGlyphAssemblyPart(11u, 5, 20, 60, true),
                    MathGlyphAssemblyPart(12u, 20, 10, 100, false),
                ),
                minimumConnectorOverlap = 10,
            ),
        )
        invalidFixtures.forEach { (reason, assembly) ->
            val font = LeteFontFixture.loadRegular().copy(
                verticalConstructions = mapOf(
                    TEST_GLYPH to MathGlyphConstruction(
                        variants = listOf(MathGlyphVariant(FALLBACK_GLYPH, 120)),
                        assembly = assembly,
                    ),
                ),
            )
            val selected = assertCompletesWithinOneSecond {
                assertNotNull(font.testVerticalConstruction(250f))
            }
            assertEquals(MathConstructionKind.Variant, selected.kind, reason.toString())
            assertEquals(FALLBACK_GLYPH, selected.components.single().glyphId, reason.toString())
            assertFalse(selected.reachesTarget, reason.toString())
            assertEquals("MathMLCore5.3.2LastVariantAfterInvalidAssembly", selected.constructionPolicy)
            assertEquals(false, selected.assemblyValidation?.valid)
            assertTrue(reason in selected.assemblyValidation!!.invalidReasons)
        }
    }

    @Test
    fun unusedTerminalConnectorsMayBeZeroButEveryParticipatingConnectionIsValidated() {
        val assembly = MathGlyphAssembly(
            parts = listOf(
                MathGlyphAssemblyPart(10u, 0, 40, 100, false),
                MathGlyphAssemblyPart(11u, 30, 30, 60, true),
                MathGlyphAssemblyPart(12u, 40, 0, 100, false),
            ),
            minimumConnectorOverlap = 10,
        )
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(
                TEST_GLYPH to MathGlyphConstruction(emptyList(), assembly),
            ),
        )

        val validation = assertNotNull(font.verticalAssemblyValidation(TEST_GLYPH))
        assertTrue(validation.valid, validation.toString())
        assertEquals("TiqianOpenTypeTerminalConnectorCompatibility", validation.validationPolicy)
        assertEquals(
            "MathMLCore5.3.1RequiresEveryTerminalConnectorAtLeastMinimum",
            validation.specificationDivergence,
        )
        assertEquals(3, validation.checkedConnectionCount)
        assertEquals(MathConstructionKind.Assembly, font.testVerticalConstruction(220f)?.kind)
    }

    @Test
    fun heterogeneousConnectorMaximaStillUseOneStandardOverlap() {
        val assembly = MathGlyphAssembly(
            parts = listOf(
                MathGlyphAssemblyPart(10u, 10, 80, 100, false),
                MathGlyphAssemblyPart(11u, 60, 40, 100, true),
                MathGlyphAssemblyPart(12u, 30, 10, 100, false),
            ),
            minimumConnectorOverlap = 10,
        )
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(
                TEST_GLYPH to MathGlyphConstruction(emptyList(), assembly),
            ),
        )
        val selected = assertNotNull(font.testVerticalConstruction(220f))
        assertEquals(MathConstructionKind.Assembly, selected.kind)
        assertEquals("MathMLCore5.3.1UniformOverlap", selected.constructionPolicy)
        assertEquals(true, selected.assemblyValidation?.valid)
        assertEquals(listOf(30f, 30f), selected.connectorOverlaps)
        assertNear(30f, assertNotNull(selected.uniformConnectorOverlap))
        assertEquals(listOf(0f, 70f, 140f), selected.components.map { it.offset })
        assertNear(240f, selected.advanceMeasurement)
    }

    @Test
    fun xetexAssemblyUsesExactGlyphBoxesAndStretchesEachConnectorFromItsMaximum() {
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to construction(withExtender = true)),
        )
        val selected = assertNotNull(
            font.testVerticalConstruction(
                target = 220f,
                assemblyPolicy = MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
                glyphVerticalExtents = mapOf(
                    10.toUShort() to 90f,
                    11.toUShort() to 50f,
                    12.toUShort() to 110f,
                ),
            ),
        )

        assertEquals(MathConstructionKind.Assembly, selected.kind)
        assertEquals("Tectonic0.17.0XeTeXBuildOpenTypeAssemblyStretchGlue", selected.constructionPolicy)
        assertEquals(1, selected.extenderRepetitions)
        assertEquals(listOf(10.toUShort(), 11.toUShort(), 12.toUShort()), selected.components.map { it.glyphId })
        assertEquals(listOf(90f, 50f, 110f), selected.assemblyGlyphExtents)
        assertEquals(listOf(30f, 30f), selected.assemblyMaximumConnectorOverlaps)
        assertEquals(listOf(10f, 10f), selected.assemblyMinimumConnectorOverlaps)
        assertNear(190f, assertNotNull(selected.assemblyNaturalAdvance))
        assertNear(40f, assertNotNull(selected.assemblyStretchCapacity))
        assertNear(30f, assertNotNull(selected.assemblyAppliedStretch))
        assertEquals(listOf(15f, 15f), selected.connectorOverlaps)
        assertEquals(listOf(0f, 75f, 110f), selected.components.map { it.offset })
        assertNear(220f, selected.advanceMeasurement)
        assertNull(selected.uniformConnectorOverlap)
    }

    @Test
    fun xetexAssemblyRepeatsExtendersBeforeSolvingStretchGlue() {
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to construction(withExtender = true)),
        )
        val selected = assertNotNull(
            font.testVerticalConstruction(
                target = 250f,
                assemblyPolicy = MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
                glyphVerticalExtents = mapOf(
                    10.toUShort() to 90f,
                    11.toUShort() to 50f,
                    12.toUShort() to 110f,
                ),
            ),
        )

        assertEquals(2, selected.extenderRepetitions)
        assertEquals(listOf(10.toUShort(), 11.toUShort(), 11.toUShort(), 12.toUShort()), selected.components.map { it.glyphId })
        assertEquals(listOf(30f, 30f, 30f), selected.assemblyMaximumConnectorOverlaps)
        assertEquals(listOf(10f, 10f, 10f), selected.assemblyMinimumConnectorOverlaps)
        assertNear(210f, assertNotNull(selected.assemblyNaturalAdvance))
        assertNear(60f, assertNotNull(selected.assemblyStretchCapacity))
        assertNear(40f, assertNotNull(selected.assemblyAppliedStretch))
        selected.connectorOverlaps.forEach { assertNear(50f / 3f, it) }
        listOf(0f, 220f / 3f, 320f / 3f, 140f)
            .zip(selected.components.map { it.offset })
            .forEach { (expected, actual) -> assertNear(expected, actual) }
        assertNear(250f, selected.advanceMeasurement)
    }

    @Test
    fun xetexExtendersMeasureOncePerSelectedRecordAndPreserveOrderedFloatSums() {
        val assembly = MathGlyphAssembly(
            parts = listOf(
                MathGlyphAssemblyPart(10u, 0, 40, 100, false),
                MathGlyphAssemblyPart(11u, 31, 28, 60, true),
                MathGlyphAssemblyPart(11u, 22, 37, 60, true),
                MathGlyphAssemblyPart(12u, 40, 0, 100, false),
            ),
            minimumConnectorOverlap = 10,
        )
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to MathGlyphConstruction(emptyList(), assembly)),
        )
        val rounds = 300
        val target = 30_170f
        val request = MathVerticalConstructionRequest(
            TEST_GLYPH, target, 1000f, 0f, 0f, MathResourceLimits.Default,
            MathVerticalAssemblyPolicy.TectonicXeTeXStretchGlue,
        )
        val growthReads = mutableListOf<Int>()
        val widthReads = mutableListOf<Int>()
        fun select(size: Float) = assertNotNull(font.verticalConstruction(
            request.copy(targetSizePx = size),
            glyphVerticalExtentPx = { glyph ->
                growthReads += glyph.toInt()
                when (glyph.toInt()) {
                    10 -> 90.125f
                    11 -> 63.123f
                    else -> 109.875f
                }
            },
            glyphAdvanceWidthPx = { glyph ->
                widthReads += glyph.toInt()
                if (glyph.toInt() == 11) 80f else 23f
            },
        ))

        val result = select(target)
        assertEquals(rounds, result.extenderRepetitions)
        assertEquals(listOf(10, 11, 11, 12), growthReads)
        assertEquals(growthReads, widthReads)
        assertEquals(5, result.assemblyValidation?.checkedConnectionCount)
        val extents = listOf(90.125f) + List(rounds * 2) { 63.123f * font.unitsPerEm / 1000f } + 109.875f
        val maxima = listOf(31f) + List(rounds - 1) { 28f } + List(rounds) { 22f } + 37f
        val natural = extents.sum() - maxima.sum()
        val capacity = maxima.sumOf { (it - 10f).toDouble() }.toFloat()
        val applied = (target - natural).coerceIn(0f, capacity)
        val overlaps = maxima.map { it - applied / capacity * (it - 10f) }
        assertEquals(extents, result.assemblyGlyphExtents)
        assertEquals(maxima, result.assemblyMaximumConnectorOverlaps)
        assertEquals(List(maxima.size) { 10f }, result.assemblyMinimumConnectorOverlaps)
        assertEquals(natural, result.assemblyNaturalAdvance)
        assertEquals(capacity, result.assemblyStretchCapacity)
        assertEquals(applied, result.assemblyAppliedStretch)
        assertEquals(overlaps, result.connectorOverlaps)
        assertEquals(extents.size, result.components.size)
        var offset = 0f
        result.components.forEachIndexed { index, component ->
            assertEquals(offset, component.offset)
            if (index < overlaps.size) offset += extents[index] - overlaps[index]
        }

        growthReads.clear()
        widthReads.clear()
        val skipped = select(170f)
        assertEquals(0, skipped.extenderRepetitions)
        assertEquals(listOf(10, 12), growthReads)
        assertEquals(listOf(10, 11, 11, 12), widthReads)
        assertEquals(80f, skipped.orthogonalAdvancePx)
        assertEquals(listOf(40f), skipped.assemblyMaximumConnectorOverlaps)
    }

    @Test
    fun uniformOverlapIncludesSelfConnectionsOnlyWhenAnExtenderActuallyRepeats() {
        val assembly = MathGlyphAssembly(
            parts = listOf(MathGlyphAssemblyPart(11u, 20, 43, 100, true)),
            minimumConnectorOverlap = 10,
        )
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to MathGlyphConstruction(emptyList(), assembly)),
        )
        val single = assertNotNull(font.testVerticalConstruction(80f))
        assertEquals(1, single.extenderRepetitions)
        assertEquals(100f, single.advanceMeasurement)
        assertEquals(0f, single.uniformConnectorOverlap)
        assertTrue(single.connectorOverlaps.isEmpty())

        val repeated = assertNotNull(font.testVerticalConstruction(105f))
        assertEquals(2, repeated.extenderRepetitions)
        assertEquals(180f, repeated.advanceMeasurement)
        assertEquals(listOf(20f), repeated.connectorOverlaps)
        assertEquals(listOf(0f, 80f), repeated.components.map { it.offset })
    }

    @Test
    fun horizontalAccentStopsAtTheFirstVariantAtLeastAsWideAsTheTarget() {
        val variants = listOf(
            MathGlyphVariant(TEST_GLYPH, 100),
            MathGlyphVariant(FALLBACK_GLYPH, 150),
            MathGlyphVariant(3u, 180),
        )
        val font = LeteFontFixture.loadRegular().copy(
            horizontalConstructions = mapOf(TEST_GLYPH to MathGlyphConstruction(variants, null)),
        )
        fun chosen(target: Float) = assertNotNull(font.horizontalConstruction(
            MathHorizontalConstructionRequest(TEST_GLYPH, target, 1000f, 100f, 30f, MathResourceLimits.Default),
            glyphGrowthExtentPx = { error("Unexpected assembly") },
            glyphOrthogonalExtentPx = { 30f },
        )).components.single().glyphId
        assertEquals(TEST_GLYPH, chosen(90f))
        assertEquals(TEST_GLYPH, chosen(149f))
        assertEquals(FALLBACK_GLYPH, chosen(150f))
        assertEquals(FALLBACK_GLYPH, chosen(179f))
        assertEquals(3.toUShort(), chosen(180f))
    }

    @Test
    fun normalGlyphPrecedesLargerVariantAndDoesNotRequireAConstructionTable() {
        val noTable = LeteFontFixture.loadRegular().copy(verticalConstructions = emptyMap())
        val normal = assertNotNull(
            noTable.testVerticalConstruction(
                target = 80f,
                normalHeight = 90f,
                normalWidth = 37f,
            ),
        )
        assertEquals(MathConstructionKind.BaseGlyph, normal.kind)
        assertEquals("MathMLCore5.3.2NormalGlyph", normal.constructionPolicy)
        assertNear(37f, normal.orthogonalAdvancePx)

        val withLargerVariant = noTable.copy(
            verticalConstructions = mapOf(
                TEST_GLYPH to MathGlyphConstruction(
                    variants = listOf(MathGlyphVariant(FALLBACK_GLYPH, 200)),
                    assembly = null,
                ),
            ),
        )
        val stillNormal = assertNotNull(
            withLargerVariant.testVerticalConstruction(
                target = 80f,
                normalHeight = 90f,
                normalWidth = 37f,
                glyphWidths = mapOf(FALLBACK_GLYPH to 99f),
            ),
        )
        assertEquals(MathConstructionKind.BaseGlyph, stillNormal.kind)
        assertEquals(TEST_GLYPH, stillNormal.components.single().glyphId)
        assertNear(37f, stillNormal.orthogonalAdvancePx)
    }

    @Test
    fun assemblyOrthogonalWidthUsesEveryPartRecordEvenWhenWidestExtenderIsSkipped() {
        val widestExtender = 11.toUShort()
        val font = LeteFontFixture.loadRegular().copy(
            verticalConstructions = mapOf(TEST_GLYPH to construction(withExtender = true)),
        )
        val selected = assertNotNull(
            font.testVerticalConstruction(
                target = 170f,
                glyphWidths = mapOf(10.toUShort() to 23f, widestExtender to 91f, 12.toUShort() to 29f),
                resourceLimits = MathResourceLimits.Default.copy(maximumExtenderCount = 0),
            ),
        )
        assertEquals(MathConstructionKind.Assembly, selected.kind)
        assertEquals(0, selected.extenderRepetitions)
        assertTrue(selected.components.none { it.glyphId == widestExtender })
        assertNear(91f, selected.orthogonalAdvancePx)
    }

    private fun construction(withExtender: Boolean): MathGlyphConstruction = MathGlyphConstruction(
        variants = emptyList(),
        assembly = MathGlyphAssembly(
            parts = buildList {
                add(MathGlyphAssemblyPart(10u, 10, 40, 100, false))
                if (withExtender) add(MathGlyphAssemblyPart(11u, 30, 30, 60, true))
                add(MathGlyphAssemblyPart(12u, 40, 10, 100, false))
            },
            minimumConnectorOverlap = 10,
            italicCorrection = 73,
        ),
    )

    private fun assertEqualOverlaps(overlaps: List<Float>) {
        assertTrue(overlaps.size >= 2)
        assertTrue(overlaps.max() - overlaps.min() <= 0.01f, "overlaps must grow symmetrically: $overlaps")
    }

    private fun assertNear(expected: Float, actual: Float) {
        assertTrue(abs(expected - actual) <= 0.02f, "expected $expected, got $actual")
    }

    private companion object {
        val TEST_GLYPH: UShort = 1u
        val FALLBACK_GLYPH: UShort = 2u
    }
}

private fun OpenTypeMathFont.testVerticalConstruction(
    target: Float,
    normalHeight: Float = 0f,
    normalWidth: Float = 20f,
    glyphWidths: Map<UShort, Float> = emptyMap(),
    assemblyPolicy: MathVerticalAssemblyPolicy = MathVerticalAssemblyPolicy.MathMLCoreUniformOverlap,
    glyphVerticalExtents: Map<UShort, Float> = emptyMap(),
    resourceLimits: MathResourceLimits = MathResourceLimits.Default,
): MathVerticalConstruction? {
    val request = MathVerticalConstructionRequest(
        baseGlyphId = 1u,
        targetSizePx = target,
        fontSizePx = 1000f,
        normalGlyphHeightPx = normalHeight,
        normalGlyphAdvanceWidthPx = normalWidth,
        assemblyPolicy = assemblyPolicy,
        resourceLimits = resourceLimits,
    )
    val glyphExtent: (UShort) -> Float = { glyphId -> glyphVerticalExtents[glyphId] ?: 20f }
    val glyphWidth: (UShort) -> Float = { glyphId -> glyphWidths[glyphId] ?: 20f }
    return verticalConstruction(request, glyphExtent, glyphWidth)
}

private fun <T> assertCompletesWithinOneSecond(block: () -> T): T {
    val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "math-assembly-timeout").apply { isDaemon = true }
    }
    return try {
        executor.submit<T> { block() }.get(1, TimeUnit.SECONDS)
    } finally {
        executor.shutdownNow()
    }
}
