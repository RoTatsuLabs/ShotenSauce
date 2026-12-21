package org.koitharu.kotatsu.mtl.render

import android.content.Context
import org.koitharu.kotatsu.mtl.domain.Frames
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.TextDefaults
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.TextRole

/**
 * Sizes a text box around an exact font size.
 *
 * The frame is scaled about its centre, keeping its shape and a balloon's inner
 * rectangle. [boxForSize] finds the smallest frame whose natural auto-fit
 * reaches the target; [ensureExactBoxes] uses it to grow only the boxes whose
 * exact size no longer fits after the text or the font changed. Nothing here
 * shrinks a box the user made larger.
 */
object TextFit {

    /** The range the auto-fit bubble control offers, in percent of the balloon. */
    const val MIN_PERCENT = 50f
    const val MAX_PERCENT = 150f

    /**
     * The smallest frame whose natural fit reaches [target], or null when the
     * text is blank or the frame would barely change.
     *
     * The frame grows about its centre and is not kept inside the page: a box
     * whose text needs the room may extend past the image rather than leave the
     * text overflowing its own frame. With a [limit] it never grows past it (it
     * is moved inside it instead), so text that cannot reach [target] there is
     * drawn smaller than the target and stays in its balloon.
     */
    fun boxForSize(
        context: Context,
        page: Page,
        layer: TextLayer,
        target: Float,
        fontStack: List<String>,
        defaults: TextDefaults,
        limit: Box? = null,
    ): Box? {
        if (layer.translation.ifBlank { layer.source }.isBlank()) return null
        val base = PageRenderer.frameFor(layer, page)
        // A frame already past the limit is never shrunk here, only left as it is
        val maxScale = if (limit == null) {
            50f
        } else {
            minOf(50f, maxOf(1f, minOf(limit.width / base.width, limit.height / base.height)))
        }
        fun frameAt(scale: Float): Box {
            val width = (base.width * scale).coerceAtLeast(8f)
            val height = (base.height * scale).coerceAtLeast(8f)
            var left = base.centerX - width / 2f
            var top = base.centerY - height / 2f
            if (limit != null) {
                if (width <= limit.width) left = left.coerceIn(limit.left, limit.right - width)
                if (height <= limit.height) top = top.coerceIn(limit.top, limit.bottom - height)
            }
            return Box(left, top, left + width, top + height)
        }
        fun naturalFit(scale: Float): Float {
            val probe = layer.copy(
                box = frameAt(scale),
                autoFrame = false,
                typography = layer.typography.copy(autoFit = true, sizeOverride = 0f),
            )
            return PageRenderer.fittedFontSize(context, page, probe, fontStack, defaults)
        }
        val result = if (naturalFit(maxScale) < target) {
            frameAt(maxScale)
        } else {
            var low = 0.02f
            var high = maxScale
            var best = high
            repeat(12) {
                val mid = (low + high) / 2f
                if (naturalFit(mid) >= target) {
                    best = mid
                    high = mid
                } else {
                    low = mid
                }
            }
            frameAt(best)
        }
        return if (kotlin.math.abs(result.width - base.width) < 0.5f &&
            kotlin.math.abs(result.height - base.height) < 0.5f
        ) {
            null
        } else {
            result
        }
    }

