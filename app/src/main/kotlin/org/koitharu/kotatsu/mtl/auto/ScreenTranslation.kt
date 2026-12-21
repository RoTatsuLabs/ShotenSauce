package org.koitharu.kotatsu.mtl.auto

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.RegionKind
import java.io.File

/**
 * Translating only what is on the reader's screen.
 *
 * The part of the page in view is cut out and goes through the same pipeline as a whole page. A
 * balloon the cut went through is not whole, so it is left as drawn until the reader brings it in
 * full and asks again. What comes back is pasted over the page, only where text changed, so
 * anything translated earlier on the same page stays.
 */
internal object ScreenTranslation {

    /** Which sides of the cut-out part are not the page's own edge. */
    class Cuts(val top: Boolean, val bottom: Boolean, val left: Boolean, val right: Boolean) {
        val any: Boolean get() = top || bottom || left || right
    }

    /** A line within this many pixels of a cut side belongs to a balloon that goes on past it. */
    private const val EDGE_PX = 6f
    private const val EDGE_SHARE = 0.008f

    /** How far around a translated line the picture is copied back, for the clean-up around its letters. */
    private const val MARGIN_PX = 8f

    /** The cut-out [file], and [area] of the page it was taken from. */
    class Cut(val file: File, val area: Rect, val cuts: Cuts)

    /** Writes the part of [source] inside [crop] to [out]; null when the picture cannot be read. */
    fun cut(source: File, crop: Rect, out: File): Cut? {
        val decoder = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(source.absolutePath)
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(source.absolutePath, false)
            }
        }.getOrNull() ?: return null
        try {
            val width = decoder.width
            val height = decoder.height
            val area = Rect(
                crop.left.coerceIn(0, width), crop.top.coerceIn(0, height),
                crop.right.coerceIn(0, width), crop.bottom.coerceIn(0, height),
            )
            if (area.width() < MIN_SIDE || area.height() < MIN_SIDE) return null
            val piece = decoder.decodeRegion(area, BitmapFactory.Options()) ?: return null
            try {
                out.outputStream().use { piece.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            } finally {
                piece.recycle()
            }
            val cuts = Cuts(
                top = area.top > 0,
                bottom = area.bottom < height,
                left = area.left > 0,
                right = area.right < width,
            )
            return Cut(out, area, cuts)
        } finally {
            decoder.recycle()
        }
    }

    /**
     * The lines of [page] that sit in a balloon (or box) touching a cut side. [top] and [bottom]
     * say whether this piece has one there.
     */
    fun cutOff(page: Page, top: Boolean, bottom: Boolean, left: Boolean, right: Boolean): Set<String> {
        if (!(top || bottom || left || right)) return emptySet()
        val tolerance = maxOf(EDGE_PX, page.width * EDGE_SHARE)
        val bubbles = page.regions.filter { it.kind == RegionKind.BUBBLE }
        val ids = HashSet<String>()
        for (layer in page.text) {
            if (layer.source.isBlank()) continue
            val bubble = bubbles.filter { it.box.contains(layer.box.centerX, layer.box.centerY) }
                .minByOrNull { it.box.width * it.box.height }
            val extent = bubble?.box?.union(layer.box) ?: layer.box
            val touches = (top && extent.top <= tolerance) ||
                (bottom && extent.bottom >= page.height - tolerance) ||
                (left && extent.left <= tolerance) ||
                (right && extent.right >= page.width - tolerance)
            if (touches) ids += layer.id
        }
        return ids
    }

    /** Where the finished [page] differs from the original: the translated lines and their balloons. */
    fun changed(page: Page): List<Rect> {
        val bubbles = page.regions.filter { it.kind == RegionKind.BUBBLE }
        return page.text
            .filter { it.source.isNotBlank() && it.translation.isNotBlank() }
            .map { layer ->
                val bubble = bubbles.filter { it.box.contains(layer.box.centerX, layer.box.centerY) }
                    .minByOrNull { it.box.width * it.box.height }
                val extent: Box = (bubble?.box?.union(layer.box) ?: layer.box).inset(-MARGIN_PX).clampTo(page.width, page.height)
                Rect(extent.left.toInt(), extent.top.toInt(), extent.right.toInt() + 1, extent.bottom.toInt() + 1)
            }
            .filter { it.width() > 0 && it.height() > 0 }
    }

    /** A picture the caller can draw on. A very long strip is read in 16-bit colour to fit memory. */
    fun decodeEditable(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val heavy = bounds.outWidth.toLong() * bounds.outHeight * 4 > MAX_BYTES
        val options = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = if (heavy) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private const val MIN_SIDE = 32
    private const val MAX_BYTES = 160L * 1024L * 1024L
}
