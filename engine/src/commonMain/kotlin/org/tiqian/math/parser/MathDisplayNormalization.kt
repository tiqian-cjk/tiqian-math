package org.tiqian.math.parser

import org.tiqian.math.core.*

/** Explicit rows own their tags. A tag on a single, unbroken formula belongs to the whole display. */
internal fun ParserState.normalizeDisplay(root: MathList): MathList {
    var hasTag = false
    var hasEnvironment = false
    for (node in root.children) {
        when (node) {
            is MathExplicitRowBreak -> return foldDisplayRows(root)
            is MathEquationTag -> hasTag = true
            is MathDisplayEnvironment -> hasEnvironment = true
            is MathBoxed -> if (root.children.size == 1) return promoteBoxedTag(root, node)
            else -> Unit
        }
    }
    if (hasTag) {
        val (children, tag) = extractEquationTag(root.children)
        return taggedDisplay(root, children, checkNotNull(tag))
    }
    if (hasEnvironment && root.children.size > 1) reportMisplacedDisplays(root.children)
    return root
}

private fun ParserState.reportMisplacedDisplays(children: List<MathNode>) {
    for (child in children) {
        if (child !is MathDisplayEnvironment) continue
        diagnostics += MathDiagnostic(
            DiagnosticCode.MisplacedDisplayEnvironment,
            "Display environment ${child.kind.sourceName} must be the complete formula source",
            child.range,
        )
    }
}

private fun ParserState.foldDisplayRows(root: MathList): MathList {
    val rows = mutableListOf<MathDisplayRow>()
    var pending = mutableListOf<MathNode>()
    var rowStart = root.range.start
    var hasEnvironment = false

    fun finishRow(separator: MathExplicitRowBreak?, allowEmpty: Boolean) {
        if (pending.isEmpty() && !allowEmpty) return
        val bodyRange = pending.contentRange(rowStart)
        val (bodyChildren, tag) = extractEquationTag(pending)
        val cleanBodyRange = if (tag == null) bodyRange else bodyChildren.contentRange(bodyRange.start)
        rows += MathDisplayRow(
            body = MathList(bodyChildren, cleanBodyRange),
            rowSeparatorRange = separator?.separatorRange,
            additionalSpacing = separator?.additionalSpacing,
            range = bodyRange,
            tag = tag,
        )
        pending = mutableListOf()
        rowStart = separator?.additionalSpacing?.range?.endExclusive
            ?: separator?.separatorRange?.endExclusive
            ?: bodyRange.endExclusive
    }

    root.children.forEach { child ->
        if (child is MathExplicitRowBreak) {
            finishRow(child, allowEmpty = true)
        } else {
            if (child is MathDisplayEnvironment) hasEnvironment = true
            pending += child
        }
    }
    finishRow(separator = null, allowEmpty = rows.isEmpty())
    // Diagnose mixed display environments after all row-level tag diagnostics.
    if (hasEnvironment && (rows.size > 1 || rows.single().body.children.size > 1)) {
        for (row in rows) reportMisplacedDisplays(row.body.children)
    }
    return MathList(listOf(MathDisplayRows(rows, root.range)), root.range)
}

/** Only a tagged outer field can retain an empty final row as source evidence. */
internal fun ParserState.boxedField(command: MathToken, body: MathNode): MathBoxed {
    val range = command.range.cover(body.range)
    if (body !is MathGroup || body.body.children.none { it is MathExplicitRowBreak }) {
        return MathBoxed(body, command.range, range = range)
    }
    val children = body.body.children
    val terminal = (children.last() as? MathExplicitRowBreak)?.takeIf {
        structureDepth == 0 && children.any { child -> child is MathEquationTag }
    }
    val normalized = children.mapNotNull { child ->
        when {
            child === terminal -> null
            child is MathExplicitRowBreak -> {
                diagnostics += MathDiagnostic(
                    DiagnosticCode.UnexpectedRowSeparator,
                    "Only an empty final row separator is accepted inside a boxed display field",
                    child.range,
                )
                MathErrorNode(sourceSlice(child.range), child.range)
            }
            else -> child
        }
    }
    val group = body.copy(body = body.body.copy(children = normalized))
    return MathBoxed(group, command.range, terminal, range)
}

/**
 * Zhihu/MathJax input may put a row tag directly in the sole outermost boxed field.
 * Promote only that direct tag. A nested box or a box beside another atom keeps its body.
 */
private fun ParserState.promoteBoxedTag(root: MathList, boxed: MathBoxed): MathList {
    val group = boxed.body as? MathGroup ?: return root
    val (children, tag) = extractEquationTag(group.body.children)
    if (tag == null) return root
    val body = MathList(children, children.contentRange(group.body.range.start))
    val normalized = boxed.copy(body = group.copy(body = body))
    return taggedDisplay(root, listOf(normalized), tag)
}

private fun taggedDisplay(root: MathList, children: List<MathNode>, tag: MathEquationTag): MathList {
    val body = MathList(children, children.contentRange(root.range.start))
    return MathList(listOf(MathTaggedEquation(body, tag, root.range)), root.range)
}

private fun List<MathNode>.contentRange(insertion: Int): SourceRange =
    firstOrNull()?.range?.cover(last().range) ?: SourceRange(insertion, insertion)

/** Untagged rows retain their already completed child list. */
internal fun ParserState.extractEquationTag(nodes: List<MathNode>): Pair<List<MathNode>, MathEquationTag?> {
    val first = nodes.indexOfFirst { it is MathEquationTag }
    if (first < 0) return nodes to null
    val tag = nodes[first] as MathEquationTag
    val children = ArrayList<MathNode>(nodes.size - 1)
    if (first > 0) children.addAll(nodes.subList(0, first))
    for (index in first + 1 until nodes.size) {
        val node = nodes[index]
        if (node is MathEquationTag) {
            diagnostics += MathDiagnostic(
                DiagnosticCode.MultipleEquationTags,
                "A display row may contain only one equation tag",
                node.range,
            )
        } else {
            children += node
        }
    }
    return children to tag
}
