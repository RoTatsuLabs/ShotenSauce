package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlinx.coroutines.CancellationException
import org.koitharu.kotatsu.mtl.domain.Rotation
import org.koitharu.kotatsu.mtl.domain.unionBoxIndices
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Pt
import org.koitharu.kotatsu.mtl.model.Region
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.TextRole
import org.koitharu.kotatsu.mtl.model.Typography
import org.koitharu.kotatsu.mtl.model.WritingMode
import org.koitharu.kotatsu.mtl.model.newId
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Builds the page-sized text mask that inpainting consumes. */
object TextMask {
    const val SCALE = 0.5f

    /** Ink is a cell whose 3x3 average luma is this far from the box background. */
    private const val INK_DELTA = 26
    /** `stampBoxInk` found strokes and wrote them into the mask. */
    private const val INK_STAMPED = 1
    /** The box has no strokes of its own; the model's instance plane is the mask. */
    private const val INK_NONE = 0
    /** The ink test cannot separate the lettering: mask the box, fill it with paper. */
    private const val INK_INDISTINCT = 2
    /** How far the local paper search looks, in half-scale cells (16 page px). */
    private const val INK_WINDOW = 8
    /** A cell this dark can be part of a drawn line. */
    private const val LINE_LUMA = 160
    /**
     * A dark run this long along one axis, no thicker than [LINE_THICK] across,
     * is a drawn line. It has to be long: a panel rule or a frame border runs
     * for hundreds of pixels, while a kanji stroke is 40-60 px, so a shorter
     * threshold punched glyph strokes out of the mask and left the lettering
     * behind (the "LaMa-only got worse" report). At 24 the filter cleared 501
     * cells on 18.jpg; at 64 only the frame segments it was written for.
     */
    private const val LINE_RUN = 64
    private const val LINE_THICK = 4
    /**
     * The most of a box that may count as ink. It rejects a blank patch of tone,
     * which would otherwise light up all over — but the limit is 0.7, not 0.5:
     * 18.jpg's 踏む box holds two dense elements (the two glyphs and the arrow
     * under them), and above half the box the test gave up and the model's
     * 132-cell *block* was used instead, which painted a white rectangle over
     * the dotted tone. The component filters below (dots, long lines) are what
     * keep real texture out.
     */
    private const val INK_MAX_FRACTION = 0.7
    /** Components smaller than this are screentone dots, not strokes. */
    private const val MIN_STROKE_CELLS = 4
    private const val MIN_STROKE_SPAN = 2

    /**
     * One text instance mask: a [side] x [side] logit plane covering the pass
     * crop [left],[top],[width],[height] in page pixels, for the text whose
     * box is [box].
     */
    data class Plane(
        val values: FloatArray,
        val side: Int,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
        val box: Box,
    )

