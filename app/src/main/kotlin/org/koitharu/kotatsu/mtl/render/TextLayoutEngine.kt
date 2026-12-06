package org.koitharu.kotatsu.mtl.render

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.FontCatalog
import org.koitharu.kotatsu.mtl.model.FontLibrary
import org.koitharu.kotatsu.mtl.model.Fonts
import org.koitharu.kotatsu.mtl.model.Typography
import org.koitharu.kotatsu.mtl.model.WritingMode
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads a face from the font library or the user's own files, and falls back to
 * the system face for a font that has not been downloaded yet — the download
 * bumps [FontLibrary.revision], and the canvas redraws when it lands.
 */
object FontProvider {

    private val cache = ConcurrentHashMap<String, Typeface>()
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** What the canvas watches to redraw after a face arrives. */
    val revision = FontLibrary.revision

    fun typeface(context: Context, family: String): Typeface {
        cache[family]?.let { return it }
        // A missing face must not be cached as the default: it would stay the
        // default for the rest of the process, after the download came in.
        val loaded = load(context, family) ?: return Typeface.DEFAULT
        cache[family] = loaded
        return loaded
    }

    private fun load(context: Context, family: String): Typeface? = runCatching {
        when {
            FontCatalog.isLocal(family) -> {
                // A font the user imported; the catalog owns its path. Older
                // entries stored a bare file name inside the app's private folder.
                val stored = FontCatalog.fileFor(family) ?: return@runCatching null
                val file = File(stored).let { if (it.isAbsolute) it else File(context.filesDir, "fonts/$stored") }
                Typeface.createFromFile(file)
            }

            FontLibrary.isLibrary(family) ->
                FontLibrary.fileFor(family)?.let { Typeface.createFromFile(it) }

            family == Fonts.SYSTEM -> null

            else -> null
        }
    }.getOrNull()

    fun primary(context: Context, stack: List<String>): Typeface =
        typeface(context, stack.firstOrNull() ?: Fonts.CCWILDWORDS)

    /** Drops what was resolved for [family], after its file appears or is deleted. */
    fun forget(family: String) {
        cache.remove(family)
        choiceCache.clear()
    }

    /** A face resolved for a layer, and the download generation it was chosen at. */
    private val choiceCache = ConcurrentHashMap<String, Typeface>()
    @Volatile
    private var choicesAt = -1

    /**
     * The typeface a layer should actually be drawn with: the layer's own font
     * first, then the font stack, choosing the first face that covers the text.
     * Without this the Font control would be a no-op and CJK targets would draw
     * missing-glyph boxes.
     *
     * The choice is remembered per text and candidate list, but a face that
     * finished downloading invalidates all of it: the first pass through here
     * ran while the file was missing and would otherwise keep drawing the
     * system face until the app restarted.
     */
    fun forLayer(context: Context, family: String, stack: List<String>, text: String): Typeface {
        val revision = FontLibrary.revision.value
        if (revision != choicesAt) {
            choicesAt = revision
            choiceCache.clear()
        }
        val candidates = (listOf(family) + stack).distinct()
        val key = candidates.joinToString("|") + "#" + text.hashCode()
        choiceCache[key]?.let { return it }
        val chosen = candidates
            .map { it to typeface(context, it) }
            .maxByOrNull { (_, face) -> coverage(face, text) }
            ?.second
            ?: Typeface.DEFAULT
        if (choiceCache.size > 512) choiceCache.clear()
        choiceCache[key] = chosen
        return chosen
    }

    /** Number of characters in [text] the face can draw. */
    private fun coverage(face: Typeface, text: String): Int = synchronized(glyphPaint) {
        glyphPaint.typeface = face
        var covered = 0
        for (char in text) {
            if (char.isWhitespace()) continue
            if (glyphPaint.hasGlyph(char.toString())) covered++
        }
        covered
    }
}

data class TextLayout(
    val fontSize: Float,
    val lines: List<String>,
    val maxLineWidth: Float,
    val totalHeight: Float,
    val lineHeight: Float,
    val overflow: Boolean,
    val vertical: Boolean,
    val columns: List<String> = emptyList(),
)

