package org.tiqian.math.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import org.tiqian.math.core.MathFontFamilySpec
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.font.MathTextRunProvider
import org.tiqian.math.layout.MathFormulaCapabilityEngine
import org.tiqian.math.layout.MathRenderPlan

@Composable
internal expect fun rememberPlatformLeteMathFontFace(): MathReplayableFontFace

@Composable
internal expect fun rememberPlatformPackagedMathFontFamily(familyId: String): MathReplayableFontFace

@Composable
internal expect fun rememberPlatformMathFontFace(fontBytes: ByteArray): MathReplayableFontFace

@Composable
internal expect fun rememberPlatformMathFontFamily(spec: MathFontFamilySpec): MathReplayableFontFace

internal expect fun platformFormulaCapabilityEngine(
    face: MathReplayableFontFace,
    textRunProvider: MathTextRunProvider?,
): MathFormulaCapabilityEngine

internal expect fun DrawScope.drawPlatformMathPlan(
    face: MathReplayableFontFace,
    textRunProvider: MathTextRunProvider?,
    plan: MathRenderPlan,
    color: Color,
)