    /**
     * Stamps every text instance mask at half page scale and closes it: the
     * mask follows the lettering instead of its bounding box, so the balloon
     * outline and the artwork beside the text are left for LaMa to read.
     *
     * A mask that belongs to a balloon is clipped to the balloon's polygon,
     * a couple of pixels inside its outline. Without that clip the coarse
     * instance mask ran over the balloon line and the fill erased it.
     */
    fun build(
        pageWidth: Int,
        pageHeight: Int,
        planes: List<Plane>,
        bubbles: List<Pair<Box, List<Pt>>> = emptyList(),
        source: Bitmap? = null,
        /** Turned text without an instance plane: ink inside (box, angle). */
        inkBoxes: List<Pair<Box, Float>> = emptyList(),
    ): Bitmap? {
        if (planes.isEmpty() && inkBoxes.isEmpty()) return null
        val width = (pageWidth * SCALE).roundToInt().coerceAtLeast(1)
        val height = (pageHeight * SCALE).roundToInt().coerceAtLeast(1)
        val bits = BooleanArray(width * height)
        var stamped = false
        val bubbleMasks = HashMap<Int, BooleanArray?>()
        val margin = max(1.5f, (max(pageWidth, pageHeight) / 1024f) * 3f)
        val pagePixels = source?.let { bitmap ->
            IntArray(bitmap.width * bitmap.height).also {
                bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            }
        }

        for (plane in planes) {
            val bubbleIndex = bubbles.indices
                .filter { bubbles[it].first.contains(plane.box.centerX, plane.box.centerY) }
                .minByOrNull { Polygons.area(bubbles[it].first) }
            // Lettering is masked as strokes wherever the strokes can be read,
            // not as the instance block. The block is the model's coarse text
            // region at 132 cells, and it swallows whatever shares the box: on
            // 18.jpg it covered the arrow under 踏む and filled it white, and a
            // block that reached a balloon's line erased the line. Strokes leave
            // the artwork and the white inside a balloon as context, which is
            // also what keeps LaMa from filling the hole with hatching. The
            // instance block stays as the fallback for a box whose ink cannot be
            // separated from its background (a busy or noisy patch).
            if (source != null && pagePixels != null) {
                when (stampBoxInk(
                    pagePixels,
                    source.width,
                    source.height,
                    plane.box,
                    bits,
                    width,
                    height,
                    backgroundFromRing = true,
                )) {
                    INK_STAMPED -> {
                        stamped = true
                        continue
                    }

                    // A box whose lettering fills it and whose background
                    // cannot be read out of it keeps the model's plane: a
                    // rectangle would hand the network a block to invent.
                    INK_INDISTINCT -> Unit

                    // A box with no strokes of its own keeps the model's plane,
                    // which is glyph-shaped and already where the lettering is.
                    else -> Unit
                }
            }
            val clip = bubbleIndex?.let { index ->
                bubbleMasks.getOrPut(index) {
                    clipMask(
                        bubbles[index].second,
                        width,
                        height,
                        margin,
                        pageWidth,
                        pageHeight,
                    )
                }
            }
            // Bilinear like the desktop's mask projection: block-stamping each
            // mask cell made the mask chunky, and its extra width ate the thin
            // balloon outlines the fill is supposed to leave alone.
            val destLeft = (plane.left * SCALE).toInt().coerceAtLeast(0)
            val destTop = (plane.top * SCALE).toInt().coerceAtLeast(0)
            val destRight = ((plane.left + plane.width) * SCALE).toInt().coerceAtMost(width)
            val destBottom = ((plane.top + plane.height) * SCALE).toInt().coerceAtMost(height)
            if (destRight <= destLeft || destBottom <= destTop) continue
            val stepX = plane.side.toFloat() / (plane.width * SCALE)
            val stepY = plane.side.toFloat() / (plane.height * SCALE)
            for (y in destTop until destBottom) {
                val py = (y + 0.5f - plane.top * SCALE) * stepY - 0.5f
                val row = y * width
                for (x in destLeft until destRight) {
                    if (clip != null && !clip[row + x]) continue
                    val px = (x + 0.5f - plane.left * SCALE) * stepX - 0.5f
                    if (sample(plane.values, plane.side, px, py) > 0f) {
                        bits[row + x] = true
                        stamped = true
                    }
                }
            }
        }
        if (source != null && pagePixels != null && inkBoxes.isNotEmpty()) {
            for ((box, angle) in inkBoxes) {
                val inked = if (angle == 0f) {
                    // A box in this list was detected, not drawn, so it hugs its
                    // lettering: its own border is ink and the ring just outside
                    // it is the page's background. Reading the border instead
                    // inverts the test and masks the box's outside.
                    stampBoxInk(
                        pagePixels,
                        source.width,
                        source.height,
                        box,
                        bits,
                        width,
                        height,
                        backgroundFromRing = true,
                    )
                } else {
                    stampRotatedBoxInk(
                        pagePixels,
                        source.width,
                        source.height,
                        box,
                        angle,
                        bits,
                        width,
                        height,
                    )
                }
                // A turned box has no instance plane at all: nothing to fall
                // back to, so an inseparable one is left alone rather than
                // masked as a straight rectangle.
                if (inked == INK_STAMPED) stamped = true
            }
        }
        if (!stamped) return null

        // A light close only. The desktop can dilate its glyph-tight masks by
        // ~9 px because the balloon line is still far away; these instance
        // masks are block-shaped at 132 cells, so a 10 px dilation ran over the
        // balloon outline and the fill erased it. Four page pixels closes the
        // gaps between strokes and stops short of the line.
        var current = bits
        current = morph(current, width, height, 3, dilate = true)
        // Dilation can bridge lettering into a panel border or an inset frame
        // the text touches, and then the fill paints that line out. On 18.jpg
        // the label inside the right-hand inset sits on its top border, which
        // came back with a gap. A drawn line is dark and thin: long along its
        // own axis, a few cells across. Clearing those cells from the mask
        // leaves the line, whatever the mask claimed.
        if (source != null && pagePixels != null) {
            current = withoutThinLines(current, pagePixels, source.width, source.height, width, height)
        }

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        for (index in current.indices) {
            pixels[index] = if (current[index]) Color.WHITE else Color.BLACK
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }

    /**
     * Grows an existing page mask by [cells] at mask scale, for Settings →
     * Pipeline → Mask dilation. The mask is white on black, so only the red
     * channel is read, as everywhere else in the app.
     */
    fun dilate(mask: Bitmap, cells: Int): Bitmap {
        if (cells <= 0) return mask
        val width = mask.width
        val height = mask.height
        val pixels = IntArray(width * height)
        mask.getPixels(pixels, 0, width, 0, 0, width, height)
        val bits = BooleanArray(pixels.size) { Color.red(pixels[it]) >= 127 }
        val grown = morph(bits, width, height, cells, dilate = true)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val outPixels = IntArray(grown.size)
        for (index in grown.indices) outPixels[index] = if (grown[index]) Color.WHITE else Color.BLACK
        out.setPixels(outPixels, 0, width, 0, 0, width, height)
        return out
    }

    /**
     * Cells that belong to a drawn line, cleared from the mask.
     *
     * A line is dark, long along one axis and thin across it. The mask is
     * dilated before this runs, so lettering that touches a frame or a panel
     * rule can drag the line into the mask; painting that segment leaves a gap
     * in the frame (18.jpg's right-hand inset lost its top border where the
     * label sat on it). Clearing the cells from the mask leaves the line
     * standing and keeps it away from LaMa.
     */
    private fun withoutThinLines(
        bits: BooleanArray,
        pagePixels: IntArray,
        sourceWidth: Int,
        sourceHeight: Int,
        width: Int,
        height: Int,
    ): BooleanArray {
        // Runs are measured at page resolution: a panel border or a frame is
        // 3-4 px thick, while a glyph stroke is 6-10 px, and at half scale the
        // two overlap. A cell of the mask is on a line when the page pixel at
        // its centre is dark, at least LINE_RUN long along one axis and no more
        // than LINE_THICK across the other.
        val pageSize = sourceWidth * sourceHeight
        val dark = BooleanArray(pageSize)
        for (index in 0 until pageSize) {
            val color = pagePixels[index]
            val luma = (Color.red(color) * 54 + Color.green(color) * 183 + Color.blue(color) * 19) shr 8
            if (luma <= LINE_LUMA) dark[index] = true
        }
        val horizontal = IntArray(pageSize)
        val vertical = IntArray(pageSize)
        for (y in 0 until sourceHeight) {
            var run = 0
            for (x in 0 until sourceWidth) {
                val index = y * sourceWidth + x
                run = if (dark[index]) run + 1 else 0
                horizontal[index] = run
            }
            run = 0
            for (x in sourceWidth - 1 downTo 0) {
                val index = y * sourceWidth + x
                run = if (dark[index]) run + 1 else 0
                horizontal[index] += run - 1
            }
        }
        for (x in 0 until sourceWidth) {
            var run = 0
            for (y in 0 until sourceHeight) {
                val index = y * sourceWidth + x
                run = if (dark[index]) run + 1 else 0
                vertical[index] = run
            }
            run = 0
            for (y in sourceHeight - 1 downTo 0) {
                val index = y * sourceWidth + x
                run = if (dark[index]) run + 1 else 0
                vertical[index] += run - 1
            }
        }
        var cleared = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val cell = y * width + x
                if (!bits[cell]) continue
                val px = ((x + 0.5f) / SCALE).toInt().coerceIn(0, sourceWidth - 1)
                val py = ((y + 0.5f) / SCALE).toInt().coerceIn(0, sourceHeight - 1)
                val index = py * sourceWidth + px
                if (!dark[index]) continue
                val across = horizontal[index]
                val down = vertical[index]
                val line = (across >= LINE_RUN && down <= LINE_THICK) ||
                    (down >= LINE_RUN && across <= LINE_THICK)
                if (line) {
                    bits[cell] = false
                    cleared++
                }
            }
        }
        if (cleared > 0) {
            PipelineLog.line("text mask: $cleared cell(s) of drawn line kept out")
        }
        return bits
    }

    /** Cells strictly inside the polygon, at least [margin] page px from its edge. */
    private fun clipMask(
        polygon: List<Pt>,
        width: Int,
        height: Int,
        margin: Float,
        pageWidth: Int,
        pageHeight: Int,
    ): BooleanArray? {
        if (polygon.size < 3) return null
        val bounds = Polygons.bounds(polygon).clampTo(pageWidth, pageHeight)
        val left = ((bounds.left * SCALE).toInt() - 1).coerceAtLeast(0)
        val top = ((bounds.top * SCALE).toInt() - 1).coerceAtLeast(0)
        val right = ((bounds.right * SCALE).toInt() + 2).coerceAtMost(width)
        val bottom = ((bounds.bottom * SCALE).toInt() + 2).coerceAtMost(height)
        if (right <= left || bottom <= top) return null
        val mask = BooleanArray(width * height)
        val marginSquared = margin * margin
        for (y in top until bottom) {
            for (x in left until right) {
                val px = (x + 0.5f) / SCALE
                val py = (y + 0.5f) / SCALE
                if (!Polygons.contains(polygon, px, py)) continue
                if (Polygons.edgeDistanceSquared(polygon, px, py) < marginSquared) continue
                mask[y * width + x] = true
            }
        }
        return mask
    }

    /** Bilinear sample of a mask plane; edges clamp. */
    private fun sample(values: FloatArray, side: Int, x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, (side - 1).toFloat())
        val cy = y.coerceIn(0f, (side - 1).toFloat())
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val x1 = (x0 + 1).coerceAtMost(side - 1)
        val y1 = (y0 + 1).coerceAtMost(side - 1)
        val fx = cx - x0
        val fy = cy - y0
        val top = values[y0 * side + x0] * (1 - fx) + values[y0 * side + x1] * fx
        val bottom = values[y1 * side + x0] * (1 - fx) + values[y1 * side + x1] * fx
        return top * (1 - fy) + bottom * fy
    }

    /**
     * Ink mask inside the given boxes, at half page scale.
     *
     * A box the user drew has no instance mask, and masking the whole box
     * erased the artwork around the lettering (the white rectangle). The local
     * background is the median of the box border; a cell is ink when its 3x3
     * average is far from that, and only components large enough to be strokes
     * survive, so screentone dots are ignored. A box with no strokes yields
     * null, and the caller then leaves the page alone.
     */
    fun ink(
        source: Bitmap,
        boxes: List<Box>,
        angles: List<Float> = emptyList(),
        fallbackLines: List<List<Box>> = emptyList(),
    ): Bitmap? {
        if (boxes.isEmpty()) return null
        val width = (source.width * SCALE).roundToInt().coerceAtLeast(1)
        val height = (source.height * SCALE).roundToInt().coerceAtLeast(1)
        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        val bits = BooleanArray(width * height)
        var found = false
        var byLines = 0
        for ((index, box) in boxes.withIndex()) {
            val angle = angles.getOrElse(index) { 0f }
            val stamped = if (angle == 0f) {
                stampBoxInk(pixels, source.width, source.height, box, bits, width, height)
            } else {
                stampRotatedBoxInk(
                    pixels,
                    source.width,
                    source.height,
                    box,
                    angle,
                    bits,
                    width,
                    height,
                )
            }
            if (stamped == INK_STAMPED) {
                found = true
            } else {
                val lines = fallbackLines.getOrElse(index) { emptyList() }
                if (lines.isNotEmpty()) {
                    // The ink test gave up (coloured or busy ground), but the reader found
                    // these lines itself, so the lines' own rectangles are what to erase.
                    for (line in lines) stampRect(line, bits, width, height)
                    byLines++
                    found = true
                }
            }
        }
        if (byLines > 0) PipelineLog.line("text mask: $byLines box(es) masked by their own lines")
        if (!found) return null
        return toMaskBitmap(bits, width, height)
    }

    /** Fills the cells under [box], grown by one cell so antialiased edges are covered. */
    private fun stampRect(box: Box, bits: BooleanArray, width: Int, height: Int) {
        val left = (box.left * SCALE).toInt().minus(1).coerceIn(0, width - 1)
        val top = (box.top * SCALE).toInt().minus(1).coerceIn(0, height - 1)
        val right = ceil(box.right * SCALE).toInt().plus(1).coerceIn(left + 1, width)
        val bottom = ceil(box.bottom * SCALE).toInt().plus(1).coerceIn(top + 1, height)
        for (y in top until bottom) {
            val row = y * width
            for (x in left until right) bits[row + x] = true
        }
    }

    /**
     * Ink inside a box drawn at [angle]: the box is sampled in its own turned
     * frame, so the strokes of a 45-degree box are masked where they are and the
     * fill follows the box instead of its axis-aligned bounds (which painted a
     * straight white rectangle).
     */
    private fun stampRotatedBoxInk(
        pixels: IntArray,
        sourceWidth: Int,
        sourceHeight: Int,
        box: Box,
        angle: Float,
        bits: BooleanArray,
        width: Int,
        height: Int,
    ): Int {
        val cx = box.centerX
        val cy = box.centerY
        val corners = listOf(
            Rotation.point(box.left, box.top, cx, cy, angle),
            Rotation.point(box.right, box.top, cx, cy, angle),
            Rotation.point(box.right, box.bottom, cx, cy, angle),
            Rotation.point(box.left, box.bottom, cx, cy, angle),
        )
        val left = (corners.minOf { it.x } * SCALE).toInt().coerceIn(0, width - 1)
        val top = (corners.minOf { it.y } * SCALE).toInt().coerceIn(0, height - 1)
        val right = (corners.maxOf { it.x } * SCALE).toInt().coerceIn(left + 1, width)
        val bottom = (corners.maxOf { it.y } * SCALE).toInt().coerceIn(top + 1, height)
        val bw = right - left
        val bh = bottom - top
        if (bw < 4 || bh < 4) return INK_NONE

        val inside = BooleanArray(bw * bh)
        val luma = IntArray(bw * bh)
        val border = ArrayList<Int>((bw + bh) * 2)
        var insideCount = 0
        val ringPage = 6f
        for (y in 0 until bh) {
            for (x in 0 until bw) {
                val cell = y * bw + x
                // Cell centre in page pixels, mapped back into the box's frame.
                val pageX = (left + x + 0.5f) / SCALE
                val pageY = (top + y + 0.5f) / SCALE
                val local = Rotation.point(pageX, pageY, cx, cy, -angle)
                val inBox = local.x >= box.left && local.x < box.right &&
                    local.y >= box.top && local.y < box.bottom
                inside[cell] = inBox
                luma[cell] = averageLuma(pixels, sourceWidth, sourceHeight, left + x, top + y)
                if (inBox) {
                    insideCount++
                } else {
                    // Just outside the turned box: the balloon's paper, not the
                    // artwork in the corners of the bounding rectangle.
                    val outX = max(box.left - local.x, local.x - box.right)
                    val outY = max(box.top - local.y, local.y - box.bottom)
                    val out = max(outX, outY)
                    if (out > 0f && out <= ringPage) border += luma[cell]
                }
            }
        }
        if (insideCount < 4 || border.size < 8) return INK_NONE
        border.sort()
        val background = border[border.size / 2]

        var ink = BooleanArray(bw * bh)
        var inkCount = 0
        for (cell in inside.indices) {
            if (!inside[cell]) continue
            if (abs(luma[cell] - background) > INK_DELTA) {
                ink[cell] = true
                inkCount++
            }
        }
        var fraction = inkCount.toDouble() / insideCount
        if (fraction > INK_MAX_FRACTION) {
            val retry = inkAgainstPaper(luma, inside, localPaper(luma, bw, bh))
            val retryFraction = share(retry, inside)
            if (retryFraction < fraction) {
                ink = retry
                fraction = retryFraction
            }
        }
        if (fraction < 0.005 || fraction > INK_MAX_FRACTION) return INK_INDISTINCT

        // Dots are noise, strokes are large: keep only big components, as the
        // axis-aligned path does.
        val keep = BooleanArray(ink.size)
        val visited = BooleanArray(ink.size)
        val stack = IntArray(ink.size)
        for (start in ink.indices) {
            if (!ink[start] || visited[start]) continue
            var topStack = 0
            stack[topStack++] = start
            visited[start] = true
            val members = ArrayList<Int>()
            var minX = Int.MAX_VALUE
            var minY = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var maxY = Int.MIN_VALUE
            while (topStack > 0) {
                val cell = stack[--topStack]
                members += cell
                val x = cell % bw
                val y = cell / bw
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until bh) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx !in 0 until bw) continue
                        val next = ny * bw + nx
                        if (ink[next] && !visited[next]) {
                            visited[next] = true
                            stack[topStack++] = next
                        }
                    }
                }
            }
            val span = maxOf(maxX - minX + 1, maxY - minY + 1)
            if (members.size < MIN_STROKE_CELLS || span < MIN_STROKE_SPAN) continue
            // The same 2.5 rule as the upright path: a long, thin component is a
            // drawn line, not lettering.
            val shorter = minOf(maxX - minX + 1, maxY - minY + 1)
            if (span >= 40 && span * 2 >= shorter * 5) continue
            for (cell in members) keep[cell] = true
        }

        var stamped = false
        for (y in 0 until bh) {
            for (x in 0 until bw) {
                val cell = y * bw + x
                if (!keep[cell]) continue
                bits[(top + y) * width + left + x] = true
                stamped = true
            }
        }
        return if (stamped) INK_STAMPED else INK_NONE
    }

    private fun toMaskBitmap(bits: BooleanArray, width: Int, height: Int): Bitmap {
        // Two half-scale pixels (4 page px) closes the gaps between strokes and
        // covers their anti-aliasing without reaching the balloon line.
        val current = morph(bits, width, height, 3, dilate = true)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val buffer = IntArray(width * height)
        for (index in current.indices) {
            buffer[index] = if (current[index]) Color.WHITE else Color.BLACK
        }
        bitmap.setPixels(buffer, 0, width, 0, 0, width, height)
        return bitmap
    }

    /**
     * Stamps the ink inside one box into [bits]; true when strokes were found.
     * A blank patch of tone lights up all over, so a box whose "ink" covers
     * most of its area is rejected, and only stroke-sized components survive.
     */
    private fun stampBoxInk(
        pixels: IntArray,
        sourceWidth: Int,
        sourceHeight: Int,
        box: Box,
        bits: BooleanArray,
        width: Int,
        height: Int,
        backgroundFromRing: Boolean = false,
    ): Int {
        val left = (box.left * SCALE).roundToInt().coerceIn(0, width - 1)
        val top = (box.top * SCALE).roundToInt().coerceIn(0, height - 1)
        val right = (box.right * SCALE).roundToInt().coerceIn(left + 1, width)
        val bottom = (box.bottom * SCALE).roundToInt().coerceIn(top + 1, height)
        val boxWidth = right - left
        val boxHeight = bottom - top
        if (boxWidth < 4 || boxHeight < 4) return INK_NONE

        val luma = IntArray(boxWidth * boxHeight) { index ->
            val x = left + index % boxWidth
            val y = top + index / boxWidth
            averageLuma(pixels, sourceWidth, sourceHeight, x, y)
        }

        // Background: normally the median of the box border. A detected box
        // hugs its lettering, so its border is ink and the test would invert;
        // for those the ring just outside the box is used instead (the white
        // inside the balloon).
        val border = ArrayList<Int>((boxWidth + boxHeight) * 2)
        if (backgroundFromRing) {
            val margin = 3
            for (y in (top - margin) until (bottom + margin)) {
                for (x in (left - margin) until (right + margin)) {
                    val inside = x >= left && x < right && y >= top && y < bottom
                    if (inside) continue
                    if (x !in 0 until width || y !in 0 until height) continue
                    border += averageLuma(pixels, sourceWidth, sourceHeight, x, y)
                }
            }
        } else {
            for (x in 0 until boxWidth) {
                border += luma[x]
                border += luma[(boxHeight - 1) * boxWidth + x]
            }
            for (y in 0 until boxHeight) {
                border += luma[y * boxWidth]
                border += luma[y * boxWidth + boxWidth - 1]
            }
        }
        if (border.size < 8) return INK_NONE
        border.sort()
        val background = border[border.size / 2]

        var ink = inkAgainst(luma, null, background)
        var fraction = share(ink, null)
        var how = "border"
        // One background cannot serve a box whose lettering straddles two of
        // them: 18.jpg's inset label sits on screentone at the top and plain
        // paper below, so the median ring value lands between the two and flags
        // the paper as ink too (70.9 %). The second attempt reads the paper per
        // cell — the brightest luma in a window wider than a stroke — and keeps
        // what is darker than that, which is the lettering on either ground.
        if (fraction > INK_MAX_FRACTION) {
            val retry = inkAgainstPaper(luma, null, localPaper(luma, boxWidth, boxHeight))
            val retryFraction = share(retry, null)
            PipelineLog.line(
                "text mask: box ${box.left.toInt()},${box.top.toInt()} " +
                    "one background gives " + "%.1f".format(fraction * 100) +
                    "%, the paper " + "%.1f".format(retryFraction * 100) + "%",
            )
            if (retryFraction < fraction) {
                ink = retry
                fraction = retryFraction
                how = "local paper"
            }
        }
        // A blank patch of tone lights up all over, so an ink fraction that high
        // is not lettering; see INK_MAX_FRACTION for why the limit is 0.7.
        if (fraction < 0.005 || fraction > INK_MAX_FRACTION) {
            PipelineLog.line(
                "text mask: box ${box.left.toInt()},${box.top.toInt()} " +
                    "rejected (ink " + "%.1f".format(fraction * 100) + "%)",
            )
            return INK_INDISTINCT
        }
        if (how != "border") {
            PipelineLog.line(
                "text mask: box ${box.left.toInt()},${box.top.toInt()} " +
                    "ink " + "%.1f".format(fraction * 100) + "% from the " + how,
            )
        }

        // Dots are noise, strokes are large: keep only big components.
        val keep = BooleanArray(ink.size)
        val visited = BooleanArray(ink.size)
        val stack = IntArray(ink.size)
        for (start in ink.indices) {
            if (!ink[start] || visited[start]) continue
            var top = 0
            stack[top++] = start
            visited[start] = true
            val members = ArrayList<Int>()
            var minX = Int.MAX_VALUE
            var minY = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var maxY = Int.MIN_VALUE
            while (top > 0) {
                val index = stack[--top]
                members += index
                val x = index % boxWidth
                val y = index / boxWidth
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until boxHeight) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx !in 0 until boxWidth) continue
                        val next = ny * boxWidth + nx
                        if (ink[next] && !visited[next]) {
                            visited[next] = true
                            stack[top++] = next
                        }
                    }
                }
            }
            val size = members.size
            val span = maxOf(maxX - minX + 1, maxY - minY + 1)
            if (size < MIN_STROKE_CELLS || span < MIN_STROKE_SPAN) continue
            // **A long component is not a line.** This used to drop any
            // component whose span was 2.5 times its short side and at least 40
            // cells, on the theory that only an arrow shaft or a panel rule is
            // that shape. A column of vertical lettering is exactly that shape
            // once the 3×3 average merges its glyphs: on 11.jpg it dropped two
            // whole columns of a balloon (13x51 and 14x64 cells) and a run of
            // hand lettering (85x13), so that page came out half erased no
            // matter which inpainter ran. Drawn lines are already kept out at
            // page resolution by `withoutThinLines`, which is the filter that
            // knows what a line looks like (long along one axis, 3-4 px
            // across). What this one did was throw away text.
            for (index in members) keep[index] = true
        }

        var stamped = false
        for (y in 0 until boxHeight) {
            for (x in 0 until boxWidth) {
                if (!keep[y * boxWidth + x]) continue
                bits[(top + y) * width + left + x] = true
                stamped = true
            }
        }
        if (!stamped) {
            PipelineLog.line(
                "text mask: box ${box.left.toInt()},${box.top.toInt()} " +
                    "kept no stroke (ink " + "%.1f".format(fraction * 100) + "%)",
            )
        }
        return if (stamped) INK_STAMPED else INK_NONE
    }

    /**
     * Ink for a whole box from one background value: anything far enough from
     * it either way, so white lettering on dark artwork is ink too.
     */
    private fun inkAgainst(luma: IntArray, inside: BooleanArray?, background: Int): BooleanArray {
        val ink = BooleanArray(luma.size)
        for (index in luma.indices) {
            if (inside != null && !inside[index]) continue
            if (abs(luma[index] - background) > INK_DELTA) ink[index] = true
        }
        return ink
    }

    /**
     * Ink for a whole box from a per-cell paper estimate: what is darker than
     * the paper around it. Used when a single background cannot separate the
     * lettering, which is what a box straddling screentone and plain paper
     * looks like — the screentone is ink to a paper value and the paper is ink
     * to a tone value, so no one value leaves only the glyphs.
     */
    private fun inkAgainstPaper(luma: IntArray, inside: BooleanArray?, paper: IntArray): BooleanArray {
        val ink = BooleanArray(luma.size)
        for (index in luma.indices) {
            if (inside != null && !inside[index]) continue
            if (paper[index] - luma[index] > INK_DELTA) ink[index] = true
        }
        return ink
    }

    /** The share of [inside] (the whole array when null) that [ink] lights up. */
    private fun share(ink: BooleanArray, inside: BooleanArray?): Double {
        var total = 0
        var hit = 0
        for (index in ink.indices) {
            if (inside != null && !inside[index]) continue
            total++
            if (ink[index]) hit++
        }
        return if (total == 0) 0.0 else hit.toDouble() / total
    }

    /**
     * The brightest luma within [INK_WINDOW] cells of each cell: the paper under
     * a glyph, found by looking further than a stroke is thick. A separable max
     * pass, so a page-sized box costs two sweeps rather than a window product.
     */
    private fun localPaper(luma: IntArray, width: Int, height: Int): IntArray {
        val horizontal = IntArray(luma.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var best = 0
                val from = (x - INK_WINDOW).coerceAtLeast(0)
                val to = (x + INK_WINDOW).coerceAtMost(width - 1)
                for (nx in from..to) {
                    val value = luma[row + nx]
                    if (value > best) best = value
                }
                horizontal[row + x] = best
            }
        }
        val paper = IntArray(luma.size)
        for (y in 0 until height) {
            val from = (y - INK_WINDOW).coerceAtLeast(0)
            val to = (y + INK_WINDOW).coerceAtMost(height - 1)
            for (x in 0 until width) {
                var best = 0
                for (ny in from..to) {
                    val value = horizontal[ny * width + x]
                    if (value > best) best = value
                }
                paper[y * width + x] = best
            }
        }
        return paper
    }


    /** 3x3 average luma at a half-scale cell, from the full-resolution page. */
    private fun averageLuma(pixels: IntArray, width: Int, height: Int, x: Int, y: Int): Int {
        val cx = ((x + 0.5f) / SCALE).toInt().coerceIn(0, width - 1)
        val cy = ((y + 0.5f) / SCALE).toInt().coerceIn(0, height - 1)
        var sum = 0
        for (dy in -1..1) {
            val py = (cy + dy).coerceIn(0, height - 1)
            for (dx in -1..1) {
                val px = (cx + dx).coerceIn(0, width - 1)
                val color = pixels[py * width + px]
                sum += (Color.red(color) * 54 + Color.green(color) * 183 + Color.blue(color) * 19) shr 8
            }
        }
        return sum / 9
    }

    /** Separable square morphology; fast enough for a half-scale page. */
    private fun morph(
        source: BooleanArray,
        width: Int,
        height: Int,
        radius: Int,
        dilate: Boolean,
    ): BooleanArray {
        val horizontal = BooleanArray(source.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var value = !dilate
                var offset = x - radius
                while (offset <= x + radius) {
                    val ix = offset.coerceIn(0, width - 1)
                    val hit = source[row + ix]
                    if (dilate && hit) {
                        value = true
                        break
                    }
                    if (!dilate && !hit) {
                        value = false
                        break
                    }
                    offset++
                }
                horizontal[row + x] = value
            }
        }
        val vertical = BooleanArray(source.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var value = !dilate
                var offset = y - radius
                while (offset <= y + radius) {
                    val iy = offset.coerceIn(0, height - 1)
                    val hit = horizontal[iy * width + x]
                    if (dilate && hit) {
                        value = true
                        break
                    }
                    if (!dilate && !hit) {
                        value = false
                        break
                    }
                    offset++
                }
                vertical[y * width + x] = value
            }
        }
        return vertical
    }
}

