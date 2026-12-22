package org.tiqian.math.font.opentype

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.tiqian.math.core.MathFontClass
import org.tiqian.math.core.MathFontWeight

class PackagedOpenTypeMathFontTest {
    @Test
    fun manifestRoundTripsWithoutHostPaths() {
        val original = PackagedOpenTypeMathFamilyManifest(
            familyId = "stix",
            fontClass = MathFontClass.Serif,
            faces = listOf(PackagedOpenTypeMathFaceManifest(
                faceId = "regular",
                weight = MathFontWeight.Regular,
                fontSha256 = "a".repeat(64),
                fontFileName = "regular.otf",
                snapshotFileName = "regular.tqmath",
            )),
        )

        assertEquals(original, PackagedOpenTypeMathManifestCodec.decode(
            PackagedOpenTypeMathManifestCodec.encode(original),
        ))
    }

    @Test
    fun manifestRejectsResourceTraversal() {
        assertFailsWith<IllegalArgumentException> {
            packagedMathFontFamilyResourcePath("../stix")
        }
    }

    @Test
    fun loaderResolvesPrebakedFamilySpecAndRejectsMismatchedFamilyId() {
        val sha = "b".repeat(64)
        val manifest = PackagedOpenTypeMathManifestCodec.encode(
            PackagedOpenTypeMathFamilyManifest(
                familyId = "sample",
                fontClass = MathFontClass.SansSerif,
                faces = listOf(PackagedOpenTypeMathFaceManifest(
                    faceId = "regular",
                    weight = MathFontWeight.Regular,
                    fontSha256 = sha,
                    fontFileName = "regular.otf",
                    snapshotFileName = "regular.tqmath",
                )),
            ),
        )
        val resources = mapOf(
            "org/tiqian/math/host-fonts/sample/manifest.tqfont" to manifest,
            "org/tiqian/math/host-fonts/sample/regular.otf" to byteArrayOf(1, 2, 3),
            "org/tiqian/math/host-fonts/sample/regular.tqmath" to byteArrayOf(4, 5, 6),
            "org/tiqian/math/host-fonts/other/manifest.tqfont" to manifest,
        )

        val spec = loadPackagedMathFontFamilySpec("sample") { path -> resources.getValue(path) }
        assertEquals("sample", spec.familyId)
        assertEquals("sample-regular", spec.faces.single().faceId.value)
        assertEquals(sha, spec.faces.single().expectedSha256)

        assertFailsWith<IllegalArgumentException> {
            loadPackagedMathFontFamilySpec("other") { path -> resources.getValue(path) }
        }
    }
}
