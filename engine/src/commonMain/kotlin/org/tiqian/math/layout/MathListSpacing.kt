package org.tiqian.math.layout

import org.tiqian.math.core.*

// Equal styles can have different em sizes under a LaTeX size declaration. Keep the
// actual mu with the full style, including crampedness recorded in the explanation.
private data class AtomSpacingKey(
    val left: MathAtomClass,
    val right: MathAtomClass,
    val rightStyle: MathStyle,
    val mu: Float,
) {
    val tight: Boolean get() = rightStyle.level == MathStyleLevel.Script || rightStyle.level == MathStyleLevel.ScriptScript
}

private class AtomSpacing(val glue: MathGlueAdjustment) {
    var details: Map<String, String>? = null
}

private data class ExplicitSpaceKey(
    val command: String,
    val mu: Float,
    val style: MathStyle,
    val fontSizePx: Float,
)

/** Only immutable values are shared. Each boundary retains its own decision and source range. */
internal class MathListSpacing(private val log: LayoutDecisionLog) {
    private val pairs = HashMap<AtomSpacingKey, AtomSpacing>(4)
    private var explicit: HashMap<ExplicitSpaceKey, Map<String, String>>? = null

    fun between(
        left: MathAtomClass,
        right: MathAtomClass,
        rightStyle: MathStyle,
        mu: Float,
        range: SourceRange,
    ): MathGlueAdjustment {
        val key = AtomSpacingKey(left, right, rightStyle, mu)
        val spacing = pairs.getOrPut(key) { AtomSpacing(key.resolveGlue()) }
        val glue = spacing.glue
        log.record {
            val details = spacing.details ?: log.decisionFields(9) {
                putDetail("left", left)
                putDetail("right", right)
                putDetail("style", rightStyle)
                putDetail("table", if (key.tight) "tight" else "display-text")
                putDetail("kind", glue.kind)
                putDetail("naturalPx", glue.naturalPx)
                putDetail("minimumPx", glue.minimumPx)
                putDetail("maximumPx", glue.maximumPx)
                putDetail("priority", glue.priority)
            }.also { spacing.details = it }
            MathLayoutDecision("TeXMathAtomSpacing", range, details)
        }
        return glue
    }

    fun recordExplicit(
        node: MathExplicitSpace,
        style: MathStyle,
        size: Float,
        unvalidatedAdvance: Float,
        advance: Float,
        width: Float,
    ) {
        log.record {
            val cache = explicit ?: HashMap<ExplicitSpaceKey, Map<String, String>>(4).also { explicit = it }
            // The dimension limit is fixed for the pass. Validation still runs at every source range.
            val key = ExplicitSpaceKey(node.command, node.mu, style, size)
            val details = cache.getOrPut(key) {
                log.decisionFields(8) {
                    putDetail("command", node.command)
                    putDetail("mu", node.mu)
                    putDetail("style", style)
                    putDetail("fontSizePx", size)
                    putDetail("advancePx", unvalidatedAdvance)
                    putDetail("acceptedAdvancePx", advance)
                    putDetail("boxWidthPx", width)
                    putDetail("policy", if (advance < 0f) "TeXFixedSignedMuKern" else "NamedTeXMuSkip")
                }
            }
            MathLayoutDecision("TeXExplicitMathSpace", node.range, details)
        }
    }
}

internal fun MathLayoutPass.atomGlue(
    left: MathAtomClass,
    right: MathAtomClass,
    rightStyle: MathStyle,
    range: SourceRange,
): MathGlueAdjustment = spacing.between(left, right, rightStyle, fontSize(rightStyle) / TEX_MU_PER_EM, range)

internal fun MathLayoutPass.layoutExplicitSpace(node: MathExplicitSpace, style: MathStyle): LaidNode {
    val size = fontSize(style)
    val unvalidatedAdvance = node.mu * size / TEX_MU_PER_EM
    val advance = validatedResolvedDimension(unvalidatedAdvance, node.range) { "${node.mu}mu" } ?: 0f
    val width = advance.coerceAtLeast(0f)
    spacing.recordExplicit(node, style, size, unvalidatedAdvance, advance, width)
    return LaidNode(
        node = node,
        box = emptyBox(node.range, width, MathTeXCleanBoxPolicy.CompletedLayoutBox),
        atomClass = MathAtomClass.Ordinary,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
        horizontalKernPx = advance.coerceAtMost(0f),
    )
}

private fun AtomSpacingKey.resolveGlue(): MathGlueAdjustment {
    val kind = TeXMathSpacing.kind(left, right, tight)
    val priority = adjustmentPriority(left, right)
    // TeX's thinmuskip/thickmuskip are shrink-free, but an inline formula justified inside a CJK
    // line lets its relation and punctuation spaces fully compress (shrink to zero, like binary's
    // medmuskip) as well as stretch, so a break-trailing space is equally shrinkable and
    // discardable. Deliberate deviation from TeX; see MathGeometryAuditTest.
    return when (kind) {
        MathGlueKind.None -> MathGlueAdjustment.Zero
        MathGlueKind.Thin -> if (priority == MathAdjustmentPriority.Punctuation) {
            glue(kind, 3f * mu, 0f, 6f * mu, priority)
        } else {
            glue(kind, 3f * mu, 3f * mu, 3f * mu, priority)
        }
        MathGlueKind.Medium -> glue(kind, 4f * mu, 0f, 6f * mu, priority)
        MathGlueKind.Thick -> glue(kind, 5f * mu, 0f, 10f * mu, priority)
    }
}

private fun glue(
    kind: MathGlueKind,
    natural: Float,
    minimum: Float,
    maximum: Float,
    priority: MathAdjustmentPriority,
): MathGlueAdjustment = MathGlueAdjustment(
    kind,
    natural,
    minimum,
    maximum,
    natural - minimum,
    maximum - natural,
    priority,
)

internal fun adjustmentPriority(left: MathAtomClass, right: MathAtomClass?): MathAdjustmentPriority = when {
    left == MathAtomClass.Punctuation -> MathAdjustmentPriority.Punctuation
    left == MathAtomClass.Relation || right == MathAtomClass.Relation -> MathAdjustmentPriority.Relation
    left == MathAtomClass.Binary || right == MathAtomClass.Binary -> MathAdjustmentPriority.BinaryOperator
    else -> MathAdjustmentPriority.Other
}
