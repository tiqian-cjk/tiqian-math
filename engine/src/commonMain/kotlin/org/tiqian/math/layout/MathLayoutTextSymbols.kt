package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.font.MathSymbolGlyphRequest
import org.tiqian.math.font.ResolvedMathSymbol
import org.tiqian.math.layout.MathLayoutPass.LaidNode
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride

internal fun MathLayoutPass.layoutAlphabetScopeNode(node: MathAlphabetScope, style: MathStyle): LaidNode =
    layoutScopedBody(node, node.body, style, alphabetOverrideFor(node))

internal fun MathLayoutPass.alphabetOverrideFor(node: MathAlphabetScope): MathAlphabetOverride {
    decision(
        "TeXMathAlphabetScope",
        node.range,
        "family" to node.family,
        "alphabet" to node.alphabet,
        "appliesTo" to MathFamilyBinding.Variable,
    )
    return MathAlphabetOverride(node.family, node.alphabet)
}

internal fun MathLayoutPass.layoutMathVersionScopeNode(node: MathVersionScope, style: MathStyle): LaidNode {
    val override = MathAlphabetOverride(version = node.version)
    decision(
        "TeXMathVersionScope",
        node.range,
        "version" to node.version,
        "appliesTo" to "AllMathAtoms",
        "glyphPolicy" to "FamilySpecificUnicodeMathAlphabetOrExplicitUnsupportedCapability",
    )
    return layoutScopedBody(node, node.body, style, override)
}

private fun MathLayoutPass.layoutScopedBody(
    scopeNode: MathNode,
    body: MathNode,
    style: MathStyle,
    override: MathAlphabetOverride,
): LaidNode {
    val horizontal = when (body) {
        is MathGroup -> layoutList(body.body, style, override)
        is MathList -> layoutList(body, style, override)
        else -> null
    }
    return if (horizontal != null) {
        val single = horizontal.items.singleOrNull()
        if (single?.node is MathSymbol) single.laid.copy(
            node = scopeNode,
            box = single.laid.box.copy(range = scopeNode.range),
        ) else horizontal.laid.copy(
            node = scopeNode,
            box = horizontal.laid.box.copy(range = scopeNode.range),
            atomClass = single?.atomClass ?: MathAtomClass.Ordinary,
            italicCorrectionPx = 0f,
            scriptBaseKind = single?.laid?.scriptBaseKind ?: ScriptBaseKind.CompoundBox,
        )
    } else {
        layoutNode(body, style, override).copy(node = scopeNode)
    }
}

internal fun MathLayoutPass.layoutSymbol(
    node: MathSymbol,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val size = fontSize(style)
    val request = symbolRequest(node, style, alphabetOverride)
    val resolved = glyphSource.resolveSymbol(request, size)
    return layoutResolvedSymbol(node, style, request, resolved)
}

internal fun MathLayoutPass.layoutResolvedSymbol(
    node: MathSymbol,
    style: MathStyle,
    request: MathSymbolGlyphRequest,
    resolved: ResolvedMathSymbol,
): LaidNode {
    val size = fontSize(style)
    val run = resolved.run
    if (!resolved.supported) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.UnsupportedMathAlphabet,
            "The selected formula-wide math face cannot resolve ${node.identity.debugName} " +
                "in ${request.family}/${request.alphabet}",
            node.range,
        )
    }
    if (run.missingGlyph) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.MissingGlyph,
            "The selected formula-wide math face has no ${request.family}/${request.alphabet} glyph " +
                "for ${node.identity.debugName}",
            node.range,
        )
    }
    val lastGlyph = run.glyphs.lastOrNull()
    val symbolMathFont = lastGlyph?.let { mathFontForFaceOrNull(it.faceId) }
    val italicCorrection = lastGlyph?.let { symbolMathFont?.italicCorrection(it.glyphId, size) } ?: 0f
    decisionLog.record { symbolDecisions.record(node, request, resolved, italicCorrection) }
    val placements = run.glyphs.map { glyph ->
        MathGlyphPlacement(
            glyphId = glyph.glyphId,
            x = glyph.x,
            baselineY = glyph.baselineOffsetPx,
            advance = glyph.advance,
            inkBounds = glyph.inkBounds.translated(glyph.x, glyph.baselineOffsetPx),
            fontSizePx = size,
            sourceRange = node.range,
            style = style,
            faceId = glyph.faceId,
            fontClass = glyph.fontClass,
            requestedWeight = glyph.requestedWeight,
            resolvedWeight = glyph.resolvedWeight,
            fallbackReason = glyph.fallbackReason,
        )
    }
    return LaidNode(
        node = node,
        box = geometryExtents(run.width, placements, emptyList(), node.range),
        atomClass = node.atomClass,
        italicCorrectionPx = italicCorrection,
        style = style,
        scriptBaseKind = when {
            placements.size != 1 -> ScriptBaseKind.CompoundBox
            symbolMathFont?.extendedShapeGlyphs?.contains(placements.single().glyphId) == true ->
                ScriptBaseKind.ExtendedShape
            else -> ScriptBaseKind.Character
        },
    )
}

