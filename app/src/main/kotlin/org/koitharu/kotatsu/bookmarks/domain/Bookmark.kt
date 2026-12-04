package org.koitharu.kotatsu.bookmarks.domain

import android.graphics.RectF
import org.koitharu.kotatsu.core.util.MimeTypes
import org.koitharu.kotatsu.core.util.ext.isImage
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaPage
import java.time.Instant
import java.util.Base64
import java.util.Locale

data class Bookmark(
	val manga: Manga,
	val pageId: Long,
	val chapterId: Long,
	val page: Int,
	val scroll: Int,
	val imageUrl: String,
	val createdAt: Instant,
	val percent: Float,
	val color: Int? = null,
) : ListModel {

	override fun areItemsTheSame(other: ListModel): Boolean {
		// page_id is the row's own key: several highlights can sit on one page
		return other is Bookmark &&
			manga.id == other.manga.id &&
			pageId == other.pageId
	}

	fun toMangaPage() = MangaPage(
		id = pageId,
		url = imageUrl,
		preview = imageUrl.takeIf {
			MimeTypes.getMimeTypeFromUrl(it)?.isImage == true
		},
		source = manga.source,
	)
}

data class EpubHighlight(
	val start: Int,
	val end: Int,
	val text: String,
	/** What the reader wrote about it, empty when nothing. */
	val note: String = "",
	/** A saved place in the chapter: listed and jumped to like a highlight, but never coloured in the text. */
	val isPosition: Boolean = false,
)

val Bookmark.epubHighlight: EpubHighlight?
	get() = decodeEpubHighlight(page, imageUrl)

internal fun decodeEpubHighlight(start: Int, url: String): EpubHighlight? {
	val isPosition = url.startsWith(EPUB_POSITION_PREFIX)
	if (!isPosition && !url.startsWith(EPUB_HIGHLIGHT_PREFIX)) return null
	val payload = url.removePrefix(if (isPosition) EPUB_POSITION_PREFIX else EPUB_HIGHLIGHT_PREFIX)
	// end:text[:note] — the base64 alphabet has no ':', and highlights saved before notes have no third part
	val parts = payload.split(':')
	if (parts.size < 2) return null
	val end = parts[0].toIntOrNull() ?: return null
	val decoder = Base64.getUrlDecoder()
	val text = runCatching { String(decoder.decode(parts[1]), Charsets.UTF_8) }.getOrNull() ?: return null
	val note = parts.getOrNull(2)?.takeIf { it.isNotEmpty() }
		?.let { runCatching { String(decoder.decode(it), Charsets.UTF_8) }.getOrNull() }
		.orEmpty()
	return EpubHighlight(start, end, text, note, isPosition).takeIf { it.start in 0 until it.end }
}

fun epubHighlightUrl(end: Int, text: String, note: String = "", isPosition: Boolean = false): String {
	val encoder = Base64.getUrlEncoder().withoutPadding()
	val encoded = encoder.encodeToString(text.toByteArray(Charsets.UTF_8))
	val prefix = if (isPosition) EPUB_POSITION_PREFIX else EPUB_HIGHLIGHT_PREFIX
	val tail = if (note.isEmpty()) "" else ":" + encoder.encodeToString(note.toByteArray(Charsets.UTF_8))
	return "$prefix$end:$encoded$tail"
}

private const val EPUB_HIGHLIGHT_PREFIX = "epub-highlight:"
private const val EPUB_POSITION_PREFIX = "epub-position:"

/** Text marked on a page of a PDF; the page index is the bookmark's `page`, [bounds] are in page points. */
data class PdfHighlight(
	val bounds: List<RectF>,
	val text: String,
)

val Bookmark.pdfHighlight: PdfHighlight?
	get() = decodePdfHighlight(imageUrl)

/** The marked text of an EPUB or PDF highlight, null for a page bookmark. */
val Bookmark.highlightText: String?
	get() = epubHighlight?.text ?: pdfHighlight?.text

internal fun decodePdfHighlight(url: String): PdfHighlight? {
	if (!url.startsWith(PDF_HIGHLIGHT_PREFIX)) return null
	val parts = url.removePrefix(PDF_HIGHLIGHT_PREFIX).split(':')
	if (parts.size != 2) return null
	val bounds = parts[0].split(';').mapNotNull { rect ->
		val v = rect.split(',').mapNotNull(String::toFloatOrNull)
		if (v.size == 4) RectF(v[0], v[1], v[2], v[3]) else null
	}
	val text = runCatching {
		String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
	}.getOrNull() ?: return null
	return PdfHighlight(bounds, text)
}

fun pdfHighlightUrl(highlight: PdfHighlight): String {
	val bounds = highlight.bounds.joinToString(";") { r -> listOf(r.left, r.top, r.right, r.bottom).joinToString(",") { "%.1f".format(Locale.ROOT, it) } }
	val text = Base64.getUrlEncoder().withoutPadding().encodeToString(highlight.text.toByteArray(Charsets.UTF_8))
	return "$PDF_HIGHLIGHT_PREFIX$bounds:$text"
}

const val PDF_HIGHLIGHT_PREFIX = "pdf-highlight:"
