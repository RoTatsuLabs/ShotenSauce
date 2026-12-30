// Adapted from Lemon MTL, Copyright 2026 finnuen (Apache-2.0).
package org.koitharu.kotatsu.mtl.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.ModelLibrary
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Manga OCR CharSpot: finds and names every character of a crop in one pass.
 * It reads Japanese only, horizontal and vertical, and is small and quick.
 */
class CharSpotOcr(
	private val modelFile: String,
	private val vocabFile: String,
	/** See [ModelChoice.vocabPad] and [ModelChoice.budgetCells]. */
	private val vocabPad: Int,
	private val budgetCells: Int,
	override val name: String,
	private val threads: Int,
) : PageOcr {

	private val environment by lazy { OrtEnvironment.getEnvironment() }
	private var session: OrtSession? = null

	private class Vocabulary(val characters: List<String>, val pad: Int)

	private val vocabulary by lazy {
		val file = ModelLibrary.fileFor(vocabFile) ?: error("CharSpot vocabulary is not downloaded")
		val array = JSONObject(file.readText()).getJSONArray("characters")
		Vocabulary(List(array.length()) { array.getString(it) }, vocabPad)
	}

	private fun session(): OrtSession = session ?: run {
		val file = ModelLibrary.fileFor(modelFile) ?: error("CharSpot is not downloaded")
		OrtSession.SessionOptions().use { options ->
			options.setIntraOpNumThreads(threads.coerceAtLeast(1))
			options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
			environment.createSession(file.absolutePath, options)
		}.also { session = it }
	}

	override suspend fun recognizePage(
		source: Bitmap,
		boxes: List<Box>,
		onProgress: (Float) -> Unit,
	): List<OcrResult> = withContext(Threading.cpu) {
		if (boxes.isEmpty()) return@withContext emptyList()
		val graph = session()
		boxes.mapIndexed { index, box ->
			ensureActive()
			val start = System.currentTimeMillis()
			val result = runCatching { readOne(graph, vocabulary, source, box) }.fold(
				onSuccess = { OcrResult(it, System.currentTimeMillis() - start) },
				onFailure = {
					PipelineLog.line("ocr: ${it.message}")
					OcrResult("", System.currentTimeMillis() - start, failed = true)
				},
			)
			onProgress((index + 1f) / boxes.size)
			result
		}
	}

	override fun close() {
		runCatching { session?.close() }
		session = null
	}

	/**
	 * A character id read back as text. Ids past the vocabulary and before the
	 * combo block are padding, and the block itself holds the tate-chu-yoko
	 * `!?` glyphs the release appends after it.
	 */
	private fun character(vocab: Vocabulary, id: Long): String {
		val index = id.toInt()
		if (index < 0) return ""
		if (index < vocab.characters.size) return vocab.characters[index]
		val combo = index - vocab.pad
		return COMBO.getOrElse(combo) { "" }
	}

	private fun readOne(
		graph: OrtSession,
		vocab: Vocabulary,
		source: Bitmap,
		box: Box,
	): String {
		val crop = crop(source, box) ?: return ""
		try {
			val grid = gridFor(crop.width, crop.height)
			val input = preprocess(crop, grid)
			val shape = longArrayOf(1, 3, grid.height.toLong(), grid.width.toLong())
			OnnxTensor.createTensor(environment, input, shape).use { tensor ->
				graph.run(mapOf(graph.inputNames.first() to tensor)).use { output ->
					val ids = tensorAt(output, IDS_SLOT).longBuffer
					val order = tensorAt(output, ORDER_SLOT).longBuffer
					if (order.remaining() == 0) return ""
					val text = StringBuilder(order.remaining())
					while (order.hasRemaining()) {
						val slot = order.get()
						if (slot < 0 || slot >= ids.capacity()) continue
						text.append(character(vocab, ids.get(slot.toInt())))
					}
					return text.toString().trim()
				}
			}
		} finally {
			release(crop, source)
		}
	}

	/**
	 * The output tensor by slot. The release's export names its outputs
	 * `boxes`, `scores`, `ids`, `order` and this app relies on that order —
	 * checked against the graph itself, not against a re-export. Looking a
	 * name up costs a cast through `Optional` and buys nothing.
	 */
	private fun tensorAt(output: OrtSession.Result, slot: Int): OnnxTensor =
		output.get(slot) as OnnxTensor

	/** The box as a bitmap, clipped to the page. */
	private fun crop(source: Bitmap, box: Box): Bitmap? {
		val left = box.left.toInt().coerceIn(0, source.width - 1)
		val top = box.top.toInt().coerceIn(0, source.height - 1)
		val right = box.right.toInt().coerceIn(left + 1, source.width)
		val bottom = box.bottom.toInt().coerceIn(top + 1, source.height)
		if (right - left < 2 || bottom - top < 2) return null
		return Bitmap.createBitmap(source, left, top, right - left, bottom - top)
	}

	/** Recycles a crop unless it is the page itself, which a full-page box yields. */
	private fun release(crop: Bitmap, source: Bitmap) {
		if (crop !== source) crop.recycle()
	}

	private data class Grid(val width: Int, val height: Int, val imageWidth: Int, val imageHeight: Int)

	/**
	 * The grid the crop is scaled into: the largest scale whose 14 px cell grid
	 * fits [budgetCells], as the release's `pad_grid` bisection finds it, then
	 * rounded out to whole 16 px cells.
	 */
	private fun gridFor(width: Int, height: Int): Grid {
		var low = 1e-4
		var high = 1000.0
		repeat(60) {
			val middle = (low + high) / 2
			if (ceil(height * middle / 14) * ceil(width * middle / 14) <= budgetCells) {
				low = middle
			} else {
				high = middle
			}
		}
		val scale = low * CELL / 14
		val rows = ceil(height * low / 14).toInt().coerceAtLeast(1)
		val columns = ceil(width * low / 14).toInt().coerceAtLeast(1)
		val imageWidth = min(columns * CELL, max(1, (width * scale).roundToInt()))
		val imageHeight = min(rows * CELL, max(1, (height * scale).roundToInt()))
		return Grid(columns * CELL, rows * CELL, imageWidth, imageHeight)
	}

	/**
	 * The crop resized into the top-left of its grid and padded to the rest with
	 * the median colour of its own border, as raw 0..255 NCHW floats.
	 *
	 * Android's filtered scale is bilinear where the release uses PIL bicubic.
	 * The grid is chosen so the resize is mild (at most a cell budget over the
	 * crop's own size), and the reference's own accuracy numbers are on crops
	 * that were resized the same mild way, so the two do not diverge much.
	 */
	private fun preprocess(crop: Bitmap, grid: Grid): FloatBuffer {
		val scaled = Bitmap.createScaledBitmap(crop, grid.imageWidth, grid.imageHeight, true)
		try {
			val pixels = IntArray(grid.imageWidth * grid.imageHeight)
			scaled.getPixels(pixels, 0, grid.imageWidth, 0, 0, grid.imageWidth, grid.imageHeight)
			val pad = borderMedian(pixels, grid.imageWidth, grid.imageHeight)
			val plane = grid.width * grid.height
			val buffer = FloatBuffer.allocate(3 * plane)
			for (channel in 0..2) {
				val offset = channel * plane
				val fill = when (channel) {
					0 -> (pad shr 16) and 0xFF
					1 -> (pad shr 8) and 0xFF
					else -> pad and 0xFF
				}
				for (index in 0 until plane) buffer.put(offset + index, fill.toFloat())
				for (y in 0 until grid.imageHeight) {
					val row = y * grid.width
					val sourceRow = y * grid.imageWidth
					for (x in 0 until grid.imageWidth) {
						val color = pixels[sourceRow + x]
						val value = when (channel) {
							0 -> (color shr 16) and 0xFF
							1 -> (color shr 8) and 0xFF
							else -> color and 0xFF
						}
						buffer.put(offset + row + x, value.toFloat())
					}
				}
			}
			return buffer
		} finally {
			scaled.recycle()
		}
	}

	/** Per-channel median of the four edges: what the release pads with. */
	private fun borderMedian(pixels: IntArray, width: Int, height: Int): Int {
		val count = 2 * width + 2 * height
		val red = IntArray(count)
		val green = IntArray(count)
		val blue = IntArray(count)
		var at = 0
		for (x in 0 until width) {
			for (y in intArrayOf(0, height - 1)) {
				val color = pixels[y * width + x]
				red[at] = (color shr 16) and 0xFF
				green[at] = (color shr 8) and 0xFF
				blue[at] = color and 0xFF
				at++
			}
		}
		for (y in 0 until height) {
			for (x in intArrayOf(0, width - 1)) {
				val color = pixels[y * width + x]
				red[at] = (color shr 16) and 0xFF
				green[at] = (color shr 8) and 0xFF
				blue[at] = color and 0xFF
				at++
			}
		}
		red.sort()
		green.sort()
		blue.sort()
		val middle = at / 2
		return (0xFF shl 24) or (red[middle] shl 16) or (green[middle] shl 8) or blue[middle]
	}

	private companion object {
		/** Input cell size; the dense heads run at stride 8. */
		const val CELL = 16
		/** Slots in the release's export: boxes, scores, ids, order. */
		const val IDS_SLOT = 2
		const val ORDER_SLOT = 3
		/** Tate-chu-yoko `!?` glyphs, appended after the padded vocabulary. */
		val COMBO: List<String> =
			listOf("!", "?").let { marks ->
				marks.flatMap { a -> marks.map { b -> "$a$b" } } +
					marks.flatMap { a -> marks.flatMap { b -> marks.map { c -> "$a$b$c" } } }
			}
	}
}
