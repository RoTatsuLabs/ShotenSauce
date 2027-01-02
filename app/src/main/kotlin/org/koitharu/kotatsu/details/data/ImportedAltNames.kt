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

	/**
	 * [titles] followed by the [imported] names that add something: a name is the same as another when only its case,
	 * spacing or punctuation differ. Imported names matching one of the [shown] titles are left out too.
	 */
	fun merge(titles: Collection<String>, imported: Collection<String>, shown: Collection<String> = emptyList()): List<String> {
		val own = titles.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy(::key)
		return own + added(imported, own + shown)
	}

	/** The [imported] names that are in none of [known], each once. */
	fun added(imported: Collection<String>, known: Collection<String>): List<String> {
		val taken = known.mapTo(HashSet(), ::key)
		return imported.map { it.trim() }.filter { it.isNotEmpty() && taken.add(key(it)) }
	}

	/** The text to store for a typed [description] and the [names] kept under [heading]. */
	fun join(description: String, names: List<String>, heading: String): String {
		if (names.isEmpty()) return description
		val block = heading + "\n" + names.joinToString("\n")
		return if (description.isBlank()) block else description.trimEnd() + "\n\n" + block
	}

	private fun key(name: String): String =
		name.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { name.trim() }
}
