package org.koitharu.kotatsu.mtl.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.ModelLibrary
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Hayai OCR v2.7 through ONNX Runtime: the INT4 prefill + INT8 decode mobile set.
 *
 * The ONNX export is two dynamic graphs: `hayai_prefill_int4` runs the SigLIP2
 * NaFlex vision tower once per bubble, then `hayai_decode_int8` repeats one
 * token at a time with a KV cache. Both stay on the CPU: the autoregressive
 * token loop is launch-latency bound, and the INT4/INT8 kernels are already
 * fast enough that ~1 s per textbox is the measured cost.
 *
 * The crop is not squashed to a square. The NaFlex policy picks a patch budget
 * (128 to 512 patches, as upstream's `_select_best_max_patches`) from the
 * crop's aspect ratio, resizes to a multiple of 16 px, and builds 16x16x3
 * patches; the position table is area-resampled to the same grid. A page's
 * crops whose grids are alike run as one batch (up to eight, padded to the
 * longest grid) through both graphs, so the token loop is one call per step
 * rather than one per crop; mixed sizes stay sequential. The tokenizer is the
 * model's own `tokenizer.json`, read with the same byte-level BPE decoder the
 * old TFLite export used.
 */
class OcrEngine(
    private val context: Context,
    private val threads: Int,
) : PageOcr {

    override val name: String = "Hayai OCR v2.7 Supernova"

    private var environment: OrtEnvironment? = null
    private var prefillSession: OrtSession? = null
    private var decodeSession: OrtSession? = null
    private val vocabulary by lazy { loadVocabulary() }
    private var posSide = 0
    private var posDim = 0
    private var posGrid = FloatArray(0)

    private fun openSession(file: File): OrtSession {
        val env = environment ?: OrtEnvironment.getEnvironment().also { environment = it }
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads.coerceAtLeast(1))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return try {
            env.createSession(file.absolutePath, options)
        } finally {
            runCatching { options.close() }
        }
    }

    private fun prefill(): OrtSession {
        prefillSession?.let { return it }
        val file = ModelLibrary.fileFor("hayai_prefill_int4.onnx")
            ?: error("Hayai prefill is not downloaded")
        return openSession(file).also { prefillSession = it }
    }

    private fun decode(): OrtSession {
        decodeSession?.let { return it }
        val file = ModelLibrary.fileFor("hayai_decode_int8.onnx")
            ?: error("Hayai decode graph is not downloaded")
        return openSession(file).also { decodeSession = it }
    }

    /**
     * Reads a page's crops as one batch. 0.102's recognizer pads every crop to
     * the batch's longest patch grid and runs the prefill and the token loop
     * once for all of them, so ten bubbles cost one session call per token
     * rather than ten. A batch that fails falls back to the per-crop path.
     *
     * [onProgress] receives the share of crops read so far, from 0 to 1. Inside
     * a batch it follows the token loop, so a slow line still moves the bar.
     */
    override suspend fun recognizePage(
        source: Bitmap,
        boxes: List<Box>,
        onProgress: (Float) -> Unit,
    ): List<OcrResult> =
        withContext(Threading.cpu) {
            if (boxes.isEmpty()) return@withContext emptyList()
            val results = ArrayList<OcrResult>(boxes.size)
            // A batch that fails after reporting its own share falls back to
            // reading the same crops one at a time from the chunk's start; the
            // guard keeps the bar from slipping backwards in that case.
            var reported = 0f
            fun report(value: Float) {
                val clamped = value.coerceIn(0f, 1f)
                if (clamped > reported) {
                    reported = clamped
                    onProgress(clamped)
                }
            }
            var start = 0
            while (start < boxes.size) {
                val end = min(start + MAX_BATCH, boxes.size)
                val chunk = boxes.subList(start, end)
                val base = start
                val batch = runCatching {
                    recognizeBatch(source, chunk) { share ->
                        report((base + share * chunk.size) / boxes.size)
                    }
                }.getOrElse { error ->
                    PipelineLog.line(
                        "ocr: batch of ${chunk.size} failed (${error.message}), using one crop at a time",
                    )
                    chunk.mapIndexed { index, box ->
                        val result = recognizeOnce(source, box, System.currentTimeMillis())
                        report((base + index + 1).toFloat() / boxes.size)
                        result
                    }
                }
                results += batch
                start = end
                report(end.toFloat() / boxes.size)
            }
            results
        }

    private data class Target(val th: Int, val tw: Int, val nh: Int, val nw: Int) {
        val patches: Int get() = max(8, ((nh * nw + 7) / 8) * 8)
        val visible: Int get() = ((nh + 1) / 2) * ((nw + 1) / 2)
    }

    private fun targetOf(crop: Bitmap): Target {
        val maxPatches = selectMaxPatches(crop.height, crop.width)
        val size = naflexTargetSize(crop.height, crop.width, maxPatches)
        return Target(size[0], size[1], size[2], size[3])
    }

    private fun recognizeBatch(
        source: Bitmap,
        boxes: List<Box>,
        onProgress: (Float) -> Unit = {},
    ): List<OcrResult> {
        val started = System.currentTimeMillis()
        val crops = boxes.map { crop(source, it) }
        try {
            val targets = crops.map { targetOf(it) }
            val count = crops.size
            if (count == 1) {
                return listOf(recognizeOnce(source, boxes[0], started))
            }
            // Padding every crop to the longest grid only pays when the crops
            // are alike. One long strip beside eight small bubbles made a batch
            // slower than reading them one at a time, so mixed sizes stay
            // sequential.
            if (targets.maxOf { it.patches } > targets.minOf { it.patches } * 3 / 2) {
                PipelineLog.line("ocr: crop sizes differ, reading one at a time")
                return boxes.mapIndexed { index, box ->
                    val result = recognizeOnce(source, box, System.currentTimeMillis())
                    onProgress((index + 1).toFloat() / count)
                    result
                }
            }
            val batchPatches = targets.maxOf { it.patches }
            val lVisMax = targets.maxOf { it.visible }
            ensurePositions()

            val pixelValues = FloatArray(count * batchPatches * PATCH_DIM)
            val posValues = FloatArray(count * batchPatches * PATCH_DIM)
            for (index in 0 until count) {
                val target = targets[index]
                val crop = crops[index]
                val scaled = Bitmap.createScaledBitmap(crop, target.tw, target.th, true)
                val pixels = IntArray(target.tw * target.th)
                scaled.getPixels(pixels, 0, target.tw, 0, 0, target.tw, target.th)
                if (scaled !== crop) scaled.recycle()
                writePatches(pixels, target, pixelValues, index * batchPatches * PATCH_DIM)
                // The scaling and patch writing is visible work before the
                // encoder runs; give it the first tenth of the batch.
                onProgress(0.1f * (index + 1) / count)
                val positional = posEmbeds(target.nh, target.nw)
                System.arraycopy(
                    positional,
                    0,
                    posValues,
                    index * batchPatches * PATCH_DIM,
                    positional.size,
                )
            }

            val spatial = LongArray(count * 2)
            for (index in 0 until count) {
                spatial[index * 2] = targets[index].nh.toLong()
                spatial[index * 2 + 1] = targets[index].nw.toLong()
            }
            val bos = LongArray(count) { BOS }
            val arange = LongArray(lVisMax) { it.toLong() }

            val env = OrtEnvironment.getEnvironment()
            val fill = prefill()
            val decodeSession = decode()
            val tensors = ArrayList<OnnxTensor>(5)
            var prefill: OrtSession.Result? = null
            var last: OrtSession.Result? = null
            try {
                tensors += OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(pixelValues),
                    longArrayOf(count.toLong(), batchPatches.toLong(), PATCH_DIM.toLong()),
                )
                tensors += OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(posValues),
                    longArrayOf(count.toLong(), batchPatches.toLong(), PATCH_DIM.toLong()),
                )
                tensors += OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(spatial),
                    longArrayOf(count.toLong(), 2),
                )
                tensors += OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(bos),
                    longArrayOf(count.toLong(), 1),
                )
                tensors += OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(arange),
                    longArrayOf(lVisMax.toLong()),
                )
                prefill = fill.run(
                    mapOf(
                        "pixel_values" to tensors[0],
                        "pos_embeds" to tensors[1],
                        "spatial_shapes" to tensors[2],
                        "bos_ids" to tensors[3],
                        "l_vis_arange" to tensors[4],
                    ),
                )
                for (tensor in tensors) runCatching { tensor.close() }
                tensors.clear()

                val next = IntArray(count) { index ->
                    argmax(
                        (prefill!!.get("logits").get() as OnnxTensor).floatBuffer,
                        index * VOCAB_SIZE,
                        VOCAB_SIZE,
                    )
                }
                val visible = (prefill!!.get("vis_valid").get() as OnnxTensor).longBuffer
                val visibleValues = LongArray(count * lVisMax) { visible.get(it) }
                var mask = LongArray(count * (lVisMax + 1))
                for (index in 0 until count) {
                    for (at in 0 until lVisMax) {
                        mask[index * (lVisMax + 1) + at] = visibleValues[index * lVisMax + at]
                    }
                    mask[index * (lVisMax + 1) + lVisMax] = 1L
                }
                var kCache = prefill.get("k_cache").get() as OnnxTensor
                var vCache = prefill.get("v_cache").get() as OnnxTensor
                last = prefill

                val first = next.copyOf()
                val decoded = Array(count) { ArrayList<Int>() }
                val done = BooleanArray(count) { first[it] == EOS || first[it] == PAD }
                // The encoder is the first fifth of a batch's time; the token
                // loop is the rest, capped at the decode limit. Short lines
                // finish early and the chunk's exact share lands on top.
                onProgress(0.2f)
                // The prefill's logits are the first text token; the decode loop
                // then produces the second and later ones. Appending only the
                // decode output silently dropped that first token — one or two
                // characters, depending on how the tokenizer split them.
                var step = 1
                while (step < MAX_TOKENS && done.any { !it }) {
                    val ids = LongArray(count) { if (done[it]) PAD.toLong() else next[it].toLong() }
                    val idTensor = OnnxTensor.createTensor(
                        env,
                        LongBuffer.wrap(ids),
                        longArrayOf(count.toLong(), 1),
                    )
                    val maskTensor = OnnxTensor.createTensor(
                        env,
                        LongBuffer.wrap(mask),
                        longArrayOf(count.toLong(), (mask.size / count).toLong()),
                    )
                    val position = OnnxTensor.createTensor(
                        env,
                        LongBuffer.wrap(longArrayOf(step.toLong())),
                        longArrayOf(1),
                    )
                    val output = try {
                        decodeSession.run(
                            mapOf(
                                "input_ids" to idTensor,
                                "past_attention_mask" to maskTensor,
                                "position_id" to position,
                                "k_cache_in" to kCache,
                                "v_cache_in" to vCache,
                            ),
                        )
                    } finally {
                        runCatching { idTensor.close() }
                        runCatching { maskTensor.close() }
                        runCatching { position.close() }
                    }
                    val logits = output.get("logits").get() as OnnxTensor
                    for (index in 0 until count) {
                        if (done[index]) continue
                        val id = argmax(logits.floatBuffer, index * VOCAB_SIZE, VOCAB_SIZE)
                        if (id == EOS || id == PAD) {
                            done[index] = true
                        } else {
                            decoded[index] += id
                            next[index] = id
                        }
                    }
                    val oldLength = mask.size / count
                    val grown = LongArray(count * (oldLength + 1))
                    for (index in 0 until count) {
                        System.arraycopy(
                            mask,
                            index * oldLength,
                            grown,
                            index * (oldLength + 1),
                            oldLength,
                        )
                        grown[index * (oldLength + 1) + oldLength] = 1L
                    }
                    mask = grown

                    val previous = last
                    last = output
                    kCache = output.get("k_cache_out").get() as OnnxTensor
                    vCache = output.get("v_cache_out").get() as OnnxTensor
                    if (previous !== prefill) runCatching { previous?.close() }
                    step++
                    onProgress(0.2f + 0.8f * min(step / MAX_TOKENS.toFloat(), 1f))
                }

                val elapsed = System.currentTimeMillis() - started
                return (0 until count).map { index ->
                    val pieces = OcrText.pieces(vocabulary, first[index], decoded[index], EOS, PAD)
                    val text = cleanup(byteLevelDecode(pieces))
                    PipelineLog.line(
                        "ocr batch=$count ${crops[index].width}x${crops[index].height} " +
                            "grid=${targets[index].nh}x${targets[index].nw} -> '$text'",
                    )
                    OcrResult(text, elapsed)
                }
            } finally {
                for (tensor in tensors) runCatching { tensor.close() }
                runCatching { last?.close() }
                if (last !== prefill) runCatching { prefill?.close() }
            }
        } finally {
            for (crop in crops) if (crop !== source) runCatching { crop.recycle() }
        }
    }

    /** Copies a crop's patches into a batch slot, leaving the rest zeroed. */
    private fun writePatches(
        pixels: IntArray,
        target: Target,
        destination: FloatArray,
        offset: Int,
    ) {
        var cursor = offset
        for (py in 0 until target.nh) {
            for (px in 0 until target.nw) {
                for (y in 0 until PATCH_SIZE) {
                    val row = (py * PATCH_SIZE + y) * target.tw + px * PATCH_SIZE
                    for (x in 0 until PATCH_SIZE) {
                        val color = pixels[row + x]
                        destination[cursor++] = Color.red(color) / 255f * 2f - 1f
                        destination[cursor++] = Color.green(color) / 255f * 2f - 1f
                        destination[cursor++] = Color.blue(color) / 255f * 2f - 1f
                    }
                }
            }
        }
    }
    private fun recognizeOnce(source: Bitmap, box: Box, started: Long): OcrResult {
        val crop = crop(source, box)
        val maxPatches = selectMaxPatches(crop.height, crop.width)
        val target = naflexTargetSize(crop.height, crop.width, maxPatches)
        val th = target[0]
        val tw = target[1]
        val nh = target[2]
        val nw = target[3]
        val count = nh * nw
        val nKeep = max(8, ((count + 7) / 8) * 8)

        val scaled = Bitmap.createScaledBitmap(crop, tw, th, true)
        val pixels = IntArray(tw * th)
        scaled.getPixels(pixels, 0, tw, 0, 0, tw, th)
        if (scaled !== crop) scaled.recycle()

        val pixelValues = FloatArray(nKeep * PATCH_DIM)
        for (py in 0 until nh) {
            for (px in 0 until nw) {
                var cursor = (py * nw + px) * PATCH_DIM
                for (y in 0 until PATCH_SIZE) {
                    val row = (py * PATCH_SIZE + y) * tw + px * PATCH_SIZE
                    for (x in 0 until PATCH_SIZE) {
                        val color = pixels[row + x]
                        pixelValues[cursor++] = Color.red(color) / 255f * 2f - 1f
                        pixelValues[cursor++] = Color.green(color) / 255f * 2f - 1f
                        pixelValues[cursor++] = Color.blue(color) / 255f * 2f - 1f
                    }
                }
            }
        }

        ensurePositions()
        val positional = posEmbeds(nh, nw)
        val posValues = FloatArray(nKeep * PATCH_DIM)
        System.arraycopy(positional, 0, posValues, 0, positional.size)

        val lVis = ((nh + 1) / 2) * ((nw + 1) / 2)
        val lVisArange = LongArray(lVis) { it.toLong() }
        val env = OrtEnvironment.getEnvironment()
        val fill = prefill()
        val decodeSession = decode()

        val tensors = ArrayList<OnnxTensor>(5)
        var prefill: OrtSession.Result? = null
        var last: OrtSession.Result? = null
        try {
            tensors += OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(pixelValues),
                longArrayOf(1, nKeep.toLong(), PATCH_DIM.toLong()),
            )
            tensors += OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(posValues),
                longArrayOf(1, nKeep.toLong(), PATCH_DIM.toLong()),
            )
            tensors += OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(longArrayOf(nh.toLong(), nw.toLong())),
                longArrayOf(1, 2),
            )
            tensors += OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(longArrayOf(BOS)),
                longArrayOf(1, 1),
            )
            tensors += OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(lVisArange),
                longArrayOf(lVis.toLong()),
            )

            prefill = fill.run(
                mapOf(
                    "pixel_values" to tensors[0],
                    "pos_embeds" to tensors[1],
                    "spatial_shapes" to tensors[2],
                    "bos_ids" to tensors[3],
                    "l_vis_arange" to tensors[4],
                ),
            )
            for (tensor in tensors) runCatching { tensor.close() }
            tensors.clear()

            var next = argmax((prefill.get("logits").get() as OnnxTensor).floatBuffer, VOCAB_SIZE)
            val visible = (prefill.get("vis_valid").get() as OnnxTensor).longBuffer
            var mask = LongArray(lVis + 1)
            for (index in 0 until lVis) mask[index] = visible.get(index)
            mask[lVis] = 1L
            var kCache = prefill.get("k_cache").get() as OnnxTensor
            var vCache = prefill.get("v_cache").get() as OnnxTensor
            last = prefill

            val first = next
            val decoded = ArrayList<Int>()
            var step = 1
            while (step < MAX_TOKENS && next != EOS && next != PAD) {
                val ids = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(longArrayOf(next.toLong())),
                    longArrayOf(1, 1),
                )
                val maskTensor = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(mask),
                    longArrayOf(1, mask.size.toLong()),
                )
                val position = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(longArrayOf(step.toLong())),
                    longArrayOf(1),
                )
                val output = try {
                    decodeSession.run(
                        mapOf(
                            "input_ids" to ids,
                            "past_attention_mask" to maskTensor,
                            "position_id" to position,
                            "k_cache_in" to kCache,
                            "v_cache_in" to vCache,
                        ),
                    )
                } finally {
                    runCatching { ids.close() }
                    runCatching { maskTensor.close() }
                    runCatching { position.close() }
                }

                next = argmax((output.get("logits").get() as OnnxTensor).floatBuffer, VOCAB_SIZE)
                if (next != EOS && next != PAD) decoded += next
                val grown = LongArray(mask.size + 1)
                System.arraycopy(mask, 0, grown, 0, mask.size)
                grown[mask.size] = 1L
                mask = grown

                val previous = last
                last = output
                kCache = output.get("k_cache_out").get() as OnnxTensor
                vCache = output.get("v_cache_out").get() as OnnxTensor
                if (previous !== prefill) runCatching { previous?.close() }
                step++
            }

            val pieces = OcrText.pieces(vocabulary, first, decoded, EOS, PAD)
            val text = cleanup(byteLevelDecode(pieces))
            PipelineLog.line(
                "ocr ${crop.width}x${crop.height} grid=${nh}x$nw backend=CPU " +
                    "${pieces.size} tokens -> '$text'",
            )
            return OcrResult(text, System.currentTimeMillis() - started)
        } finally {
            for (tensor in tensors) runCatching { tensor.close() }
            runCatching { last?.close() }
            if (last !== prefill) runCatching { prefill?.close() }
            if (crop !== source) crop.recycle()
        }
    }

    // ---- NaFlex preprocessing ---------------------------------------------

    /**
     * The patch budget the model was tuned for, from the crop's aspect ratio.
     * A direct port of `_select_best_max_patches` in the model's inference
     * script; the thresholds are part of the checkpoint's behaviour.
     */
    private fun selectMaxPatches(height: Int, width: Int): Int {
        fun info(maxPatches: Int): Triple<Int, Float, Int> {
            val size = naflexTargetSize(height, width, maxPatches)
            val th = size[0]
            val tw = size[1]
            val nh = size[2]
            val nw = size[3]
            val visible = ((nh + 1) / 2) * ((nw + 1) / 2)
            val scale = min(
                th.toFloat() / max(1, height),
                tw.toFloat() / max(1, width),
            )
            return Triple(nh * nw, scale, visible)
        }

        val (n128, s128, _) = info(128)
        val (n192, s192, _) = info(192)
        val (n256, s256, _) = info(256)
        val (n384, s384, _) = info(384)
        val (n512, _, _) = info(512)
        if (n128 == n512) return 128

        val hSafe = max(1, height)
        val wSafe = max(1, width)
        val aspect = max(hSafe, wSafe).toFloat() / min(hSafe, wSafe)
        val wOverH = wSafe.toFloat() / hSafe
        val isSquare = wOverH in 0.77f..1.30f
        val isHorizontal = wOverH > 1.30f

        if (!isSquare) {
            if (!isHorizontal && s128 >= 1.65f && aspect < 3.8f) return 128
            if (isHorizontal && s128 >= 2.35f && aspect < 3.2f) return 128
        }
        // A long strip takes the 512-patch budget, as upstream's
        // `_select_best_max_patches` does. Without this branch a column of
        // narration or a wide sound effect stayed at 384 and was upscaled less
        // than the checkpoint expects.
        if (!isSquare &&
            (s384 < 1.05f ||
                (aspect >= 5.5f && s384 < 1.55f) ||
                (aspect >= 7.5f && s384 < 2.00f))
        ) {
            return 512
        }
        if (n384 > n256) {
            if (s256 < 1.28f ||
                (isSquare && s256 < 2.20f) ||
                (isHorizontal && s256 < 1.45f) ||
                (aspect >= 3.8f && s256 < 1.75f) ||
                (aspect >= 5.0f && s256 < 2.20f)
            ) {
                return 384
            }
        }
        if (n192 == n128) return 128
        if (n256 == n192) return 192
        if (!isSquare) {
            if (!isHorizontal && s192 >= 1.55f && aspect < 3.6f) return 192
            if (isHorizontal && s192 >= 1.85f && aspect < 3.0f) return 192
        }
        return 256
    }

    /** Returns [th, tw, nh, nw] for [maxPatches], a port of `_naflex_target_size`. */
    private fun naflexTargetSize(height: Int, width: Int, maxPatches: Int): IntArray {
        fun sizeFor(scale: Float): Pair<Int, Int> {
            val th = max(PATCH_SIZE, ceil(height * scale / PATCH_SIZE).toInt() * PATCH_SIZE)
            val tw = max(PATCH_SIZE, ceil(width * scale / PATCH_SIZE).toInt() * PATCH_SIZE)
            return th to tw
        }
        var low = 1e-5f
        var high = MAX_SCALE
        repeat(64) {
            if (high - low < 1e-5f) return@repeat
            val scale = 0.5f * (low + high)
            val (th, tw) = sizeFor(scale)
            if ((th / PATCH_SIZE) * (tw / PATCH_SIZE) <= maxPatches) low = scale else high = scale
        }
        var (th, tw) = sizeFor(low)
        var nh = th / PATCH_SIZE
        var nw = tw / PATCH_SIZE
        if (nh * nw < MIN_PATCHES) {
            var small = low
            var large = 100f
            val target = min(MIN_PATCHES, maxPatches)
            repeat(64) {
                if (large - small < 1e-5f) return@repeat
                val scale = 0.5f * (small + large)
                val (h, w) = sizeFor(scale)
                if ((h / PATCH_SIZE) * (w / PATCH_SIZE) <= target) small = scale else large = scale
            }
            val resized = sizeFor(small)
            th = resized.first
            tw = resized.second
            nh = th / PATCH_SIZE
            nw = tw / PATCH_SIZE
        }
        return intArrayOf(th, tw, nh, nw)
    }

    private fun ensurePositions() {
        if (posGrid.isNotEmpty()) return
        val bytes = ModelLibrary.fileFor("pos_embedding.npy")?.readBytes()
            ?: context.assets.open("models/pos_embedding.npy").use { it.readBytes() }
        require(bytes.size > 12)
        val major = bytes[6].toInt() and 0xFF
        val headerStart: Int
        val headerLength: Int
        if (major == 1) {
            headerLength = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
            headerStart = 10
        } else {
            headerLength = (bytes[8].toInt() and 0xFF) or
                ((bytes[9].toInt() and 0xFF) shl 8) or
                ((bytes[10].toInt() and 0xFF) shl 16) or
                ((bytes[11].toInt() and 0xFF) shl 24)
            headerStart = 12
        }
        val header = String(bytes, headerStart, headerLength, Charsets.US_ASCII)
        val shape = Regex("\\(([^)]*)\\)").find(header)?.groupValues?.getOrNull(1)
            ?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()
        require(shape.isNotEmpty()) { "Position table has no shape" }
        val dataStart = headerStart + headerLength
        val values = FloatArray((bytes.size - dataStart) / 4)
        ByteBuffer.wrap(bytes, dataStart, bytes.size - dataStart)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer()
            .get(values)
        posSide = sqrt(shape[0].toFloat()).roundToInt()
        posDim = values.size / (posSide * posSide)
        posGrid = values
        PipelineLog.line("ocr: position table ${posSide}x$posSide x $posDim")
    }

    /** Area-resample the 16├ù16 position table to the crop's [nh]├ù[nw] grid. */
    private fun posEmbeds(nh: Int, nw: Int): FloatArray {
        val wh = areaWeights(nh, posSide)
        val ww = areaWeights(nw, posSide)
        val temporary = FloatArray(posSide * nw * posDim)
        for (h in 0 until posSide) {
            for (j in 0 until nw) {
                val outBase = (h * nw + j) * posDim
                for (w in 0 until posSide) {
                    val weight = ww[j][w]
                    if (weight == 0f) continue
                    val gridBase = (h * posSide + w) * posDim
                    for (d in 0 until posDim) {
                        temporary[outBase + d] += weight * posGrid[gridBase + d]
                    }
                }
            }
        }
        val out = FloatArray(nh * nw * posDim)
        for (i in 0 until nh) {
            for (j in 0 until nw) {
                val outBase = (i * nw + j) * posDim
                for (h in 0 until posSide) {
                    val weight = wh[i][h]
                    if (weight == 0f) continue
                    val tempBase = (h * nw + j) * posDim
                    for (d in 0 until posDim) {
                        out[outBase + d] += weight * temporary[tempBase + d]
                    }
                }
            }
        }
        return out
    }

    private fun areaWeights(outSize: Int, inSize: Int): Array<FloatArray> {
        val scale = inSize.toFloat() / outSize
        val inverse = if (scale > 1f) 1f / scale else 1f
        return Array(outSize) { out ->
            val center = scale * (out + 0.5f)
            val weights = FloatArray(inSize) { input ->
                max(0f, 1f - abs((input + 0.5f) - center) * inverse)
            }
            val sum = weights.sum().coerceAtLeast(1e-12f)
            FloatArray(inSize) { weights[it] / sum }
        }
    }

    // ---- crop and tokens ---------------------------------------------------

    /** Crop with a 2 px ring so descenders and furigana are not clipped. */
    private fun crop(source: Bitmap, box: Box): Bitmap {
        val margin = CROP_MARGIN
        val left = (box.left - margin).toInt().coerceIn(0, source.width - 1)
        val top = (box.top - margin).toInt().coerceIn(0, source.height - 1)
        val right = (box.right + margin).toInt().coerceIn(left + 1, source.width)
        val bottom = (box.bottom + margin).toInt().coerceIn(top + 1, source.height)
        return Bitmap.createBitmap(source, left, top, right - left, bottom - top)
    }

    private fun argmax(buffer: FloatBuffer, size: Int): Int = argmax(buffer, 0, size)

    private fun argmax(buffer: FloatBuffer, offset: Int, size: Int): Int {
        var best = 0
        var score = Float.NEGATIVE_INFINITY
        for (index in 0 until size) {
            val value = buffer.get(offset + index)
            if (value > score) {
                score = value
                best = index
            }
        }
        return best
    }

    private fun loadVocabulary(): List<String> {
        val text = ModelLibrary.fileFor("hayai_tokenizer.json")?.readText()
            ?: context.assets.open("models/hayai_tokenizer.json").bufferedReader()
                .use { it.readText() }
        val json = Json { ignoreUnknownKeys = true }
        val root = json.parseToJsonElement(text) as JsonObject
        val model = root["model"] as JsonObject
        val vocab = model["vocab"] as JsonObject
        val result = MutableList(VOCAB_SIZE) { "" }
        vocab.entries.forEach { (token, value) ->
            val id = (value as? JsonPrimitive)?.content?.toIntOrNull() ?: return@forEach
            if (id in result.indices) result[id] = token
        }
        return result
    }

    /** Byte-level BPE stores GPT-2's unicode stand-ins for bytes. */
    private fun byteLevelDecode(pieces: List<String>): String {
        val bytes = ByteArrayOutputStream()
        for (piece in pieces) {
            for (char in piece) {
                val byte = UNICODE_TO_BYTE[char]
                if (byte != null) bytes.write(byte)
            }
        }
        return bytes.toByteArray().toString(Charsets.UTF_8).trim()
    }

    private fun cleanup(text: String): String {
        val stripped = text.trim()
        val placeholders = setOf('\u2610', '\u25A1', '\u25A2', '\u25A3')
        if (stripped.length >= 2 && stripped.all { it in placeholders }) return "\u2026"
        return stripped
    }

    override fun close() {
        runCatching { prefillSession?.close() }
        runCatching { decodeSession?.close() }
        prefillSession = null
        decodeSession = null
    }

    private companion object {
        const val PATCH_SIZE = 16
        const val PATCH_DIM = PATCH_SIZE * PATCH_SIZE * 3
        const val MIN_PATCHES = 64
        const val MAX_SCALE = 4f
        const val MAX_TOKENS = 48
        const val VOCAB_SIZE = 16004
        /** Crops one prefill/decode batch holds. */
        const val MAX_BATCH = 8
        /** Air around a textbox; descenders and furigana sit just outside it. */
        const val CROP_MARGIN = 2f

        const val BOS = 16001L
        const val EOS = 16002
        const val PAD = 16000

        val UNICODE_TO_BYTE: Map<Char, Int> = buildMap {
            var offset = 0
            for (byte in 0..255) {
                val code = if (byte in 33..126 || byte in 161..172 || byte in 174..255) {
                    byte
                } else {
                    256 + offset++
                }
                put(code.toChar(), byte)
            }
        }
    }
}
