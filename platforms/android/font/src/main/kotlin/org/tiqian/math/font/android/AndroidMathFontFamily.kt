package org.tiqian.math.font.android

import android.content.Context
import org.tiqian.math.core.DiagnosticCode
import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontClass
import org.tiqian.math.core.MathFontFamilySpec
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.core.MathStyleLevel
import org.tiqian.math.font.MathOperatorGlyphRequest
import org.tiqian.math.font.MathReplayableFontFamily
import org.tiqian.math.font.ResolvedMathOperator
import org.tiqian.math.font.opentype.LeteSansMathPrebakedData
import org.tiqian.math.font.opentype.MathVerticalAssemblyPolicy
import org.tiqian.math.font.opentype.MathVerticalConstructionRequest
import org.tiqian.math.font.opentype.OpenTypeMathException
import org.tiqian.math.font.opentype.PrebakedOpenTypeMathFamilySpec

/** API 23+ HarfBuzz/FreeType family: every placement keeps the native face that produced it. */
class AndroidMathFontFamily private constructor(
    faces: Map<MathFaceId, AndroidMathFontFace>,
    requestedWeight: MathFontWeight,
) : MathReplayableFontFamily<AndroidMathFontFace>(faces, requestedWeight), AndroidReplayCatalog, AutoCloseable {
    override fun selectWeight(weight: MathFontWeight): AndroidMathFontFamily =
        if (weight == requestedWeight) this else AndroidMathFontFamily(faces, weight)

    override fun replayFace(faceId: MathFaceId): AndroidReplayFace? = faces[faceId]
    override fun constructionFace(faceId: MathFaceId): AndroidMathFontFace? = faces[faceId]
    override fun close() = faces.values.forEach(AndroidMathFontFace::close)

    override fun acceptsOperator(
        face: AndroidMathFontFace,
        resolved: ResolvedMathOperator,
        request: MathOperatorGlyphRequest,
        fontSizePx: Float,
    ): Boolean = face.operatorConstructionAvailable(resolved, request, fontSizePx)

    companion object {
        const val LeteRegularAsset = "org/tiqian/math/fonts/${LeteSansMathPrebakedData.RegularFileStem}.otf"
        const val LeteBoldAsset = "org/tiqian/math/fonts/${LeteSansMathPrebakedData.BoldFileStem}.otf"
        const val LeteRegularSnapshotAsset = "org/tiqian/math/fonts/${LeteSansMathPrebakedData.RegularFileStem}.tqmath"
        const val LeteBoldSnapshotAsset = "org/tiqian/math/fonts/${LeteSansMathPrebakedData.BoldFileStem}.tqmath"
        fun fromSpec(spec: MathFontFamilySpec): AndroidMathFontFamily {
            val mathFaces = spec.faces.associate { face ->
                face.faceId to AndroidMathFontFace.fromBytes(
                    face.fontBytes, face.faceId, face.fontClass, face.weight, face.weight,
                )
            }
            return AndroidMathFontFamily(mathFaces, MathFontWeight.Regular)
        }

        fun fromPrebakedSpec(spec: PrebakedOpenTypeMathFamilySpec): AndroidMathFontFamily {
            val mathFaces = spec.faces.associate { face ->
                face.faceId to AndroidMathFontFace.fromPrebakedBytes(
                    face.fontBytes,
                    face.snapshotBytes,
                    face.faceId,
                    face.fontClass,
                    face.weight,
                    face.expectedSha256,
                )
            }
            return AndroidMathFontFamily(mathFaces, MathFontWeight.Regular)
        }

        fun loadBundledLete(context: Context): AndroidMathFontFamily {
            val assets = context.applicationContext.assets
            fun bytes(path: String) = assets.open(path).use { it.readBytes() }
            val regular = AndroidMathFontFace.fromPrebakedBytes(
                bytes(LeteRegularAsset), bytes(LeteRegularSnapshotAsset),
                MathFaceId("lete-sans-math-regular"), MathFontClass.SansSerif, MathFontWeight.Regular,
            )
            val bold = AndroidMathFontFace.fromPrebakedBytes(
                bytes(LeteBoldAsset), bytes(LeteBoldSnapshotAsset),
                MathFaceId("lete-sans-math-bold"), MathFontClass.SansSerif, MathFontWeight.Bold,
            )
            val faces = listOf(regular, bold).associateBy { it.faceId }
            return AndroidMathFontFamily(faces, MathFontWeight.Regular)
        }
    }
}

private fun AndroidMathFontFace.operatorConstructionAvailable(
    resolved: ResolvedMathOperator,
    request: MathOperatorGlyphRequest,
    fontSizePx: Float,
): Boolean {
    if (resolved.run.missingGlyph) return false
    if (request.style.level != MathStyleLevel.Display) return true
    val glyphId = resolved.constructionBaseGlyphId ?: return false
    val target = mathFont.scaleDesignUnits(mathFont.constants.displayOperatorMinHeight, fontSizePx)
    val normal = measureGlyphOutlineBounds(glyphId, fontSizePx, request.style, request.sourceRange)
    val constructionRequest = MathVerticalConstructionRequest(
        baseGlyphId = glyphId,
        targetSizePx = target,
        fontSizePx = fontSizePx,
        normalGlyphHeightPx = normal.glyphs.maxOfOrNull { it.inkBounds.height }
            ?: normal.ascent + normal.descent,
        normalGlyphAdvanceWidthPx = normal.width,
        assemblyPolicy = MathVerticalAssemblyPolicy.MathMLCoreUniformOverlap,
        resourceLimits = request.resourceLimits,
    )
    return try {
        mathFont.verticalConstructionAvailable(constructionRequest)
    } catch (failure: OpenTypeMathException) {
        when (failure.diagnosticCode) {
            DiagnosticCode.ExtenderCountLimitExceeded,
            DiagnosticCode.InvalidResolvedDimension,
            -> false
            else -> throw failure
        }
    }
}
