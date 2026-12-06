package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.TextRole
import org.koitharu.kotatsu.mtl.model.WritingMode
import org.koitharu.kotatsu.mtl.model.newId
import kotlin.math.min

/**
 * Text the page detector walked past.
 *
 * The comic detectors are trained on manga, and on colour pages (manhwa, manhua) they can find
 * little or nothing. The reader's own line finder is not tied to a page style, so the lines it
 * sees outside every detected box are grouped into blocks and added as boxes to read.
 */
object MissedText {

    /** Lines outside every box in [known], grouped into new boxes. */
    fun find(source: Bitmap, lines: List<Box>, known: List<Box>): List<Box> {
        val loose = lines.filter { line ->
            line.width >= MIN_SIDE && line.height >= MIN_SIDE &&
                known.none { box -> box.inflate(PAD).contains(line.centerX, line.centerY) }
        }
        if (loose.isEmpty()) return emptyList()
        val blocks = ArrayList(loose)
        var merged = true
        while (merged) {
            merged = false
            loop@ for (a in blocks.indices) {
                for (b in a + 1 until blocks.size) {
                    val reach = min(min(blocks[a].width, blocks[a].height), min(blocks[b].width, blocks[b].height)) * REACH
                    if (blocks[a].inflate(reach).intersects(blocks[b].inflate(reach))) {
                        blocks[a] = blocks[a].union(blocks[b])
                        blocks.removeAt(b)
                        merged = true
                        break@loop
                    }
                }
            }
        }
        val page = source.width.toFloat() * source.height
        return blocks
            .filter { it.width * it.height < page * MAX_SHARE }
            .map { it.inflate(PAD).clampTo(source.width, source.height) }
    }

    fun layer(source: Bitmap, box: Box) = TextLayer(
        id = newId("tx"),
        box = box,
        typography = TypographySampler.sample(source, box),
        role = TextRole.DIALOGUE,
        direction = if (box.height >= box.width * 1.15f) WritingMode.VERTICAL else WritingMode.HORIZONTAL,
    )

    /** Whether a read is worth translating: a stray mark or a single letter is art, not words. */
    fun isWords(text: String): Boolean {
        val letters = text.count { it.isLetterOrDigit() }
        if (letters >= 2) return true
        return text.any { it.isLetter() && it.code >= 0x2E80 }
    }

    private fun Box.inflate(amount: Float) = Box(left - amount, top - amount, right + amount, bottom + amount)

    private const val MIN_SIDE = 10f
    private const val PAD = 4f
    private const val REACH = 0.8f
    private const val MAX_SHARE = 0.5f
}
