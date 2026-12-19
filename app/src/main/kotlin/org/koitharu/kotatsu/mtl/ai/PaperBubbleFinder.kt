package org.koitharu.kotatsu.mtl.ai

import org.koitharu.kotatsu.reader.ui.pager.BubbleBounds
import org.koitharu.kotatsu.reader.ui.pager.DetectedBubble
import org.koitharu.kotatsu.reader.ui.pager.SpeechBubbleDetector
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A page that can be read back at any scale. Kept free of Android types so the finder can be tested on the host. */
internal interface PageImage {
	val width: Int
	val height: Int

	/**
	 * The ARGB pixels of the page, drawn at [scale] into a [w] x [h] grid whose top left corner is the page point
	 * ([left], [top]). Whatever lies beyond the page stays transparent. Null when the page cannot be read.
	 */
	fun sample(left: Float, top: Float, scale: Float, w: Int, h: Int): IntArray?
}

/** The outline of one balloon, in page pixels. */
internal class PaperBubble(
	val left: Float,
	val top: Float,
	val right: Float,
	val bottom: Float,
	/** The balloon without its tail, as a convex polygon of `x, y` pairs. */
	val polygon: FloatArray,
	val paperColor: Int,
)

/**
 * Finds a speech balloon from the page's own pixels, with the detector behind the reader's bubble zoom.
 *
 * No model is involved: from a point inside the lettering it fills the paper, up to the balloon's rim,
 * and checks that what it filled is closed and holds ink. That gives the exact shape, which a model
 * that only answers with a rectangle cannot, and it works on a page no model has seen.
 */
internal object PaperBubbleFinder {

	/** A finger's reach, as a share of the page width, that the zoom detector was tuned for (24dp of 360dp). */
	private const val REACH = 24f / 360f
	private const val MAX_PIXELS = 2_000_000L
	private const val GRID = 64f
	private const val MAX_OPEN_STEPS = 6

	private class Patch(val left: Float, val top: Float, val scale: Float)

	private class Hit(val bubble: DetectedBubble, val patch: Patch)

	/** The balloon around the page point ([x], [y]), which should lie on its lettering. Null when there is none. */
	fun find(page: PageImage, x: Float, y: Float): PaperBubble? {
		var clipped = false
		var hasInk = false
		var retryDetail = false

		fun sample(
			radiusFraction: Float, resolution: Float, wide: Boolean = false, padEdges: Boolean = false,
			centerX: Float = x, centerY: Float = y,
		): Hit? {
			val width = page.width.toFloat()
			val radius = width * radiusFraction
			val scale = min(resolution / width, 2f)
			// Anchor sampling to the page, so a narrow join cannot vanish on one probe and stay on the next.
			val left = floor((centerX - radius) * scale) / scale
			val top = floor((centerY - radius) * scale) / scale
			// One transparent pixel beyond the page: a balloon that ends there is complete
			val pad = if (padEdges) 1f / scale else 0f
			val l = max(left, -pad)
			val t = max(top, -pad)
			val r = min(centerX + radius, width + pad)
			val b = min(centerY + radius, page.height + pad)
			val w = ceil((r - l) * scale).toInt()
			val h = ceil((b - t) * scale).toInt()
			if (w < 16 || h < 16 || w.toLong() * h > MAX_PIXELS) return null
			val pixels = page.sample(l, t, scale, w, h) ?: return null
			val detector = SpeechBubbleDetector(pixels, w, h)
			detector.pageBounds = BubbleBounds(
				((0f - l) * scale).roundToInt(), ((0f - t) * scale).roundToInt(),
				((width - l) * scale).roundToInt(), ((page.height - t) * scale).roundToInt(),
			)
			val px = ((x - l) * scale).toInt()
			val py = ((y - t) * scale).toInt()
			val tapRadius = (REACH * width * scale).roundToInt().coerceAtLeast(8)
			// A fill that took most of the patch is the page itself, not a balloon
			val bubble = detector.find(px, py, wide, tapRadius) { it.width < w * 0.9f && it.height < h * 0.9f }
			clipped = detector.clipped
			hasInk = detector.hasInk
			retryDetail = detector.retryDetail
			return bubble?.let { Hit(it, Patch(l, t, scale)) }
		}

		val first = sample(0.33f, 760f, padEdges = true)
		val found = first ?: when {
			clipped -> sample(0.71f, 450f, wide = true)
			retryDetail -> sample(0.25f, 1240f)
			hasInk -> sample(0.19f, 1240f)
			else -> null
		} ?: return null
		// Centre a second look on the balloon, so a point near one end still takes in the other
		val box = found.bubble.bounds
		val hit = if (first == null || clipped || retryDetail ||
			max(box.width, box.height) >= page.width * found.patch.scale * 0.33f
		) {
			sample(
				0.42f, 760f, padEdges = true,
				centerX = found.patch.left + (box.left + box.right) / (2 * found.patch.scale),
				centerY = found.patch.top + (box.top + box.bottom) / (2 * found.patch.scale),
			)?.takeIf { it.bubble.bodies >= found.bubble.bodies } ?: found
		} else {
			found
		}
		// Two joined balloons come back as one; the one the point is in is what the text belongs to
		return shape(hit.bubble.single ?: hit.bubble, hit.patch)
	}

