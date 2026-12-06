package org.koitharu.kotatsu.mtl.render

import org.koitharu.kotatsu.mtl.domain.Frames
import org.koitharu.kotatsu.mtl.domain.Rotation
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.TextLayer

/**
 * The area a layer's text actually covers, recorded while the page is drawn.
 *
 * The rectangles are the line (or column) cells in the layout frame's own
 * space: the frame before the layer's angle is applied, and for Latin text in
 * a vertical box the transposed frame the lines are laid into before they are
 * turned 90 degrees. [rotatedLatin] says which of the two it is, so [hitText]
 * can map a tap back into the same space.
 */
data class TextHit(val rects: List<Box>, val rotatedLatin: Boolean)

/**
 * The topmost visible layer whose drawn text is under the point, in page
 * pixels.
 *
 * This is what makes a tap select the line that is actually under the finger
 * instead of the frame that happens to contain it: when two boxes overlap, the
 * larger one's empty area no longer steals the tap from the text next to it.
 * [PageRenderer] records the rectangles from the layout it just drew, so the
 * hit area is what is visible on the page.
 */
fun hitText(
    page: Page,
    hits: Map<String, TextHit>,
    x: Float,
    y: Float,
    slop: Float,
): TextLayer? =
    page.text.lastOrNull { layer ->
        if (!layer.visible) return@lastOrNull false
        val hit = hits[layer.id] ?: return@lastOrNull false
        if (hit.rects.isEmpty()) return@lastOrNull false
        val frame = Frames.resolve(layer, page)
        var local = Rotation.point(x, y, frame.centerX, frame.centerY, -layer.angle)
        // Latin in a vertical box is drawn a quarter turn further round; the
        // rectangles belong to that transposed frame.
        if (hit.rotatedLatin) {
            local = Rotation.point(local.x, local.y, frame.centerX, frame.centerY, -90f)
        }
        hit.rects.any { it.inset(-slop).contains(local.x, local.y) }
    }
