package org.koitharu.kotatsu.mtl.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import org.koitharu.kotatsu.mtl.domain.Frames
import org.koitharu.kotatsu.mtl.model.Align
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.Project
import org.koitharu.kotatsu.mtl.model.TextDefaults
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.Typography
import kotlin.math.roundToInt

/**
 * Draws a page the way koharu composes it: artwork, then the cleanup overlay,
 * then each text layer fitted into its balloon or its own frame.
 *
 * [TextDefaults] seeds new layers and is passed down for compatibility; the
 * renderer applies no global size floor, so a box keeps its own exact size.
 */
object PageRenderer {

    /**
     * Extra layout room per side for a pinned font size, as a fraction of the
     * box's inner width. It is not part of the stored frame, so size steps do
     * not compound it.
     */
    private const val EXACT_LAYOUT_SLACK = 0.02f

    data class Result(val bitmap: Bitmap, val overflow: Set<String>)

    fun render(
        context: Context,
        project: Project,
        page: Page,
        source: Bitmap?,
        cleanup: Bitmap?,
        fontStack: List<String>,
        defaults: TextDefaults,
    ): Result {
        val width = page.width.coerceAtLeast(1)
        val height = page.height.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val overflow = HashSet<String>()
        draw(canvas, context, page, source, cleanup, fontStack, null, overflow, defaults)
        return Result(bitmap, overflow)
    }

