package org.tiqian.math.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathBrokenLayout
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathLineBreakPolicy
import org.tiqian.math.core.MathMode
import org.tiqian.math.font.MathReplayableFontFace
import org.tiqian.math.layout.MathFormulaCapabilityResult
import org.tiqian.math.font.MathTextRunProvider
import kotlin.math.ceil

@Composable
internal fun ReadyTiqianMath(
    result: MathLayoutResult,
    modifier: Modifier,
    requestedLineHeightPx: Float?,
    color: Color,
    displayEquationTagColor: Color,
    softWrap: Boolean,
    face: MathReplayableFontFace,
    textRunProvider: MathTextRunProvider?,
    onMathLayout: (MathLayoutResult) -> Unit,
    displayScrollState: ScrollState?,
    displayHorizontalInsetPx: Float,
    displayContentWidthPx: Float?,
    fallback: (@Composable (MathFormulaCapabilityResult.FallbackRequired) -> Unit)?,
) {
    if (result.mode == MathMode.Display) {
        val resolvedDisplayScrollState = displayScrollState ?: rememberScrollState()
        if (result.taggedDisplayReplay != null) {
            SideEffect { onMathLayout(result) }
            TaggedDisplayTiqianMath(
                result = result,
                requestedLineHeightPx = requestedLineHeightPx,
                color = color,
                tagColor = displayEquationTagColor,
                face = face,
                textRunProvider = textRunProvider,
                scrollState = resolvedDisplayScrollState,
                horizontalInsetPx = displayHorizontalInsetPx,
                modifier = modifier,
            )
        } else {
            ScrollableDisplayTiqianMath(
                result = result,
                requestedLineHeightPx = requestedLineHeightPx,
                color = color,
                softWrap = softWrap,
                face = face,
                textRunProvider = textRunProvider,
                scrollState = resolvedDisplayScrollState,
                horizontalInsetPx = displayHorizontalInsetPx,
                displayContentWidthPx = displayContentWidthPx,
                modifier = modifier,
                onMathLayout = onMathLayout,
                fallback = fallback,
            )
        }
        return
    }

    InlineTiqianMath(
        result = result,
        modifier = modifier,
        requestedLineHeightPx = requestedLineHeightPx,
        color = color,
        softWrap = softWrap,
        face = face,
        textRunProvider = textRunProvider,
        onMathLayout = onMathLayout,
        fallback = fallback,
    )
}

@Composable
internal fun FixedTiqianMathPlan(
    plan: RenderPlan,
    modifier: Modifier,
    color: Color,
    face: MathReplayableFontFace,
    textRunProvider: MathTextRunProvider?,
) {
    Layout(
        modifier = modifier,
        content = {
            Canvas(Modifier.fillMaxSize()) {
                drawPlatformMathPlan(face, textRunProvider, plan, color)
            }
        },
    ) { measurables, constraints ->
        val width = ceil(plan.width).toInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = ceil(plan.height).toInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        val child = measurables.single().measure(Constraints.fixed(width, height))
        layout(
            width,
            height,
            alignmentLines = mapOf(FirstBaseline to plan.firstBaseline.toInt()),
        ) {
            child.place(0, 0)
        }
    }
}

internal data class PositionedBox(
    val box: MathBox,
    val x: Float,
    val baselineFromTop: Float,
)

