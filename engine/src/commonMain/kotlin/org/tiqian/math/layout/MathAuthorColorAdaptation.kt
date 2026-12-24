package org.tiqian.math.layout

import org.tiqian.math.core.MathBox
import org.tiqian.math.core.MathLayoutResult
import org.tiqian.math.core.MathPaintColor
import org.tiqian.math.core.MathPaintLayer
import org.tiqian.math.core.MathRulePaintRole
import org.tiqian.math.core.MathRulePlacement

/**
 * AuthorColorAdaptation: hosts render author-declared TeX colors (`\color`, `\bbox`) that were
 * chosen for a white page into arbitrary themes. This transform lets the host adapt every piece
 * of author paint evidence in one pass over the immutable layout result — painters replay the
 * rewritten evidence verbatim, so measurement and paint stay same-source and no renderer owns a
 * second copy of color policy. Opt-in: without an adapter the result is untouched.
 *
 * Roles separate the two contrast directions an adapter must solve: an [MathAuthorColorRole.AuthorBackground]
 * fill is adapted against the page backdrop, then content covered by that fill is adapted as
 * [MathAuthorColorRole.ForegroundOnAuthorBackground] against the fill's *adapted* color, so local
 * contrast survives whatever the backdrop stage did. Theme-inherited content (null paint color)
 * covered by an author background is stamped with an explicit adapted color only when the adapter
 * actually changes it, preserving inherit semantics everywhere else.
 */
enum class MathAuthorColorRole {
    /** Author background fill, adapted against the page backdrop behind the formula. */
    AuthorBackground,

    /** Author-colored content over the page backdrop. */
    Foreground,

    /** Author-colored content over an author background; backdrop is that fill's adapted color. */
    ForegroundOnAuthorBackground,

    /**
     * Theme-inherited (uncolored) content over an author background. Unlike author colors it is
     * already theme-appropriate, so an adapter should at most restore local contrast against the
     * adapted fill — never re-map its hue or lightness wholesale.
     */
    InheritedOnAuthorBackground,

    /** Author-colored `\bbox`/`\fbox` border strokes. */
    Border,

    /** Author-colored `\cancel` strokes crossing the content they negate. */
    Cancellation,
}

/** Pure sRGB color policy; must be deterministic for equal inputs. */
fun interface MathAuthorColorAdapter {
    fun adapt(authorArgb: Int, role: MathAuthorColorRole, backdropArgb: Int): Int
}

/**
 * Rewrites every author paint color reachable from this result through [adapter].
 *
 * @param backdropArgb the effective page color behind the formula.
 * @param formulaArgb the theme content color the host will pass to the painter; used to give
 * theme-inherited content covered by an author background a chance to regain local contrast.
 */
fun MathLayoutResult.adaptAuthorColors(
    adapter: MathAuthorColorAdapter,
    backdropArgb: Int,
    formulaArgb: Int,
): MathLayoutResult {
    val adaptation = AuthorColorAdaptation(adapter, backdropArgb, formulaArgb)
    val adaptedBox = adaptation.adaptBox(box)
    val adaptedFragments = fragments.mapIfChanged {
        val adapted = adaptation.adaptBox(it.box)
        if (adapted === it.box) it else it.copy(box = adapted)
    }
    val adaptedReplay = taggedDisplayReplay?.let { replay ->
        val body = adaptation.adaptBox(replay.body)
        val tags = replay.tags.mapIfChanged {
            val adapted = adaptation.adaptBox(it.box)
            if (adapted === it.box) it else it.copy(box = adapted)
        }
        val clauses = replay.pinnedClauses.mapIfChanged {
            val adapted = adaptation.adaptBox(it.box)
            if (adapted === it.box) it else it.copy(box = adapted)
        }
        if (body === replay.body && tags === replay.tags && clauses === replay.pinnedClauses) replay
        else replay.copy(body = body, tags = tags, pinnedClauses = clauses)
    }
    if (adaptedBox === box && adaptedFragments === fragments && adaptedReplay === taggedDisplayReplay) return this
    return copy(box = adaptedBox, fragments = adaptedFragments, taggedDisplayReplay = adaptedReplay)
}

/** Preserve immutable evidence all the way up to the result when no paint changes. */
private inline fun <T> List<T>.mapIfChanged(transform: (T) -> T): List<T> {
    var changed: ArrayList<T>? = null
    forEachIndexed { index, item ->
        val next = transform(item)
        if (next !== item && changed == null) {
            changed = ArrayList<T>(size).also { if (index > 0) it.addAll(subList(0, index)) }
        }
        changed?.add(next)
    }
    return changed ?: this
}

