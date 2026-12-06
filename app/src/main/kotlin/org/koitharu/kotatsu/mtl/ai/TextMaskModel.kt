package org.koitharu.kotatsu.mtl.ai

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Color
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.ModelLibrary
import org.koitharu.kotatsu.mtl.model.TextLayer
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * `comic-text-mask` (TareHimself): a per-box "text vs not-text" segmenter.
 *
 * It is not a detector. The boxes come from the detector as usual; this model is
 * shown each box with a little context, letterboxed into 384x384, and answers a
 * text probability for that crop. That is the shape the model was trained on —
 * detector-style crops — so it reads the lettering tightly and never marks a
 * region the detector did not call text: the layout model's mask covered a whole
 * blob of rock on 11.jpg, and this cannot.
 *
 * The output is a page-scale mask at [TextMask.SCALE], white where the hole is,
 * the same convention as every other mask in the app. A box the model returns
 * almost nothing for is left to the caller's ink fallback, which is why a
 * portrait manga box with a single small glyph still gets its lettering.
 */
class TextMaskModel(
    /** The manifest file name; resolved through [ModelLibrary]. */
    private val fileName: String,
    private val threads: Int,
) {

    private var environment: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var inputName: String = "image"

    /** What the export expects, and what it was trained on. */
    private val side = 384

    /** Context around the box, as a share of its short side. */
    private val padShare = 0.12f

    private fun engine(): OrtSession {
        session?.let { return it }
        val file: File = ModelLibrary.fileFor(fileName) ?: error("$fileName is not downloaded")
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads.coerceAtLeast(1))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val started = System.currentTimeMillis()
        val opened = env.createSession(file.absolutePath, options)
        environment = env
        session = opened
        inputName = opened.inputNames.firstOrNull() ?: "image"
        PipelineLog.line(
            "mask model: $fileName ${file.length() / (1024 * 1024)}MB ready in " +
                "${System.currentTimeMillis() - started}ms, input=$inputName",
        )
        return opened
    }

    /**
     * Runs every box and unions the answers into one mask bitmap.
     *
     * Only a box's own rectangle is written, never the padded crop: the context
     * is there to help the model, not to extend the hole it is allowed to make.
     *
     * @param onProgress called after each box with (done, total).
     */
    fun mask(
        source: Bitmap,
        boxes: List<TextLayer>,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Bitmap? {
        if (boxes.isEmpty()) return null
        val pageWidth = source.width
        val pageHeight = source.height
        val width = (pageWidth * TextMask.SCALE).roundToInt().coerceAtLeast(1)
        val height = (pageHeight * TextMask.SCALE).roundToInt().coerceAtLeast(1)
        val bits = BooleanArray(width * height)
        val sourcePixels = IntArray(pageWidth * pageHeight)
        source.getPixels(sourcePixels, 0, pageWidth, 0, 0, pageWidth, pageHeight)
        val network = engine()
        val env = environment ?: OrtEnvironment.getEnvironment()
        val square = ByteArray(3 * side * side)
        val shape = longArrayOf(1, 3, side.toLong(), side.toLong())
        var stamped = 0
        for ((index, layer) in boxes.withIndex()) {
            if (isCancelled()) break
            val box = grow(layer.box, pageWidth, pageHeight)
            val cw = box.right - box.left
            val ch = box.bottom - box.top
            if (cw < 4 || ch < 4) continue
            val scale = side.toFloat() / max(cw, ch)
            val nw = (cw * scale).roundToInt().coerceIn(1, side)
            val nh = (ch * scale).roundToInt().coerceIn(1, side)
            val ox = (side - nw) / 2
            val oy = (side - nh) / 2
            // Letterboxed uint8 RGB, pad 0: the model carries /255 and the
            // ImageNet normalisation in its own graph.
            square.fill(0)
            for (ty in 0 until nh) {
                val sy = (box.top + ty / scale).toInt().coerceIn(0, pageHeight - 1)
                for (tx in 0 until nw) {
                    val sx = (box.left + tx / scale).toInt().coerceIn(0, pageWidth - 1)
                    val color = sourcePixels[sy * pageWidth + sx]
                    val at = (oy + ty) * side + ox + tx
                    square[at] = (Color.red(color) and 0xFF).toByte()
                    square[side * side + at] = (Color.green(color) and 0xFF).toByte()
                    square[2 * side * side + at] = (Color.blue(color) and 0xFF).toByte()
                }
            }
            val prob = FloatArray(side * side)
            OnnxTensor.createTensor(env, ByteBuffer.wrap(square), shape, OnnxJavaType.UINT8)
                .use { tensor ->
                    network.run(mapOf(inputName to tensor)).use { output ->
                        @Suppress("UNCHECKED_CAST")
                        val values = output[0].value as Array<Array<Array<FloatArray>>>
                        val plane = values[0][0]
                        for (y in 0 until side) {
                            System.arraycopy(plane[y], 0, prob, y * side, side)
                        }
                    }
                }
            // Stamp the box's own rectangle, sampling the probability at the
            // corresponding letterboxed position.
            val left = (layer.box.left * TextMask.SCALE).toInt().coerceIn(0, width - 1)
            val top = (layer.box.top * TextMask.SCALE).toInt().coerceIn(0, height - 1)
            val right = (layer.box.right * TextMask.SCALE).toInt().coerceIn(left + 1, width)
            val bottom = (layer.box.bottom * TextMask.SCALE).toInt().coerceIn(top + 1, height)
            for (my in top until bottom) {
                val fy = ((my + 0.5f) / TextMask.SCALE - box.top) * scale
                val py = (oy + fy).toInt()
                if (py !in oy until oy + nh) continue
                val row = py * side
                for (mx in left until right) {
                    val fx = ((mx + 0.5f) / TextMask.SCALE - box.left) * scale
                    val px = (ox + fx).toInt()
                    if (px !in ox until ox + nw) continue
                    if (prob[row + px] < 0.5f) continue
                    bits[my * width + mx] = true
                    stamped++
                }
            }
            onProgress(index + 1, boxes.size)
        }
        if (stamped == 0) return null
        val mask = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        for (i in pixels.indices) if (bits[i]) pixels[i] = -1
        mask.setPixels(pixels, 0, width, 0, 0, width, height)
        PipelineLog.line("mask model: ${boxes.size} box(es), $stamped cell(s)")
        return mask
    }

    /** The box plus context around it, clamped to the page. */
    private fun grow(box: Box, pageWidth: Int, pageHeight: Int): Box {
        val short = min(box.width, box.height)
        val pad = max(2f, short * padShare)
        return Box(
            left = (box.left - pad).coerceIn(0f, pageWidth - 2f),
            top = (box.top - pad).coerceIn(0f, pageHeight - 2f),
            right = (box.right + pad).coerceIn(2f, pageWidth.toFloat()),
            bottom = (box.bottom + pad).coerceIn(2f, pageHeight.toFloat()),
        )
    }

    fun close() {
        runCatching { session?.close() }
        session = null
        environment = null
    }
}
