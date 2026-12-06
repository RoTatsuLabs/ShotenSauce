package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.Box

/**
 * Trimming a stored page mask down to the boxes that still exist.
 *
 * The mask is built once by detection and outlives the text layers it was built
 * from, so a box the user deleted still had its lettering painted out on the
 * next inpaint. This drops every mask cell no box claims, which is what makes
 * "delete the box" mean "leave that area alone".
 *
 * Pure, so a JVM test can hold the rule: the caller in `InpaintEngine` only has
 * to hand over the same boxes it would fill.
 */
object MaskTrim {

    /**
     * Clears [bits] outside every box, each grown by [pad] pixels so the mask's
     * own dilation and anti-aliased edges are not clipped off.
     *
     * Returns how many cells were dropped, for the log line.
     */
    fun keepInside(
        bits: BooleanArray,
        width: Int,
        height: Int,
        boxes: List<Box>,
        pad: Int,
    ): Int {
        if (bits.isEmpty()) return 0
        val claimed = BooleanArray(bits.size)
        for (box in boxes) {
            val left = (box.left.toInt() - pad).coerceIn(0, width - 1)
            val top = (box.top.toInt() - pad).coerceIn(0, height - 1)
            val right = (box.right.toInt() + pad).coerceIn(left + 1, width)
            val bottom = (box.bottom.toInt() + pad).coerceIn(top + 1, height)
            for (y in top until bottom) {
                val row = y * width
                for (x in left until right) claimed[row + x] = true
            }
        }
        var dropped = 0
        for (index in bits.indices) {
            if (!bits[index] || claimed[index]) continue
            bits[index] = false
            dropped++
        }
        return dropped
    }
}
