package org.tiqian.math.font.skia

import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontClass
import org.tiqian.math.core.MathFontFamilySpec
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.font.MathReplayableFontFamily
import org.tiqian.math.font.opentype.OpenTypeMathReader
import org.tiqian.math.font.opentype.PrebakedOpenTypeMathFamilySpec
import org.tiqian.math.font.opentype.VerifiedOpenTypeMathSnapshotLoader

/** Desktop implementation of one class-safe, replayable OpenType MATH family. */
class SkiaMathFontFamily private constructor(
    faces: Map<MathFaceId, SkiaMathFontFace>,
    requestedWeight: MathFontWeight,
) : MathReplayableFontFamily<SkiaMathFontFace>(faces, requestedWeight), SkiaReplayCatalog, AutoCloseable {
    override fun selectWeight(weight: MathFontWeight): SkiaMathFontFamily =
        if (weight == requestedWeight) this else SkiaMathFontFamily(faces, weight)

    override fun replayFace(faceId: MathFaceId): SkiaReplayFace? = faces[faceId]
    override fun constructionFace(faceId: MathFaceId): SkiaMathFontFace? = faces[faceId]
    override fun close() = faces.values.forEach(SkiaMathFontFace::close)

    companion object {
        fun fromSpec(spec: MathFontFamilySpec): SkiaMathFontFamily {
            val mathFaces = spec.faces.associate { face ->
                face.faceId to SkiaMathFontFace(
                    OpenTypeMathReader().read(face.fontBytes),
                    face.faceId,
                    face.fontClass,
                    face.weight,
                    face.weight,
                )
            }
            return SkiaMathFontFamily(mathFaces, MathFontWeight.Regular)
        }

        fun fromPrebakedSpec(spec: PrebakedOpenTypeMathFamilySpec): SkiaMathFontFamily {
            val mathFaces = spec.faces.associate { face ->
                face.faceId to SkiaMathFontFace(
                    VerifiedOpenTypeMathSnapshotLoader.load(
                        face.fontBytes,
                        face.snapshotBytes,
                        face.expectedSha256,
                    ),
                    face.faceId,
                    face.fontClass,
                    face.weight,
                    face.weight,
                )
            }
            return SkiaMathFontFamily(mathFaces, MathFontWeight.Regular)
        }

        fun loadBundledLete(): SkiaMathFontFamily {
            val faces = listOf(
                SkiaMathFontFace(
                    LeteSansMath.load(), MathFaceId("lete-sans-math-regular"),
                    MathFontClass.SansSerif, MathFontWeight.Regular, MathFontWeight.Regular,
                ),
                SkiaMathFontFace(
                    LeteSansMath.loadBold(), MathFaceId("lete-sans-math-bold"),
                    MathFontClass.SansSerif, MathFontWeight.Bold, MathFontWeight.Bold,
                ),
            ).associateBy { it.faceId }
            return SkiaMathFontFamily(faces, MathFontWeight.Regular)
        }

        /** Takes ownership of already-loaded faces; used by deterministic capability fixtures. */
        internal fun fromLoadedFaces(
            fontClass: MathFontClass,
            faces: List<SkiaMathFontFace>,
            requestedWeight: MathFontWeight = MathFontWeight.Regular,
        ): SkiaMathFontFamily {
            require(faces.isNotEmpty()) { "a math family needs at least one loaded face" }
            require(faces.map { it.faceId }.toSet().size == faces.size) { "face ids must be unique" }
            require(faces.all { it.fontClass == fontClass }) {
                "font fallback cannot silently cross Serif/SansSerif class"
            }
            return SkiaMathFontFamily(faces.associateBy { it.faceId }, requestedWeight)
        }
    }
}
