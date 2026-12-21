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

    /** A recovered box together with the lines it was built from. */
    class Block(val box: Box, val lines: List<Box>)

    /** Lines outside every box in [known], grouped into new boxes. */
    fun find(source: Bitmap, lines: List<Box>, known: List<Box>): List<Box> =
        findBlocks(source, lines, known).map { it.box }

    /** Like [find], but each box keeps the line boxes it grew from. */
    fun findBlocks(source: Bitmap, lines: List<Box>, known: List<Box>): List<Block> {
        val loose = lines.filter { line ->
            line.width >= MIN_SIDE && line.height >= MIN_SIDE &&
                known.none { box -> box.inflate(PAD).contains(line.centerX, line.centerY) }
        }
        PipelineLog.line(
            "missed text: ${lines.size} line(s) on the page, ${loose.size} outside every detected box",
        )
        if (loose.isEmpty()) return emptyList()
        val boxes = ArrayList(loose)
        val members = ArrayList<MutableList<Box>>(loose.map { mutableListOf(it) })
        var merged = true
        while (merged) {
            merged = false
            loop@ for (a in boxes.indices) {
                for (b in a + 1 until boxes.size) {
                    val reach = min(min(boxes[a].width, boxes[a].height), min(boxes[b].width, boxes[b].height)) * REACH
                    if (boxes[a].inflate(reach).intersects(boxes[b].inflate(reach))) {
                        boxes[a] = boxes[a].union(boxes[b])
                        members[a].addAll(members[b])
                        boxes.removeAt(b)
                        members.removeAt(b)
                        merged = true
                        break@loop
                    }
                }
            }
        }
        val page = source.width.toFloat() * source.height
        val kept = ArrayList<Block>(boxes.size)
        for (index in boxes.indices) {
            if (boxes[index].width * boxes[index].height >= page * MAX_SHARE) {
                PipelineLog.line("missed text: dropped a block covering half the page or more")
                continue
            }
            kept += Block(boxes[index].inflate(PAD).clampTo(source.width, source.height), members[index])
        }
        return kept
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
        val letters = text.filter { it.isLetterOrDigit() }
        if (letters.length >= 2) return !looksLikeStrokes(text, letters)
        return text.any { it.isLetter() && it.code >= 0x2E80 }
    }

    /**
     * An exclamation mark that the reader took for letters comes back as "11", "1I" or "l!". Plain
     * words made of the same strokes ("Il" in French) have no digit, bar or mark, and stay words.
     */
    private fun looksLikeStrokes(text: String, letters: String): Boolean {
        if (!letters.all { it in STROKES }) return false
        return letters.toSet().size == 1 || text.any { it == '1' || it == '|' || it == '!' }
    }

    private const val STROKES = "Il1|"

    private fun Box.inflate(amount: Float) = Box(left - amount, top - amount, right + amount, bottom + amount)

    private const val MIN_SIDE = 10f
    private const val PAD = 4f
    private const val REACH = 0.8f
    private const val MAX_SHARE = 0.5f
}