	private fun shape(bubble: DetectedBubble, patch: Patch): PaperBubble? {
		val hull = hull(bubble) ?: return null
		val scale = patch.scale
		val polygon = FloatArray(hull.size)
		for (i in hull.indices step 2) {
			polygon[i] = patch.left + hull[i] / scale
			polygon[i + 1] = patch.top + hull[i + 1] / scale
		}
		val box = bubble.bounds
		return PaperBubble(
			left = patch.left + box.left / scale,
			top = patch.top + box.top / scale,
			right = patch.left + box.right / scale,
			bottom = patch.top + box.bottom / scale,
			polygon = polygon,
			paperColor = bubble.paperColor,
		)
	}

	/**
	 * The convex hull of the filled paper, in patch pixels relative to the page patch, as `x, y` pairs.
	 *
	 * The tail is cut off first: the paper is counted on a coarse grid and opened, which removes anything
	 * narrower than a few cells, and a pointer would otherwise stretch the outline towards the speaker.
	 */
	internal fun hull(bubble: DetectedBubble): FloatArray? {
		val box = bubble.bounds
		if (box.width < 4 || box.height < 4) return null
		val cell = max(max(box.width, box.height) / GRID, 1f)
		val gw = ceil(box.width / cell).toInt()
		val gh = ceil(box.height / cell).toInt()
		// The detector hands back the balloon's edge, walked clockwise, so the inside is found by testing
		// each cell's centre against that outline
		val points = bubble.points
		val filled = BooleanArray(gw * gh)
		for (cy in 0 until gh) {
			val py = box.top + (cy + 0.5f) * cell
			// Crossings of this row with the outline, even-odd
			val crossings = ArrayList<Float>()
			var previous = points.size - 2
			for (i in points.indices step 2) {
				val x0 = points[previous].toFloat()
				val y0 = points[previous + 1].toFloat()
				val x1 = points[i].toFloat()
				val y1 = points[i + 1].toFloat()
				if ((y0 > py) != (y1 > py)) crossings += x0 + (py - y0) / (y1 - y0) * (x1 - x0)
				previous = i
			}
			crossings.sort()
			var k = 0
			while (k + 1 < crossings.size) {
				val from = ((crossings[k] - box.left) / cell - 0.5f).let { ceil(it).toInt() }.coerceAtLeast(0)
				val to = ((crossings[k + 1] - box.left) / cell - 0.5f).let { floor(it).toInt() }.coerceAtMost(gw - 1)
				for (cx in from..to) filled[cy * gw + cx] = true
				k += 2
			}
		}
		val total = filled.count { it }
		if (total < 4) return null
		var mask = filled
		// The opening has to remove a tail but leave a narrow balloon standing
		val steps = (min(gw, gh) / 4).coerceIn(1, MAX_OPEN_STEPS)
		repeat(steps) { mask = step(mask, gw, gh, erode = true) }
		repeat(steps) { mask = step(mask, gw, gh, erode = false) }
		// A balloon too small to survive the opening keeps its plain shape
		if (mask.count { it } * 10 < total * 4) mask = filled
		val corners = ArrayList<Long>()
		for (cy in 0 until gh) {
			for (cx in 0 until gw) {
				if (!mask[cy * gw + cx]) continue
				for (dy in 0..1) for (dx in 0..1) corners += pack(cx + dx, cy + dy)
			}
		}
		val outline = convexHull(corners.distinct())
		if (outline.size < 3) return null
		val result = FloatArray(outline.size * 2)
		for ((i, corner) in outline.withIndex()) {
			result[i * 2] = box.left + (corner shr 32).toInt() * cell
			result[i * 2 + 1] = box.top + (corner and 0xffffffffL).toInt() * cell
		}
		return result
	}

	/** One erosion or dilation with the eight neighbours. A cell outside the grid counts as empty. */
	private fun step(mask: BooleanArray, w: Int, h: Int, erode: Boolean): BooleanArray {
		val out = BooleanArray(mask.size)
		for (y in 0 until h) {
			for (x in 0 until w) {
				var all = true
				var any = false
				for (dy in -1..1) {
					for (dx in -1..1) {
						val nx = x + dx
						val ny = y + dy
						val on = nx in 0 until w && ny in 0 until h && mask[ny * w + nx]
						if (on) any = true else all = false
					}
				}
				out[y * w + x] = if (erode) all else any
			}
		}
		return out
	}

	private fun pack(x: Int, y: Int): Long = (x.toLong() shl 32) or y.toLong()

	/** Andrew's monotone chain over packed grid corners; returns the corners in order. */
	private fun convexHull(input: List<Long>): List<Long> {
		val pts = input.sortedWith(compareBy({ (it shr 32).toInt() }, { (it and 0xffffffffL).toInt() }))
		if (pts.size < 3) return pts
		fun x(p: Long) = (p shr 32).toInt()
		fun y(p: Long) = (p and 0xffffffffL).toInt()
		fun cross(o: Long, a: Long, b: Long) =
			(x(a) - x(o)).toLong() * (y(b) - y(o)) - (y(a) - y(o)).toLong() * (x(b) - x(o))
		val lower = ArrayList<Long>()
		for (p in pts) {
			while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0) lower.removeAt(lower.size - 1)
			lower += p
		}
		val upper = ArrayList<Long>()
		for (p in pts.asReversed()) {
			while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0) upper.removeAt(upper.size - 1)
			upper += p
		}
		lower.removeAt(lower.size - 1)
		upper.removeAt(upper.size - 1)
		return lower + upper
	}
}