private class AuthorColorAdaptation(
    private val adapter: MathAuthorColorAdapter,
    private val backdropArgb: Int,
    private val formulaArgb: Int,
) {
    fun adaptBox(box: MathBox): MathBox {
        // A nested background sees the adapted color of earlier fills only. Foreground
        // evidence then sees every fill, even when the rules are interleaved in the box.
        var fills: BackgroundFills? = null
        val rules = box.rules.mapIfChanged { rule ->
            if (rule.paintLayer != MathPaintLayer.Background) return@mapIfChanged rule
            val backgrounds = fills ?: BackgroundFills().also { fills = it }
            val adapted = adaptRule(rule, MathAuthorColorRole.AuthorBackground, backgrounds.beneath(rule))
            backgrounds.add(adapted)
            adapted
        }.mapIfChanged { rule ->
            if (rule.paintLayer == MathPaintLayer.Background || rule.constructionGroupId != null ||
                rule.paintColor == null
            ) return@mapIfChanged rule
            val fill = fills?.beneath(rule)
            val role = when (rule.paintRole) {
                MathRulePaintRole.Border -> MathAuthorColorRole.Border
                MathRulePaintRole.Cancellation -> MathAuthorColorRole.Cancellation
                else -> foregroundRole(fill)
            }
            adaptRule(rule, role, fill)
        }
        val glyphs = box.glyphs.mapIfChanged { glyph ->
            if (glyph.constructionGroupId != null) return@mapIfChanged glyph
            val fill = fills?.at(
                glyph.x + glyph.advance / 2f,
                glyph.baselineY + (glyph.inkBounds.top + glyph.inkBounds.bottom) / 2f,
            )
            val paint = adaptedForeground(glyph.paintColor, fill)
            if (paint === glyph.paintColor) glyph else glyph.copy(paintColor = paint)
        }
        val runs = box.hostTextRuns.mapIfChanged { run ->
            val fill = fills?.at(run.x + run.width / 2f, run.baselineY + (run.descent - run.ascent) / 2f)
            val paint = adaptedForeground(run.paintColor, fill)
            if (paint === run.paintColor) run else run.copy(paintColor = paint)
        }
        val groups = box.constructionPaintGroups
        val index = if (fills != null && groups.isNotEmpty()) MathConstructionPaintIndex(box) else null
        val adaptedGroups = groups.mapIfChanged { group ->
            val fill = if (index != null) fills?.beneathGroup(index, group.id) else null
            val paint = adaptedForeground(group.paintColor, fill)
            if (paint === group.paintColor) group else group.copy(paintColor = paint)
        }
        if (glyphs === box.glyphs && rules === box.rules && runs === box.hostTextRuns && adaptedGroups === groups) {
            return box
        }
        return box.copy(glyphs = glyphs, rules = rules, hostTextRuns = runs, constructionPaintGroups = adaptedGroups)
    }

    private fun adaptRule(
        rule: MathRulePlacement,
        role: MathAuthorColorRole,
        fill: MathRulePlacement?,
    ): MathRulePlacement {
        val paint = rule.paintColor ?: return rule
        val adapted = adaptedPaint(paint, role, beneathArgb(fill))
        return if (paint === adapted) rule else rule.copy(paintColor = adapted)
    }

    private fun foregroundRole(fill: MathRulePlacement?) =
        if (fill != null) MathAuthorColorRole.ForegroundOnAuthorBackground else MathAuthorColorRole.Foreground

    private fun adaptedForeground(paint: MathPaintColor?, fill: MathRulePlacement?): MathPaintColor? {
        if (paint != null) return adaptedPaint(paint, foregroundRole(fill), beneathArgb(fill))
        if (fill == null) return null
        val adapted = adapter.adapt(formulaArgb, MathAuthorColorRole.InheritedOnAuthorBackground, beneathArgb(fill))
        return if (adapted == formulaArgb) null else adapted.toPaintColor()
    }

    private fun adaptedPaint(paint: MathPaintColor, role: MathAuthorColorRole, backdrop: Int): MathPaintColor {
        val adapted = adapter.adapt(paint.argb, role, backdrop)
        return if (paint.argb == adapted) paint else adapted.toPaintColor()
    }

    /** The paint the covering fill contributes as a backdrop, else the page backdrop. */
    private fun beneathArgb(fill: MathRulePlacement?): Int = fill?.paintColor?.argb ?: backdropArgb

    private fun Int.toPaintColor() = MathPaintColor(
        red = this shr 16 and 0xff,
        green = this shr 8 and 0xff,
        blue = this and 0xff,
        alpha = this ushr 24 and 0xff,
    )
}

/** Paint order remains authoritative for nested, overlapping and touching fills. */
private class BackgroundFills {
    private val rules = ArrayList<MathRulePlacement>()
    private var separated = true

    fun add(rule: MathRulePlacement) {
        separated = separated && rule.left <= rule.right && (rules.isEmpty() || rules.last().right < rule.left)
        rules.add(rule)
    }

    fun beneath(rule: MathRulePlacement) = at((rule.left + rule.right) / 2f, (rule.top + rule.bottom) / 2f)

    fun at(x: Float, y: Float): MathRulePlacement? {
        if (!separated) return rules.lastOrNull { x >= it.left && x <= it.right && y >= it.top && y <= it.bottom }
        // Side-by-side boxes have at most one candidate at x.
        var low = 0
        var high = rules.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val rule = rules[mid]
            when {
                x < rule.left -> high = mid - 1
                x > rule.right -> low = mid + 1
                else -> return rule.takeIf { !x.isNaN() && y >= it.top && y <= it.bottom }
            }
        }
        return null
    }

    /** Construction baselines can lie below a fill. Test the whole outline's ink center. */
    fun beneathGroup(index: MathConstructionPaintIndex, id: Int): MathRulePlacement? {
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        for (glyph in index.glyphs(id)) {
            left = minOf(left, glyph.x + glyph.inkBounds.left)
            right = maxOf(right, glyph.x + glyph.inkBounds.right)
            top = minOf(top, glyph.baselineY + glyph.inkBounds.top)
            bottom = maxOf(bottom, glyph.baselineY + glyph.inkBounds.bottom)
        }
        for (rule in index.rules(id)) {
            left = minOf(left, rule.left)
            right = maxOf(right, rule.right)
            top = minOf(top, rule.top)
            bottom = maxOf(bottom, rule.bottom)
        }
        return at((left + right) / 2f, (top + bottom) / 2f)
    }
}