/**
 * Fits translated text into a frame. The desktop app binary-searches the font
 * size against measured glyph advances and breaks lines with ICU; this port
 * does the same search with Paint metrics and CJK-aware character wrapping.
 */
object TextLayoutEngine {

    private const val MIN_FONT_SIZE = 9f
    private const val MAX_FONT_SIZE = 300f
    private const val FITTING_ITERATIONS = 18

    fun isCjk(text: String): Boolean = text.any { char ->
        char.code in 0x3040..0x30FF || char.code in 0x4E00..0x9FFF ||
            char.code in 0x3400..0x4DBF || char.code in 0xAC00..0xD7AF ||
            char.code in 0xF900..0xFAFF || char.code in 0x3000..0x303F
    }

    fun vertical(typography: Typography, text: String, box: Box): Boolean = when (typography.writingMode) {
        WritingMode.VERTICAL -> true
        WritingMode.HORIZONTAL -> false
        WritingMode.AUTO -> isCjk(text) && box.height > box.width * 1.15f
    }

    /**
     * Chooses the largest size that fits [text] into [frame]. When even the
     * minimum does not fit the result is flagged rather than shrunk further,
     * matching koharu's readability floor of [MIN_FONT_SIZE]. The global
     * minimum font size is not applied here: it is a one-time action, so a
     * box's own size is the only thing above the engine floor.
     */
    fun layout(
        text: String,
        frame: Box,
        typography: Typography,
        paint: Paint,
        vertical: Boolean,
    ): TextLayout {
        val availableWidth = frame.width.coerceAtLeast(1f)
        val availableHeight = frame.height.coerceAtLeast(1f)
        val floor = MIN_FONT_SIZE
        val maxSize = if (typography.autoFit) {
            (if (vertical) availableHeight else availableWidth).coerceIn(floor, MAX_FONT_SIZE)
        } else {
            typography.size.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
        }
        val minSize = if (typography.autoFit) floor else typography.size

        var low = minSize
        var high = maxSize
        var best = if (vertical) {
            layoutVertical(text, minSize, paint, availableHeight, availableWidth, typography)
        } else {
            layoutHorizontal(text, minSize, paint, availableWidth, availableHeight, typography, allowCharBreak = false)
        }

        if (typography.autoFit) {
            repeat(FITTING_ITERATIONS) {
                if (high - low > 0.01f) {
                    val mid = (low + high) / 2f
                    val candidate = if (vertical) {
                        layoutVertical(text, mid, paint, availableHeight, availableWidth, typography)
                    } else {
                        layoutHorizontal(text, mid, paint, availableWidth, availableHeight, typography, allowCharBreak = false)
                    }
                    if (!candidate.overflow) {
                        best = candidate
                        low = mid
                    } else {
                        high = mid
                    }
                }
            }
        }

        // Words that do not fit even at the readable floor are broken by
        // character as a last resort, so a long word cannot vanish.
        if (best.overflow && !vertical) {
            val fallback = layoutHorizontal(
                text,
                best.fontSize,
                paint,
                availableWidth,
                availableHeight,
                typography,
                allowCharBreak = true,
            )
            if (fallback.overflow.not() || fallback.totalHeight < best.totalHeight) best = fallback
        }
        return best
    }