    /**
     * Applies the global minimum once to the auto-fit boxes below it.
     *
     * Only a layer that has never had the minimum considered (`minApplied` is
     * false) and is still on auto-fit is a candidate. An exact size the user
     * chose also sets `minApplied`, so it is left alone. An exact size that the
     * crop pinned (`TextFit.tighten` stores the drawn size without touching
     * `minApplied`) is not a choice: if it is below the minimum it is treated
     * like an auto-fit box and the frame is grown. This is what makes a
     * translation-only run enforce the minimum on already-cropped boxes. If the
     * text would fit at or above the minimum, the layer stays as it is.
     * Otherwise the frame is grown - past the page if
     * needed - so auto-fit reaches the minimum. **No
     * exact size is stored**: the box still auto-fits, so the user can shrink it
     * again with the size control or a resize without visiting Settings. The
     * user action (or the project Apply) sets `minApplied`; an unflagged box is
     * checked again on the next run, which is harmless once its text already
     * fits.
     */
    fun applyMinimumOnce(
        context: Context,
        page: Page,
        minimum: Float,
        fontStack: List<String>,
        defaults: TextDefaults,
        ids: Set<String>? = null,
    ): Page {
        if (minimum <= 0f) return page
        val target = maxOf(minimum, 9f)
        var changed = false
        val layers = page.text.map { layer ->
            if (layer.typography.minApplied) return@map layer
            if (!layer.typography.autoFit) return@map layer
            if (ids != null && layer.id !in ids) return@map layer
            if (layer.translation.ifBlank { layer.source }.isBlank()) return@map layer
            val frame = PageRenderer.frameFor(layer, page)
            val probe = layer.copy(
                box = frame,
                autoFrame = false,
                typography = layer.typography.copy(autoFit = true, sizeOverride = 0f),
            )
            val natural = PageRenderer.fittedFontSize(context, page, probe, fontStack, defaults)
            // A crop pins the size it drew; that pin is not a user choice, so
            // a pin below the minimum is raised like an auto-fit box would be.
            val current = if (layer.typography.sizeOverride > 0f) {
                layer.typography.sizeOverride
            } else {
                natural
            }
            if (current >= target - 0.05f) return@map layer
            val box = boxForSize(
                context,
                page,
                layer,
                maxOf(target, 10f),
                fontStack,
                defaults,
                limit = Frames.bubbleLimit(layer, page),
            ) ?: return@map layer
            changed = true
            // The frame is what is raised, not the stored font size: the box
            // still auto-fits, so the user can shrink it again with the normal
            // size control or a resize. The flag makes this once per box.
            layer.copy(
                box = box,
                autoFrame = false,
                typography = layer.typography.copy(
                    autoFit = true,
                    sizeOverride = 0f,
                ),
            )
        }
        return if (changed) page.copy(text = layers) else page
    }

    /**
     * Sets a bubble's text box to [percent] of the balloon, once.
     *
     * The balloon's inner rectangle is the 100 % frame — the same one
     * [Frames.bubbleFrame] gives the renderer — and every other percentage is
     * that rectangle scaled about its centre. The text is then the input: the
     * frame is made small enough for the text to be drawn at the size that
     * fills it, and auto-fit does the rest. [minimum] wins when it is set:
     * if the bubble frame would draw the text below it, the frame grows past
     * the requested percentage until the text reaches the minimum. A minimum of
     * 0 (Auto) leaves the fit alone.
     *
     * This is a one-time pass, not a render rule. A box is marked
     * `bubbleApplied` and skipped on the next run; [includeApplied] is the
     * explicit Settings action that applies the current percentage again.
     * A layer that is not on auto-fit, has no text, is not alone in its
     * balloon, or has no balloon is left alone.
     */
    fun applyBubbleFit(
        context: Context,
        page: Page,
        percent: Float,
        minimum: Float,
        fontStack: List<String>,
        defaults: TextDefaults,
        ids: Set<String>? = null,
        includeApplied: Boolean = false,
    ): Page {
        val scale = (percent / 100f).coerceIn(MIN_PERCENT / 100f, MAX_PERCENT / 100f)
        val floor = if (minimum > 0f) maxOf(minimum, 9f) else 0f
        var changed = false
        val layers = page.text.map { layer ->
            if (ids != null && layer.id !in ids) return@map layer
            if (!includeApplied && layer.typography.bubbleApplied) return@map layer
            if (layer.role != TextRole.DIALOGUE) return@map layer
            if (!layer.typography.autoFit) return@map layer
            if (layer.translation.ifBlank { layer.source }.isBlank()) return@map layer
            // The saved 100 % frame wins: the visible box may have been trimmed or
            // moved since the last fit, and the percentage is always of the balloon.
            val bubble = layer.bubbleBox ?: Frames.bubbleFrame(layer, page) ?: return@map layer
            val frame = scaleAboutCentre(bubble, scale)
            val probe = layer.copy(
                box = frame,
                autoFrame = false,
                typography = layer.typography.copy(autoFit = true, sizeOverride = 0f),
            )
            val natural = PageRenderer.fittedFontSize(context, page, probe, fontStack, defaults)
            val target = if (floor > 0f) maxOf(natural, floor) else natural
            // A minimum above what the percentage would draw needs a larger
            // frame than the percentage alone: grow it about the centre, past
            // the balloon if that is what the minimum costs.
            val box = if (target > natural + 0.05f) {
                boxForSize(context, page, probe, target, fontStack, defaults, Frames.bubbleLimit(layer, page)) ?: frame
            } else {
                frame
            }
            val updated = layer.copy(
                box = box,
                bubbleBox = bubble,
                autoFrame = false,
                typography = layer.typography.copy(
                    autoFit = true,
                    sizeOverride = 0f,
                    // The minimum was considered here when one is set; Auto
                    // leaves the flag alone so a later minimum still applies.
                    minApplied = layer.typography.minApplied || floor > 0f,
                    bubbleApplied = true,
                ),
            )
            if (updated != layer) changed = true
            updated
        }
        return if (changed) page.copy(text = layers) else page
    }

