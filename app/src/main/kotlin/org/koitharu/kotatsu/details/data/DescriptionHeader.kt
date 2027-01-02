package org.koitharu.kotatsu.details.data

/**
 * Some sources have no field for a rating or a type, so they write them as lines of their own
 * before (or after) the synopsis: "★★★✬☆ 7.4", "Manga". This takes those lines out.
 */
internal class DescriptionHeader(
	/** What is left of the description, or null when there was nothing else. */
	val text: CharSequence?,
	/** The number as the source wrote it, whatever it is out of. */
	val score: Float?,
	/** The type word in lower case, such as "manhwa". */
	val type: String?,
) {

	companion object {

		private val RATING = Regex("^([★✬⯨⯪☆✩✰]{5})\\s*(\\d{1,2}(?:[.,]\\d+)?)?(?:\\s*/\\s*(?:5|10))?$")
		private val TYPE = Regex(
			"^(?:(?:type|tipe)\\s*:\\s*)?(manga|manhwa|manhua|webtoon|comic|doujinshi|one[- ]?shot)$",
			RegexOption.IGNORE_CASE,
		)
		private const val HALF_STARS = "✬⯨⯪"

		fun parse(description: CharSequence?): DescriptionHeader {
			if (description == null) return DescriptionHeader(null, null, null)
			val lines = ArrayList<IntRange>()
			var start = 0
			for (i in 0..description.length) {
				if (i == description.length || description[i] == '\n') {
					lines += start until i
					start = i + 1
				}
			}
			var score: Float? = null
			var type: String? = null
			var found = false

			// True when the line can be dropped: blank, or a rating or type not seen yet
			fun take(line: IntRange): Boolean {
				val value = description.substring(line.first, line.last + 1).trim()
				if (value.isEmpty()) return true
				RATING.matchEntire(value)?.let {
					if (score != null) return false
					score = scoreOf(it)
					found = true
					return true
				}
				val word = TYPE.matchEntire(value)?.groupValues?.get(1) ?: return false
				if (type != null) return false
				type = word.lowercase()
				found = true
				return true
			}

			var first = 0
			while (first < lines.size && take(lines[first])) first++
			var last = lines.lastIndex
			while (last >= first && take(lines[last])) last--

			val text = when {
				!found -> description
				first > last -> null
				else -> description.subSequence(lines[first].first, lines[last].last + 1)
			}
			return DescriptionHeader(text, score?.takeIf { it > 0f }, type)
		}

		// A line of stars without a number counts what is drawn
		private fun scoreOf(match: MatchResult): Float {
			val (stars, number) = match.destructured
			return number.replace(',', '.').toFloatOrNull()
				?: (stars.count { it == '★' } + stars.count { it in HALF_STARS } * 0.5f)
		}
	}
}
