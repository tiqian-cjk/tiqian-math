package org.tiqian.math.layout

import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathBrokenLayout
import org.tiqian.math.core.MathInlineFragment
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathLineBreakPolicy

/**
 * Breathing leading (per edge, in em) added to a formula's ink extent when it is embedded inline in
 * a host paragraph, so a superscript's ink top does not touch the line above without paying for the
 * math font's full line box on every formula-bearing line.
 */
const val DefaultInlineInkLeadingEm: Float = 0.05f

private const val TaggedDisplayGeometryEpsilonPx: Float = 0.01f

data class MathPositionedBox(
    val box: MathBox,
    val x: Float,
    val baselineFromTop: Float,
) {
    init {
        requireValidPosition(x, baselineFromTop)
    }
}

private fun MathBox.positionSingle(x: Float, width: Float, height: Float, baseline: Float) =
    MathRenderPlan(listOf(MathPositionedBox(this, x, baseline)), width, height, baseline)

private fun requireValidPosition(x: Float, baselineFromTop: Float) {
    require(x.isFinite()) { "positioned box x must be finite" }
    require(baselineFromTop.isFinite()) { "positioned box baselineFromTop must be finite" }
}

private fun requireValidPlanWidth(width: Float) {
    require(width.isFinite() && width >= 0f) { "render plan width must be finite and non-negative" }
}

private fun requireValidMetrics(width: Float, height: Float, firstBaseline: Float) {
    requireValidPlanWidth(width)
    require(height.isFinite() && height >= 0f) { "render plan height must be finite and non-negative" }
    require(firstBaseline.isFinite() && firstBaseline >= 0f) {
        "render plan firstBaseline must be finite and non-negative"
    }
}

/** Host paragraph measurements without any retained glyphs, boxes or placements. */
data class MathRenderMetrics(val width: Float, val height: Float, val firstBaseline: Float) {
    init {
        requireValidMetrics(width, height, firstBaseline)
    }
}

/** Three-layer presentation geometry for an equation-tagged display formula. */
data class MathTaggedDisplayRenderPlans(
    val body: MathRenderPlan,
    val tags: MathRenderPlan,
    val pinnedClauses: MathRenderPlan?,
    val overlayWidthPx: Float,
    val rawBodyVisualLeftPx: Float,
    val rawBodyVisualRightPx: Float,
) {
    init {
        require(overlayWidthPx.isFinite() && overlayWidthPx >= 0f) {
            "overlayWidthPx must be finite and non-negative"
        }
        require(rawBodyVisualLeftPx.isFinite()) { "rawBodyVisualLeftPx must be finite" }
        require(rawBodyVisualRightPx.isFinite()) { "rawBodyVisualRightPx must be finite" }
    }
}

/**
 * Platform-neutral box placement plan consumed by every host frontend and canvas renderer.
 *
 * Frontends only map [width], [height], and [firstBaseline] to host layout containers and pass
 * [boxes] to the platform renderer; they do not recompute ink bounds, kerns, or line leading.
 */