    /** The frame scaled about its centre; the balloon and the text share it. */
    private fun scaleAboutCentre(box: Box, scale: Float): Box {
        val halfWidth = box.width * scale / 2f
        val halfHeight = box.height * scale / 2f
        return Box(
            box.centerX - halfWidth,
            box.centerY - halfHeight,
            box.centerX + halfWidth,
            box.centerY + halfHeight,
        )
    }

    /**
     * Cuts each of [ids] down to the text it shows, when that changes nothing
     * about the text itself.
     *
     * The box a detection or a balloon left around the lettering is usually
     * roomier than the translation needs. This trims it to the lines or
     * columns [PageRenderer.tightFrame] measured: the glyphs stay where they
     * are, at the size they are drawn, and only the empty space goes. A box
     * that is already tight, has no text, is turned off-centre, or holds Latin
     * set vertically is left alone, so [page] is returned unchanged when there
     * is nothing to cut. A fixed-size layer
     * (an imported koharu block with `fit = none`) keeps its size and only
     * loses the frame. A box sized to its balloon trims too; its hidden
     * `bubbleBox` is kept for a later fit.
     */
    fun tighten(
        context: Context,
        page: Page,
        ids: Set<String>,
        fontStack: List<String>,
        defaults: TextDefaults,
    ): Page {
        if (ids.isEmpty()) return page
        var changed = false
        val layers = page.text.map { layer ->
            if (layer.id !in ids) return@map layer
            // A box fitted to its balloon trims to its text like any other box:
            // its hidden `bubbleBox` keeps the 100 % frame, so a later fit can
            // restore the percentage from the balloon.
            val box = PageRenderer.tightFrame(context, page, layer, fontStack, defaults)
                ?: return@map layer
            val current = PageRenderer.frameFor(layer, page)
            // Only a crop: one side has to lose real space, and the other is
            // allowed the half-pixel of slack the layout tolerances leave (a
            // box the text already fills must still crop the other way).
            val narrows = current.width - box.width > 1f || current.height - box.height > 1f
            val fits = box.width <= current.width + 2f && box.height <= current.height + 2f
            if (!narrows || !fits) return@map layer
            changed = true
            // The size the text is drawn at becomes the box's own size. Auto-fit
            // in a frame this tight would land a hair below it (the engine's
            // fit tolerances), and the point of the crop is that nothing about
            // the text changes: the size control and a resize still choose a
            // new size, and the box follows it.
            val typography = if (layer.typography.autoFit) {
                layer.typography.copy(
                    autoFit = true,
                    sizeOverride = PageRenderer.fittedFontSize(context, page, layer, fontStack, defaults),
                )
            } else {
                layer.typography
            }
            layer.copy(box = box, autoFrame = false, typography = typography)
        }
        return if (changed) page.copy(text = layers) else page
    }

    /**
     * Grows every exact-size box whose text no longer fits its frame.
     *
     * This is the no-overflow rule: an exact size is not allowed to spill out
     * of its box after a longer translation, a wider face or a manual shrink.
     * Auto-fit boxes are already handled by the layout search, and boxes at or
     * above their natural fit are left alone. [ids] limits the work to the
     * layers an edit touched.
     */
    fun ensureExactBoxes(
        context: Context,
        page: Page,
        fontStack: List<String>,
        defaults: TextDefaults,
        ids: Set<String>? = null,
    ): Page {
        var changed = false
        val layers = page.text.map { layer ->
            val target = when {
                layer.typography.sizeOverride > 0f -> layer.typography.sizeOverride
                // A legacy fixed layer has a size too; it must not overflow
                // after a face or text change either.
                !layer.typography.autoFit -> layer.typography.size
                else -> return@map layer
            }.coerceAtLeast(9f)
            if (ids != null && layer.id !in ids) return@map layer
            if (layer.translation.ifBlank { layer.source }.isBlank()) return@map layer
            val frame = PageRenderer.frameFor(layer, page)
            val probe = layer.copy(
                box = frame,
                autoFrame = false,
                typography = layer.typography.copy(autoFit = true, sizeOverride = 0f),
            )
            val natural = PageRenderer.fittedFontSize(context, page, probe, fontStack, defaults)
            if (natural >= target - 0.05f) return@map layer
            val box = boxForSize(
                context,
                page,
                layer,
                maxOf(target, 10f),
                fontStack,
                defaults,
            ) ?: return@map layer
            changed = true
            layer.copy(box = box, autoFrame = false)
        }
        return if (changed) page.copy(text = layers) else page
    }
}
