package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.layout.MathLayoutPass.LaidNode
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride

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

private class PendingHorizontalItem(
    val node: MathNode,
    val style: MathStyle,
    val alphabetOverride: MathAlphabetOverride?,
    val paintColor: MathPaintColor?,
    /** Absolute size override from a LaTeX size declaration; null inherits the ambient size. */
    val sizeScale: Float?,
)

internal fun MathLayoutPass.layoutList(
    list: MathList,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride? = null,
): HorizontalLayout {
    val pending = ArrayList<PendingHorizontalItem>(list.children.size)
    appendPendingChildren(list, style, alphabetOverride, null, null, pending)
    if (decisionLog.recording) recordOrdSequences(pending)
    val laid = layoutPendingItems(pending)
    val classes = resolveAtomClasses(pending, laid, list.range)
    val items = spaceHorizontalItems(pending, laid, classes)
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

/** Explicit glue and kerns never participate in TeX binary cancellation. */
private fun MathLayoutPass.resolveAtomClasses(
    pending: List<PendingHorizontalItem>,
    laid: List<LaidNode>,
    range: SourceRange,
): Array<MathAtomClass> {
    val classes = Array(laid.size) { laid[it].atomClass }
    var previous = -1
    for (index in laid.indices) {
        if (pending[index].node is MathExplicitSpace) continue
        val current = classes[index]
        if (previous >= 0 && classes[previous] == MathAtomClass.Binary && current in binaryRightCanceller) {
            classes[previous] = MathAtomClass.Ordinary
        }
        if (current == MathAtomClass.Binary && (previous < 0 || classes[previous] in binaryLeftCanceller)) {
            classes[index] = MathAtomClass.Ordinary
        }
        previous = index
    }
    if (previous >= 0 && classes[previous] == MathAtomClass.Binary) classes[previous] = MathAtomClass.Ordinary
    laid.indices.forEach { index ->
        if (laid[index].atomClass != classes[index]) {
            decision(
                "TeXBinaryAtomReclassification",
                pending[index].node.range,
                "from" to laid[index].atomClass,
                "to" to classes[index],
                "listRange" to "${range.start}..${range.endExclusive}",
            )
        }
    }

    return classes
}

private fun MathLayoutPass.spaceHorizontalItems(
    pending: List<PendingHorizontalItem>,
    laid: List<LaidNode>,
    classes: Array<MathAtomClass>,
): List<HorizontalItem> {
    var previous = -1
    return pending.mapIndexed { index, item ->
        val current = laid[index]
        val rightClass = classes[index]
        val glue = when {
            item.node is MathExplicitSpace || previous < 0 -> MathGlueAdjustment.Zero
            // A fullwidth separator already ends with its blank half.
            (pending[previous].node as? MathText)?.isCjkClauseSeparator == true -> MathGlueAdjustment.Zero
            // Pair glue uses the size context of its right atom.
            else -> withUserSizeScale(item.sizeScale) {
                atomGlue(classes[previous], rightClass, current.style, item.node.range)
            }
        }
        if (item.node !is MathExplicitSpace) previous = index
        HorizontalItem(item.node, current, glue, rightClass)
    }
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

/** Each alphabet scope inherits declarations and restores them on return, sharing only the output. */
private fun MathLayoutPass.appendPendingChildren(
    list: MathList,
    initialStyle: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
    paintColor: MathPaintColor?,
    sizeScale: Float?,
    pending: MutableList<PendingHorizontalItem>,
) {
    var currentStyle = initialStyle
    var currentAlphabetOverride = alphabetOverride
    var currentPaintColor = paintColor
    var currentSizeScale = sizeScale
    for (child in list.children) {
        when (child) {
            is MathStyleDeclaration -> {
                val nextStyle = styleForLevel(child.requestedLevel)
                decision(
                    "TeXMathStyleDeclaration",
                    child.range,
                    "from" to currentStyle,
                    "to" to nextStyle,
                    "listRange" to "${list.range.start}..${list.range.endExclusive}",
                )
                currentStyle = nextStyle
            }
            is MathAlphabetDeclaration -> {
                currentAlphabetOverride = MathAlphabetOverride(child.family, child.alphabet)
                decision(
                    "TeXMathAlphabetDeclaration",
                    child.range,
                    "family" to child.family,
                    "alphabet" to child.alphabet,
                    "listRange" to "${list.range.start}..${list.range.endExclusive}",
                    "policy" to "LegacyTeXListDeclaration",
                )
            }
            is MathVersionDeclaration -> {
                currentAlphabetOverride = (currentAlphabetOverride ?: MathAlphabetOverride()).copy(
                    version = child.version,
                )
                decision(
                    "TeXMathVersionDeclaration",
                    child.range,
                    "version" to child.version,
                    "listRange" to "${list.range.start}..${list.range.endExclusive}",
                    "scopePolicy" to "TeXDeclarationUntilCurrentMathListGroupEnd",
                    "versionPolicy" to "UnicodeMathBoldVersionCompatibilityForLegacyBf",
                )
            }
            is MathSizeDeclaration -> {
                val resolvedFontSizePx = baseFontSizePx * child.scale
                currentSizeScale = if (
                    validatedResolvedDimension(
                        sourceText = "\\${child.sourceName} font size",
                        resolvedPx = resolvedFontSizePx,
                        range = child.range,
                    ) != null
                ) {
                    child.scale
                } else {
                    1f
                }
                decision(
                    "LatexSizeDeclaration",
                    child.range,
                    "sourceName" to child.sourceName,
                    "scale" to child.scale,
                    "resolvedFontSizePx" to resolvedFontSizePx,
                    "acceptedScale" to currentSizeScale,
                    "listRange" to "${list.range.start}..${list.range.endExclusive}",
                    "scopePolicy" to "TeXDeclarationUntilCurrentMathListGroupEnd",
                    "scalePolicy" to "AbsoluteLatexTenPointClassRatios",
                )
            }
            is MathColorDeclaration -> {
                currentPaintColor = child.color
                decision(
                    "XColorMathDeclaration",
                    child.range,
                    "sourceName" to child.sourceName,
                    "commandRange" to child.commandRange,
                    "nameRange" to child.nameRange,
                    "resolvedArgb" to child.color.argb.toUInt().toString(16).padStart(8, '0'),
                    "listRange" to "${list.range.start}..${list.range.endExclusive}",
                    "scopePolicy" to "TeXDeclarationUntilCurrentMathListGroupEnd",
                    "resolutionPolicy" to "XColorBaseNamesHtmlHexTripletsAndCssSvgKeywords",
                )
            }
            is MathAlphabetScope -> {
                val override = alphabetOverrideFor(child)
                val body = child.body
                val nested = when (body) {
                    is MathGroup -> body.body
                    is MathList -> body
                    else -> null
                }
                if (nested != null) {
                    appendPendingChildren(nested, currentStyle, override, currentPaintColor, currentSizeScale, pending)
                } else {
                    pending += PendingHorizontalItem(body, currentStyle, override, currentPaintColor, currentSizeScale)
                }
            }
            else -> pending += PendingHorizontalItem(
                child, currentStyle, currentAlphabetOverride, currentPaintColor, currentSizeScale,
            )
        }
    }
}

private fun MathLayoutPass.recordOrdSequences(pending: List<PendingHorizontalItem>) {
    var index = 0
    while (index < pending.lastIndex) {
        val first = pending[index]
        val firstSymbol = first.node as? MathSymbol
        if (firstSymbol?.atomClass != MathAtomClass.Ordinary) {
            index += 1
            continue
        }
        val family = firstSymbol.effectiveFamily(first.alphabetOverride)
        val alphabet = firstSymbol.effectiveAlphabet(first.alphabetOverride)
        var endExclusive = index + 1
        while (endExclusive < pending.size) {
            val candidate = pending[endExclusive]
            val symbol = candidate.node as? MathSymbol ?: break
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
                pending[index].node.range.cover(pending[endExclusive - 1].node.range),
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

private fun MathLayoutPass.layoutPendingItems(pending: List<PendingHorizontalItem>): List<LaidNode> =
    pending.map { item ->
        withUserSizeScale(item.sizeScale) {
            val result = layoutNode(item.node, item.style, item.alphabetOverride)
            val color = item.paintColor
            if (color == null) result else result.copy(box = result.box.withInheritedPaintColor(color))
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
