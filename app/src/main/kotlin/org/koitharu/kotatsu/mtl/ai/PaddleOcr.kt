package org.koitharu.kotatsu.mtl.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.koitharu.kotatsu.mtl.domain.OcrLines
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.ModelLibrary
import java.nio.FloatBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PaddleOCR's PP-OCRv6 reader: a line detector and a CTC recogniser.
 *
 * The app's detector finds text *blocks*; this model family reads *lines*. So it
 * is wired the way PaddleOCR itself is: the detection graph runs once over the
 * page and returns line boxes, each line is read on its own, and the lines that
 * fall inside one of the app's blocks are joined in reading order
 * ([OcrLines]). A block the line detector missed is read whole, so nothing is
 * left blank.
 *
 * A vertical line is turned upright before it is read, which is how a Japanese
 * column is set. There is no language switch: the small and medium dictionaries
 * hold 18,708 characters (kana, kanji and Latin, 50 languages), the tiny one
 * 6,904 and no kana at all.
 *
 * Preprocessing follows PaddleOCR's own pipeline: the detector resizes the page
 * so its longest side is 960 (both sides a multiple of 32) and normalises with
 * the ImageNet mean and standard deviation; the recogniser takes a 48 px tall
 * crop, width by aspect ratio, scaled `(x / 255 - 0.5) / 0.5`. Both are fed in
 * RGB: the released graphs were measured on this page read correctly that way.
 */
