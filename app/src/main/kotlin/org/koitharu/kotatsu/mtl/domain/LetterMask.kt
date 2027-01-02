// Adapted from Yugen (https://github.com/Project-DeepSync/Yugen), GPL-3.0.
package org.koitharu.kotatsu.mtl.domain

/**
 * Turns the coarse inpaint mask into the strokes of the lettering, box by box, at page resolution.
 * What is not a letter stays on the page as context for the fill, and letters on plain white paper
 * need no fill model at all.
 *
 * Pure functions over ARGB pixels, so a JVM test can hold the rules.
 */
object LetterMask {

	/** [left], [top] inclusive, [right], [bottom] exclusive. */
	class Area(val left: Int, val top: Int, val right: Int, val bottom: Int)

	/** How far a pixel's luma must be from the paper to count as ink. */
	private const val INK_DELTA = 44

	/** A box with less plain paper than this is artwork or tone: the coarse mask stays. */
	private const val PAPER_SHARE = 0.6f
	private const val WHITE = 244

	/**
	 * Replaces [bits] inside each of [areas] with the lettering found there, grown by [grow] pixels.
	 * Returns the pixels that only need to be painted white; they are removed from [bits].
	 */
	fun refine(pixels: IntArray, width: Int, height: Int, areas: List<Area>, bits: BooleanArray, grow: Int): BooleanArray {
		val white = BooleanArray(bits.size)
		val kept = BooleanArray(bits.size)
		val found = ArrayList<Pair<Area, BooleanArray>>()
		for (box in areas) {
			// A margin, so that a glyph on the box's edge is not taken for the balloon's outline
			val pad = maxOf(4, minOf(box.right - box.left, box.bottom - box.top) / 12)
			val area = Area(
				(box.left - pad).coerceIn(0, width),
				(box.top - pad).coerceIn(0, height),
				(box.right + pad).coerceIn(0, width),
				(box.bottom + pad).coerceIn(0, height),
			)
			if (area.right - area.left < 5 || area.bottom - area.top < 5) continue
			val letters = letters(pixels, width, area, grow)
			if (letters == null) {
				forEach(area, width) { index, _ -> if (bits[index]) kept[index] = true }
			} else {
				found += area to letters
			}
		}
		for ((area, _) in found) {
			forEach(area, width) { index, _ -> bits[index] = kept[index] }
		}
		for ((area, letters) in found) {
			val plain = isOnWhite(pixels, width, area, letters)
			forEach(area, width) { index, local ->
				if (letters[local]) {
					if (plain) white[index] = true else bits[index] = true
				}
			}
		}
		for (index in bits.indices) if (bits[index]) white[index] = false
		return white
	}

	private inline fun forEach(area: Area, stride: Int, action: (index: Int, local: Int) -> Unit) {
		var local = 0
		for (y in area.top until area.bottom) for (x in area.left until area.right) {
			action(y * stride + x, local++)
		}
	}

	private fun luma(color: Int) = ((color shr 16 and 255) * 3 + (color shr 8 and 255) * 6 + (color and 255)) / 10

	private fun isWhite(color: Int) =
		(color shr 16 and 255) >= WHITE && (color shr 8 and 255) >= WHITE && (color and 255) >= WHITE

	/** The lettering inside [area], or null when there is none to tell apart from its background. */
	private fun letters(pixels: IntArray, stride: Int, area: Area, grow: Int): BooleanArray? {
		val w = area.right - area.left
		val h = area.bottom - area.top
		val size = w * h
		val values = IntArray(size)
		val histogram = IntArray(256)
		forEach(area, stride) { index, local ->
			values[local] = luma(pixels[index])
			histogram[values[local]]++
		}
		var count = 0
		val paper = (0..255).first { count += histogram[it]; count > size / 2 }
		if (values.count { kotlin.math.abs(it - paper) <= INK_DELTA / 2 } < size * PAPER_SHARE) return null

		// 0 paper, 1 ink not visited, 2 ink that stays, 3 lettering
		val state = ByteArray(size)
		for (i in 0 until size) {
			if (if (paper >= 128) values[i] < paper - INK_DELTA else values[i] > paper + INK_DELTA) state[i] = 1
		}
		val queue = IntArray(size)
		var any = false
		for (start in 0 until size) {
			if (state[start].toInt() != 1) continue
			var head = 0
			var tail = 1
			queue[0] = start
			state[start] = 2
			var minX = w
			var maxX = 0
			var minY = h
			var maxY = 0
			while (head < tail) {
				val i = queue[head++]
				val x = i % w
				val y = i / w
				minX = minOf(minX, x)
				maxX = maxOf(maxX, x)
				minY = minOf(minY, y)
				maxY = maxOf(maxY, y)
				for (ny in maxOf(0, y - 1)..minOf(h - 1, y + 1)) {
					for (nx in maxOf(0, x - 1)..minOf(w - 1, x + 1)) {
						val n = ny * w + nx
						if (state[n].toInt() == 1) {
							state[n] = 2
							queue[tail++] = n
						}
					}
				}
			}
			val dx = maxX - minX + 1
			val dy = maxY - minY + 1
			// Ink reaching the edge, or a large hollow shape, is the balloon or the artwork
			val edge = minX == 0 || minY == 0 || maxX == w - 1 || maxY == h - 1
			val contour = dx >= w * .6f && dy >= h * .6f && tail < dx * dy * .24f
			if (!edge && !contour) {
				for (j in 0 until tail) state[queue[j]] = 3
				any = true
			}
		}
		if (!any) return null

		// Take in the soft edge around each stroke, without reaching ink that stays
		val mask = BooleanArray(size)
		for (i in 0 until size) {
			if (state[i].toInt() != 3) continue
			val x = i % w
			val y = i / w
			for (ny in maxOf(0, y - grow)..minOf(h - 1, y + grow)) {
				for (nx in maxOf(0, x - grow)..minOf(w - 1, x + grow)) {
					val n = ny * w + nx
					if (state[n].toInt() != 2) mask[n] = true
				}
			}
		}
		return mask
	}

	/** True when everything right around the lettering is white. */
	private fun isOnWhite(pixels: IntArray, stride: Int, area: Area, letters: BooleanArray): Boolean {
		val w = area.right - area.left
		val h = area.bottom - area.top
		for (i in letters.indices) {
			if (!letters[i]) continue
			val x = i % w
			val y = i / w
			if (x == 0 || y == 0 || x == w - 1 || y == h - 1) return false
			for (dy in -1..1) for (dx in -1..1) {
				if (!letters[i + dy * w + dx] && !isWhite(pixels[(area.top + y + dy) * stride + area.left + x + dx])) {
					return false
				}
			}
		}
		return true
	}
}
