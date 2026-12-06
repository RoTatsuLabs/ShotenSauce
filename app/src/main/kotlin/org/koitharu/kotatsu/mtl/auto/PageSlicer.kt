package org.koitharu.kotatsu.mtl.auto

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import java.io.File
import kotlin.math.abs

/**
 * Very tall pages (a webtoon strip) are cut into screens before the models see
 * them: detection and reading work on a bounded picture, and a long strip
 * shrunk into one loses the small print. Cuts go through the plainest rows
 * near the target height, where they are least likely to slice a line of text.
 */
internal object PageSlicer {

    /** A page taller than this many widths is cut. */
    private const val TALL = 3.0f

    /** The height of one piece, in widths. */
    private const val PIECE = 1.8f

    /** Writes the pieces of [source] as `<name>_00.jpg`, `<name>_01.jpg`... into [out]. */
    fun split(source: File, out: File, name: String): List<File> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0 || height <= width * TALL) {
            return listOf(source.copyTo(File(out, "${name}_00.jpg"), overwrite = true))
        }
        val full = BitmapFactory.decodeFile(source.absolutePath)
            ?: return listOf(source.copyTo(File(out, "${name}_00.jpg"), overwrite = true))
        try {
            val cuts = cutRows(full)
            val pieces = ArrayList<File>(cuts.size - 1)
            for (i in 0 until cuts.size - 1) {
                val rect = Rect(0, cuts[i], full.width, cuts[i + 1])
                val piece = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
                Canvas(piece).drawBitmap(full, rect, Rect(0, 0, rect.width(), rect.height()), null)
                val file = File(out, "%s_%02d.jpg".format(name, i))
                file.outputStream().use { piece.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                piece.recycle()
                pieces += file
            }
            return pieces
        } finally {
            full.recycle()
        }
    }

    private fun cutRows(bitmap: Bitmap): List<Int> {
        val width = bitmap.width
        val height = bitmap.height
        val target = (width * PIECE).toInt().coerceAtLeast(400)
        val window = target / 4
        val cuts = arrayListOf(0)
        var position = 0
        val row = IntArray(width)
        while (height - position > target + window) {
            val from = position + target - window
            val to = position + target + window
            var best = position + target
            var bestScore = Double.MAX_VALUE
            var y = from
            while (y < to) {
                val score = rowBusyness(bitmap, y, row)
                if (score < bestScore) {
                    bestScore = score
                    best = y
                }
                y += 4
            }
            cuts += best
            position = best
        }
        cuts += height
        return cuts
    }

    /** How much a row varies across its width: a flat row scores near zero. */
    private fun rowBusyness(bitmap: Bitmap, y: Int, row: IntArray): Double {
        bitmap.getPixels(row, 0, row.size, 0, y, row.size, 1)
        var change = 0L
        var previous = luma(row[0])
        var x = 4
        while (x < row.size) {
            val value = luma(row[x])
            change += abs(value - previous)
            previous = value
            x += 4
        }
        return change.toDouble()
    }

    private fun luma(pixel: Int): Int {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return (r * 3 + g * 6 + b) / 10
    }
}
