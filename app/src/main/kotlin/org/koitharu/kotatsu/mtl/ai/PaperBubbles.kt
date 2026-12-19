package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Pt
import org.koitharu.kotatsu.mtl.model.Region
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.newId

/**
 * Gives every balloon the exact outline of the paper it is drawn on.
 *
 * The balloon model answers with a rectangle, and a round balloon's rectangle has corners outside
 * the balloon, so lettering fitted to it ran over the rim. For each text box that has no outline yet,
 * the balloon is traced from the page's pixels, starting inside the lettering ([PaperBubbleFinder]).
 * A balloon the model missed is added; one it found as a rectangle gets the traced outline. An
 * outline from a segmentation model is never touched, and nothing is changed unless the trace
 * agrees with what is already known.
 */
internal object PaperBubbles {

	/** A trace must hold most of the text box that started it, or it found something else. */
	private const val MIN_TEXT_INSIDE = 0.7f

	/** A balloon this much bigger than its lettering is the page or a panel, not a balloon. */
	private const val MAX_AREA_RATIO = 40f

	/** How much a traced box and the model's box must overlap before the trace may replace its outline. */
	private const val MIN_AGREEMENT = 0.45f

	/** [regions] with traced outlines added or filled in; the same list when nothing changed. */
	fun refine(
		source: Bitmap,
		texts: List<TextLayer>,
		regions: List<Region>,
		isCancelled: () -> Boolean,
	): List<Region> {
		val page = BitmapPage(source)
		val out = regions.toMutableList()
		var filled = 0
		var added = 0
		for (layer in texts) {
			if (isCancelled()) break
			val x = layer.box.centerX
			val y = layer.box.centerY
			val known = out.filter { it.kind == RegionKind.BUBBLE && it.box.contains(x, y) }
				.minByOrNull { it.box.width * it.box.height }
			if (known != null && known.polygon.size >= 3) continue
			val traced = PaperBubbleFinder.find(page, x, y) ?: continue
			val shape = Box(traced.left, traced.top, traced.right, traced.bottom)
			if (!plausible(layer.box, shape)) continue
			val polygon = (0 until traced.polygon.size / 2).map { Pt(traced.polygon[it * 2], traced.polygon[it * 2 + 1]) }
			if (known != null) {
				if (overlap(known.box, shape) < MIN_AGREEMENT) continue
				out[out.indexOf(known)] = known.copy(polygon = polygon)
				filled++
			} else {
				out += Region(
					id = newId("pb"),
					kind = RegionKind.BUBBLE,
					box = shape,
					polygon = polygon,
					score = 0.5f,
				)
				added++
			}
		}
		if (filled + added > 0) {
			PipelineLog.line("bubble: traced $filled outline(s) for balloons the model boxed, $added balloon(s) it missed")
		}
		return if (filled + added == 0) regions else out
	}

	private fun plausible(text: Box, balloon: Box): Boolean {
		val textArea = text.width * text.height
		if (textArea <= 0f) return false
		val inside = intersection(text, balloon) / textArea
		return inside >= MIN_TEXT_INSIDE && balloon.width * balloon.height <= textArea * MAX_AREA_RATIO
	}

	private fun intersection(a: Box, b: Box): Float {
		val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
		val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
		return if (w > 0f && h > 0f) w * h else 0f
	}

	private fun overlap(a: Box, b: Box): Float {
		val shared = intersection(a, b)
		val union = a.width * a.height + b.width * b.height - shared
		return if (union > 0f) shared / union else 0f
	}

	private class BitmapPage(private val bitmap: Bitmap) : PageImage {
		override val width: Int get() = bitmap.width
		override val height: Int get() = bitmap.height

		override fun sample(left: Float, top: Float, scale: Float, w: Int, h: Int): IntArray? = try {
			val patch = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
			val canvas = Canvas(patch)
			canvas.scale(scale, scale)
			canvas.translate(-left, -top)
			canvas.drawBitmap(bitmap, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
			val pixels = IntArray(w * h)
			patch.getPixels(pixels, 0, w, 0, 0, w, h)
			patch.recycle()
			pixels
		} catch (_: Exception) {
			// A hardware bitmap cannot be drawn into a software canvas
			null
		}
	}
}
