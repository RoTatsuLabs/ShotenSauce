package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import org.koitharu.kotatsu.mtl.model.Box

/** One text box read: the line, how long the read took, and whether it failed. */
data class OcrResult(val text: String, val millis: Long, val failed: Boolean = false)

/**
 * One selectable OCR model.
 *
 * Both readers answer the same question — what does this box say — so the
 * pipeline does not care which is installed. A character-spotting reader wants
 * one box at a time and is fast; a sequence reader wants a crop and decodes a
 * token stream, so it batches.
 */
interface PageOcr {

    /** Shown in the run bar and in Settings. */
    val name: String

    /**
     * Reads [boxes] in the order given. [onProgress] receives the share of
     * boxes read so far and must never go backwards.
     */
    suspend fun recognizePage(
        source: Bitmap,
        boxes: List<Box>,
        onProgress: (Float) -> Unit = {},
    ): List<OcrResult>

    /**
     * The text lines this reader can see anywhere on the page, in page pixels. Used to recover
     * text the detector missed; a reader without a line finder returns none.
     */
    fun findLines(source: Bitmap): List<Box> = emptyList()

    /**
     * A second look for light lettering on a dark ground (white text in a red balloon), which a
     * line finder trained on dark-on-light print often walks past. Searches inside [areas], or the
     * whole page when [areas] is null.
     */
    fun findLinesInverted(source: Bitmap, areas: List<Box>?): List<Box> = emptyList()

    fun close()
}
