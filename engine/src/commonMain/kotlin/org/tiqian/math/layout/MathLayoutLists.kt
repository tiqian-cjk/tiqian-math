package org.tiqian.math.layout

import org.tiqian.math.core.*

internal class HorizontalItem(
    val node: MathNode,
    val laid: LaidNode,
    val glueBefore: MathGlueAdjustment,
    val atomClass: MathAtomClass,
) {
    val leadingKernPx: Float get() = laid.horizontalKernPx
    val trailingItalicCorrectionPx = laid.italicCorrectionPx.coerceAtLeast(0f)
}

internal class HorizontalLayout(val laid: LaidNode, val items: List<HorizontalItem>)

internal fun MathLayoutPass.layoutList(
    list: MathList,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride? = null,
): HorizontalLayout {
    val pending = resolveListScopes(list, style, alphabetOverride)
    if (decisionLog.recording) recordOrdSequences(pending)
    val items = layoutHorizontalItems(pending, list.range)
    if (decisionLog.recording) recordItalicCorrections(items)

    val single = items.singleOrNull()
    return HorizontalLayout(
        LaidNode(
            list,
            composeHorizontalBox(items, list.range),
            single?.atomClass ?: MathAtomClass.Ordinary,
            0f,
            style,
            single?.laid?.scriptBaseKind ?: ScriptBaseKind.CompoundBox,
        ),
        items,
    )
}

private fun MathLayoutPass.composeHorizontalBox(items: List<HorizontalItem>, range: SourceRange): MathBox {
    val single = items.singleOrNull()
    // A TeX group has already completed this exact horizontal composition, including
    // origin translation, ordered clean-box evidence and construction group ownership.
    // Other noad types can have different logical metrics even at the same origin.
    if (single != null && single.node is MathGroup && single.leadingKernPx == 0f &&
        single.glueBefore == MathGlueAdjustment.Zero && single.trailingItalicCorrectionPx == 0f
    ) {
        return single.laid.box.copy(range = range)
    }

    fun complete(
        width: Float,
        glyphs: List<MathGlyphPlacement>,
        rules: List<MathRulePlacement>,
        hosts: List<MathHostTextPlacement>,
    ) = geometryExtentsPreservingLogicalChildren(
        width.coerceAtLeast(0f), glyphs, rules, range, items,
        hostTextRuns = hosts,
        boxOf = { it.laid.box },
        baselineOf = { 0f },
    )

    // A single noad still needs horizontal completion. Reuse its placement lists
    // when translation leaves them intact, particularly for nested fractions and roots.
    if (single != null) {
        val box = single.laid.box
        val origin = 0f + single.leadingKernPx + single.glueBefore.naturalPx
        return complete(
            origin + (box.width + single.trailingItalicCorrectionPx),
            box.glyphs.mapChanged { it.translated(origin, 0f) },
            box.rules.mapChanged { it.translated(origin, 0f) },
            box.hostTextRuns.mapChanged { it.translated(origin, 0f) },
        )
    }

    var x = 0f
    val glyphs = ArrayList<MathGlyphPlacement>(items.size)
    val hostTextRuns = mutableListOf<MathHostTextPlacement>()
    val rules = mutableListOf<MathRulePlacement>()
    for (item in items) {
        x += item.leadingKernPx
        x += item.glueBefore.naturalPx
        val box = item.laid.box
        box.glyphs.mapTo(glyphs) { it.translated(x, 0f) }
        if (box.hostTextRuns.isNotEmpty()) box.hostTextRuns.mapTo(hostTextRuns) { it.translated(x, 0f) }
        if (box.rules.isNotEmpty()) box.rules.mapTo(rules) { it.translated(x, 0f) }
        x += box.width + item.trailingItalicCorrectionPx
    }
    return complete(x, glyphs, rules, hostTextRuns)
}

/**
 * Visit cancellations in source order after layout and before pair spacing. The only
 * outstanding binary is the previous non-space atom. A left cancellation immediately
 * changes its class for the next atom, even across explicit glue and kerns.
 */
