package org.tiqian.math.font

import org.tiqian.math.core.MathDiagnostic
import org.tiqian.math.core.MathLayoutResult

/**
 * Renderer-specific inspection that must complete before a result can be declared paintable.
 * Each platform backend implements it next to its [MathReplayableFontFace]; the layout package's
 * capability engine only calls it.
 */
fun interface MathFormulaRenderPreflight {
    fun inspect(layoutResult: MathLayoutResult): List<MathDiagnostic>
}
