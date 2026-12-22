package org.tiqian.math.conformance

import org.tiqian.math.core.MathFaceId
import org.tiqian.math.core.MathFontWeight
import org.tiqian.math.layout.MathLayoutOptions
import kotlin.test.Test
import kotlin.test.assertEquals

class ConformanceMathBackendTest {
    @Test
    fun weightSelectionPreservesCloseableReplayableFacesForCapabilityEvaluation() {
        conformanceBackend.openBundledLeteFamily().use { regularFamily ->
            val sameWeight = regularFamily.selectWeight(MathFontWeight.Regular)
            assertEquals(regularFamily, sameWeight)

            val boldFamily = regularFamily.selectWeight(MathFontWeight.Bold)
            val result = boldFamily.conformanceCapabilityEngine()
                .requireReady("x+\\aleph_0", MathLayoutOptions(fontSizePx = 28f))
            assertEquals(MathFaceId("lete-sans-math-bold"), result.box.glyphs.first().faceId)
        }

        conformanceBackend.openLeteFace().use { singleFace ->
            val selected = singleFace.selectWeight(MathFontWeight.Bold)
            val result = selected.conformanceCapabilityEngine()
                .requireReady("x", MathLayoutOptions(fontSizePx = 24f))
            assertEquals(1, result.box.glyphs.size)
        }
    }
}
