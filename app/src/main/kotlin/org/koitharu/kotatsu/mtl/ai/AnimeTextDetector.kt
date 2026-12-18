package org.koitharu.kotatsu.mtl.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlinx.coroutines.CancellationException
import org.koitharu.kotatsu.mtl.domain.singleContainerIndices
import org.koitharu.kotatsu.mtl.domain.DEFAULT_UNION_COVERAGE
import org.koitharu.kotatsu.mtl.domain.unionBoxIndices
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.ModelLibrary
import org.koitharu.kotatsu.mtl.model.Region
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.TextRole
import org.koitharu.kotatsu.mtl.model.WritingMode
import org.koitharu.kotatsu.mtl.model.newId
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * AnimeText's YOLO12 text-block detector.
 *
 * One class, `text_block`, and no instance masks: it answers "where is
 * lettering" better than the layout model does on small or slanted print, and
 * it does not know about balloons, panels or sound effects. What it does not
 * find stays absent — no bubble means a text box frames itself, which the canvas
 * already handles — and the fill runs from the ink inside each box instead of a
 * model mask, so the lettering is what gets painted out rather than a rectangle.
 *
 * The graph takes a dynamic square input and returns `[1, 5, anchors]`:
 * centre-x, centre-y, width, height in input pixels and one class score, so the
 * boxes are decoded and suppressed here. A page is read in one pass at half its
 * longest side (clamped to 640..1280, rounded to a multiple of 32), which is
 * where it read the whole of 18.jpg at 640 already; the scores are the model's
 * own, and 0.40 is just above the 0.426 its card recommends for best F1 on the
 * same page — at 0.25 a 0.27 false box over artwork came through.
 */
