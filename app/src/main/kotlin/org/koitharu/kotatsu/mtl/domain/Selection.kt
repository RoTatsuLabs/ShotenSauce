package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.TextLayer
import kotlin.math.hypot

/** Canvas hit testing: what the pointer is over, in page pixels. */
object Selection {

    /** Topmost visible layer whose rendered frame covers the point. */
    fun hitTest(
        page: Page,
        x: Float,
        y: Float,
        slop: Float,
        /**
         * A layer that wins when the point is inside its frame, whatever is
         * stacked above it: the selected box must stay draggable when an
         * unselected frame overlaps it. Drawn text still wins first (the
         * canvas asks [hitText] before this).
         */
        prefer: String? = null,
    ): TextLayer? {
        if (prefer != null) {
            val layer = page.text.firstOrNull { it.id == prefer }
            if (layer != null && layer.visible &&
                covers(Frames.resolve(layer, page), layer.angle, x, y, slop)
            ) {
                return layer
            }
        }
        return page.text.lastOrNull { layer ->
            layer.visible && covers(Frames.resolve(layer, page), layer.angle, x, y, slop)
        }
    }

    /** Grip under the point, but only for the layer the user has selected. */
    fun handleAt(page: Page, layerId: String, x: Float, y: Float, radius: Float): ResizeHandle? {
        val layer = page.text.firstOrNull { it.id == layerId } ?: return null
        if (!layer.visible) return null
        val frame = Frames.resolve(layer, page)
        // The grips are drawn turned with the box, so the finger is compared in
        // the box's own space.
        val local = Rotation.point(x, y, frame.centerX, frame.centerY, -layer.angle)
        return BoxMath.handleAt(frame, local.x, local.y, radius)
    }

    /**
     * The round rotate grip above the frame, [offset] page pixels above the top
     * edge; it turns with the box.
     */
    fun rotateHandleAt(
        page: Page,
        layerId: String,
        x: Float,
        y: Float,
        offset: Float,
        radius: Float,
    ): Boolean {
        val layer = page.text.firstOrNull { it.id == layerId } ?: return false
        if (!layer.visible) return false
        val grip = rotateGrip(Frames.resolve(layer, page), layer.angle, offset)
        return hypot(x - grip.x, y - grip.y) <= radius
    }

    /** Where the rotate grip sits, in page pixels, for drawing and hit testing. */
    fun rotateGrip(frame: Box, angle: Float, offset: Float) =
        Rotation.point(frame.centerX, frame.top - offset, frame.centerX, frame.centerY, angle)

    private fun covers(frame: Box, angle: Float, x: Float, y: Float, slop: Float): Boolean {
        val local = Rotation.point(x, y, frame.centerX, frame.centerY, -angle)
        return frame.inset(-slop).contains(local.x, local.y)
    }
}
