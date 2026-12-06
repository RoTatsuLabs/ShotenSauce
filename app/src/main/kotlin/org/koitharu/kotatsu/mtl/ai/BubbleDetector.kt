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
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.ModelLibrary
import org.koitharu.kotatsu.mtl.model.Region
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.newId
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One selectable speech-balloon detector.
 *
 * The bubble detector is not a [org.koitharu.kotatsu.mtl.model.Stage]: detection places the
 * text boxes, and this runs once afterwards, only when "Auto-fit to bubble" is
 * on, so the auto-fit pass has an outline to size the box against. A bubble
 * model never reads or changes the text.
 */
interface BubbleDetector {

    /** Shown in Settings and in the log. */
    val name: String

    /**
     * Finds the page's speech balloons. [isCancelled] is polled between passes;
     * a cancelled model throws [CancellationException] rather than returning
     * half a page.
     */
    fun detect(
        source: Bitmap,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<Region>

    fun close()
}

/**
 * The phone-size int8 export of `ogkalu/comic-text-and-bubble-detector`, an
 * RT-DETR-v2 model.
 *
 * Inputs are `images` `[1,3,640,640]` (RGB, /255, stretched rather than
 * letterboxed) and `orig_target_sizes` `[1,2]` (`[width, height]`). The outputs
 * are `labels` `[1,300]`, `boxes` `[1,300,4]` in page pixels and `scores`
 * `[1,300]`. Label 0 is a bubble; 1 and 2 are text and are ignored here. The
 * model is end-to-end, but a light NMS still removes the duplicate queries the
 * int8 export sometimes leaves.
 */
class ComicTextBubbleDetector(
    private val file: String,
    private val scoreThreshold: Float,
    private val threads: Int,
) : BubbleDetector {

    override val name: String = "Comic text bubble detector"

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
        onProgress: (Int, Int) -> Unit,
    ): List<Region> {
        if (isCancelled()) throw CancellationException("Bubble detection stopped")
        onProgress(0, 1)
        val graph = session()
        onProgress(1, 1)
        if (isCancelled()) throw CancellationException("Bubble detection stopped")

        val input = stretch(source)
        val env = environment ?: OrtEnvironment.getEnvironment().also { environment = it }
        OnnxTensor.createTensor(env, input, longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())).use { tensor ->
            OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(longArrayOf(source.width.toLong(), source.height.toLong())),
                longArrayOf(1, 2),
            ).use { sizes ->
                graph.run(mapOf("images" to tensor, "orig_target_sizes" to sizes)).use { output ->
                    // The graph's outputs are ordered labels, boxes, scores.
                    // `get(name)` returns an Optional, so the positional form is
                    // the one that is an OnnxTensor here.
                    val labels = (output.get(0) as OnnxTensor).longBuffer
                    val boxes = (output.get(1) as OnnxTensor).floatBuffer
                    val scores = (output.get(2) as OnnxTensor).floatBuffer
                    val count = scores.remaining()
                    val labelData = LongArray(count)
                    val boxData = FloatArray(count * 4)
                    val scoreData = FloatArray(count)
                    labels.get(labelData)
                    boxes.get(boxData)
                    scores.get(scoreData)
                    return collect(labelData, boxData, scoreData, source.width, source.height)
                }
            }
        }
    }

    private fun collect(
        labels: LongArray,
        boxes: FloatArray,
        scores: FloatArray,
        pageWidth: Int,
        pageHeight: Int,
    ): List<Region> {
        val hits = ArrayList<Region>(16)
        for (index in scores.indices) {
            if (labels[index] != 0L || scores[index] < scoreThreshold) continue
            val left = boxes[index * 4]
            val top = boxes[index * 4 + 1]
            val right = boxes[index * 4 + 2]
            val bottom = boxes[index * 4 + 3]
            val box = Box(
                left.coerceIn(0f, (pageWidth - 1).toFloat()),
                top.coerceIn(0f, (pageHeight - 1).toFloat()),
                right.coerceIn(1f, pageWidth.toFloat()),
                bottom.coerceIn(1f, pageHeight.toFloat()),
            )
            if (box.width < MIN_EDGE || box.height < MIN_EDGE) continue
            if (hits.any { intersectionOverUnion(it.box, box) > IOU }) continue
            hits += Region(
                id = newId("rg"),
                kind = RegionKind.BUBBLE,
                box = box,
                score = scores[index],
            )
        }
        PipelineLog.line("bubble: comic detector found ${hits.size} balloon(s)")
        return hits
    }

    /** The page stretched into [SIDE] x [SIDE], NCHW in 0..1. */
    private fun stretch(source: Bitmap): FloatBuffer {
        val square = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        try {
            Canvas(square).drawBitmap(
                source,
                null,
                RectF(0f, 0f, SIDE.toFloat(), SIDE.toFloat()),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
            val pixels = IntArray(SIDE * SIDE)
            square.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
            val plane = SIDE * SIDE
            val buffer = FloatBuffer.allocate(3 * plane)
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

    override fun close() {
        runCatching { session?.close() }
        session = null
    }

    private companion object {
        const val SIDE = 640
        const val IOU = 0.5f
        const val MIN_EDGE = 4f
    }
}

/**
 * The ONNX export of `huyvux3005/manga109-segmentation-bubble`, a YOLO11n
 * instance segmenter with one class (`speech-bubble`).
 *
 * The graph is fixed at 1600 x 1600 and returns `output0` `[1,37,52500]`
 * (four box values, one class score and 32 mask coefficients) plus `output1`,
 * the mask prototypes. The boxes are enough here: a balloon's outline is what
 * auto-fit needs, and the mask would only be a slower way to the same rectangle.
 * Preprocessing is Ultralytics' square letterbox with the grey 114 padding.
 */
class SpeechBubbleYoloDetector(
    private val file: String,
    private val scoreThreshold: Float,
    private val threads: Int,
) : BubbleDetector {

    override val name: String = "Speech bubble YOLO11n"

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
        onProgress: (Int, Int) -> Unit,
    ): List<Region> {
        if (isCancelled()) throw CancellationException("Bubble detection stopped")
        onProgress(0, 1)
        val graph = session()
        onProgress(1, 1)
        if (isCancelled()) throw CancellationException("Bubble detection stopped")

        val letterbox = Letterbox.of(source.width, source.height)
        val input = letterbox.build(source)
        val env = environment ?: OrtEnvironment.getEnvironment().also { environment = it }
        OnnxTensor.createTensor(
            env,
            input,
            longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong()),
        ).use { tensor ->
            graph.run(mapOf("images" to tensor)).use { output ->
                val value = output.get(0) as OnnxTensor
                val shape = value.info.shape
                val channels = shape[1].toInt()
                val anchors = shape[2].toInt()
                val data = FloatArray(channels * anchors)
                value.floatBuffer.get(data)
                return collect(data, channels, anchors, letterbox)
            }
        }
    }

    private fun collect(
        data: FloatArray,
        channels: Int,
        anchors: Int,
        letterbox: Letterbox,
    ): List<Region> {
        val candidates = ArrayList<Region>(32)
        for (anchor in 0 until anchors) {
            val score = data[4 * anchors + anchor]
            if (score < scoreThreshold) continue
            val cx = data[anchor]
            val cy = data[anchors + anchor]
            val w = data[2 * anchors + anchor]
            val h = data[3 * anchors + anchor]
            if (w <= 1f || h <= 1f) continue
            val left = (cx - w / 2f - letterbox.padX) / letterbox.gain
            val top = (cy - h / 2f - letterbox.padY) / letterbox.gain
            val right = (cx + w / 2f - letterbox.padX) / letterbox.gain
            val bottom = (cy + h / 2f - letterbox.padY) / letterbox.gain
            val box = Box(
                left.coerceIn(0f, (letterbox.pageWidth - 1).toFloat()),
                top.coerceIn(0f, (letterbox.pageHeight - 1).toFloat()),
                right.coerceIn(1f, letterbox.pageWidth.toFloat()),
                bottom.coerceIn(1f, letterbox.pageHeight.toFloat()),
            )
            if (box.width < MIN_EDGE || box.height < MIN_EDGE) continue
            candidates += Region(
                id = newId("rg"),
                kind = RegionKind.BUBBLE,
                box = box,
                score = score,
            )
        }
        val kept = ArrayList<Region>(candidates.size)
        for (candidate in candidates.sortedByDescending { it.score }) {
            if (kept.any { intersectionOverUnion(it.box, candidate.box) > IOU }) continue
            kept += candidate
        }
        PipelineLog.line("bubble: yolo11n found ${kept.size} balloon(s)")
        return kept
    }

    override fun close() {
        runCatching { session?.close() }
        session = null
    }

    /** The square letterbox and its inverse, in page pixels. */
    private data class Letterbox(
        val pageWidth: Int,
        val pageHeight: Int,
        val gain: Float,
        val padX: Int,
        val padY: Int,
    ) {
        fun build(source: Bitmap): FloatBuffer {
            val resizedWidth = (source.width * gain).roundToInt().coerceIn(1, SIDE)
            val resizedHeight = (source.height * gain).roundToInt().coerceIn(1, SIDE)
            val square = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
            try {
                Canvas(square).apply {
                    drawColor(Color.rgb(PAD, PAD, PAD))
                    drawBitmap(
                        source,
                        null,
                        RectF(
                            padX.toFloat(),
                            padY.toFloat(),
                            (padX + resizedWidth).toFloat(),
                            (padY + resizedHeight).toFloat(),
                        ),
                        Paint(Paint.FILTER_BITMAP_FLAG),
                    )
                }
                val pixels = IntArray(SIDE * SIDE)
                square.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
                val plane = SIDE * SIDE
                val buffer = FloatBuffer.allocate(3 * plane)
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

        companion object {
            fun of(width: Int, height: Int): Letterbox {
                val gain = min(SIDE.toFloat() / width, SIDE.toFloat() / height)
                val resizedWidth = (width * gain).roundToInt().coerceIn(1, SIDE)
                val resizedHeight = (height * gain).roundToInt().coerceIn(1, SIDE)
                return Letterbox(
                    pageWidth = width,
                    pageHeight = height,
                    gain = gain,
                    padX = (SIDE - resizedWidth) / 2,
                    padY = (SIDE - resizedHeight) / 2,
                )
            }
        }
    }

    private companion object {
        const val SIDE = 1600
        const val IOU = 0.45f
        const val MIN_EDGE = 4f
        /** Ultralytics' letterbox grey. */
        const val PAD = 114
    }
}

/** Intersection over union, used to drop a duplicate declaration of one box. */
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
