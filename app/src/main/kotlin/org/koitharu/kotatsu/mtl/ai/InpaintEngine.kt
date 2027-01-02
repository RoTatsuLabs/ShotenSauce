package org.koitharu.kotatsu.mtl.ai

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.mtl.domain.LetterMask
import org.koitharu.kotatsu.mtl.domain.MaskTrim
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.ModelLibrary
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.max

/**
 * Inpainting through ONNX Runtime.
 *
 * The model is `lama_512_int8.onnx`, a fixed 512x512 export of the same
 * LaMa network the desktop runs at native crop sizes, or Hayai Inpaint Nano,
 * which takes the crop and the hole separately; see [StageModels].
 *
 * The mask is the text lettering itself, never a text box. Inside a box with a
 * readable background it is narrowed to the strokes by [LetterMask], and letters
 * with nothing but white around them are painted white without the model, which
 * would only shade that white. The mask components are grouped into crops whose union fits the model, so
 * nearby lettering costs one pass rather than one per box, and only masked
 * pixels are written back.
 */
class InpaintEngine(
    private val context: Context,
    private val threads: Int,
    /** Which network fills the mask; see [StageModels]. */
    private val model: ModelChoice = StageModels.inpaint(""),
) {

    private var environment: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var inputName: String = "input"

    /** The export is fixed at 512x512. */
    private val tileSize = 512

    private fun engine(): OrtSession {
        session?.let { return it }
        val file = modelFile()
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads.coerceAtLeast(1))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val started = System.currentTimeMillis()
        val opened = env.createSession(file.absolutePath, options)
        environment = env
        session = opened
        inputName = opened.inputNames.firstOrNull() ?: "input"
        PipelineLog.line(
            "inpaint: ${model.name} ${file.length() / (1024 * 1024)}MB ready in " +
                "${System.currentTimeMillis() - started}ms, input=$inputName",
        )
        return opened
    }

    /**
     * ORT loads from a path, and every model is a file ModelLibrary downloads,
     * so the APK does not carry weights a user may never fetch.
     */
    private fun modelFile(): File =
        ModelLibrary.fileFor(model.files.first())
            ?: error("${model.name} is not downloaded")

    data class Request(
        val source: Bitmap,
        val mask: Bitmap?,
        val maskScale: Float,
        val boxes: List<Box> = emptyList(),
        /** Panel boxes, so a fill never reads across a gutter. */
        val panels: List<Box> = emptyList(),
        /**
         * Drop stored-mask pixels that no box claims. A page-level inpaint sets
         * this: the mask is built once by detection and outlives the boxes, so
         * a deleted text box would otherwise still be erased. The brush paths
         * pass their own mask and leave this false.
         */
        val keepInsideBoxes: Boolean = false,
        /** Extra growth of the lettering, in page pixels. */
        val grow: Int = 0,
    )

    suspend fun inpaint(request: Request, onProgress: (Float) -> Unit = {}): Bitmap? =
        withContext(Threading.cpu) {
            val started = System.currentTimeMillis()
            val width = request.source.width
            val height = request.source.height
            val sourcePixels = IntArray(width * height)
            request.source.getPixels(sourcePixels, 0, width, 0, 0, width, height)

            val maskPixels = maskPixels(request)
            val maskWidth = request.mask?.width ?: (width * request.maskScale).toInt().coerceAtLeast(1)
            val maskHeight = request.mask?.height ?: (height * request.maskScale).toInt().coerceAtLeast(1)
            val scaleX = maskWidth.toFloat() / width
            val scaleY = maskHeight.toFloat() / height
            val maskBits = BooleanArray(width * height)
            for (y in 0 until height) {
                val my = (y * scaleY).toInt().coerceIn(0, maskHeight - 1)
                for (x in 0 until width) {
                    val mx = (x * scaleX).toInt().coerceIn(0, maskWidth - 1)
                    maskBits[y * width + x] = Color.red(maskPixels[my * maskWidth + mx]) >= 127
                }
            }
            if (request.mask == null) {
                // Manual removal without a stored mask: paint the boxes directly.
                for (box in request.boxes) paintBox(maskBits, width, height, box, padding = 0)
            }
            if (request.keepInsideBoxes) {
                // The stored mask is built by detection and outlives the boxes it
                // was built from. Deleting a text box leaves its lettering in the
                // mask, so a page-level inpaint used to erase boxes that are no
                // longer on the page (two of ten deleted, ten filled).
                val dropped = MaskTrim.keepInside(
                    maskBits,
                    width,
                    height,
                    request.boxes,
                    MASK_BOX_PAD,
                )
                if (dropped > 0) {
                    PipelineLog.line(
                        "inpaint: $dropped mask cell(s) dropped, ${request.boxes.size} box(es) left",
                    )
                }
            }
            // Brush strokes come without boxes and are filled exactly as painted
            val white = if (request.mask != null && request.boxes.isNotEmpty()) {
                val areas = request.boxes.map {
                    LetterMask.Area(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt())
                }
                LetterMask.refine(sourcePixels, width, height, areas, maskBits, LETTER_GROW + request.grow)
            } else {
                null
            }
            onProgress(0.05f)

            val overlay = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val overlayPixels = IntArray(width * height)
            // Tiles group the mask's components whose union fits the model, the
            // way 0.102 merges its windows, so a page of tone balloons costs a
            // few passes rather than one per box.
            val labels = labelAll(maskBits, width, height)
            val tiles = planTiles(labels.components, tileSize, request.panels)
            PipelineLog.line("inpaint: ${tiles.size} tile(s) for ${model.name}")
            var painted = 0
            if (white != null) {
                for (index in white.indices) if (white[index]) {
                    overlayPixels[index] = Color.WHITE
                    painted++
                }
            }
            if (tiles.isEmpty() && painted == 0) {
                // Nothing masked, or the boxes that were masked are gone: the
                // page is untouched. null tells the caller not to replace a
                // good overlay with a transparent one.
                PipelineLog.line("inpaint: nothing masked")
                overlay.recycle()
                onProgress(1f)
                return@withContext null
            }

            // Loaded only when something needs it
            val network = if (tiles.isEmpty()) null else engine()
            var done = 0
            val total = tiles.size
            for (group in tiles) {
                val coreWidth = group.right - group.left
                val coreHeight = group.bottom - group.top
                PipelineLog.line(
                    "inpaint: tile ${done + 1}/$total ${coreWidth}x$coreHeight at " +
                        "${group.left},${group.top} (${group.labels.size} component(s))",
                )
                // A square crop at one pixel per model pixel keeps the artwork
                // around the lettering intact; a component bigger than the model
                // is the only case that has to be scaled.
                val side = max(tileSize, max(coreWidth, coreHeight))
                val left = ((group.left + group.right) / 2) - side / 2
                val top = ((group.top + group.bottom) / 2) - side / 2

                val tileLabels = BooleanArray(labels.components.size + 1)
                for (label in group.labels) tileLabels[label] = true
                val filled = runTile(
                    checkNotNull(network),
                    sourcePixels,
                    maskBits,
                    labels.labels,
                    tileLabels,
                    width,
                    height,
                    left,
                    top,
                    side,
                )
                for (y in group.top.coerceAtLeast(0) until group.bottom.coerceAtMost(height)) {
                    for (x in group.left.coerceAtLeast(0) until group.right.coerceAtMost(width)) {
                        val index = y * width + x
                        if (!maskBits[index]) continue
                        val label = labels.labels[index]
                        if (label !in 1..labels.components.size || !tileLabels[label]) continue
                        val tx = ((x - left) * tileSize / side).coerceIn(0, tileSize - 1)
                        val ty = ((y - top) * tileSize / side).coerceIn(0, tileSize - 1)
                        overlayPixels[index] = filled[ty * tileSize + tx] or (0xFF shl 24)
                    }
                }
                done++
                onProgress(0.05f + 0.95f * done / total)
            }

            overlay.setPixels(overlayPixels, 0, width, 0, 0, width, height)
            PipelineLog.line(
                "inpaint ${width}x$height tiles=$total tile=$tileSize in " +
                    "${System.currentTimeMillis() - started}ms",
            )
            onProgress(1f)
            overlay
        }

    private fun paintBox(bits: BooleanArray, width: Int, height: Int, box: Box, padding: Int) {
        val left = (box.left.toInt() - padding).coerceIn(0, width - 1)
        val top = (box.top.toInt() - padding).coerceIn(0, height - 1)
        val right = (box.right.toInt() + padding).coerceIn(left + 1, width)
        val bottom = (box.bottom.toInt() + padding).coerceIn(top + 1, height)
        for (y in top until bottom) {
            val row = y * width
            for (x in left until right) bits[row + x] = true
        }
    }

    private fun maskPixels(request: Request): IntArray {
        val mask = request.mask
        if (mask != null) {
            val pixels = IntArray(mask.width * mask.height)
            mask.getPixels(pixels, 0, mask.width, 0, 0, mask.width, mask.height)
            return pixels
        }
        val width = (request.source.width * request.maskScale).toInt().coerceAtLeast(1)
        val height = (request.source.height * request.maskScale).toInt().coerceAtLeast(1)
        return IntArray(width * height) { Color.BLACK }
    }

    /**
     * Runs the model on a square page-space crop of [side] pixels and returns
     * the tile-sized result. Sampling outside the page repeats the edge pixel,
     * the same way the desktop pads its crops; masked pixels are zeroed in the
     * image channels, as the ONNX export expects.
     */
    private fun runTile(
        engine: OrtSession,
        sourcePixels: IntArray,
        maskBits: BooleanArray,
        labels: IntArray,
        tileLabels: BooleanArray,
        width: Int,
        height: Int,
        left: Int,
        top: Int,
        side: Int,
    ): IntArray {
        val plane = tileSize * tileSize
        val rgb = FloatArray(3 * plane)
        val hole = FloatArray(plane)
        for (ty in 0 until tileSize) {
            val sy = (top + ty.toFloat() * side / tileSize).toInt().coerceIn(0, height - 1)
            for (tx in 0 until tileSize) {
                val sx = (left + tx.toFloat() * side / tileSize).toInt().coerceIn(0, width - 1)
                val index = ty * tileSize + tx
                val sourceIndex = sy * width + sx
                val label = labels[sourceIndex]
                val masked = maskBits[sourceIndex] &&
                    label in 1..tileLabels.size - 1 && tileLabels[label]
                if (masked) hole[index] = 1f
                val color = sourcePixels[sourceIndex]
                rgb[index] = Color.red(color) / 255f
                rgb[plane + index] = Color.green(color) / 255f
                rgb[2 * plane + index] = Color.blue(color) / 255f
            }
        }

        val env = environment ?: OrtEnvironment.getEnvironment()
        val shape = longArrayOf(1, 3, tileSize.toLong(), tileSize.toLong())
        val result = IntArray(plane)
        // Read while the result is open: `value` hands back Java arrays, and
        // the native buffer is released with the result.
        fun decode(output: OrtSession.Result) {
            @Suppress("UNCHECKED_CAST")
            val values = output[0].value as Array<Array<Array<FloatArray>>>
            val red = values[0][0]
            val green = values[0][1]
            val blue = values[0][2]
            for (y in 0 until tileSize) {
                val row = y * tileSize
                for (x in 0 until tileSize) {
                    val r = (red[y][x].coerceIn(0f, 1f) * 255f).toInt()
                    val g = (green[y][x].coerceIn(0f, 1f) * 255f).toInt()
                    val b = (blue[y][x].coerceIn(0f, 1f) * 255f).toInt()
                    result[row + x] = Color.rgb(r, g, b)
                }
            }
        }

        if (model.kind == ModelKind.HAYAI_INPAINT) {
            // Hayai Inpaint Nano takes the crop and the hole separately, masks
            // the image itself, and composites the result: `img` in [0, 1] with
            // `hole_mask` 1 where the lettering is, `rgb_comp` out.
            val names = engine.inputNames.toList()
            val imgName = names.firstOrNull { it.contains("img", ignoreCase = true) } ?: names[0]
            val holeName = names.firstOrNull { it.contains("mask", ignoreCase = true) } ?: names[1]
            OnnxTensor.createTensor(env, FloatBuffer.wrap(rgb), shape).use { image ->
                OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(hole),
                    longArrayOf(1, 1, tileSize.toLong(), tileSize.toLong()),
                ).use { mask ->
                    engine.run(mapOf(imgName to image, holeName to mask)).use { output ->
                        decode(output)
                    }
                }
            }
        } else {
            // LaMa's export: four channels, the masked image zeroed and the hole.
            val input = FloatArray(4 * plane)
            for (index in 0 until plane) {
                val masked = hole[index] > 0.5f
                input[index] = if (masked) 0f else rgb[index]
                input[plane + index] = if (masked) 0f else rgb[plane + index]
                input[2 * plane + index] = if (masked) 0f else rgb[2 * plane + index]
                input[3 * plane + index] = hole[index]
            }
            OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(input),
                longArrayOf(1, 4, tileSize.toLong(), tileSize.toLong()),
            ).use { tensor ->
                engine.run(mapOf(inputName to tensor)).use { output ->
                    decode(output)
                }
            }
        }
        return result
    }

    fun close() {
        runCatching { session?.close() }
        session = null
        environment = null
    }

    private companion object {
        /** How far a text box's claim reaches beyond itself when a page mask is trimmed. */
        const val MASK_BOX_PAD = 4

        /** Takes in the soft edge of the lettering. */
        const val LETTER_GROW = 2
    }
}
