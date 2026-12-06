package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.Box
import kotlin.math.abs

/** The eight grips drawn around a selected text box. */
enum class ResizeHandle {
    TOP_LEFT, TOP, TOP_RIGHT, RIGHT, BOTTOM_RIGHT, BOTTOM, BOTTOM_LEFT, LEFT;

    val movesLeft: Boolean get() = this == TOP_LEFT || this == LEFT || this == BOTTOM_LEFT
    val movesRight: Boolean get() = this == TOP_RIGHT || this == RIGHT || this == BOTTOM_RIGHT
    val movesTop: Boolean get() = this == TOP_LEFT || this == TOP || this == TOP_RIGHT
    val movesBottom: Boolean get() = this == BOTTOM_LEFT || this == BOTTOM || this == BOTTOM_RIGHT
}

/**
 * Box arithmetic shared by the canvas and the property panel. Pure Kotlin so
 * the drag maths can be unit-tested without a device.
 */
object BoxMath {

    /** Smallest box a resize may produce, in page pixels. */
    const val MIN_SIZE = 12f

    fun translate(box: Box, dx: Float, dy: Float): Box =
        Box(box.left + dx, box.top + dy, box.right + dx, box.bottom + dy)

    /**
     * Moves the edges [handle] controls by ([dx], [dy]) and keeps the opposite
     * edges where they were. Edges never cross: a handle dragged past the far
     * side stops at [minSize].
     */
    fun resize(box: Box, handle: ResizeHandle, dx: Float, dy: Float, minSize: Float = MIN_SIZE): Box {
        var left = box.left
        var top = box.top
        var right = box.right
        var bottom = box.bottom

        if (handle.movesLeft) left += dx
        if (handle.movesRight) right += dx
        if (handle.movesTop) top += dy
        if (handle.movesBottom) bottom += dy

        if (right - left < minSize) {
            if (handle.movesLeft) left = right - minSize else right = left + minSize
        }
        if (bottom - top < minSize) {
            if (handle.movesTop) top = bottom - minSize else bottom = top + minSize
        }
        return Box(left, top, right, bottom)
    }

    /**
     * Resize for a box drawn at [angleDegrees], in its own axes.
     *
     * The frame stays axis-aligned and is turned around its own centre, so the
     * corner opposite the dragged grip must not move on screen. Growing the
     * box alone moves the centre; the result is shifted by the rotated
     * half-size change, which pins that corner. Without it a turned box slid
     * out from under the finger while it was being resized.
     */
    fun resizeRotated(
        box: Box,
        handle: ResizeHandle,
        dx: Float,
        dy: Float,
        angleDegrees: Float,
        minSize: Float = MIN_SIZE,
    ): Box {
        val resized = resize(box, handle, dx, dy, minSize)
        if (angleDegrees == 0f) return resized
        // The anchor is the edge or corner the handle does not move: a left
        // handle anchors the right edge, and so on.
        val sx = when {
            handle.movesLeft -> 1f
            handle.movesRight -> -1f
            else -> 0f
        }
        val sy = when {
            handle.movesTop -> 1f
            handle.movesBottom -> -1f
            else -> 0f
        }
        val shiftX = sx * (box.width - resized.width) / 2f
        val shiftY = sy * (box.height - resized.height) / 2f
        val radians = Math.toRadians(angleDegrees.toDouble())
        val cos = kotlin.math.cos(radians).toFloat()
        val sin = kotlin.math.sin(radians).toFloat()
        val baseCenterX = (box.left + box.right) / 2f
        val baseCenterY = (box.top + box.bottom) / 2f
        val resizedCenterX = (resized.left + resized.right) / 2f
        val resizedCenterY = (resized.top + resized.bottom) / 2f
        val tx = baseCenterX - resizedCenterX + (shiftX * cos - shiftY * sin)
        val ty = baseCenterY - resizedCenterY + (shiftX * sin + shiftY * cos)
        return translate(resized, tx, ty)
    }

    /** True when ([x], [y]) is within [radius] of a corner grip of [box]. */
    fun handleAt(box: Box, x: Float, y: Float, radius: Float): ResizeHandle? {
        val grips = listOf(
            ResizeHandle.TOP_LEFT to (box.left to box.top),
            ResizeHandle.TOP_RIGHT to (box.right to box.top),
            ResizeHandle.BOTTOM_RIGHT to (box.right to box.bottom),
            ResizeHandle.BOTTOM_LEFT to (box.left to box.bottom),
        )
        return grips
            .filter { (_, grip) -> abs(grip.first - x) <= radius && abs(grip.second - y) <= radius }
            .minByOrNull { (_, grip) -> abs(grip.first - x) + abs(grip.second - y) }
            ?.first
    }
}