data class MathRenderPlan(
    val boxes: List<MathPositionedBox>,
    val width: Float,
    val height: Float,
    val firstBaseline: Float,
) {
    init {
        requireValidMetrics(width, height, firstBaseline)
    }

    fun centeredIn(containerWidth: Float): MathRenderPlan {
        requireNonNegativeFinite(containerWidth, "containerWidth")
        if (width >= containerWidth) return this
        val offset = (containerWidth - width) / 2f
        return copy(
            boxes = boxes.map { it.copy(x = it.x + offset) },
            width = containerWidth,
        )
    }

    fun insetHorizontally(insetPx: Float): MathRenderPlan {
        requireNonNegativeFinite(insetPx, "insetPx")
        if (insetPx == 0f) return this
        return copy(
            boxes = boxes.map { it.copy(x = it.x + insetPx) },
            width = width + insetPx * 2f,
        )
    }

    companion object {
        fun unbroken(result: MathLayoutResult, minimumLineHeightPx: Float? = null): MathRenderPlan {
            requireOptionalNonNegativeFinite(minimumLineHeightPx, "minimumLineHeightPx")
            val metrics = result.lineMetrics.forInk(result.box.ascent, result.box.descent)
            val extraLeading = ((minimumLineHeightPx ?: 0f) - metrics.logicalHeightPx).coerceAtLeast(0f)
            val topLeading = extraLeading / 2f
            return MathRenderPlan(
                boxes = listOf(
                    MathPositionedBox(
                        result.box,
                        -result.box.visualLeft,
                        metrics.logicalAscentPx + topLeading,
                    ),
                ),
                width = result.box.visualWidth,
                height = metrics.logicalHeightPx + extraLeading,
                firstBaseline = metrics.logicalAscentPx + topLeading,
            )
        }

        fun fragment(
            result: MathLayoutResult,
            fragmentIndex: Int,
            minimumLineHeightPx: Float? = null,
        ): MathRenderPlan {
            requireValidFragmentIndex(result, fragmentIndex)
            requireOptionalNonNegativeFinite(minimumLineHeightPx, "minimumLineHeightPx")
            val fragment = result.fragments[fragmentIndex]
            val metrics = result.lineMetrics.forInk(fragment.box.ascent, fragment.box.descent)
            val extraLeading = ((minimumLineHeightPx ?: 0f) - metrics.logicalHeightPx).coerceAtLeast(0f)
            val topLeading = extraLeading / 2f
            val logicalLeft = fragment.leadingKernPx
            val visualLeft = minOf(0f, logicalLeft + fragment.box.inkBounds.left)
            val logicalRight = logicalLeft + fragment.box.width + fragment.trailingAdvancePx
            val visualRight = maxOf(logicalRight, logicalLeft + fragment.box.inkBounds.right)
            return MathRenderPlan(
                boxes = listOf(
                    MathPositionedBox(
                        fragment.box,
                        logicalLeft - visualLeft,
                        metrics.logicalAscentPx + topLeading,
                    ),
                ),
                width = visualRight - visualLeft,
                height = metrics.logicalHeightPx + extraLeading,
                firstBaseline = metrics.logicalAscentPx + topLeading,
            )
        }

        /**
         * Host-embedding geometry for the whole formula: vertical extent is the box's true ink plus
         * [leadingPx] on each edge, so the host line grows only for real ink (tall superscripts,
         * fractions, big operators), never for the math font's declared line box.
         */
        fun unbrokenInkTight(result: MathLayoutResult, leadingPx: Float): MathRenderPlan {
            requireNonNegativeFinite(leadingPx, "leadingPx")
            val box = result.box
            return inkTight(box, -box.visualLeft, box.visualWidth, leadingPx, box::positionSingle)
        }

        /** Same dimensions as [unbrokenInkTight], without building a drawing plan. */
        fun measureUnbrokenInkTight(result: MathLayoutResult, leadingPx: Float): MathRenderMetrics {
            requireNonNegativeFinite(leadingPx, "leadingPx")
            val box = result.box
            return inkTight(box, -box.visualLeft, box.visualWidth, leadingPx, ::measureSingle)
        }

        /** Host-embedding geometry for one inline fragment; see [unbrokenInkTight]. */
        fun fragmentInkTight(result: MathLayoutResult, fragmentIndex: Int, leadingPx: Float): MathRenderPlan {
            requireValidFragmentIndex(result, fragmentIndex)
            requireNonNegativeFinite(leadingPx, "leadingPx")
            val fragment = result.fragments[fragmentIndex]
            return singleFragment(fragment, leadingPx, false, fragment.box::positionSingle)
        }

        /** Same dimensions as [fragmentInkTight], without building a drawing plan. */
        fun measureFragmentInkTight(
            result: MathLayoutResult,
            fragmentIndex: Int,
            leadingPx: Float,
        ): MathRenderMetrics {
            requireValidFragmentIndex(result, fragmentIndex)
            requireNonNegativeFinite(leadingPx, "leadingPx")
            return singleFragment(result.fragments[fragmentIndex], leadingPx, false, ::measureSingle)
        }

        private inline fun <T> singleFragment(
            fragment: MathInlineFragment,
            leadingPx: Float,
            logical: Boolean,
            finish: (x: Float, width: Float, height: Float, baseline: Float) -> T,
        ): T {
            val logicalLeft = fragment.leadingKernPx
            val visualLeft = minOf(0f, logicalLeft + fragment.box.inkBounds.left)
            val logicalRight = logicalLeft + fragment.box.width + fragment.trailingAdvancePx
            val visualRight = maxOf(logicalRight, logicalLeft + fragment.box.inkBounds.right)
            return inkTight(fragment.box, logicalLeft - visualLeft, visualRight - visualLeft, leadingPx) {
                x, width, height, baseline ->
                if (logical) {
                    // The ink plan must be valid before shifting it to its logical origin.
                    requireValidPosition(x, baseline)
                    requireValidMetrics(width, height, baseline)
                    finish(x + (logicalLeft - x), maxOf(0f, logicalRight), height, baseline)
                } else {
                    finish(x, width, height, baseline)
                }
            }
        }

        private inline fun <T> inkTight(
            box: MathBox,
            x: Float,
            width: Float,
            leadingPx: Float,
            finish: (x: Float, width: Float, height: Float, baseline: Float) -> T,
        ): T {
            val ascent = (-box.inkBounds.top).coerceAtLeast(0f) + leadingPx
            val descent = box.inkBounds.bottom.coerceAtLeast(0f) + leadingPx
            return finish(x, width, ascent + descent, ascent)
        }

        private fun measureSingle(x: Float, width: Float, height: Float, baseline: Float): MathRenderMetrics {
            requireValidPosition(x, baseline)
            return MathRenderMetrics(width, height, baseline)
        }

        /**
         * Host-embedding geometry for a contiguous group of fragments drawn as one inline unit. The
         * per-fragment boxes keep their own geometry (the engine's fragment model is unchanged); this
         * only assembles them side by side with their interior glue for a consumer that binds
         * delimiters/punctuation into one object. See [unbrokenInkTight].
         */
        fun fragmentRangeInkTight(result: MathLayoutResult, range: IntRange, leadingPx: Float): MathRenderPlan =
            fragmentRangePlan(result, range, leadingPx, logical = false)

        fun fragmentRangeLogical(result: MathLayoutResult, range: IntRange, leadingPx: Float): MathRenderPlan =
            fragmentRangePlan(result, range, leadingPx, logical = true)

        /** Same dimensions as [fragmentRangeInkTight] with no per-fragment allocations. */
        fun measureFragmentRangeInkTight(result: MathLayoutResult, range: IntRange, leadingPx: Float): MathRenderMetrics =
            measureFragmentRange(result, range, leadingPx, logical = false)

        /** Same dimensions as [fragmentRangeLogical] with no per-fragment allocations. */
        fun measureFragmentRangeLogical(result: MathLayoutResult, range: IntRange, leadingPx: Float): MathRenderMetrics =
            measureFragmentRange(result, range, leadingPx, logical = true)

        private fun fragmentRangePlan(
            result: MathLayoutResult,
            range: IntRange,
            leadingPx: Float,
            logical: Boolean,
        ): MathRenderPlan {
            requireValidFragmentRange(result, range)
            requireNonNegativeFinite(leadingPx, "leadingPx")
            val fragments = result.fragments
            if (range.first == range.last) {
                val fragment = fragments[range.first]
                return singleFragment(fragment, leadingPx, logical, fragment.box::positionSingle)
            }
            val boxes = ArrayList<MathPositionedBox>(range.last - range.first + 1)
            return rangeGeometry(fragments, range, leadingPx, logical, boxes) { width, height, baseline ->
                MathRenderPlan(boxes, width, height, baseline)
            }
        }

        private fun measureFragmentRange(
            result: MathLayoutResult,
            range: IntRange,
            leadingPx: Float,
            logical: Boolean,
        ): MathRenderMetrics {
            requireValidFragmentRange(result, range)
            requireNonNegativeFinite(leadingPx, "leadingPx")
            val fragments = result.fragments
            if (range.first == range.last) {
                return singleFragment(fragments[range.first], leadingPx, logical, ::measureSingle)
            }
            return rangeGeometry(fragments, range, leadingPx, logical, null, ::MathRenderMetrics)
        }

        private inline fun <T> rangeGeometry(
            fragments: List<MathInlineFragment>,
            range: IntRange,
            leadingPx: Float,
            logical: Boolean,
            boxes: MutableList<MathPositionedBox>?,
            finish: (width: Float, height: Float, baseline: Float) -> T,
        ): T {
            var visualLeft = 0f
            var visualRight = 0f
            var inkTop = 0f
            var inkBottom = 0f
            var advance = 0.0
            var firstKern = 0f
            var minX = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            forEachFragmentOrigin(fragments, range) { index, fragment, x, end ->
                val ink = fragment.box.inkBounds
                visualLeft = minOf(visualLeft, x + ink.left)
                visualRight = maxOf(visualRight, x + ink.right, end)
                inkTop = minOf(inkTop, ink.top)
                inkBottom = maxOf(inkBottom, ink.bottom)
                if (logical) {
                    advance += (fragment.leadingKernPx + fragment.box.width + fragment.trailingAdvancePx).toDouble()
                }
                if (index == range.first) firstKern = fragment.leadingKernPx
                if (boxes == null) {
                    minX = minOf(minX, x)
                    maxX = maxOf(maxX, x)
                }
            }
            val ascent = (-inkTop).coerceAtLeast(0f) + leadingPx
            val descent = inkBottom.coerceAtLeast(0f) + leadingPx
            val inkWidth = visualRight - visualLeft
            val firstInkX = (0f + firstKern) - visualLeft
            val shift = firstKern - firstInkX

            if (boxes == null) {
                // The two translations are monotone. Check the first placement first for
                // diagnostic ordering, then both extrema to catch any later overflow.
                requireValidPosition(positionedX(0f + firstKern, visualLeft, logical, shift), ascent)
                requireValidPosition(positionedX(minX, visualLeft, logical, shift), ascent)
                requireValidPosition(positionedX(maxX, visualLeft, logical, shift), ascent)
            } else {
                forEachFragmentOrigin(fragments, range) { _, fragment, x, _ ->
                    boxes.add(MathPositionedBox(fragment.box, positionedX(x, visualLeft, logical, shift), ascent))
                }
            }
            if (logical) requireValidPlanWidth(inkWidth)
            val width = if (logical) advance.toFloat().coerceAtLeast(0f) else inkWidth
            return finish(width, ascent + descent, ascent)
        }

        private fun positionedX(x: Float, visualLeft: Float, logical: Boolean, shift: Float): Float {
            val inkX = x - visualLeft
            return if (logical) inkX + shift else inkX
        }

        private inline fun forEachFragmentOrigin(
            fragments: List<MathInlineFragment>,
            range: IntRange,
            visit: (index: Int, fragment: MathInlineFragment, x: Float, end: Float) -> Unit,
        ) {
            var end = 0f
            for (index in range) {
                val fragment = fragments[index]
                val x = end + fragment.leadingKernPx
                end = x + (fragment.box.width + fragment.trailingAdvancePx)
                visit(index, fragment, x, end)
            }
        }

        fun broken(
            result: MathLayoutResult,
            broken: MathBrokenLayout,
            minimumLineHeightPx: Float? = null,
            containerWidthPx: Float? = null,
        ): MathRenderPlan = brokenWithPinnedClauses(result, broken, minimumLineHeightPx, containerWidthPx).first

        /**
         * PinnedClauseLikeTag: when the block scrolls, fitting clause lines split into the second
         * plan at identical coordinates, so a frontend can anchor them to the viewport while the
         * first plan scrolls. The second plan is null when nothing needs pinning.
         */
        fun brokenWithPinnedClauses(
            result: MathLayoutResult,
            broken: MathBrokenLayout,
            minimumLineHeightPx: Float? = null,
            containerWidthPx: Float? = null,
        ): Pair<MathRenderPlan, MathRenderPlan?> {
            requireOptionalNonNegativeFinite(minimumLineHeightPx, "minimumLineHeightPx")
            requireOptionalNonNegativeFinite(containerWidthPx, "containerWidthPx")
            // Display rows: host line-height pads the block once, like the engine-replayed
            // tagged path; the advance between rows is engine truth (ink metrics + DisplayRowJot)
            // and never stretches with the host style. Inline soft-wrap keeps the original
            // per-line minimum: every wrapped line of running text meets the host line grid.
            val perLineLeading = broken.policy != MathLineBreakPolicy.ResponsiveDisplayLeadingOperators
            val intrinsicHeight = broken.lines.sumOf { (it.ascent + it.descent).toDouble() }.toFloat()
            val blockLeading = if (perLineLeading) {
                0f
            } else {
                ((minimumLineHeightPx ?: 0f) - intrinsicHeight).coerceAtLeast(0f)
            }
            var top = blockLeading / 2f
            var firstBaseline = 0f
            val scrollingBoxes = mutableListOf<MathPositionedBox>()
            val pinnedBoxes = mutableListOf<MathPositionedBox>()
            broken.lines.forEachIndexed { lineIndex, line ->
                val lineExtra = if (perLineLeading) {
                    ((minimumLineHeightPx ?: 0f) - (line.ascent + line.descent)).coerceAtLeast(0f)
                } else {
                    0f
                }
                val baseline = top + line.ascent + lineExtra / 2f
                if (lineIndex == 0) firstBaseline = baseline
                top += line.ascent + line.descent + lineExtra
                val lineOffset = if (broken.policy == MathLineBreakPolicy.ResponsiveDisplayLeadingOperators) {
                    line.horizontalOffsetPx
                } else {
                    containerWidthPx?.let { width ->
                        ((width - line.width) / 2f).coerceAtLeast(0f)
                    } ?: 0f
                }
                // The pin decision is engine layout truth on the line; the renderer only routes.
                val target = if (line.pinned) pinnedBoxes else scrollingBoxes
                line.fragments.forEach { placement ->
                    requireValidFragmentIndex(result, placement.fragmentIndex)
                    target += MathPositionedBox(
                        box = result.fragments[placement.fragmentIndex].box,
                        x = lineOffset - line.visualLeft + placement.x,
                        baselineFromTop = baseline,
                    )
                }
            }
            val width = maxOf(broken.width, containerWidthPx ?: 0f)
            val height = top + blockLeading / 2f
            return MathRenderPlan(scrollingBoxes, width, height, firstBaseline) to
                pinnedBoxes.takeIf { it.isNotEmpty() }?.let { MathRenderPlan(it, width, height, firstBaseline) }
        }

        /** Separates the scrollable body, fixed equation tags, and pinned clauses of a tagged display result. */
        fun taggedDisplay(
            result: MathLayoutResult,
            minimumLineHeightPx: Float? = null,
            horizontalInsetPx: Float = 0f,
        ): MathTaggedDisplayRenderPlans {
            requireOptionalNonNegativeFinite(minimumLineHeightPx, "minimumLineHeightPx")
            requireNonNegativeFinite(horizontalInsetPx, "horizontalInsetPx")
            val replay = checkNotNull(result.taggedDisplayReplay) {
                "taggedDisplay requires a layout result with taggedDisplayReplay"
            }
            val whole = unbroken(result, minimumLineHeightPx)
            val rawVisualLeft = replay.bodyLogicalX + replay.body.visualLeft
            val rawVisualRight = replay.bodyLogicalX + replay.body.visualRight
            val contentVisualLeft = if (rawVisualLeft >= -TaggedDisplayGeometryEpsilonPx) 0f else rawVisualLeft
            val contentVisualRight = if (rawVisualRight <= replay.viewportWidthPx + TaggedDisplayGeometryEpsilonPx) {
                replay.viewportWidthPx
            } else {
                rawVisualRight
            }
            val bodyPlan = MathRenderPlan(
                boxes = listOf(
                    MathPositionedBox(
                        box = replay.body,
                        x = replay.bodyLogicalX - contentVisualLeft,
                        baselineFromTop = whole.firstBaseline,
                    ),
                ),
                width = contentVisualRight - contentVisualLeft,
                height = whole.height,
                firstBaseline = whole.firstBaseline,
            ).insetHorizontally(horizontalInsetPx)
            val overlayWidth = replay.viewportWidthPx + horizontalInsetPx * 2f
            val tagPlan = MathRenderPlan(
                boxes = replay.tags.map { tag ->
                    MathPositionedBox(
                        box = tag.box,
                        x = horizontalInsetPx + tag.logicalX,
                        baselineFromTop = whole.firstBaseline + tag.baselineY,
                    )
                },
                width = overlayWidth,
                height = whole.height,
                firstBaseline = whole.firstBaseline,
            )
            val pinnedClausePlan = if (replay.pinnedClauses.isEmpty()) {
                null
            } else {
                MathRenderPlan(
                    boxes = replay.pinnedClauses.map { clause ->
                        MathPositionedBox(
                            box = clause.box,
                            x = horizontalInsetPx + clause.logicalX,
                            baselineFromTop = whole.firstBaseline + clause.baselineY,
                        )
                    },
                    width = overlayWidth,
                    height = whole.height,
                    firstBaseline = whole.firstBaseline,
                )
            }
            return MathTaggedDisplayRenderPlans(
                body = bodyPlan,
                tags = tagPlan,
                pinnedClauses = pinnedClausePlan,
                overlayWidthPx = overlayWidth,
                rawBodyVisualLeftPx = rawVisualLeft,
                rawBodyVisualRightPx = rawVisualRight,
            )
        }

        private fun requireOptionalNonNegativeFinite(value: Float?, name: String) {
            require(value == null || value.isFinite() && value >= 0f) { "$name must be finite and non-negative" }
        }

        private fun requireNonNegativeFinite(value: Float, name: String) {
            require(value.isFinite() && value >= 0f) { "$name must be finite and non-negative" }
        }

        private fun requireValidFragmentIndex(result: MathLayoutResult, fragmentIndex: Int) {
            require(fragmentIndex in result.fragments.indices) {
                "fragmentIndex $fragmentIndex is out of bounds for ${result.fragments.size} fragments"
            }
        }

        private fun requireValidFragmentRange(result: MathLayoutResult, range: IntRange) {
            require(!range.isEmpty()) { "fragment range must not be empty" }
            require(range.first >= 0 && range.last < result.fragments.size) {
                "fragment range $range is out of bounds for ${result.fragments.size} fragments"
            }
        }
    }
}
