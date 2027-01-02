package org.koitharu.kotatsu.details.data

/**
 * The names a tracker import keeps at the end of the typed description, under a heading of their own. The details screen
 * takes them out again and lists them with the other titles.
 */
object ImportedAltNames {

	/** Every language's `alt_names_heading`, as the app may have been in another one during the import. */
	private val HEADINGS = listOf("Alternative Names:", "Nama Alternatif:")

	data class Split(val description: CharSequence?, val names: List<String>)

	fun split(description: CharSequence?): Split {
		val text = description ?: return Split(null, emptyList())
		var start = -1
		var heading = ""
		for (candidate in HEADINGS) {
			val at = text.lastIndexOf(candidate)
			// Only a heading on a line of its own, never the words inside a sentence.
			val alone = at >= 0 && (at == 0 || text[at - 1] == '\n') && text.getOrElse(at + candidate.length) { '\n' } == '\n'
			if (alone && at > start) {
				start = at
				heading = candidate
			}
		}
		if (start < 0) return Split(text, emptyList())
		val names = text.substring(start + heading.length).lines().map { it.trim() }.filter { it.isNotEmpty() }
		if (names.isEmpty()) return Split(text, emptyList())
		var end = start
		while (end > 0 && text[end - 1].isWhitespace()) end--
		return Split(if (end == 0) null else text.subSequence(0, end), names)
	}

	/** The source's titles followed by the imported ones it does not already have. */
	fun merge(titles: Collection<String>, imported: List<String>): List<String> =
		(titles + imported).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
}