internal fun MathLayoutPass.symbolRequest(
    node: MathSymbol,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): MathSymbolGlyphRequest = MathSymbolGlyphRequest(
    identity = node.identity,
    family = node.effectiveFamily(alphabetOverride),
    alphabet = node.effectiveAlphabet(alphabetOverride),
    style = style,
    sourceRange = node.range,
)

/** Sequence explanations and backend requests share the same family and alphabet rules. */
internal fun MathSymbol.effectiveFamily(override: MathAlphabetOverride?): MathFamily =
    if (override?.version == null && familyBinding == MathFamilyBinding.Variable) override?.family ?: family else family

internal fun MathSymbol.effectiveAlphabet(override: MathAlphabetOverride?): MathAlphabet =
    when (override?.version) {
        MathVersion.Bold -> when (family) {
            MathFamily.Letters -> MathAlphabet.BoldItalic
            MathFamily.Operators, MathFamily.Symbols, MathFamily.LargeSymbols -> MathAlphabet.Bold
        }
        null -> if (familyBinding == MathFamilyBinding.Variable) override?.alphabet ?: alphabet else alphabet
    }

/**
 * TexLogoComposition: `\TeX` / `\LaTeX` compose upright Operators-family letters with the
 * latex.ltx kerns — TeX: `T \kern-.1667em \lower.5ex E \kern-.125em X`; LaTeX prefixes
 * `L \kern-.36em` a script-size `A` raised so its top meets T's cap height, then `\kern-.15em`.
 * The ex lowering uses the font's OS/2 x-height like bbox `ex` units.
 */
internal fun MathLayoutPass.layoutTexLogo(
    node: MathTexLogo,
    style: MathStyle,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val em = fontSize(style)
    fun letter(ch: Char, scale: Float): MathBox = withUserSizeScale(userSizeScale * scale) {
        val symbol = MathSymbol(
            sourceText = ch.toString(),
            identity = MathSymbolIdentity.LatinLetter(ch),
            atomClass = MathAtomClass.Ordinary,
            family = MathFamily.Operators,
            familyBinding = MathFamilyBinding.Fixed,
            alphabet = MathAlphabet.Roman,
            range = node.commandRange,
        )
        layoutList(MathList(listOf(symbol), node.commandRange), style, alphabetOverride).laid.box
    }

    val t = letter('T', 1f)
    val e = letter('E', 1f)
    val x = letter('X', 1f)
    val exHeightPx = glyphSource.mathFont.xHeight
        ?.let { glyphSource.mathFont.scaleDesignUnits(it, em) }
        ?: (CM_EX_HEIGHT_EM * em)

    val placed = ArrayList<LayoutChild>(if (node.kind == MathTexLogoKind.Latex) 5 else 3)
    var pen = 0f
    if (node.kind == MathTexLogoKind.Latex) {
        val l = letter('L', 1f)
        val a = letter('A', 0.7f)
        placed += LayoutChild(l, pen, 0f)
        pen += l.width - 0.36f * em
        val aRaise = -(t.ascent - a.ascent)
        placed += LayoutChild(a, pen, aRaise)
        pen += a.width - 0.15f * em
    }
    placed += LayoutChild(t, pen, 0f)
    pen += t.width - 0.1667f * em
    placed += LayoutChild(e, pen, 0.5f * exHeightPx)
    pen += e.width - 0.125f * em
    placed += LayoutChild(x, pen, 0f)
    pen += x.width

    val box = placed.placeChildren { glyphs, rules, hosts ->
        geometryExtents(
            pen, glyphs, rules, node.range,
            constructionPaintGroups = placed.flatMap { it.box.constructionPaintGroups },
            hostTextRuns = hosts,
        )
    }
    decision(
        "TexLogoComposition",
        node.range,
        "kind" to node.kind.sourceName,
        "kernPolicy" to "LatexLtxKernAndRaiseRatios",
        "exSource" to if (glyphSource.mathFont.xHeight != null) "FontOs2XHeight" else "FallbackComputerModernExRatio",
    )
    return LaidNode(
        node = node,
        box = box,
        atomClass = MathAtomClass.Ordinary,
        italicCorrectionPx = 0f,
        style = style,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

/** Computer Modern's ex height (fontdimen5) as an em ratio, the classic fallback. */
private const val CM_EX_HEIGHT_EM = 0.4306f
