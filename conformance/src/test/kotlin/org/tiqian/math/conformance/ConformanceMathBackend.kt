package org.tiqian.math.conformance

import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.font.MathTextRunRequest
import org.tiqian.math.font.MeasuredMathRun
import org.tiqian.math.font.opentype.OpenTypeMathFont
import org.tiqian.math.font.stix.StixTwoMath
import org.tiqian.math.layout.MathFormulaCapabilityEngine

interface CloseableMathFontFace : MathReplayableFontFace, AutoCloseable {
    override fun selectWeight(weight: MathFontWeight): CloseableMathFontFace
}

interface CloseableMathTextRunProvider : MathTextRunProvider, AutoCloseable {
    val faceId: MathFaceId
}

interface HostTextProbeProvider : MathTextRunProvider, AutoCloseable {
    val requests: List<MathTextRunRequest>
    val runs: List<MeasuredMathRun>
}

/**
 * Replaceable backend fixture for the kernel conformance suite.
 *
 * Conformance tests allocate faces, host-text providers, and capability engines exclusively through
 * [conformanceBackend] so bringing up another platform backend only requires one implementation of
 * this interface.
 */
interface ConformanceMathBackend {
    fun loadLeteFont(): OpenTypeMathFont

    fun loadLeteBytes(): ByteArray

    fun loadLeteBoldBytes(): ByteArray

    fun openFace(
        mathFont: OpenTypeMathFont,
        faceId: MathFaceId = MathFaceId.LegacySingleFace,
    ): CloseableMathFontFace

    fun openLeteFace(faceId: MathFaceId = MathFaceId.LegacySingleFace): CloseableMathFontFace =
        openFace(loadLeteFont(), faceId)

    fun openStixFace(faceId: MathFaceId = MathFaceId.LegacySingleFace): CloseableMathFontFace =
        openFace(StixTwoMath.load(), faceId)

    fun openBundledLeteFamily(): CloseableMathFontFace

    fun openSingleFaceTextProvider(
        faceId: MathFaceId,
        fontBytes: ByteArray,
        resolvedWeight: MathFontWeight = MathFontWeight.Regular,
    ): CloseableMathTextRunProvider

    fun openHostTextProbe(faceId: MathFaceId): HostTextProbeProvider

    fun capabilityEngine(
        face: MathReplayableFontFace,
        textRunProvider: MathTextRunProvider? = null,
    ): MathFormulaCapabilityEngine
}

internal val conformanceBackend: ConformanceMathBackend = SkiaConformanceMathBackend

internal fun MathReplayableFontFace.conformanceCapabilityEngine(
    textRunProvider: MathTextRunProvider? = null,
): MathFormulaCapabilityEngine = conformanceBackend.capabilityEngine(this, textRunProvider)
