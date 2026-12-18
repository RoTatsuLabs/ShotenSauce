package org.koitharu.kotatsu.mtl.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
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
import java.nio.LongBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Page detection with `ogkalu/comic-text-and-bubble-detector` (Apache-2.0), an
 * RT-DETR-v2 model that labels speech balloons (0), text inside a balloon (1)
 * and free text (2) in a single 640 px pass.
 *
 * Inputs are `images` `[1,3,640,640]` (RGB, /255, stretched) and
 * `orig_target_sizes` `[1,2]`; the outputs are `labels`, `boxes` (page pixels)
 * and `scores`. Text boxes become text layers and balloons become regions, so
 * the auto-fit pass gets its outlines without a second model. The mask is the
 * ink found inside each text box.
 */
class ComicTextDetector(
    private val file: String,
    private val scoreThreshold: Float,
    private val dropCombinedBoxes: Boolean,
    private val threads: Int,
    private val combinedBoxCoverage: Float = DEFAULT_UNION_COVERAGE,
) : PageDetector {

    override val name: String = "Comic text and bubble detector"

    private var environment: OrtEnvironment? = null
    private var session: OrtSession? = null

    private fun session(): OrtSession {
        session?.let { return it }
        val weights = ModelLibrary.fileFor(file) ?: error("$name is not downloaded")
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

        val hits = runPage(graph, source, isCancelled, onProgress)
        if (isCancelled()) throw CancellationException("Detection stopped")

        val bubbles = hits.filter { it.label == BUBBLE }
        var texts = hits.filter { it.label != BUBBLE }
        if (dropCombinedBoxes && texts.size > 1) {
            val boxes = texts.map { it.box }
            val unions = unionBoxIndices(boxes, combinedBoxCoverage)
            val dropped = unions + singleContainerIndices(boxes, unions)
            if (dropped.isNotEmpty()) {
                PipelineLog.line("comic detector: dropped ${dropped.size} duplicate text box(es)")
                texts = texts.filterIndexed { index, _ -> index !in dropped }
            }
        }

        val regions = ArrayList<Region>(texts.size + bubbles.size)
        val layers = ArrayList<TextLayer>(texts.size)
        for (hit in bubbles) {
            regions += Region(id = newId("rg"), kind = RegionKind.BUBBLE, box = hit.box, score = hit.score)
        }
        for (hit in texts) {
            val region = Region(id = newId("rg"), kind = RegionKind.TEXT, box = hit.box, score = hit.score)
            regions += region
            layers += TextLayer(
                id = newId("tx"),
                regionId = region.id,
                box = hit.box,
                typography = TypographySampler.sample(source, hit.box),
                role = TextRole.DIALOGUE,
                direction = if (hit.box.height >= hit.box.width * 1.15f) {
                    WritingMode.VERTICAL
                } else {
                    WritingMode.HORIZONTAL
                },
            )
        }

        val mask = TextMask.build(
            source.width,
            source.height,
            planes = emptyList(),
            source = source,
            inkBoxes = texts.map { it.box to 0f },
        )
        val millis = System.currentTimeMillis() - started
        PipelineLog.line(
            "comic detector: text=${layers.size} bubbles=${bubbles.size} " +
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

    private data class Hit(val label: Long, val box: Box, val score: Float)

    /**
     * Tall pages are read in near-square windows, because the model stretches
     * its input into a square and would squash a long strip until small
     * lettering vanishes. Boxes from every window are merged back onto the page.
     */
    private fun runPage(
        graph: OrtSession,
        source: Bitmap,
        isCancelled: () -> Boolean,
        onProgress: (DetectPhase, Int, Int) -> Unit,
    ): List<Hit> {
        val tops = PageWindows.tops(source.width, source.height)
        if (tops.size == 1) {
            return run(graph, source).also { onProgress(DetectPhase.PASSES, 1, 1) }
        }
        val found = ArrayList<PageWindows.Found>()
        tops.forEachIndexed { index, top ->
            if (isCancelled()) throw CancellationException("Detection stopped")
            val height = PageWindows.windowHeight(source.width, source.height, top)
            val crop = Bitmap.createBitmap(source, 0, top, source.width, height)
            val hits = try {
                run(graph, crop)
            } finally {
                if (crop !== source) crop.recycle()
            }
            for (hit in hits) {
                found += PageWindows.place(
                    group = if (hit.label == BUBBLE) 0 else 1,
                    label = hit.label,
                    local = hit.box,
                    score = hit.score,
                    window = index,
                    top = top,
                    windowHeight = height,
                    windowCount = tops.size,
                )
            }
            onProgress(DetectPhase.PASSES, index + 1, tops.size)
        }
        val merged = PageWindows.merge(found, IOU)
        PipelineLog.line(
            "comic detector: ${tops.size} window(s) on a ${source.width}x${source.height} page, " +
                "${found.size} box(es) before merging, ${merged.size} after",
        )
        return merged.map { Hit(it.label, it.box, it.score) }
    }

    private fun run(graph: OrtSession, source: Bitmap): List<Hit> {
        val env = environment ?: OrtEnvironment.getEnvironment().also { environment = it }
        val input = stretch(source)
        OnnxTensor.createTensor(env, input, longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())).use { tensor ->
            OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(longArrayOf(source.width.toLong(), source.height.toLong())),
                longArrayOf(1, 2),
            ).use { sizes ->
                graph.run(mapOf("images" to tensor, "orig_target_sizes" to sizes)).use { output ->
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
    ): List<Hit> {
        val order = scores.indices.filter { scores[it] >= scoreThreshold && labels[it] in 0L..2L }
            .sortedByDescending { scores[it] }
        val kept = ArrayList<Hit>(order.size)
        for (index in order) {
            val box = Box(
                boxes[index * 4].coerceIn(0f, (pageWidth - 1).toFloat()),
                boxes[index * 4 + 1].coerceIn(0f, (pageHeight - 1).toFloat()),
                boxes[index * 4 + 2].coerceIn(1f, pageWidth.toFloat()),
                boxes[index * 4 + 3].coerceIn(1f, pageHeight.toFloat()),
            )
            if (box.width < MIN_EDGE || box.height < MIN_EDGE) continue
            // The int8 export sometimes leaves duplicate queries: suppress them
            // within the same class only, since a text box sits inside its balloon.
            val sameKind = { other: Hit -> (other.label == BUBBLE) == (labels[index] == BUBBLE) }
            if (kept.any { sameKind(it) && intersectionOverUnion(it.box, box) > IOU }) continue
            kept += Hit(labels[index], box, scores[index])
        }
        return kept
    }

    private fun intersectionOverUnion(a: Box, b: Box): Float {
        val overlap = max(0f, min(a.right, b.right) - max(a.left, b.left)) *
            max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
        if (overlap <= 0f) return 0f
        val union = a.width * a.height + b.width * b.height - overlap
        return if (union <= 0f) 0f else overlap / union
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
            for (index in 0 until plane) {
                val color = pixels[index]
                buffer.put(index, ((color shr 16) and 0xFF) / 255f)
                buffer.put(plane + index, ((color shr 8) and 0xFF) / 255f)
                buffer.put(2 * plane + index, (color and 0xFF) / 255f)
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
        const val BUBBLE = 0L
        const val IOU = 0.5f
        const val MIN_EDGE = 4f
    }
}