/**
 * Samples the lettering colour and background of a text region so the
 * translation is drawn in the same ink as the original, like koharu's
 * typography inference (simplified: dominant fill cluster vs. border median).
 */
object TypographySampler {

    fun sample(source: Bitmap, box: Box): Typography {
        val left = box.left.toInt().coerceIn(0, source.width - 1)
        val top = box.top.toInt().coerceIn(0, source.height - 1)
        val right = box.right.toInt().coerceIn(left + 1, source.width)
        val bottom = box.bottom.toInt().coerceIn(top + 1, source.height)
        val width = right - left
        val height = bottom - top
        if (width <= 0 || height <= 0) return Typography()

        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, left, top, width, height)

        // Background: median of the border band.
        val border = ArrayList<Int>(width * 4 + height * 4)
        for (x in 0 until width) {
            border += pixels[x]
            border += pixels[(height - 1) * width + x]
        }
        for (y in 0 until height) {
            border += pixels[y * width]
            border += pixels[y * width + width - 1]
        }
        val background = medianColor(border)

        // Fill: the most common colour that is far enough from the background.
        val buckets = HashMap<Int, Int>()
        for (color in pixels) {
            if (distance(color, background) < 96 * 96) continue
            val key = (Color.red(color) shr 3 shl 10) or (Color.green(color) shr 3 shl 5) or (Color.blue(color) shr 3)
            buckets[key] = (buckets[key] ?: 0) + 1
        }
        val dominant = buckets.maxByOrNull { it.value }?.key
        val fill = if (dominant != null) {
            val red = ((dominant shr 10) and 31) shl 3
            val green = ((dominant shr 5) and 31) shl 3
            val blue = (dominant and 31) shl 3
            Color.rgb(red, green, blue)
        } else {
            // No contrasting cluster: use the extreme that is furthest from the
            // background, so white lettering on black still reads as white.
            if (luminance(background) > 128 * 256) Color.BLACK else Color.WHITE
        }