internal data class RenderPlan(
    val boxes: List<PositionedBox>,
    val width: Float,
    val height: Float,
    val firstBaseline: Float,
) {
    fun centeredIn(containerWidth: Float): RenderPlan {
        if (width >= containerWidth) return this
        val offset = (containerWidth - width) / 2f
        return copy(
            boxes = boxes.map { it.copy(x = it.x + offset) },
            width = containerWidth,
        )
    }

    fun insetHorizontally(insetPx: Float): RenderPlan {
        if (insetPx <= 0f) return this
        return copy(
            boxes = boxes.map { it.copy(x = it.x + insetPx) },
            width = width + insetPx * 2f,
        )
    }

    companion object {
        fun unbroken(result: MathLayoutResult, minimumLineHeightPx: Float? = null): RenderPlan {
            val metrics = result.lineMetrics.forInk(result.box.ascent, result.box.descent)
            val extraLeading = ((minimumLineHeightPx ?: 0f) - metrics.logicalHeightPx).coerceAtLeast(0f)
            val topLeading = extraLeading / 2f
            return RenderPlan(
                boxes = listOf(
                    PositionedBox(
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
        ): RenderPlan {
            val fragment = result.fragments[fragmentIndex]
            val metrics = result.lineMetrics.forInk(fragment.box.ascent, fragment.box.descent)
            val extraLeading = ((minimumLineHeightPx ?: 0f) - metrics.logicalHeightPx).coerceAtLeast(0f)
            val topLeading = extraLeading / 2f
            val logicalLeft = fragment.leadingKernPx
            val visualLeft = minOf(0f, logicalLeft + fragment.box.inkBounds.left)
            val logicalRight = logicalLeft + fragment.box.width + fragment.trailingAdvancePx
            val visualRight = maxOf(logicalRight, logicalLeft + fragment.box.inkBounds.right)
            return RenderPlan(
                boxes = listOf(
                    PositionedBox(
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
        fun unbrokenInkTight(result: MathLayoutResult, leadingPx: Float): RenderPlan =
            inkTight(result.box, result.box.visualWidth, leadingPx)

        /** Host-embedding geometry for one inline fragment; see [unbrokenInkTight]. */
        fun fragmentInkTight(result: MathLayoutResult, fragmentIndex: Int, leadingPx: Float): RenderPlan {
            val fragment = result.fragments[fragmentIndex]
            val logicalLeft = fragment.leadingKernPx
            val visualLeft = minOf(0f, logicalLeft + fragment.box.inkBounds.left)
            val logicalRight = logicalLeft + fragment.box.width + fragment.trailingAdvancePx
            val visualRight = maxOf(logicalRight, logicalLeft + fragment.box.inkBounds.right)
            return inkTight(
                fragment.box,
                visualRight - visualLeft,
                leadingPx,
                x = logicalLeft - visualLeft,
            )
        }

        /**
         * Host-embedding geometry for a contiguous group of fragments drawn as one inline unit. The
         * per-fragment boxes keep their own geometry (the engine's fragment model is unchanged); this
         * only assembles them side by side with their interior glue for a consumer that binds
         * delimiters/punctuation into one object. See [unbrokenInkTight].
         */
        fun fragmentRangeInkTight(result: MathLayoutResult, range: IntRange, leadingPx: Float): RenderPlan {
            if (range.first == range.last) return fragmentInkTight(result, range.first, leadingPx)
            var logicalX = 0f
            var visualLeft = 0f
            var visualRight = 0f
            var inkTop = 0f
            var inkBottom = 0f
            val placed = ArrayList<Pair<MathBox, Float>>()
            for (index in range) {
                val fragment = result.fragments[index]
                logicalX += fragment.leadingKernPx
                placed += fragment.box to logicalX
                visualLeft = minOf(visualLeft, logicalX + fragment.box.inkBounds.left)
                visualRight = maxOf(visualRight, logicalX + fragment.box.inkBounds.right)
                inkTop = minOf(inkTop, fragment.box.inkBounds.top)
                inkBottom = maxOf(inkBottom, fragment.box.inkBounds.bottom)
                logicalX += fragment.box.width + fragment.trailingAdvancePx
                visualRight = maxOf(visualRight, logicalX)
            }
            val ascent = (-inkTop).coerceAtLeast(0f) + leadingPx
            val descent = inkBottom.coerceAtLeast(0f) + leadingPx
            return RenderPlan(
                boxes = placed.map { (box, x) -> PositionedBox(box, x - visualLeft, ascent) },
                width = visualRight - visualLeft,
                height = ascent + descent,
                firstBaseline = ascent,
            )
        }

        fun fragmentRangeLogical(result: MathLayoutResult, range: IntRange, leadingPx: Float): RenderPlan {
            val inkPlan = fragmentRangeInkTight(result, range, leadingPx)
            val fragments = range.map { result.fragments[it] }
            // Reuse the measured baseline and placements; undo only the ink-tight x normalization.
            val originShift = fragments.first().leadingKernPx - inkPlan.boxes.first().x
            val advance = fragments.sumOf {
                (it.leadingKernPx + it.box.width + it.trailingAdvancePx).toDouble()
            }.toFloat()
            return inkPlan.copy(
                width = advance.coerceAtLeast(0f),
                boxes = inkPlan.boxes.map { it.copy(x = it.x + originShift) },
            )
        }

        private fun inkTight(box: MathBox, width: Float, leadingPx: Float, x: Float = -box.visualLeft): RenderPlan {
            val ascent = (-box.inkBounds.top).coerceAtLeast(0f) + leadingPx
            val descent = box.inkBounds.bottom.coerceAtLeast(0f) + leadingPx
            return RenderPlan(
                boxes = listOf(PositionedBox(box, x, ascent)),
                width = width,
                height = ascent + descent,
                firstBaseline = ascent,
            )
        }

        fun broken(
            result: MathLayoutResult,
            broken: MathBrokenLayout,
            minimumLineHeightPx: Float? = null,
            containerWidthPx: Float? = null,
        ): RenderPlan = brokenWithPinnedClauses(result, broken, minimumLineHeightPx, containerWidthPx).first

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
        ): Pair<RenderPlan, RenderPlan?> {
            // Display rows: host line-height pads the block once, like the engine-replayed
            // tagged path — the advance between rows is engine truth (ink metrics + DisplayRowJot)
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
            val scrollingBoxes = mutableListOf<PositionedBox>()
            val pinnedBoxes = mutableListOf<PositionedBox>()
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
                    target += PositionedBox(
                        box = result.fragments[placement.fragmentIndex].box,
                        x = lineOffset - line.visualLeft + placement.x,
                        baselineFromTop = baseline,
                    )
                }
            }
            val width = maxOf(broken.width, containerWidthPx ?: 0f)
            val height = top + blockLeading / 2f
            return RenderPlan(scrollingBoxes, width, height, firstBaseline) to
                pinnedBoxes.takeIf { it.isNotEmpty() }?.let { RenderPlan(it, width, height, firstBaseline) }
        }
    }
}
