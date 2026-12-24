package org.tiqian.math.layout

/** Inspect the ranges and boundary metadata independently of display fitting and alignment. */
internal data class ResponsiveSelectedLine(
    val range: IntRange,
    val startingBoundary: ResponsiveBoundary?,
)

internal fun ResponsiveLineSelection.lines(): List<ResponsiveSelectedLine> =
    mapLines { _, range, boundary -> ResponsiveSelectedLine(range, boundary) }.asList()

internal val ResponsiveLinePlan.lines: List<ResponsiveSelectedLine> get() = selection.lines()