        val ink = snap(fill)
        return Typography(
            color = 0xFF000000L or (ink.toLong() and 0xFFFFFFL),
            strokeColor = 0xFFFFFFFF,
            strokeWidth = 0f,
            alignment = org.koitharu.kotatsu.mtl.model.Align.CENTER,
            writingMode = WritingMode.AUTO,
            autoFit = true,
        )
    }

    private fun snap(color: Int): Int {
        val value = luminance(color)
        return when {
            value <= 64 * 256 -> Color.BLACK
            value >= 191 * 256 -> Color.WHITE
            else -> color
        }
    }

    private fun luminance(color: Int): Int =
        54 * Color.red(color) + 183 * Color.green(color) + 19 * Color.blue(color)

    private fun distance(a: Int, b: Int): Int {
        val dr = Color.red(a) - Color.red(b)
        val dg = Color.green(a) - Color.green(b)
        val db = Color.blue(a) - Color.blue(b)
        return dr * dr + dg * dg + db * db
    }

    private fun medianColor(colors: List<Int>): Int {
        if (colors.isEmpty()) return Color.WHITE
        val reds = IntArray(colors.size) { Color.red(colors[it]) }.also { it.sort() }
        val greens = IntArray(colors.size) { Color.green(colors[it]) }.also { it.sort() }
        val blues = IntArray(colors.size) { Color.blue(colors[it]) }.also { it.sort() }
        val middle = colors.size / 2
        return Color.rgb(reds[middle], greens[middle], blues[middle])
    }
}
