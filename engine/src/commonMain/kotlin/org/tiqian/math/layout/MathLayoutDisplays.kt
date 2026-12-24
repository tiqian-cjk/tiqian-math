package org.tiqian.math.layout

import org.tiqian.math.core.*
import org.tiqian.math.layout.MathLayoutPass.LaidNode
import org.tiqian.math.layout.MathLayoutPass.MathAlphabetOverride

internal fun MathLayoutPass.layoutDisplayEnvironment(
    node: MathDisplayEnvironment,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val displayStyle = MathStyle.Display
    val body = layoutNode(node.body, displayStyle, alphabetOverride)
    val explicitTag = node.tag
    val box = if (explicitTag == null) {
        body.box.copy(range = node.range)
    } else {
        completeTaggedEquationBox(
            body = body.box,
            tag = explicitTag,
            style = displayStyle,
            range = node.range,
            layoutRole = "SingleDisplayEnvironment",
            centeredBesideMultiline = node.body.isSplitDisplayBody(),
            shiftedTagMustClearCompletedBody = node.body.isCompletedBoxedField(),
        )
    }
    decision(
        "MarkdownMathDisplayEnvironment",
        node.range,
        "environment" to node.kind.sourceName,
        "layoutRole" to if (node.kind.alignment) "DisplayAlignment" else "SingleDisplayEquation",
        "entryStyle" to displayStyle,
        "sourceRequestsNumbering" to node.kind.sourceRequestsNumbering,
        "numberingPolicy" to "SuppressedByMarkdownFormulaHost",
        "explicitTag" to (node.tag != null),
        "atomClass" to "NoneAtDocumentLevel",
        "groupBreakPolicy" to "ExplicitRowsOnly",
        "policy" to "AmsmathDisplayWrapperWithIntrinsicFormulaBox",
    )
    return LaidNode(
        node = node,
        box = box,
        atomClass = MathAtomClass.Ordinary,
        italicCorrectionPx = 0f,
        style = displayStyle,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

private fun MathNode.isSplitDisplayBody(): Boolean = when (this) {
    is MathTable -> environment == MathTableEnvironment.Split
    is MathList -> children.singleOrNull()?.isSplitDisplayBody() == true
    is MathGroup -> body.isSplitDisplayBody()
    else -> false
}

private fun MathNode.isCompletedBoxedField(): Boolean = when (this) {
    is MathBoxed -> true
    is MathList -> children.singleOrNull()?.isCompletedBoxedField() == true
    is MathGroup -> body.isCompletedBoxedField()
    else -> false
}

/**
 * OperatorJunctionRowsRejoin: TeX has no automatic display line breaking, so an author's `\\`
 * inside a single formula is a print-width workaround — recognizable by a binary or relation
 * operator at the junction (the previous row trails with one, or the next row leads with one).
 * Under the electronic-reading extension such rows are rejoined into one logical formula and
 * re-broken responsively for the actual viewport; the junction's row separator and explicit
 * `\\[dim]` spacing are print hints subsumed by that re-break. A junction without an explicit
 * operator separates genuinely parallel formulas and is always preserved, as is any junction
 * after a tagged row — the tag completes its formula.
 */
internal fun rejoinOperatorJunctionRows(
    rows: List<MathDisplayRow>,
    anyOverflows: (List<MathDisplayRow>) -> Boolean,
): List<MathDisplayRow> {
    if (rows.size < 2) return rows
    fun meaningful(node: MathNode) = node !is MathStyleDeclaration && node !is MathAlphabetDeclaration
    fun MathNode?.joins(trailing: Boolean) = when ((this as? MathSymbol)?.atomClass) {
        MathAtomClass.Binary, MathAtomClass.Relation -> true
        // A comma after a formula can introduce its condition on the next row.
        MathAtomClass.Punctuation -> trailing
        else -> false
    }

    // Only the last meaningful node of the run can affect its next junction. An empty or
    // declaration-only continuation keeps that edge. Delay copying children until a run wins.
    val runs = mutableListOf<IntRange>()
    var start = 0
    var tail: MathNode? = null
    for ((index, row) in rows.withIndex()) {
        val children = row.body.children
        val joins = index > 0 && rows[index - 1].tag == null &&
            (tail.joins(trailing = true) || children.firstOrNull(::meaningful).joins(trailing = false))
        if (!joins && index > 0) {
            runs += start until index
            start = index
            tail = null
        }
        tail = children.lastOrNull(::meaningful) ?: tail
    }
    runs += start..rows.lastIndex
    if (runs.size == rows.size || !anyOverflows(rowsToProbe(rows, runs))) return rows

    return runs.map { run ->
        val first = rows[run.first]
        if (run.first == run.last) return@map first
        val last = rows[run.last]
        last.copy(
            body = MathList(
                children = run.flatMap { rows[it].body.children },
                range = SourceRange(first.body.range.start, last.body.range.endExclusive),
            ),
            range = SourceRange(first.range.start, last.range.endExclusive),
        )
    }
}

private fun rowsToProbe(rows: List<MathDisplayRow>, runs: List<IntRange>): List<MathDisplayRow> {
    if ((1..rows.lastIndex).all { rows[it - 1].range.endExclusive < rows[it].range.start }) {
        return buildList {
            for (run in runs) {
                if (run.first != run.last) for (index in run) add(rows[index])
            }
        }
    }

    // Macro literals share the invocation range, while arguments retain their own ranges.
    // Preserve strict source containment even when ranges overlap or arrive out of order.
    // Of the runs starting no later than a row, only the furthest end matters (earliest start
    // wins ties). Probe the selected rows in author order to preserve resource accounting.
    val spans = runs.map { SourceRange(rows[it.first].range.start, rows[it.last].range.endExclusive) }
        .sortedBy { it.start }
    val covered = mutableSetOf<SourceRange>()
    var next = 0
    var outer: SourceRange? = null
    for (row in rows.sortedBy { it.range.start }) {
        while (next < spans.size && spans[next].start <= row.range.start) {
            val span = spans[next++]
            if (outer == null || span.endExclusive > outer.endExclusive) outer = span
        }
        if (outer != null && outer != row.range && outer.endExclusive >= row.range.endExclusive) {
            covered += row.range
        }
    }
    return rows.filter { it.range in covered }.ifEmpty { rows }
}

internal fun MathLayoutPass.layoutDisplayRows(
    node: MathDisplayRows,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    if (formulaMode != MathMode.Display) {
        diagnostics += MathDiagnostic(
            DiagnosticCode.ExplicitMultilineRequiresDisplay,
            "Top-level \\\\ rows require display math mode",
            node.range,
        )
    }
    val viewport = displayWidthPx
    val rows = if (softWrapDisplay && viewport != null) {
        rejoinOperatorJunctionRows(node.rows) { candidates ->
            probeLayout {
                candidates.any { row ->
                    layoutList(row.body, MathStyle.Display, alphabetOverride)
                        .laid.box.visualWidth > viewport + DISPLAY_GEOMETRY_EPSILON_PX
                }
            }
        }
    } else {
        node.rows
    }
    var carriedStyle: MathStyleDeclaration? = null
    var carriedAlphabet: MathAlphabetDeclaration? = null
    val tableRows = rows.map { row ->
        val breakableBody = unwrapWholeFormulaGroups(row.body)
        val children = if (carriedStyle == null && carriedAlphabet == null) {
            breakableBody.children
        } else {
            listOfNotNull(carriedStyle, carriedAlphabet) + breakableBody.children
        }
        val syntheticBody = if (children === row.body.children) row.body else MathList(children, row.body.range)
        row.body.children.forEach { child ->
            when (child) {
                is MathStyleDeclaration -> carriedStyle = child
                is MathAlphabetDeclaration -> carriedAlphabet = child
                else -> Unit
            }
        }
        MathTableRow(
            cells = listOf(MathTableCell(syntheticBody, range = row.body.range)),
            rowSeparatorRange = row.rowSeparatorRange,
            additionalSpacing = row.additionalSpacing,
            range = row.range,
            tag = row.tag,
        )
    }
    val syntheticTable = MathTable(
        environmentName = "markdown-display-rows",
        environment = MathTableEnvironment.Aligned,
        rows = tableRows,
        columnAlignments = listOf(MathTableColumnAlignment.Center),
        beginCommandRange = SourceRange(node.range.start, node.range.start),
        beginNameRange = SourceRange(node.range.start, node.range.start),
        endCommandRange = null,
        endNameRange = null,
        range = node.range,
    )
    var responsiveRowCount = 0
    val rowLayouts = tableRows.mapIndexed { rowIndex, tableRow ->
        val cell = tableRow.cells.single()
        // The single tagged row is completed by completeTaggedEquationBox below, which drains
        // pinned clauses; only under that guarantee may nested producers pin.
        taggedDisplay.expectCompletion(rows.size == 1 && rows[rowIndex].tag != null)
        val horizontal = layoutList(cell.body, MathStyle.Display, alphabetOverride)
        val unbroken = horizontal.laid.box
        val viewportWidth = displayWidthPx
        val sourceRow = rows[rowIndex]
        val sourceTag = sourceRow.tag
        // An overwide row wraps within itself regardless of a row tag: the author's row
        // structure is preserved, and completeTaggedRows already clears a shifted tag below the
        // completed table bottom, which covers a row that became a multi-line block.
        val mayWrapThisRow = softWrapDisplay && viewportWidth != null &&
            unbroken.visualWidth > viewportWidth + DISPLAY_GEOMETRY_EPSILON_PX
        val resolved = if (mayWrapThisRow) {
            responsiveRowCount++
            resolveSoftWrappedDisplayBody(
                horizontal = horizontal,
                style = MathStyle.Display,
                range = sourceRow.body.range,
                targetWidthPx = viewportWidth,
                decisionName = if (sourceTag == null) {
                    "ExplicitDisplayRowLineBreak"
                } else {
                    "TaggedDisplayBodyLineBreak"
                },
                recordTaggedDisplayBaseline = sourceTag != null,
                // Only a single-row display owns the tagged replay that can host pinned clauses;
                // rows inside a multi-row table keep their clause lines in the scrolled body.
                pinClausesToViewport = rows.size == 1 && sourceTag != null,
            )
        } else {
            unbroken
        }
        if (mayWrapThisRow && rows.size == 1 && sourceTag != null) {
            val completed = completeTaggedEquationBox(
                body = resolved,
                tag = sourceTag,
                style = MathStyle.Display,
                range = node.range,
                layoutRole = "MarkdownExplicitDisplayRows",
                centeredBesideMultiline = false,
                responsiveBodyViewportWidthPx = viewportWidth,
                shiftedTagMustClearCompletedBody = sourceRow.body.isCompletedBoxedField(),
            )
            explicitDisplayRowsDecision(node, rows.size, responsiveRowCount)
            return LaidNode(
                node = node,
                box = completed.copy(range = node.range),
                atomClass = MathAtomClass.Ordinary,
                italicCorrectionPx = 0f,
                style = MathStyle.Display,
                scriptBaseKind = ScriptBaseKind.CompoundBox,
            )
        }
        listOf(resolved)
    }
    val table = placeTable(syntheticTable, MathStyle.Display, MathStyle.Display, rowLayouts)
    explicitDisplayRowsDecision(node, rows.size, responsiveRowCount)
    return LaidNode(
        node = node,
        box = table,
        atomClass = MathAtomClass.Ordinary,
        italicCorrectionPx = 0f,
        style = MathStyle.Display,
        scriptBaseKind = ScriptBaseKind.CompoundBox,
    )
}

private fun MathLayoutPass.explicitDisplayRowsDecision(
    node: MathDisplayRows,
    layoutRowCount: Int,
    responsiveRowCount: Int,
) {
    decision(
        "MarkdownExplicitDisplayRows",
        node.range,
        "authorRowCount" to node.rows.size,
        "rowCount" to layoutRowCount,
        "rowJoinPolicy" to if (layoutRowCount < node.rows.size) {
            "OperatorJunctionRowsRejoin"
        } else {
            "AuthorRowsPreserved"
        },
        "entryMode" to formulaMode,
        "entryStyle" to MathStyle.Display,
        "rowAlignment" to "CenteredIndependentlyAtMaximumAdvance",
        "rowKernel" to "AmsmathAlignedStrutAndBaselineGap",
        "styleDeclarationPolicy" to "ContainingListDeclarationsCarryAcrossRows",
        "trailingSeparatorCreatesVisibleRow" to false,
        "responsiveRowCount" to responsiveRowCount,
        "groupBreakPolicy" to if (responsiveRowCount > 0) {
            "ExplicitRowsWithResponsiveLegalBreaksInsideOverwideRows"
        } else {
            "ExplicitRowsOnlyNoAutomaticInternalBreak"
        },
        "dialect" to "MarkdownDisplayKaTeXCompatibilityExtension",
    )
}

internal fun MathLayoutPass.layoutTaggedEquation(
    node: MathTaggedEquation,
    alphabetOverride: MathAlphabetOverride?,
): LaidNode {
    val style = MathStyle.Display
    val tagBox = layoutEquationTagBox(node.tag, style)
    taggedDisplay.expectCompletion(true)
    val bodyLayout = layoutList(node.body, style, alphabetOverride)
    val body = resolveSoftWrappedDisplayBody(
        horizontal = bodyLayout,
        style = style,
        range = node.body.range,
        targetWidthPx = displayWidthPx,
        decisionName = "TaggedDisplayBodyLineBreak",
        recordTaggedDisplayBaseline = true,
        pinClausesToViewport = true,
    )
    val box = completeTaggedEquationBox(
        body = body,
        tag = node.tag,
        tagBox = tagBox,
        style = style,
        range = node.range,
        layoutRole = "TopLevelMarkdownDisplay",
        centeredBesideMultiline = false,
        responsiveBodyViewportWidthPx = displayWidthPx.takeIf { softWrapDisplay },
        shiftedTagMustClearCompletedBody = node.body.isCompletedBoxedField(),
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
