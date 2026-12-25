package org.tiqian.math.layout

import org.tiqian.math.core.*

internal data class MathListScope(
    val style: MathStyle,
    val alphabetOverride: MathAlphabetOverride?,
    val paintColor: MathPaintColor? = null,
    /** Absolute size from a LaTeX declaration, or null to inherit the ambient size. */
    val sizeScale: Float? = null,
)

/** The usual declaration-free list uses its original nodes and one shared scope. */
internal class ScopedMathList(
    val nodes: List<MathNode>,
    private val initial: MathListScope,
    private val scopes: List<MathListScope>? = null,
) {
    fun scopeAt(index: Int): MathListScope = scopes?.get(index) ?: initial
}

private class ExpandedList(source: List<MathNode>, prefix: Int, initial: MathListScope) {
    val nodes = ArrayList<MathNode>(source.size)
    val scopes = ArrayList<MathListScope>(source.size)

    init {
        if (prefix > 0) for (node in source.subList(0, prefix)) add(node, initial)
    }

    fun add(node: MathNode, scope: MathListScope) {
        nodes.add(node)
        scopes.add(scope)
    }
}

internal fun MathLayoutPass.resolveListScopes(
    list: MathList,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): ScopedMathList {
    val initial = MathListScope(style, alphabetOverride)
    val expanded = expandDeclarations(list, initial)
    if (expanded != null) return ScopedMathList(expanded.nodes, initial, expanded.scopes)
    // Callers can supply a sequential List through the public AST. The following passes index it.
    val nodes = list.children
    return ScopedMathList(if (nodes is RandomAccess) nodes else nodes.toList(), initial)
}

/**
 * Start copying only at the first declaration or alphabet scope. Nested scopes share
 * the output lists, while their declarations cannot escape to the surrounding list.
 */
private fun MathLayoutPass.expandDeclarations(
    list: MathList,
    initial: MathListScope,
    output: ExpandedList? = null,
): ExpandedList? {
    var expanded = output
    var scope = initial
    for ((index, child) in list.children.withIndex()) {
        when (child) {
            is MathStyleDeclaration -> {
                val nextStyle = styleForLevel(child.requestedLevel)
                decisionLog.record("TeXMathStyleDeclaration", child.range, capacity = 3) {
                    putDetail("from", scope.style)
                    putDetail("to", nextStyle)
                    putDetail("listRange", "${list.range.start}..${list.range.endExclusive}")
                }
                scope = scope.copy(style = nextStyle)
            }
            is MathAlphabetDeclaration -> {
                scope = scope.copy(alphabetOverride = MathAlphabetOverride(child.family, child.alphabet))
                decisionLog.record("TeXMathAlphabetDeclaration", child.range, capacity = 4) {
                    putDetail("family", child.family)
                    putDetail("alphabet", child.alphabet)
                    putDetail("listRange", "${list.range.start}..${list.range.endExclusive}")
                    putDetail("policy", "LegacyTeXListDeclaration")
                }
            }
            is MathVersionDeclaration -> {
                val alphabet = scope.alphabetOverride ?: MathAlphabetOverride()
                scope = scope.copy(alphabetOverride = alphabet.copy(version = child.version))
                decisionLog.record("TeXMathVersionDeclaration", child.range, capacity = 4) {
                    putDetail("version", child.version)
                    putDetail("listRange", "${list.range.start}..${list.range.endExclusive}")
                    putDetail("scopePolicy", "TeXDeclarationUntilCurrentMathListGroupEnd")
                    putDetail("versionPolicy", "UnicodeMathBoldVersionCompatibilityForLegacyBf")
                }
            }
            is MathSizeDeclaration -> {
                val resolvedFontSizePx = baseFontSizePx * child.scale
                val accepted = if (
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
                scope = scope.copy(sizeScale = accepted)
                decisionLog.record("LatexSizeDeclaration", child.range, capacity = 7) {
                    putDetail("sourceName", child.sourceName)
                    putDetail("scale", child.scale)
                    putDetail("resolvedFontSizePx", resolvedFontSizePx)
                    putDetail("acceptedScale", accepted)
                    putDetail("listRange", "${list.range.start}..${list.range.endExclusive}")
                    putDetail("scopePolicy", "TeXDeclarationUntilCurrentMathListGroupEnd")
                    putDetail("scalePolicy", "AbsoluteLatexTenPointClassRatios")
                }
            }
            is MathColorDeclaration -> {
                scope = scope.copy(paintColor = child.color)
                decisionLog.record("XColorMathDeclaration", child.range, capacity = 7) {
                    putDetail("sourceName", child.sourceName)
                    putDetail("commandRange", child.commandRange)
                    putDetail("nameRange", child.nameRange)
                    putDetail("resolvedArgb", child.color.argb.toUInt().toString(16).padStart(8, '0'))
                    putDetail("listRange", "${list.range.start}..${list.range.endExclusive}")
                    putDetail("scopePolicy", "TeXDeclarationUntilCurrentMathListGroupEnd")
                    putDetail("resolutionPolicy", "XColorBaseNamesHtmlHexTripletsAndCssSvgKeywords")
                }
            }
            is MathAlphabetScope -> {
                val target = expanded ?: ExpandedList(list.children, index, initial)
                expanded = target
                val nestedScope = scope.copy(alphabetOverride = alphabetOverrideFor(child))
                when (val body = child.body) {
                    is MathGroup -> expandDeclarations(body.body, nestedScope, target)
                    is MathList -> expandDeclarations(body, nestedScope, target)
                    else -> target.add(body, nestedScope)
                }
                continue
            }
            else -> {
                expanded?.add(child, scope)
                continue
            }
        }
        if (expanded == null) expanded = ExpandedList(list.children, index, initial)
    }
    return expanded
}
