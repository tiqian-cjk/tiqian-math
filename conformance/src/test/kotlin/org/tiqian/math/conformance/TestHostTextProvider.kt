package org.tiqian.math.conformance

import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathHostTextFaceDecision
import org.tiqian.math.core.MathStyle
import org.tiqian.math.core.SourceRange
import org.tiqian.math.font.skia.SkiaMathFontFace
import org.tiqian.math.font.skia.SkiaReplayCatalog
import org.tiqian.math.font.skia.SkiaReplayFace

/** Test fixture; its twin lives in `platforms/jvm/skia jvmTest MathFontFamilyFallbackTest.kt`. Keep the two copies identical. */
internal class TestHostTextProvider(
    private val face: SkiaMathFontFace,
) : org.tiqian.math.font.MathTextRunProvider, SkiaReplayCatalog, AutoCloseable {
    val requests = mutableListOf<org.tiqian.math.font.MathTextRunRequest>()
    val runs = mutableListOf<org.tiqian.math.font.MeasuredMathRun>()

    override fun shapeTextAtom(request: org.tiqian.math.font.MathTextRunRequest): org.tiqian.math.font.MathTextRunProviderResult {
        requests += request
        val replacement = buildString { repeat(request.text.codePointCount(0, request.text.length)) { append('x') } }
        val run = face.shape(replacement, request.fontSizePx, MathStyle.Text, request.sourceRange)
        val measured = run.copy(
            ascent = run.ascent + 4f,
            descent = run.descent + 3f,
            glyphs = run.glyphs.map { glyph -> glyph.copy(
                fontClass = null,
                requestedWeight = request.requestedWeight,
                resolvedWeight = face.resolvedWeight,
                fallbackReason = null,
                hostTextDecision = MathHostTextFaceDecision(
                    sourceRange = SourceRange(
                        request.sourceRange.start + glyph.textCluster,
                        (request.sourceRange.start + glyph.textCluster + 1).coerceAtMost(request.sourceRange.endExclusive),
                    ),
                    clusterRangeUtf16 = SourceRange(
                        glyph.textCluster,
                        (glyph.textCluster + 1).coerceAtMost(request.text.length),
                    ),
                    hostRole = request.origin.name,
                    faceId = face.faceId,
                    fontKey = "test-host-font",
                    requestedWeight = request.requestedWeight,
                    resolvedWeight = face.resolvedWeight,
                    selectionReason = "TestHostSelection",
                ),
            ) },
        ).also(runs::add)
        return org.tiqian.math.font.MathTextRunProviderResult.Ready(measured)
    }
    override fun replayFace(faceId: MathFaceId): SkiaReplayFace? = face.takeIf { it.faceId == faceId }
    override fun constructionFace(faceId: MathFaceId): SkiaMathFontFace? = null
    override fun close() = face.close()
}