internal inline fun visitBinaryCancellations(
    size: Int,
    classAt: (Int) -> MathAtomClass?,
    cancel: (Int) -> Unit,
) {
    var previous = -1
    var left: MathAtomClass? = null
    for (index in 0 until size) {
        val current = classAt(index) ?: continue
        if (left == MathAtomClass.Binary && current in binaryRightCanceller) {
            cancel(previous)
            left = MathAtomClass.Ordinary
        }
        left = if (current == MathAtomClass.Binary && (left == null || left in binaryLeftCanceller)) {
            cancel(index)
            MathAtomClass.Ordinary
        } else current
        previous = index
    }
    if (left == MathAtomClass.Binary) cancel(previous)
}

private fun MathLayoutPass.layoutHorizontalItems(
    pending: ScopedMathList,
    range: SourceRange,
): List<HorizontalItem> {
    val nodes = pending.nodes
    if (nodes.isEmpty()) return emptyList()
    val laid = Array(nodes.size) { index ->
        val scope = pending.scopeAt(index)
        withUserSizeScale(scope.sizeScale) {
            val result = layoutNode(nodes[index], scope.style, scope.alphabetOverride)
            val color = scope.paintColor
            if (color == null) result else result.withBox(result.box.withInheritedPaintColor(color))
        }
    }
    var cancelled: BooleanArray? = null
    visitBinaryCancellations(
        nodes.size,
        classAt = { if (nodes[it] is MathExplicitSpace) null else laid[it].atomClass },
    ) { index ->
        val marks = cancelled ?: BooleanArray(nodes.size).also { cancelled = it }
        marks[index] = true
        decisionLog.record("TeXBinaryAtomReclassification", nodes[index].range, capacity = 3) {
            putDetail("from", MathAtomClass.Binary)
            putDetail("to", MathAtomClass.Ordinary)
            putDetail("listRange", "${range.start}..${range.endExclusive}")
        }
    }

    var previous: HorizontalItem? = null
    val items = ArrayList<HorizontalItem>(nodes.size)
    for (index in nodes.indices) {
        val node = nodes[index]
        val current = laid[index]
        val rightClass = if (cancelled?.get(index) == true) MathAtomClass.Ordinary else current.atomClass
        val left = previous
        val glue = when {
            node is MathExplicitSpace || left == null -> MathGlueAdjustment.Zero
            // A fullwidth separator already ends with its blank half.
            (left.node as? MathText)?.isCjkClauseSeparator == true -> MathGlueAdjustment.Zero
            // Pair glue uses the size context of its right atom.
            else -> withUserSizeScale(pending.scopeAt(index).sizeScale) {
                atomGlue(left.atomClass, rightClass, current.style, node.range)
            }
        }
        val item = HorizontalItem(node, current, glue, rightClass)
        if (node !is MathExplicitSpace) previous = item
        items.add(item)
    }
    return items
}

/** Explanations follow all spacing decisions, in source order. The next real noad only moves forward. */
private fun MathLayoutPass.recordItalicCorrections(items: List<HorizontalItem>) {
    var next = 0
    items.forEachIndexed { index, item ->
        val correction = item.trailingItalicCorrectionPx
        if (correction > 0f) {
            next = maxOf(next, index + 1)
            while (next < items.size && items[next].node is MathExplicitSpace) next++
            val rightClass = items.getOrNull(next)?.atomClass
            decisionLog.record("OpenTypeItalicCorrectionBoundary", item.node.range, capacity = 4) {
                putDetail("rightClass", rightClass)
                putDetail("correctionPx", correction)
                putDetail("owner", when (item.node) {
                    is MathList -> "compatible-ord-run-final-glyph"
                    is MathOperator -> "operator-noad"
                    else -> "character-noad"
                })
                putDetail("policy", "nucleus-owned-not-next-atom-classified")
            }
        }
    }
}

