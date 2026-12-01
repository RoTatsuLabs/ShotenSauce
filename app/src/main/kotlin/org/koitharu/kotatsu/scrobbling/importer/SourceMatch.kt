package org.koitharu.kotatsu.scrobbling.importer

import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.scrobbling.autotrack.TitleMatch
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import java.util.Locale

/** The other way round from [TitleMatch]: a tracker entry is looked for among what the sources returned. */
internal object SourceMatch {

	/** Titles of the entry's own name close enough to count as the same work. */
	private const val SAME = 0.95f
	private const val LEAD = 0.1f
	private const val RELATED_MIN = 0.5f

	/** The searches to run for an entry: its name, then a couple of the other names it is known by. */
	fun queries(entry: ScrobblerManga): List<String> {
		val names = TitleMatch.namesOf(entry)
		val seen = HashSet<String>()
		return names.filter { it.length >= 2 && seen.add(TitleMatch.normalize(it)) }.take(3)
	}

	/**
	 * The source title to add on its own. [results] come in the order of the user's sources, so when
	 * several sources have the same work the first one wins. Null when nothing is clear.
	 */
	fun pick(entry: ScrobblerManga, results: List<Manga>): Manga? {
		val scored = score(entry, results).filterNot { it.conflict }
		if (scored.isEmpty()) return null
		val same = scored.firstOrNull { it.score >= SAME }
		if (same != null) return same.manga
		val ordered = scored.sortedByDescending { it.score }
		val top = ordered.first()
		val next = ordered.getOrNull(1)?.score ?: 0f
		return top.manga.takeIf { top.score >= TitleMatch.ACCEPT && top.score - next >= LEAD }
	}

	/** Titles worth showing for a manual pick, best first. */
	fun related(entry: ScrobblerManga, results: List<Manga>, limit: Int): List<Manga> =
		score(entry, results)
			.filter { it.score >= RELATED_MIN }
			.sortedWith(compareBy<Scored> { it.conflict }.thenByDescending { it.score })
			.map { it.manga }
			.distinctBy { it.id }
			.take(limit)

	fun typeOf(entry: ScrobblerManga): ImportType {
		val kind = entry.kind?.lowercase(Locale.ROOT).orEmpty()
		val country = entry.country?.uppercase(Locale.ROOT)
		return when {
			"novel" in kind -> ImportType.NOVEL
			kind == "manhwa" || country == "KR" -> ImportType.MANHWA
			kind == "manhua" || country == "CN" || country == "TW" || country == "HK" -> ImportType.MANHUA
			else -> ImportType.MANGA
		}
	}

	private class Scored(val manga: Manga, val score: Float, val conflict: Boolean)

	private fun score(entry: ScrobblerManga, results: List<Manga>): List<Scored> {
		val names = TitleMatch.namesOf(entry)
		return results.map { manga ->
			Scored(manga, TitleMatch.bestScore(TitleMatch.namesOf(manga), names), TitleMatch.conflicts(manga, entry))
		}
	}
}
