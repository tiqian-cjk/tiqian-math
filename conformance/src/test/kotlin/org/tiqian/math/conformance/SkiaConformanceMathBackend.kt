package org.tiqian.math.conformance

import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.font.MathTextRunProviderResult
import org.tiqian.math.font.MathTextRunRequest
import org.tiqian.math.font.opentype.OpenTypeMathFont
import org.tiqian.math.font.skia.LeteSansMath
import org.tiqian.math.font.skia.SkiaMathFontFace
import org.tiqian.math.font.skia.SkiaMathFontFamily
import org.tiqian.math.font.skia.SkiaMathTextRunProvider
import org.tiqian.math.font.skia.SkiaReplayCatalog
import org.tiqian.math.font.skia.formulaCapabilityEngine
import org.tiqian.math.font.skia.testing.TestHostTextProvider
import org.tiqian.math.layout.MathFormulaCapabilityEngine

/** Reference JVM Skia implementation of [ConformanceMathBackend]. */
internal object SkiaConformanceMathBackend : ConformanceMathBackend {
    override fun loadLeteFont(): OpenTypeMathFont = LeteSansMath.load()

    override fun loadLeteBytes(): ByteArray = LeteSansMath.loadBytes()

    override fun loadLeteBoldBytes(): ByteArray = LeteSansMath.loadBoldBytes()

    override fun openFace(
        mathFont: OpenTypeMathFont,
        faceId: MathFaceId,
    ): CloseableMathFontFace = CloseableSkiaFace(SkiaMathFontFace(mathFont, faceId))

    override fun openBundledLeteFamily(): CloseableMathFontFace =
        CloseableSkiaFamily(SkiaMathFontFamily.loadBundledLete())

    override fun openSingleFaceTextProvider(
        faceId: MathFaceId,
        fontBytes: ByteArray,
        resolvedWeight: MathFontWeight,
    ): CloseableMathTextRunProvider = CloseableSkiaTextProvider(
        SkiaMathTextRunProvider.fromBytes(faceId, fontBytes, resolvedWeight),
    )

    override fun openHostTextProbe(faceId: MathFaceId): HostTextProbeProvider =
        SkiaHostTextProbe(TestHostTextProvider(SkiaMathFontFace(LeteSansMath.load(), faceId)))

    override fun capabilityEngine(
        face: MathReplayableFontFace,
        textRunProvider: MathTextRunProvider?,
    ): MathFormulaCapabilityEngine = face.formulaCapabilityEngine(textRunProvider)
}

private class CloseableSkiaFace(
    private val delegate: SkiaMathFontFace,
) : CloseableMathFontFace, MathReplayableFontFace by delegate, SkiaReplayCatalog by delegate {
    override fun selectWeight(weight: MathFontWeight): CloseableMathFontFace = this

    override fun close() = delegate.close()
}

private class CloseableSkiaFamily(
    private val delegate: SkiaMathFontFamily,
) : CloseableMathFontFace, MathReplayableFontFace by delegate, SkiaReplayCatalog by delegate {
    override fun selectWeight(weight: MathFontWeight): CloseableMathFontFace =
        if (weight == delegate.requestedWeight) this else CloseableSkiaFamily(delegate.selectWeight(weight))

    override fun close() = delegate.close()
}

private class CloseableSkiaTextProvider(
    private val delegate: SkiaMathTextRunProvider,
) : CloseableMathTextRunProvider, SkiaReplayCatalog by delegate {
    override val faceId: MathFaceId get() = delegate.faceId
    override fun shapeTextAtom(request: MathTextRunRequest): MathTextRunProviderResult =
        delegate.shapeTextAtom(request)
    override fun close() = delegate.close()
}

private class SkiaHostTextProbe(
    private val delegate: TestHostTextProvider,
) : HostTextProbeProvider, SkiaReplayCatalog by delegate {
    override val requests get() = delegate.requests
    override val runs get() = delegate.runs
    override fun shapeTextAtom(request: MathTextRunRequest) = delegate.shapeTextAtom(request)
    override fun close() = delegate.close()
}