class PaddleOcr(
    private val detFile: String,
    private val recFile: String,
    private val dictFile: String,
    override val name: String,
    private val threads: Int,
) : PageOcr {

    private var environment: OrtEnvironment? = null
    private var detector: OrtSession? = null
    private var recogniser: OrtSession? = null
    private var characters: List<String>? = null

    private fun environment(): OrtEnvironment {
        environment?.let { return it }
        return OrtEnvironment.getEnvironment().also { environment = it }
    }

    private fun session(file: String): OrtSession {
        val weights = ModelLibrary.fileFor(file) ?: error("$name is not downloaded")
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads.coerceAtLeast(1))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return try {
            environment().createSession(weights.absolutePath, options)
        } finally {
            runCatching { options.close() }
        }
    }

    private fun detector(): OrtSession {
        detector?.let { return it }
        return session(detFile).also { detector = it }
    }

    private fun recogniser(): OrtSession {
        recogniser?.let { return it }
        return session(recFile).also { recogniser = it }
    }

    private fun dictionary(): List<String> {
        characters?.let { return it }
        val file = ModelLibrary.fileFor(dictFile) ?: error("$name's dictionary is not downloaded")
        val parsed = TOLERANT_JSON
            .decodeFromString(ListSerializer(String.serializer()), file.readText())
        return parsed.also { characters = it }
    }

    override fun findLines(source: Bitmap): List<Box> =
        runCatching { pageLines(source) }.getOrDefault(emptyList())

    override fun findLinesInverted(source: Bitmap, areas: List<Box>?): List<Box> = runCatching {
        if (areas == null) {
            pageLines(source, invert = true)
        } else {
            areas.flatMap { area -> linesIn(source, area, area) }
        }
    }.getOrDefault(emptyList())

    override suspend fun recognizePage(
        source: Bitmap,
        boxes: List<Box>,
        onProgress: (Float) -> Unit,
    ): List<OcrResult> = withContext(Threading.cpu) {
        if (boxes.isEmpty()) return@withContext emptyList()
        val lines = runCatching { pageLines(source) }.getOrElse { error ->
            PipelineLog.line("$name: line detection failed (${error.message}); reading blocks whole")
            emptyList()
        }
        PipelineLog.line("$name: ${lines.size} line(s) on the page, ${boxes.size} block(s)")
        val dict = dictionary()
        val results = ArrayList<OcrResult>(boxes.size)
        for ((index, box) in boxes.withIndex()) {
            coroutineContext.ensureActive()
            val started = System.currentTimeMillis()
            val text = runCatching {
                val inside = refine(source, box, OcrLines.order(OcrLines.inside(box, lines)))
                if (inside.isEmpty()) {
                    readLine(source, box, dict)
                } else {
                    // A line the reader answered with nothing must not leave a
                    // blank line in the middle of the block.
                    inside.map { line -> readLine(source, line, dict) }
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                }
            }.getOrElse { error ->
                PipelineLog.line("$name: box ${box.left.toInt()},${box.top.toInt()} failed (${error.message})")
                null
            }
            results += OcrResult(
                text.orEmpty(),
                System.currentTimeMillis() - started,
                failed = text == null,
            )
            onProgress((index + 1).toFloat() / boxes.size)
        }
        results
    }

    /**
     * Lines on the whole page. The detector works at [DETECT_SIDE] on the longest side, so a tall
     * page would shrink to a sliver and lose small lettering; it is read in near-square windows
     * instead, and a line that two windows both saw is kept once.
     */
    private fun pageLines(source: Bitmap, invert: Boolean = false): List<Box> {
        val tops = PageWindows.tops(source.width, source.height)
        if (tops.size == 1) return detectLines(source, invert)
        val seen = ArrayList<Pair<Box, Int>>()
        tops.forEachIndexed { index, top ->
            val height = PageWindows.windowHeight(source.width, source.height, top)
            val crop = Bitmap.createBitmap(source, 0, top, source.width, height)
            try {
                for (line in detectLines(crop, invert)) {
                    seen += Box(line.left, line.top + top, line.right, line.bottom + top) to index
                }
            } finally {
                crop.recycle()
            }
        }
        val kept = ArrayList<Pair<Box, Int>>(seen.size)
        for (entry in seen.sortedByDescending { it.first.width * it.first.height }) {
            val twin = kept.any { it.second != entry.second && shareInside(entry.first, it.first) >= 0.7f }
            if (!twin) kept += entry
        }
        return kept.map { it.first }.sortedWith(compareBy({ it.top }, { it.left }))
    }

    /** How much of [small] lies inside [big]. */
    private fun shareInside(small: Box, big: Box): Float {
        val w = min(small.right, big.right) - max(small.left, big.left)
        val h = min(small.bottom, big.bottom) - max(small.top, big.top)
        val area = small.width * small.height
        return if (w <= 0f || h <= 0f || area <= 0f) 0f else (w * h) / area
    }

    /**
     * A block whose lines cover little of its box was probably only half found, so the lines the
     * page-wide pass missed are never read. Looking again at the block alone, enlarged to the
     * detector's size, finds small or low-contrast lines that the page pass walked past.
     */
    private fun refine(source: Bitmap, box: Box, found: List<Box>): List<Box> {
        val covered = found.sumOf { (it.width * it.height).toDouble() }
        val thin = if (found.isEmpty()) {
            box.width >= REFINE_MIN_SIDE && box.height >= REFINE_MIN_SIDE
        } else {
            covered < box.width * box.height * REFINE_COVERAGE
        }
        if (!thin) return found
        val inner = OcrLines.order(linesIn(source, box, box))
        if (inner.size <= found.size) return found
        PipelineLog.line(
            "$name: box ${box.left.toInt()},${box.top.toInt()} read again, ${inner.size} line(s) instead of ${found.size}",
        )
        return inner
    }

    /**
     * The lines inside [keep], looked for in a crop of [around] and its surroundings, enlarged to
     * the detector's size. Both polarities are tried, since light text on a dark balloon is the
     * case the page pass most often misses.
     */
    private fun linesIn(source: Bitmap, around: Box, keep: Box): List<Box> {
        val padX = around.width * 0.1f
        val padY = around.height * 0.1f
        val area = Box(around.left - padX, around.top - padY, around.right + padX, around.bottom + padY)
            .clampTo(source.width, source.height)
        val width = area.width.toInt()
        val height = area.height.toInt()
        if (width < 16 || height < 16) return emptyList()
        val crop = Bitmap.createBitmap(source, area.left.toInt(), area.top.toInt(), width, height)
        val both = try {
            val plain = detectLines(crop, invert = false)
            val light = detectLines(crop, invert = true)
            plain + light.filter { line -> plain.none { shareInside(line, it) >= 0.5f || shareInside(it, line) >= 0.5f } }
        } finally {
            crop.recycle()
        }
        val moved = both.map { Box(it.left + area.left, it.top + area.top, it.right + area.left, it.bottom + area.top) }
        return OcrLines.inside(keep, moved)
    }

    /**
     * Runs the detection graph over the page and returns line boxes in page
     * pixels: DB output thresholded, connected components, a score floor, and a
     * bounding-box unclip that stands in for Paddle's polygon offset.
     */
    private fun detectLines(source: Bitmap, invert: Boolean = false): List<Box> {
        val graph = detector()
        val longest = max(source.width, source.height).coerceAtLeast(1)
        val scale = DETECT_SIDE / longest.toFloat()
        val inputWidth = (((source.width * scale).roundToInt() + 31) / 32 * 32).coerceAtLeast(32)
        val inputHeight = (((source.height * scale).roundToInt() + 31) / 32 * 32).coerceAtLeast(32)
        val plane = inputWidth * inputHeight
        val input = FloatArray(3 * plane)
        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        for (y in 0 until inputHeight) {
            val sourceY = (y * source.height / inputHeight).coerceIn(0, source.height - 1)
            for (x in 0 until inputWidth) {
                val sourceX = (x * source.width / inputWidth).coerceIn(0, source.width - 1)
                val color = pixels[sourceY * source.width + sourceX]
                val index = y * inputWidth + x
                val red = if (invert) 255 - Color.red(color) else Color.red(color)
                val green = if (invert) 255 - Color.green(color) else Color.green(color)
                val blue = if (invert) 255 - Color.blue(color) else Color.blue(color)
                input[index] = ((red / 255f) - MEAN[0]) / STD[0]
                input[plane + index] = ((green / 255f) - MEAN[1]) / STD[1]
                input[2 * plane + index] = ((blue / 255f) - MEAN[2]) / STD[2]
            }
        }
        val output = OnnxTensor.createTensor(
            environment(),
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, inputHeight.toLong(), inputWidth.toLong()),
        ).use { tensor ->
            graph.run(mapOf(graph.inputNames.first() to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val values = result[0].value as Array<Array<Array<FloatArray>>>
                values[0][0]
            }
        }
        val mask = BooleanArray(plane)
        for (y in 0 until inputHeight) {
            val row = y * inputWidth
            for (x in 0 until inputWidth) {
                if (output[y][x] > THRESHOLD) mask[row + x] = true
            }
        }
        val boxes = ArrayList<Box>()
        val visited = BooleanArray(plane)
        val queue = IntArray(plane)
        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var minX = inputWidth
            var minY = inputHeight
            var maxX = -1
            var maxY = -1
            var sum = 0f
            var count = 0
            while (head < tail) {
                val index = queue[head++]
                val x = index % inputWidth
                val y = index / inputWidth
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                sum += output[y][x]
                count++
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val nx = x + dx
                        val ny = y + dy
                        if (nx !in 0 until inputWidth || ny !in 0 until inputHeight) continue
                        val next = ny * inputWidth + nx
                        if (!mask[next] || visited[next]) continue
                        visited[next] = true
                        queue[tail++] = next
                    }
                }
            }
            if (count < MIN_CELLS) continue
            val score = sum / count
            if (score < BOX_SCORE) continue
            val width = maxX - minX + 1
            val height = maxY - minY + 1
            if (min(width, height) < MIN_SIDE) continue
            // Paddle's offset distance: area * ratio / perimeter. Sizing it from
            // the long side padded wide lines into their neighbours.
            val pad = width.toFloat() * height * UNCLIP / (2f * (width + height))
            val scaleX = source.width.toFloat() / inputWidth
            val scaleY = source.height.toFloat() / inputHeight
            boxes += Box(
                left = ((minX - pad) * scaleX).coerceIn(0f, source.width.toFloat()),
                top = ((minY - pad) * scaleY).coerceIn(0f, source.height.toFloat()),
                right = ((maxX + pad) * scaleX).coerceIn(0f, source.width.toFloat()),
                bottom = ((maxY + pad) * scaleY).coerceIn(0f, source.height.toFloat()),
            )
        }
        return boxes.take(MAX_LINES)
    }

    /** One line: crop, turn a column upright, scale to 48 px, CTC decode. */
    private fun readLine(source: Bitmap, box: Box, dict: List<String>): String {
        val crop = crop(source, box) ?: return ""
        val turned = crop.height > crop.width * 1.2f
        val upright = if (turned) rotate(crop) else crop
        try {
            if (upright.width < 4 || upright.height < 4) return ""
            val width = ceil(48f * upright.width / upright.height).toInt()
                .coerceIn(MIN_REC_WIDTH, MAX_REC_WIDTH)
            val padded = ((width + 7) / 8) * 8
            val scaled = Bitmap.createScaledBitmap(upright, padded, HEIGHT, true)
            try {
                val plane = padded * HEIGHT
                val input = FloatArray(3 * plane)
                val pixels = IntArray(plane)
                scaled.getPixels(pixels, 0, padded, 0, 0, padded, HEIGHT)
                for (index in 0 until plane) {
                    val color = pixels[index]
                    input[index] = (Color.red(color) / 255f - 0.5f) / 0.5f
                    input[plane + index] = (Color.green(color) / 255f - 0.5f) / 0.5f
                    input[2 * plane + index] = (Color.blue(color) / 255f - 0.5f) / 0.5f
                }
                val graph = recogniser()
                val output = OnnxTensor.createTensor(
                    environment(),
                    FloatBuffer.wrap(input),
                    longArrayOf(1, 3, HEIGHT.toLong(), padded.toLong()),
                ).use { tensor ->
                    graph.run(mapOf(graph.inputNames.first() to tensor)).use { result ->
                        @Suppress("UNCHECKED_CAST")
                        val values = result[0].value as Array<Array<FloatArray>>
                        values[0]
                    }
                }
                return decode(output, dict)
            } finally {
                if (scaled !== upright) scaled.recycle()
            }
        } finally {
            if (upright !== crop) upright.recycle()
            crop.recycle()
        }
    }

    /** Greedy CTC: best class per step, repeats collapsed, blank 0 dropped. */
    private fun decode(steps: Array<FloatArray>, dict: List<String>): String {
        val text = StringBuilder()
        var previous = -1
        for (step in steps) {
            var best = 0
            for (index in 1 until step.size) {
                if (step[index] > step[best]) best = index
            }
            if (best != 0 && best != previous) {
                when {
                    best <= dict.size -> text.append(dict[best - 1])
                    // Paddle appends a space class after the dictionary.
                    best == dict.size + 1 -> text.append(' ')
                }
            }
            previous = best
        }
        return text.toString().trim()
    }

    private fun crop(source: Bitmap, box: Box): Bitmap? {
        val left = box.left.toInt().coerceIn(0, source.width - 1)
        val top = box.top.toInt().coerceIn(0, source.height - 1)
        val right = box.right.toInt().coerceIn(left + 1, source.width)
        val bottom = box.bottom.toInt().coerceIn(top + 1, source.height)
        if (right - left < 4 || bottom - top < 4) return null
        return try {
            Bitmap.createBitmap(source, left, top, right - left, bottom - top)
        } catch (error: Throwable) {
            PipelineLog.line("$name: could not crop $left,$top (${error.message})")
            null
        }
    }

    /** A tall line is a column; turn it counter-clockwise so it reads left to right. */
    private fun rotate(crop: Bitmap): Bitmap {
        val matrix = Matrix().apply { postRotate(-90f) }
        return Bitmap.createBitmap(crop, 0, 0, crop.width, crop.height, matrix, true)
    }

    override fun close() {
        runCatching { detector?.close() }
        runCatching { recogniser?.close() }
        detector = null
        recogniser = null
        environment = null
    }

    private companion object {
        /** PaddleOCR's detector side for a phone-sized page. */
        const val DETECT_SIDE = 960f
        val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

        /** DB post-processing: the values the released `inference.yml` names. */
        const val THRESHOLD = 0.2f
        const val BOX_SCORE = 0.45f
        const val UNCLIP = 1.4f
        const val MIN_CELLS = 8
        const val MIN_SIDE = 4
        const val MAX_LINES = 3000

        /** A block is looked at again when its lines cover less than this share of its area. */
        const val REFINE_COVERAGE = 0.35f
        const val REFINE_MIN_SIDE = 40f

        /** The recogniser's height, and the width it accepts. */
        const val HEIGHT = 48
        const val MIN_REC_WIDTH = 64
        const val MAX_REC_WIDTH = 3200
    }
}
