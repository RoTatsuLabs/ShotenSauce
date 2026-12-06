package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.Pt
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Text box rotation: free angles, with soft snap points every 90 degrees.
 *
 * A box may sit at any angle. Dragging the rotate grip moves it freely, but a
 * drag that lands within [SNAP_TOLERANCE] of 0, 90, 180 or 270 locks onto that
 * angle, so a box can be squared up without pixel-hunting while odd angles stay
 * reachable.
 */
object Rotation {

    const val STEP = 90f

    /** How close to a quarter turn a free angle has to be before it snaps. */
    const val SNAP_TOLERANCE = 6f

    /** The same angle in 0 until 360. */
    fun normalize(degrees: Float): Float {
        val wrapped = degrees % 360f
        return if (wrapped < 0f) wrapped + 360f else wrapped
    }

    /** [normalize], then pull onto the nearest quarter turn when close enough. */
    fun snap(
        degrees: Float,
        step: Float = STEP,
        tolerance: Float = SNAP_TOLERANCE,
    ): Float {
        val normalized = normalize(degrees)
        val nearest = normalize((normalized / step).roundToInt() * step)
        val difference = abs(normalized - nearest)
        // 359 and 0 are neighbours: compare the short way round the circle.
        val distance = min(difference, 360f - difference)
        return if (distance <= tolerance) nearest else normalized
    }

    /** True when the angle is an exact quarter turn, within a hair. */
    fun isQuarter(degrees: Float): Boolean = abs(normalize(degrees) % STEP) < 0.01f

    /** Rotates a page point around [cx], [cy]; positive degrees turn clockwise. */
    fun point(x: Float, y: Float, cx: Float, cy: Float, degrees: Float): Pt {
        if (degrees == 0f) return Pt(x, y)
        val radians = Math.toRadians(degrees.toDouble())
        val cos = cos(radians).toFloat()
        val sin = sin(radians).toFloat()
        val dx = x - cx
        val dy = y - cy
        return Pt(cx + dx * cos - dy * sin, cy + dx * sin + dy * cos)
    }
}