    private fun layoutHorizontal(
        text: String,
        size: Float,
        paint: Paint,
        maxWidth: Float,
        maxHeight: Float,
        typography: Typography,
        allowCharBreak: Boolean,
    ): TextLayout {
        paint.textSize = size
        val lineHeight = size * typography.lineHeight
        val paragraphs = text.split('\n')
        val lines = ArrayList<String>()
        var brokeWord = false
        for (paragraph in paragraphs) {
            var current = StringBuilder()
            var currentWidth = 0f
            for (token in tokenize(paragraph)) {
                val tokenWidth = paint.measureText(token)
                if (current.isNotEmpty() && currentWidth + tokenWidth > maxWidth) {
                    lines += current.toString().trimEnd()
                    current = StringBuilder()
                    currentWidth = 0f
                }
                if (tokenWidth > maxWidth && current.isEmpty()) {
                    if (!allowCharBreak) {
                        // A whole word wider than the line: keep it intact and
                        // let the fit test reject this size, so the search does
                        // not choose a size that shreds words into letters.
                        brokeWord = true
                        lines += token.trim()
                        continue
                    }
                    // The word has to be cut. A line that ends inside it takes
                    // a hyphen, and the hyphen's width is reserved while the
                    // line fills so the mark fits inside the frame. The last
                    // segment is added after this loop without one.
                    val hyphen = paint.measureText("-")
                    val limit = maxWidth - hyphen
                    for (char in token) {
                        val charWidth = paint.measureText(char.toString())
                        if (currentWidth + charWidth > limit && current.isNotEmpty()) {
                            lines += current.toString() + "-"
                            current = StringBuilder()
                            currentWidth = 0f
                        }
                        current.append(char)
                        currentWidth += charWidth
                    }
                    continue
                }
                current.append(token)
                currentWidth += tokenWidth
            }
            if (current.isNotEmpty()) lines += current.toString().trimEnd()
        }
        if (lines.isEmpty()) lines += ""
        // A space left at a break, or a trailing space at the end of the
        // paragraph, used to become a line of nothing: a blank row between
        // sentences. Trim first, then drop the empties.
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
        val trimmed = if (cleaned.isEmpty()) listOf("") else cleaned
        var widestTrimmed = 0f
        for (line in trimmed) widestTrimmed = maxOf(widestTrimmed, paint.measureText(line))
        val totalHeight = trimmed.size * lineHeight
        return TextLayout(
            fontSize = size,
            lines = trimmed,
            maxLineWidth = widestTrimmed,
            totalHeight = totalHeight,
            lineHeight = lineHeight,
            overflow = brokeWord || widestTrimmed > maxWidth + 0.5f || totalHeight > maxHeight + 0.5f,
            vertical = false,
        )
    }

    private fun layoutVertical(
        text: String,
        size: Float,
        paint: Paint,
        maxHeight: Float,
        maxWidth: Float,
        typography: Typography,
    ): TextLayout {
        paint.textSize = size
        val step = size * 1.02f
        val columnHeight = (maxHeight / step).toInt().coerceAtLeast(1)
        val characters = text.replace("\n", "").toList()
        val columns = ArrayList<String>()
        var index = 0
        while (index < characters.size) {
            val end = minOf(index + columnHeight, characters.size)
            columns += characters.subList(index, end).joinToString("")
            index = end
        }
        if (columns.isEmpty()) columns += ""
        val columnWidth = size * 1.12f
        val totalWidth = columns.size * columnWidth
        return TextLayout(
            fontSize = size,
            lines = columns,
            maxLineWidth = totalWidth,
            totalHeight = minOf(characters.size, columnHeight) * step,
            lineHeight = columnWidth,
            overflow = totalWidth > maxWidth + 0.5f || characters.size > columnHeight * columns.size,
            vertical = true,
            columns = columns,
        )
    }

    /** Splits Latin text on spaces, CJK text on every character. */
    private fun tokenize(text: String): List<String> {
        val tokens = ArrayList<String>()
        var buffer = StringBuilder()
        for (char in text) {
            if (char == ' ') {
                if (buffer.isNotEmpty()) {
                    tokens += buffer.toString()
                    buffer = StringBuilder()
                }
                tokens += " "
            } else if (isCjkChar(char)) {
                if (buffer.isNotEmpty()) {
                    tokens += buffer.toString()
                    buffer = StringBuilder()
                }
                tokens += char.toString()
            } else {
                buffer.append(char)
            }
        }
        if (buffer.isNotEmpty()) tokens += buffer.toString()
        return tokens
    }

    private fun isCjkChar(char: Char): Boolean =
        char.code in 0x3040..0x30FF || char.code in 0x4E00..0x9FFF ||
            char.code in 0x3400..0x4DBF || char.code in 0xAC00..0xD7AF ||
            char.code in 0x3000..0x303F
}