class AnimeTextDetector(
    private val file: String,
    private val scoreThreshold: Float,
    /**
     * Drop a box that is the union of two smaller ones: the model reports
     * `鉛筆` and `くるま` inline as a third box `鉛筆くるま` often enough to
     * matter, and that box reads and translates as one line the page does not
     * say. The rule is `domain/unionBoxIndices`, the same one the layout
     * model's merge uses.
     */
    private val dropCombinedBoxes: Boolean,
    private val threads: Int,
    private val combinedBoxCoverage: Float = DEFAULT_UNION_COVERAGE,
) : PageDetector {

    override val name: String = "AnimeText YOLO12"

    private var environment: OrtEnvironment? = null
    private var session: OrtSession? = null

    private fun session(): OrtSession {
        session?.let { return it }
        val weights = ModelLibrary.fileFor(file)
            ?: error("$name is not downloaded")
        val env = environment ?: OrtEnvironment.getEnvironment().also { environment = it }
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads.coerceAtLeast(1))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return try {
            env.createSession(weights.absolutePath, options).also { session = it }
        } finally {
            runCatching { options.close() }
        }
    }

    override fun detect(
        source: Bitmap,
        isCancelled: () -> Boolean,
        onProgress: (DetectPhase, Int, Int) -> Unit,
    ): DetectionResult {
        val started = System.currentTimeMillis()
        if (isCancelled()) throw CancellationException("Detection stopped")
        onProgress(DetectPhase.LOADING, 0, 1)
        val graph = session()
        onProgress(DetectPhase.LOADING, 1, 1)
        if (isCancelled()) throw CancellationException("Detection stopped")

        val side = sideFor(source.width, source.height)
        val scale = min(side.toFloat() / source.width, side.toFloat() / source.height)
        val scaledWidth = (source.width * scale).roundToInt().coerceAtLeast(1)
        val scaledHeight = (source.height * scale).roundToInt().coerceAtLeast(1)
        val padX = (side - scaledWidth) / 2
        val padY = (side - scaledHeight) / 2
        val input = letterbox(source, side, scaledWidth, scaledHeight, padX, padY)

        val hits = runCatching {
            run(graph, input, side, scale, padX, padY, source.width, source.height)
        }.getOrElse { error ->
            PipelineLog.line("animetext: ${error.message}")
            throw error
        }
        if (isCancelled()) throw CancellationException("Detection stopped")
        onProgress(DetectPhase.PASSES, 1, 1)

        // A box that is only the union of two others is a duplicate of what is
        // already there: remove it before anything downstream sees it, or the
        // OCR reads it as one long line and the mask erases the same lettering
        // twice. See [dropCombinedBoxes], and [dropDuplicates] for the single
        // container case.
        val kept = if (dropCombinedBoxes) dropDuplicates(hits) else hits

        val regions = ArrayList<Region>(kept.size)
        val layers = ArrayList<TextLayer>(kept.size)
        for (hit in kept) {
            val region = Region(
                id = newId("rg"),
                kind = RegionKind.TEXT,
                box = hit.box,
                score = hit.score,
            )
            regions += region
            layers += TextLayer(
                id = newId("tx"),
                regionId = region.id,
                box = hit.box,
                typography = TypographySampler.sample(source, hit.box),
                role = TextRole.DIALOGUE,
                // The model has one class and no orientation, so a box taller
                // than it is wide is read as a column, the way the layout
                // model's vertical text is.
                direction = if (hit.box.height >= hit.box.width * 1.15f) {
                    WritingMode.VERTICAL
                } else {
                    WritingMode.HORIZONTAL
                },
            )
        }

        // No instance masks and no bubbles: every box contributes the ink inside
        // it, which is the same rule a box the user drew follows.
        val mask = TextMask.build(
            source.width,
            source.height,
            planes = emptyList(),
            source = source,
            inkBoxes = kept.map { it.box to 0f },
        )
        val millis = System.currentTimeMillis() - started
        PipelineLog.line(
            "animetext: $side px, text=${layers.size} " +
                "mask=${if (mask != null) "yes" else "none"} total=${millis}ms",
        )
        return DetectionResult(
            regions = regions,
            texts = layers,
            mask = mask,
            maskScale = TextMask.SCALE,
            millis = millis,
        )
    }

    private data class Hit(val box: Box, val score: Float)

    /**
     * Drops the duplicate boxes the model draws around one text: a box that is
     * the union of two others, and a bubble-shaped box around a single text box.
     * Both keep the box that hugs the lettering — see [singleContainerIndices]
     * for why the small one wins.
     */
    private fun dropDuplicates(hits: List<Hit>): List<Hit> {
        val boxes = hits.map { it.box }
        val unions = unionBoxIndices(boxes, combinedBoxCoverage)
        val containers = singleContainerIndices(boxes, unions)
        val dropped = unions + containers
        if (dropped.isEmpty()) return hits
        PipelineLog.line(
            "animetext: dropped ${unions.size} combined and ${containers.size} container box(es)",
        )
        return hits.filterIndexed { index, _ -> index !in dropped }
    }

    /** Half the page's longest side, rounded up to 32 and clamped to a sane pair of bounds. */
    private fun sideFor(width: Int, height: Int): Int {
        val longest = max(width, height)
        val half = (longest + 1) / 2
        return ((half + 31) / 32 * 32).coerceIn(MIN_SIDE, MAX_SIDE)
    }

    /**
     * The page scaled into a square canvas, padded with the grey the model was
     * trained with. Returns NCHW floats in 0..1, which is what the graph wants;
     * the tensor is built from this buffer without a second copy.
     */
    private fun letterbox(
        source: Bitmap,
        side: Int,
        scaledWidth: Int,
        scaledHeight: Int,
        padX: Int,
        padY: Int,
    ): FloatBuffer {
        val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        try {
            Canvas(square).apply {
                drawColor(Color.rgb(PAD, PAD, PAD))
                drawBitmap(
                    source,
                    null,
                    RectF(padX.toFloat(), padY.toFloat(), (padX + scaledWidth).toFloat(), (padY + scaledHeight).toFloat()),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
            }
            val pixels = IntArray(side * side)
            square.getPixels(pixels, 0, side, 0, 0, side, side)
            val plane = side * side
            val buffer = FloatBuffer.allocate(3 * plane)
            // NCHW: a channel at a time, red then green then blue.
            for (channel in 0..2) {
                val offset = channel * plane
                for (index in 0 until plane) {
                    val color = pixels[index]
                    val value = when (channel) {
                        0 -> (color shr 16) and 0xFF
                        1 -> (color shr 8) and 0xFF
                        else -> color and 0xFF
                    }
                    buffer.put(offset + index, value / 255f)
                }
            }
            return buffer
        } finally {
            square.recycle()
        }
    }

    private fun run(
        graph: OrtSession,
        input: FloatBuffer,
        side: Int,
        scale: Float,
        padX: Int,
        padY: Int,
        pageWidth: Int,
        pageHeight: Int,
    ): List<Hit> {
        val shape = longArrayOf(1, 3, side.toLong(), side.toLong())
        val env = environment ?: OrtEnvironment.getEnvironment().also { environment = it }
        OnnxTensor.createTensor(env, input, shape).use { tensor ->
            graph.run(mapOf(graph.inputNames.first() to tensor)).use { output ->
                val value = output.get(0) as OnnxTensor
                val shapeOut = value.info.shape
                // [1, 4 + classes, anchors]
                val channels = shapeOut[1].toInt()
                val anchors = shapeOut[2].toInt()
                val raw = value.floatBuffer
                val data = FloatArray(channels * anchors)
                raw.get(data)
                return decode(data, channels, anchors, scale, padX, padY, pageWidth, pageHeight)
            }
        }
    }

    /**
     * Score filter, letterbox inverse, page clamp and NMS, in that order: a box
     * is taken into page space before suppression so two passes over a seam
     * would compare in the same space (this detector runs one pass, but the
     * order keeps the geometry honest).
     */
    private fun decode(
        data: FloatArray,
        channels: Int,
        anchors: Int,
        scale: Float,
        padX: Int,
        padY: Int,
        pageWidth: Int,
        pageHeight: Int,
    ): List<Hit> {
        val boxes = ArrayList<Box>(anchors / 8)
        val scores = ArrayList<Float>(anchors / 8)
        for (anchor in 0 until anchors) {
            val score = data[4 * anchors + anchor]
            if (score < scoreThreshold) continue
            val cx = data[anchor]
            val cy = data[anchors + anchor]
            val w = data[2 * anchors + anchor]
            val h = data[3 * anchors + anchor]
            if (w <= 1f || h <= 1f) continue
            val left = ((cx - w / 2) - padX) / scale
            val top = ((cy - h / 2) - padY) / scale
            val right = ((cx + w / 2) - padX) / scale
            val bottom = ((cy + h / 2) - padY) / scale
            val box = Box(
                left.coerceIn(0f, (pageWidth - 1).toFloat()),
                top.coerceIn(0f, (pageHeight - 1).toFloat()),
                right.coerceIn(1f, pageWidth.toFloat()),
                bottom.coerceIn(1f, pageHeight.toFloat()),
            )
            if (box.width < MIN_EDGE || box.height < MIN_EDGE) continue
            boxes += box
            scores += score
        }
        val order = boxes.indices.sortedByDescending { scores[it] }
        val kept = ArrayList<Hit>(order.size)
        val taken = BooleanArray(boxes.size)
        for (index in order) {
            if (taken[index]) continue
            val box = boxes[index]
            kept += Hit(box, scores[index])
            for (other in order) {
                if (taken[other] || other == index) continue
                if (intersectionOverUnion(box, boxes[other]) > IOU) taken[other] = true
            }
        }
        return kept
    }

    private fun intersectionOverUnion(a: Box, b: Box): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        val overlap = max(0f, right - left) * max(0f, bottom - top)
        if (overlap <= 0f) return 0f
        val union = a.width * a.height + b.width * b.height - overlap
        return if (union <= 0f) 0f else overlap / union
    }

    override fun close() {
        runCatching { session?.close() }
        session = null
    }

    private companion object {
        const val IOU = 0.5f
        /** A box thinner than this is a line, not lettering. */
        const val MIN_EDGE = 4f
        const val MIN_SIDE = 640
        const val MAX_SIDE = 1280
        /** Ultralytics' letterbox grey. */
        const val PAD = 114
    }
}