private fun MathLayoutPass.recordOrdSequences(pending: ScopedMathList) {
    val nodes = pending.nodes
    var index = 0
    while (index < nodes.lastIndex) {
        val first = pending.scopeAt(index)
        val firstSymbol = nodes[index] as? MathSymbol
        if (firstSymbol?.atomClass != MathAtomClass.Ordinary) {
            index += 1
            continue
        }
        val family = firstSymbol.effectiveFamily(first.alphabetOverride)
        val alphabet = firstSymbol.effectiveAlphabet(first.alphabetOverride)
        var endExclusive = index + 1
        while (endExclusive < nodes.size) {
            val symbol = nodes[endExclusive] as? MathSymbol ?: break
            val candidate = pending.scopeAt(endExclusive)
            if (
                symbol.atomClass != MathAtomClass.Ordinary ||
                candidate.style != first.style ||
                candidate.paintColor != first.paintColor ||
                candidate.sizeScale != first.sizeScale
            ) break
            if (symbol.effectiveFamily(candidate.alphabetOverride) != family ||
                symbol.effectiveAlphabet(candidate.alphabetOverride) != alphabet
            ) break
            endExclusive += 1
        }
        if (endExclusive - index >= 2) {
            decisionLog.record(
                "XeTeXNativeMathOrdNoadSequence",
                nodes[index].range.cover(nodes[endExclusive - 1].range),
                capacity = 6,
            ) {
                putDetail("noadCount", endExclusive - index)
                putDetail("family", family)
                putDetail("alphabet", alphabet)
                putDetail("style", first.style)
                putDetail("shapingPolicy", "OneNativeMathGlyphFieldPerSourceNoad")
                putDetail("italicCorrectionPolicy", "EachCompletedNoadOwnsItsCorrection")
            }
        }
        index = endExclusive
    }
}

// Equal styles can have different em sizes under a LaTeX size declaration. Keep the
// actual mu with the full style, including crampedness recorded in the explanation.
internal data class AtomSpacingKey(
    val left: MathAtomClass,
    val right: MathAtomClass,
    val rightStyle: MathStyle,
    val mu: Float,
)

internal class AtomSpacing(val glue: MathGlueAdjustment, val details: Map<String, String>)

internal fun MathLayoutPass.atomGlue(
    left: MathAtomClass,
    right: MathAtomClass,
    rightStyle: MathStyle,
    range: SourceRange,
): MathGlueAdjustment {
    val key = AtomSpacingKey(left, right, rightStyle, fontSize(rightStyle) / 18f)
    val spacing = atomSpacings.getOrPut(key) { resolveAtomSpacing(key) }
    // Only the immutable payload is shared. Each boundary keeps its own range and replay order.
    decisionLog.record { MathLayoutDecision("TeXMathAtomSpacing", range, spacing.details) }
    return spacing.glue
}

private fun MathLayoutPass.resolveAtomSpacing(key: AtomSpacingKey): AtomSpacing {
    val (left, right, rightStyle, mu) = key
    val tight = rightStyle.level == MathStyleLevel.Script || rightStyle.level == MathStyleLevel.ScriptScript
    val kind = TeXMathSpacing.kind(left, right, tight)
    val priority = adjustmentPriority(left, right)
    // TeX's thinmuskip/thickmuskip are shrink-free, but an inline formula justified inside a CJK
    // line lets its relation and punctuation spaces fully compress (shrink to zero, like binary's
    // medmuskip) as well as stretch, so a break-trailing space is equally shrinkable and
    // discardable. Deliberate deviation from TeX; see MathGeometryAuditTest.
    val glue = when (kind) {
        MathGlueKind.None -> MathGlueAdjustment.Zero
        MathGlueKind.Thin -> if (priority == MathAdjustmentPriority.Punctuation) {
            glue(kind, 3f * mu, 0f, 6f * mu, priority)
        } else {
            glue(kind, 3f * mu, 3f * mu, 3f * mu, priority)
        }
        MathGlueKind.Medium -> glue(kind, 4f * mu, 0f, 6f * mu, priority)
        MathGlueKind.Thick -> glue(kind, 5f * mu, 0f, 10f * mu, priority)
    }
    val details = buildMap(9) {
        put("left", left.toString())
        put("right", right.toString())
        put("style", rightStyle.toString())
        put("table", if (tight) "tight" else "display-text")
        put("kind", kind.toString())
        put("naturalPx", glue.naturalPx.toString())
        put("minimumPx", glue.minimumPx.toString())
        put("maximumPx", glue.maximumPx.toString())
        put("priority", glue.priority.toString())
    }
    return AtomSpacing(glue, details)
}

internal fun MathLayoutPass.glue(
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

internal fun MathLayoutPass.adjustmentPriority(left: MathAtomClass, right: MathAtomClass?): MathAdjustmentPriority = when {
    left == MathAtomClass.Punctuation -> MathAdjustmentPriority.Punctuation
    left == MathAtomClass.Relation || right == MathAtomClass.Relation -> MathAdjustmentPriority.Relation
    left == MathAtomClass.Binary || right == MathAtomClass.Binary -> MathAdjustmentPriority.BinaryOperator
    else -> MathAdjustmentPriority.Other
}