    fun draw(
        canvas: Canvas,
        context: Context,
        page: Page,
        source: Bitmap?,
        cleanup: Bitmap?,
        fontStack: List<String>,
        hiddenTextId: String? = null,
        overflow: MutableSet<String>? = null,
        defaults: TextDefaults = TextDefaults(),
        hits: MutableMap<String, TextHit>? = null,
        /** Opacity of the cleanup overlay on screen; 1 for an export. */
        cleanupAlpha: Float = 1f,
        /** Tint the cleanup overlay, e.g. red while the eraser is in hand. */
        cleanupTint: Int? = null,
    ) {
        if (source != null) {
            canvas.drawBitmap(source, null, RectF(0f, 0f, page.width.toFloat(), page.height.toFloat()), null)
        }
        if (cleanup != null) {
            val alpha = (cleanupAlpha.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
            val paint = Paint().apply {
                this.alpha = alpha
                if (cleanupTint != null) {
                    colorFilter = PorterDuffColorFilter(cleanupTint, PorterDuff.Mode.SRC_IN)
                }
            }
            canvas.drawBitmap(cleanup, null, RectF(0f, 0f, page.width.toFloat(), page.height.toFloat()), paint)
        }
        for (layer in page.text) {
            if (!layer.visible || layer.id == hiddenTextId) continue
            val text = displayText(layer, defaults)
            if (text.isBlank()) continue
            val frame = frameFor(layer, page)
            if (frame.width <= 2f || frame.height <= 2f) continue
            // The hit area is recorded from the same layout that is drawn, so
            // what a tap selects is exactly what the eye sees.
            val hitSink: ((TextHit) -> Unit)? = hits?.let { map ->
                { hit: TextHit -> map[layer.id] = hit }
            }
            val fitted = drawTextLayer(canvas, context, layer, frame, fontStack, defaults, hitSink)
            if (fitted) overflow?.add(layer.id)
        }
    }

    /**
     * Translation usually needs more room than the original lettering, so a
     * dialogue layer that is the only one in its balloon fills the balloon
     * instead of the detected text box. Shared balloons keep their own boxes,
     * and a manually moved or resized layer keeps the box the user chose.
     */
    fun frameFor(layer: TextLayer, page: Page): Box = Frames.resolve(layer, page)

    /**
     * The inset the renderer takes off a frame before laying text out: the
     * outline width plus 2% of the frame's short side. One formula, shared by
     * the renderer, the crop and the size control; when they drifted, a font
     * step could re-wrap a line while the box still looked big enough.
     */
    fun insetFor(frame: Box, strokeWidth: Float): Float =
        strokeWidth.coerceAtLeast(0f) +
            minOf(frame.width, frame.height).coerceAtLeast(0f) * 0.02f

    /** [frame] with [insetFor] taken off it, exactly as [prepare] does. */
    fun innerFrame(frame: Box, strokeWidth: Float): Box {
        val edge = insetFor(frame, strokeWidth)
        return if (frame.width > edge * 2f && frame.height > edge * 2f) {
            Box(frame.left + edge, frame.top + edge, frame.right - edge, frame.bottom - edge)
        } else {
            frame
        }
    }

    /**
     * [frame] scaled about its centre for a font-size [ratio], keeping the
     * space the text is laid out in proportional. The drawn frame and the
     * layout frame differ by [insetFor], which does not scale with the font: a
     * direct outer scale loses a fraction of the line width at a tight box and
     * wraps a line. The safe zone for glyph rounding is applied where the text
     * is laid out (see [prepare]), not here: adding it to the stored frame made
     * it accumulate at every step, so a 70 -> 30 round trip left a wide, short
     * box with the text in the middle.
     */
    fun scaledFrame(frame: Box, strokeWidth: Float, ratio: Float): Box {
        val inner = innerFrame(frame, strokeWidth)
        val wantWidth = inner.width * ratio
        val wantHeight = inner.height * ratio
        var width = wantWidth
        var height = wantHeight
        repeat(4) {
            val edge = insetFor(Box(0f, 0f, width, height), strokeWidth)
            width = wantWidth + edge * 2f
            height = wantHeight + edge * 2f
        }
        return Box.fromCenter(frame.centerX, frame.centerY, width, height)
    }

    /**
     * One layer's layout, paint and frame: shared by drawing and by the fitted
     * size the .khr export writes for it.
     */
    private class Prepared(
        val layout: TextLayout,
        val layoutFrame: Box,
        val paint: Paint,
        val rotateLatin: Boolean,
    )

    private fun prepare(
        context: Context,
        layer: TextLayer,
        frame: Box,
        text: String,
        fontStack: List<String>,
        defaults: TextDefaults,
    ): Prepared {
        val typography = layer.typography
        val vertical = TextLayoutEngine.vertical(typography, text, frame)
        // Upright columns are right for CJK. Latin in a vertical box reads as a
        // ladder of single letters, so it is rotated instead: horizontal lines
        // laid out in a transposed frame, then turned 90 degrees.
        val rotateLatin = vertical && !TextLayoutEngine.isCjk(text)
        // The fit used to fill the frame exactly, so a thick outline (the
        // forced style is 4 px, drawn 8 px wide) crossed the frame line and the
        // last line looked outside its box. The layout gets the frame minus the
        // outline and a small breathing margin; the text still centres on the
        // frame itself.
        val baseFrame = innerFrame(frame, typography.strokeWidth)
        // A pinned size (the size control) is laid out with a hair more room
        // than the box's inner frame. The glyph advances round at the new size,
        // and a line that exactly filled the old frame can otherwise wrap or
        // hyphenate. This margin lives only in the layout, not in the stored
        // box, so repeated size steps cannot accumulate it - which is what made
        // a 70 -> 30 round trip leave a wide, short box.
        val exactSlack = if (typography.autoFit && typography.sizeOverride > 0f) {
            maxOf(0.5f, baseFrame.width * EXACT_LAYOUT_SLACK)
        } else {
            0f
        }
        val textFrame = if (exactSlack > 0f) {
            Box(
                maxOf(frame.left, baseFrame.left - exactSlack),
                maxOf(frame.top, baseFrame.top - exactSlack),
                minOf(frame.right, baseFrame.right + exactSlack),
                minOf(frame.bottom, baseFrame.bottom + exactSlack),
            )
        } else {
            baseFrame
        }
        val layoutFrame = when {
            rotateLatin -> transposed(textFrame)
            // A turned layer is laid out in its own frame and then turned with
            // it, so rotating changes only the angle: the font size and the
            // line breaks stay exactly as they were at 0 degrees.
            else -> textFrame
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = FontProvider.forLayer(context, typography.font, fontStack, text)
            color = typography.color.toInt()
        }
        // An exact per-box size is drawn at that size; the size control has
        // already resized the frame to fit it. 0 keeps auto-fit.
        val layoutTypography = if (typography.autoFit && typography.sizeOverride > 0f) {
            typography.copy(autoFit = false, size = typography.sizeOverride)
        } else {
            typography
        }
        val layout = TextLayoutEngine.layout(
            text,
            layoutFrame,
            layoutTypography,
            paint,
            vertical = vertical && !rotateLatin,
        )
        // The fitting search leaves the paint at the last size it tried, which
        // may be one that did not fit; draw at the chosen size.
        paint.textSize = layout.fontSize
        return Prepared(layout, layoutFrame, paint, rotateLatin)
    }

    /**
     * The size this layer is drawn at, for the .khr export: the fixed size, or
     * the size the auto-fit chose. koharu stores one size per block, so the
     * export writes this rather than the base size, which is what showed every
     * box as 24 regardless of how the app drew it.
     */
    fun fittedFontSize(
        context: Context,
        page: Page,
        layer: TextLayer,
        fontStack: List<String>,
        defaults: TextDefaults,
    ): Float {
        if (!layer.typography.autoFit) return layer.typography.size
        // An exact per-box size is the answer whether or not the text is
        // blank; only a box left on auto-fit needs the layout search.
        if (layer.typography.sizeOverride > 0f) return layer.typography.sizeOverride
        val text = layer.translation.ifBlank { layer.source }
        if (text.isBlank()) return layer.typography.size
        return prepare(context, layer, frameFor(layer, page), text, fontStack, defaults)
            .layout.fontSize
    }

    /**
     * The natural fitted size rounded to a whole point, with the frame scaled
     * to that size about its centre. The resize release and the live drag
     * preview both use this, so the text does not move when the finger lifts.
     * [frame] is the frame the layer is being fitted to (the dragged box).
     */
    fun snapFrame(
        context: Context,
        page: Page,
        layer: TextLayer,
        frame: Box,
        fontStack: List<String>,
        defaults: TextDefaults,
    ): Pair<Float, Box>? {
        val natural = fittedFontSize(context, page, layer, fontStack, defaults)
        if (natural <= 0f) return null
        val target = natural.roundToInt().coerceAtLeast(9).toFloat()
        return target to scaledFrame(frame, layer.typography.strokeWidth, target / natural)
    }

    /**
     * The smallest frame that draws this layer's text exactly as it is now, or
     * null when the box cannot be cropped.
     *
     * The frame is trimmed to the lines or columns the renderer drew. The edge
     * the alignment anchors stays put, and so does the vertical centre of a
     * block (the top of a column), so no glyph moves: only the empty space
     * around the text is removed. Auto-fit's largest size is capped by the
     * frame's width (the height for columns), so a short narrow line gets that
     * much room and the result is checked against [fittedFontSize]; a crop
     * that would pick another size is refused.
     *
     * A turned layer is cropped in its own (unrotated) frame: the text is laid
     * out before the turn, so the crop keeps the size and the lines and only
     * trims the frame, then the whole frame turns. Only a centred horizontal
     * block is cropped while turned: the rotation pivots on the frame centre,
     * and a crop that moved the centre would move the text, which is the case
     * for a start/end aligned block and for upright columns (drawn down from
     * the frame's top). Latin set vertically is left alone as well.
     */
    fun tightFrame(
        context: Context,
        page: Page,
        layer: TextLayer,
        fontStack: List<String>,
        defaults: TextDefaults,
    ): Box? {
        // The translation only: the source fallback is a rendering aid, and a
        // crop to it would pin the box to the source's size and font before the
        // translation arrives.
        val text = layer.text
        if (text.isBlank()) return null
        val frame = frameFor(layer, page)
        if (frame.width <= 2f || frame.height <= 2f) return null
        val typography = layer.typography
        val vertical = TextLayoutEngine.vertical(typography, text, frame)
        if (vertical && !TextLayoutEngine.isCjk(text)) return null
        if (layer.angle != 0f &&
            (typography.alignment != Align.CENTER || vertical)
        ) {
            return null
        }
        val prepared = prepare(context, layer, frame, text, fontStack, defaults)
        val layout = prepared.layout
        // A frame the text already overflows is not a box with empty space in
        // it; trimming it would move the break points.
        if (layout.overflow) return null
        val layoutFrame = prepared.layoutFrame
        val tight = if (layout.vertical) {
            val columns = layout.columns
            val longest = columns.maxOfOrNull { it.length } ?: 0
            if (longest == 0) return null
            val width = columns.size * layout.lineHeight
            val left = when (typography.alignment) {
                Align.START -> layoutFrame.right - width
                Align.CENTER -> layoutFrame.centerX - width / 2f
                Align.END -> layoutFrame.left
            }
            // A column is drawn downwards from the top of the layout frame, so
            // the top stays where it is. The height is the cells the renderer
            // used (its own descent is not counted, as in the layout), plus a
            // half pixel so the column split cannot fall to one char less.
            Box(
                left,
                layoutFrame.top,
                left + width,
                layoutFrame.top + layout.totalHeight + 0.5f,
            )
        } else {
            val width = layout.maxLineWidth
            if (width <= 0f) return null
            val half = layout.totalHeight / 2f
            // A hair of slack on the free sides only: the line breaker calls a
            // word wider than the frame a break, and the trimmed width is the
            // widest word's. The anchor edge does not move, so the text stays
            // where it is, and the height is the block's own.
            val pad = 0.5f
            val left = when (typography.alignment) {
                Align.START -> layoutFrame.left
                Align.CENTER -> layoutFrame.centerX - width / 2f - pad
                Align.END -> layoutFrame.right - width - pad
            }
            val right = when (typography.alignment) {
                Align.START -> layoutFrame.left + width + pad
                Align.CENTER -> layoutFrame.centerX + width / 2f + pad
                Align.END -> layoutFrame.right
            }
            Box(left, layoutFrame.centerY - half, right, layoutFrame.centerY + half)
        }
        // The inset the renderer applies is the outline width plus 2% of the
        // frame's short side, so the box is that much larger than the area the
        // text occupies. Auto-fit also needs room to keep the size it was drawn
        // at: a horizontal frame's width is its size cap, and its inner width
        // must hold the widest line. Solve the padding and that minimum width
        // together, because widening the frame changes the inset it gets.
        val stroke = typography.strokeWidth.coerceAtLeast(0f)
        val fitted = layout.fontSize
        val wantedWidth = if (typography.autoFit && !layout.vertical) {
            maxOf(layout.maxLineWidth, fitted) + 1f
        } else {
            0f
        }
        var box = tight
        repeat(6) {
            val edge = insetFor(box, stroke)
            var next = Box(tight.left - edge, tight.top - edge, tight.right + edge, tight.bottom + edge)
            val minWidth = wantedWidth + 2f * edge
            if (wantedWidth > 0f && next.width < minWidth) {
                next = when (typography.alignment) {
                    Align.START -> Box(next.left, next.top, next.left + minWidth, next.bottom)
                    Align.END -> Box(next.right - minWidth, next.top, next.right, next.bottom)
                    Align.CENTER -> Box(
                        next.centerX - minWidth / 2f,
                        next.top,
                        next.centerX + minWidth / 2f,
                        next.bottom,
                    )
                }
            }
            box = next
        }
        if (typography.autoFit && layout.vertical && box.height < fitted) return null
        // AUTO sets CJK vertically in a tall box and horizontally otherwise; a
        // crop that changes which one it is would lay the text out again.
        if (TextLayoutEngine.vertical(typography, text, box) != vertical) return null
        // The frame must be able to draw the text at the size it is drawn at; a
        // frame that would make auto-fit choose a smaller one would overflow.
        // (Auto-fit may reach a hair higher here, which is harmless: the crop
        // pins the size and the frame is the text's own bounds.)
        val candidate = layer.copy(box = box, autoFrame = false)
        val after = fittedFontSize(context, page, candidate, fontStack, defaults)
        if (after < fitted - 0.1f) return null
        return box
    }

    /**
     * What a layer draws: its translation, or its source when it has none yet
     * and Settings → Translation asks for the source. The stored scene is not
     * touched either way.
     */
    private fun displayText(layer: TextLayer, defaults: TextDefaults): String =
        layer.text.ifBlank { if (defaults.showSourceIfEmpty) layer.source else "" }

    /** Draws one layer; returns true when the text had to overflow its frame. */
    fun drawTextLayer(
        canvas: Canvas,
        context: Context,
        layer: TextLayer,
        frame: Box,
        fontStack: List<String>,
        defaults: TextDefaults,
        hitSink: ((TextHit) -> Unit)? = null,
    ): Boolean {
        val typography = layer.typography
        val prepared = prepare(context, layer, frame, displayText(layer, defaults), fontStack, defaults)
        val layout = prepared.layout
        val layoutFrame = prepared.layoutFrame
        val paint = prepared.paint
        val rotateLatin = prepared.rotateLatin

        // Colours are per layer; the app defaults only seed new text, so a
        // layer edited in Properties keeps what the user chose. There is no
        // global size override here any more.
        val fillColor = typography.color
        val borderColor = typography.strokeColor
        val borderWidth = typography.strokeWidth

        val rects = hitRects(layout, layoutFrame, paint, typography)
        hitSink?.invoke(TextHit(rects, rotateLatin))

        canvas.save()
        if (layer.angle != 0f) {
            canvas.rotate(layer.angle, frame.centerX, frame.centerY)
        }
        if (rotateLatin) {
            canvas.rotate(90f, frame.centerX, frame.centerY)
        }
        val layerAlpha = (layer.opacity.coerceIn(0f, 1f) * 255).toInt()
        // The colour carries its own alpha (a half-transparent fill, or a
        // transparent outline that hides the border). Paint.alpha replaces the
        // colour's alpha, so the two have to be multiplied here or a
        // transparent fill would render as opaque black.
        val fillAlpha = ((fillColor ushr 24) and 0xFFL).toInt() * layerAlpha / 255
        paint.alpha = fillAlpha.coerceIn(0, 255)

        if (borderWidth > 0f) {
            val borderAlpha = ((borderColor ushr 24) and 0xFFL).toInt() * layerAlpha / 255
            val stroke = Paint(paint).apply {
                style = Paint.Style.STROKE
                strokeWidth = borderWidth * 2f
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = borderColor.toInt()
                alpha = borderAlpha.coerceIn(0, 255)
            }
            drawLayout(canvas, layout, layoutFrame, paint, stroke, typography)
        }
        drawLayout(canvas, layout, layoutFrame, paint, null, typography)
        canvas.restore()
        return layout.overflow
    }

    /** The frame with its axes swapped, for rotated Latin in vertical mode. */
    private fun transposed(frame: Box): Box {
        val halfWidth = frame.height / 2f
        val halfHeight = frame.width / 2f
        return Box(
            frame.centerX - halfWidth,
            frame.centerY - halfHeight,
            frame.centerX + halfWidth,
            frame.centerY + halfHeight,
        )
    }

    private fun drawLayout(
        canvas: Canvas,
        layout: TextLayout,
        frame: Box,
        paint: Paint,
        outline: Paint?,
        typography: Typography,
    ) {
        if (layout.vertical) {
            val columnWidth = layout.lineHeight
            val totalWidth = layout.columns.size * columnWidth
            val startX = verticalStartX(frame, columnWidth, totalWidth, typography.alignment)
            val step = columnStep(layout)
            layout.columns.forEachIndexed { columnIndex, column ->
                val x = startX - columnIndex * columnWidth
                var y = frame.top + layout.fontSize
                for (char in column) {
                    val glyph = char.toString()
                    val width = paint.measureText(glyph)
                    val drawX = x - width / 2f
                    outline?.let { canvas.drawText(glyph, drawX, y, it) }
                    canvas.drawText(glyph, drawX, y, paint)
                    y += step
                }
            }
            return
        }

        var baseline = firstBaseline(frame, layout, paint.fontMetrics)
        for (line in layout.lines) {
            val width = paint.measureText(line)
            val x = horizontalX(frame, width, typography.alignment)
            outline?.let { canvas.drawText(line, x, baseline, it) }
            canvas.drawText(line, x, baseline, paint)
            baseline += layout.lineHeight
        }
    }

    /**
     * The cells each drawn line or column occupies, in [frame]'s space. This
     * must stay in step with [drawLayout]: a hit area that does not match the
     * drawing selects something that is not under the finger.
     */
    private fun hitRects(
        layout: TextLayout,
        frame: Box,
        paint: Paint,
        typography: Typography,
    ): List<Box> {
        if (layout.vertical) {
            val columnWidth = layout.lineHeight
            val totalWidth = layout.columns.size * columnWidth
            val startX = verticalStartX(frame, columnWidth, totalWidth, typography.alignment)
            val step = columnStep(layout)
            return layout.columns.mapIndexedNotNull { index, column ->
                if (column.isEmpty()) return@mapIndexedNotNull null
                val x = startX - index * columnWidth
                Box(
                    x - columnWidth / 2f,
                    frame.top,
                    x + columnWidth / 2f,
                    frame.top + column.length * step,
                )
            }
        }

        val rects = ArrayList<Box>(layout.lines.size)
        var baseline = firstBaseline(frame, layout, paint.fontMetrics)
        for (line in layout.lines) {
            if (line.isNotEmpty()) {
                val width = paint.measureText(line)
                if (width > 0f) {
                    val x = horizontalX(frame, width, typography.alignment)
                    rects += Box(
                        x,
                        baseline - layout.lineHeight / 2f,
                        x + width,
                        baseline + layout.lineHeight / 2f,
                    )
                }
            }
            baseline += layout.lineHeight
        }
        return rects
    }

    /** Where a horizontal line of this layout starts. */
    private fun horizontalX(frame: Box, width: Float, alignment: Align): Float = when (alignment) {
        Align.START -> frame.left
        Align.CENTER -> frame.centerX - width / 2f
        Align.END -> frame.right - width
    }

    /**
     * The centre of the first vertical column. Columns march leftwards from
     * the right edge for START; END has to start a whole block's width in from
     * the left edge or the block is drawn outside the frame.
     */
    private fun verticalStartX(
        frame: Box,
        columnWidth: Float,
        totalWidth: Float,
        alignment: Align,
    ): Float = when (alignment) {
        Align.START -> frame.right - columnWidth / 2f
        Align.CENTER -> frame.centerX + totalWidth / 2f - columnWidth / 2f
        Align.END -> frame.left + totalWidth - columnWidth / 2f
    }

    private fun columnStep(layout: TextLayout): Float = layout.fontSize * 1.02f

    /** Baseline of the first horizontal line, with the block centred vertically. */
    private fun firstBaseline(frame: Box, layout: TextLayout, metrics: Paint.FontMetrics): Float {
        val blockHeight = layout.lines.size * layout.lineHeight
        return frame.centerY - blockHeight / 2f + layout.lineHeight / 2f -
            (metrics.ascent + metrics.descent) / 2f
    }

    fun colorOf(value: Long): Int = value.toInt()
}
