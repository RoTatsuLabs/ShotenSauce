package org.koitharu.kotatsu.mtl.ai

import org.koitharu.kotatsu.mtl.model.Box
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Splits a tall page into near-square windows for the 640 px detector.
 *
 * The detector stretches its input into a square, so a 940 x 1672 page keeps
 * only about 38% of its height and small lettering shrinks to a few pixels.
 * Reading the page in windows as wide as the page keeps the scale close to
 * even, and [merge] joins the boxes that the windows cut in two.
 */
internal object PageWindows {

    /** Pages up to this height-to-width ratio are read whole. */
    const val SINGLE_RATIO = 1.5f

    const val MAX_WINDOWS = 8

    /** Share of a window that the next one repeats. */
    const val OVERLAP = 0.2f

    private const val SEAM = 2f
    private const val SEAM_GAP = 12f
    private const val CONTAINED = 0.85f

    /** One detection in page coordinates, with the window it came from. */
    class Found(
        val group: Int,
        val label: Long,
        val box: Box,
        val score: Float,
        val window: Int,
        val cutTop: Boolean,
        val cutBottom: Boolean,
    )

    /** Top edge of every window; one entry (0) means the page is read whole. */
    fun tops(width: Int, height: Int): List<Int> {
        if (height <= width * SINGLE_RATIO) return listOf(0)
        val step = (width * (1f - OVERLAP)).toInt().coerceAtLeast(1)
        val count = min(MAX_WINDOWS, ceil((height - width).toFloat() / step).toInt() + 1)
        if (count <= 1) return listOf(0)
        val span = (height - width).toFloat()
        return List(count) { index -> (index * span / (count - 1)).toInt() }
    }

    /** Height of the window that starts at [top]. */
    fun windowHeight(width: Int, height: Int, top: Int): Int = min(width, height - top)

    /** Turns a box found inside a window into a page box, flagging cut edges. */
    fun place(
        group: Int,
        label: Long,
        local: Box,
        score: Float,
        window: Int,
        top: Int,
        windowHeight: Int,
        windowCount: Int,
    ): Found {
        val box = Box(local.left, local.top + top, local.right, local.bottom + top)
        return Found(
            group = group,
            label = label,
            box = box,
            score = score,
            window = window,
            cutTop = window > 0 && local.top <= SEAM,
            cutBottom = window < windowCount - 1 && local.bottom >= windowHeight - SEAM,
        )
    }

    /**
     * Joins the pieces of one box that two windows cut, drops boxes that a
     * larger box from another window already covers, and removes duplicates
     * that the overlap read twice. Single-window input comes back unchanged.
     */
    fun merge(found: List<Found>, iou: Float): List<Found> {
        var items = found.sortedByDescending { it.score }
        items = joinSeams(items)
        items = dropContained(items)
        val kept = ArrayList<Found>(items.size)
        for (item in items.sortedByDescending { it.score }) {
            val twin = kept.any {
                it.group == item.group && it.window != item.window && overlapRatio(it.box, item.box) > iou
            }
            if (!twin) kept += item
        }
        return kept
    }

    private fun joinSeams(input: List<Found>): List<Found> {
        val items = input.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            loop@ for (a in items.indices) {
                for (b in items.indices) {
                    if (a == b) continue
                    val upper = items[a]
                    val lower = items[b]
                    if (upper.group != lower.group || !upper.cutBottom || !lower.cutTop) continue
                    if (lower.window != upper.window + 1) continue
                    if (lower.box.top > upper.box.bottom + SEAM_GAP) continue
                    val across = min(upper.box.right, lower.box.right) - max(upper.box.left, lower.box.left)
                    if (across < 0.5f * min(upper.box.width, lower.box.width)) continue
                    val joined = Found(
                        group = upper.group,
                        label = if (upper.score >= lower.score) upper.label else lower.label,
                        box = Box(
                            min(upper.box.left, lower.box.left),
                            min(upper.box.top, lower.box.top),
                            max(upper.box.right, lower.box.right),
                            max(upper.box.bottom, lower.box.bottom),
                        ),
                        score = max(upper.score, lower.score),
                        window = lower.window,
                        cutTop = upper.cutTop,
                        cutBottom = lower.cutBottom,
                    )
                    val first = max(a, b)
                    val second = min(a, b)
                    items.removeAt(first)
                    items.removeAt(second)
                    items += joined
                    changed = true
                    break@loop
                }
            }
        }
        return items
    }

    private fun dropContained(items: List<Found>): List<Found> = items.filterIndexed { index, small ->
        items.none { big ->
            big !== small && big.group == small.group && big.window != small.window &&
                area(big.box) > area(small.box) && inside(small.box, big.box) >= CONTAINED
        }
    }

    private fun area(box: Box): Float = box.width * box.height

    private fun inside(inner: Box, outer: Box): Float {
        val overlap = overlapArea(inner, outer)
        val own = area(inner)
        return if (own <= 0f) 0f else overlap / own
    }

    private fun overlapArea(a: Box, b: Box): Float =
        max(0f, min(a.right, b.right) - max(a.left, b.left)) *
            max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))

    private fun overlapRatio(a: Box, b: Box): Float {
        val overlap = overlapArea(a, b)
        if (overlap <= 0f) return 0f
        val union = area(a) + area(b) - overlap
        return if (union <= 0f) 0f else overlap / union
    }
}
