package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.Pt
import org.koitharu.kotatsu.mtl.model.Region
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.TextRole

/**
 * Decides which rectangle a text layer is fitted into.
 *
 * A translation usually needs more room than the original lettering, so a
 * dialogue layer that is alone in its balloon fills the balloon instead of the
 * detected text box. The moment the user moves or resizes the box, that box
 * becomes the frame — otherwise the drag would be undone by this rule.
 */
object Frames {

    fun resolve(layer: TextLayer, page: Page): Box {
        if (!layer.autoFrame) return layer.box
        // A box the user drew is never a balloon's frame, even if it sits in
        // one: selecting it used to jump from the drawn box to the whole bubble.
        if (layer.role != TextRole.DIALOGUE) return layer.box
        return bubbleFrame(layer, page) ?: layer.box
    }

    /**
     * The balloon's inner rectangle for [layer], or null when the layer is not
     * alone in a balloon.
     *
     * This is the frame a lone dialogue box is fitted into. The auto-fit pass
     * reads it too, so "100 % of the bubble" means the same rectangle the
     * renderer would otherwise choose, and the percentage is a smaller or
     * larger version of that one.
     */
    fun bubbleFrame(layer: TextLayer, page: Page): Box? {
        val bubble = balloonOf(layer, page) ?: return null
        val sharing = page.text.count { other ->
            other.bubbleId == bubble.id || bubble.box.contains(other.box.centerX, other.box.centerY)
        }
        if (sharing > 1) return null
        return innerFrame(bubble)
    }

    /**
     * The room inside the balloon that holds [layer], whether or not other boxes share it. This is
     * the limit a minimum font size may grow a box to: text that cannot reach the minimum inside
     * its balloon is drawn smaller instead of running out of it. Null for a layer in no balloon.
     */
    fun bubbleLimit(layer: TextLayer, page: Page): Box? = balloonOf(layer, page)?.let { innerFrame(it) }

    private fun balloonOf(layer: TextLayer, page: Page) = page.regions.firstOrNull { it.id == layer.bubbleId }
        ?: page.regions
            .filter { it.kind == RegionKind.BUBBLE && it.box.contains(layer.box.centerX, layer.box.centerY) }
            .minByOrNull { it.box.width * it.box.height }

    private fun innerFrame(bubble: Region): Box {
        val inset = maxOf(4f, minOf(bubble.box.width, bubble.box.height) * 0.08f)
        val frame = bubble.box.inset(inset)
        // A round or oval balloon's bounding box has corners outside its
        // outline, and text fitted to that box ran over the rim: on aoi 3 page
        // 2 "Ah!" was drawn past the right edge of its balloon. The frame is the
        // largest centred rectangle that stays inside the outline. A
        // rectangular balloon already contains its box, so nothing shrinks.
        return if (bubble.polygon.size < 3) frame else inscribe(frame, bubble.polygon)
    }

    /**
     * The largest centred rectangle inside [polygon], starting from [box].
     *
     * The corners and edge midpoints of the candidate are tested against the
     * outline; that is enough for a balloon, which is convex. The result is
     * pulled in another 8% so the text does not touch the line.
     */
    private fun inscribe(box: Box, polygon: List<Pt>): Box {
        if (fitsInside(box, polygon, 1f)) return box
        var low = 0.2f
        var high = 1f
        repeat(10) {
            val mid = (low + high) / 2f
            if (fitsInside(box, polygon, mid)) low = mid else high = mid
        }
        return scaleAboutCentre(box, low * 0.92f)
    }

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

    /** The eight outline points of the scaled rectangle lie inside [polygon]. */
    private fun fitsInside(box: Box, polygon: List<Pt>, scale: Float): Boolean {
        val rect = scaleAboutCentre(box, scale)
        for (fx in 0..2) {
            for (fy in 0..2) {
                if (fx == 1 && fy == 1) continue
                if (!contains(polygon, rect.left + rect.width * fx / 2f, rect.top + rect.height * fy / 2f)) {
                    return false
                }
            }
        }
        return true
    }

    /** Ray cast, the same rule `Polygons.contains` uses. */
    private fun contains(polygon: List<Pt>, x: Float, y: Float): Boolean {
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val xi = polygon[i].x
            val yi = polygon[i].y
            val xj = polygon[j].x
            val yj = polygon[j].y
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }
}
