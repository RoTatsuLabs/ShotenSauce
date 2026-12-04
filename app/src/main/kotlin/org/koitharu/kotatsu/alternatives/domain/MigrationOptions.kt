package org.koitharu.kotatsu.alternatives.domain

import android.content.Intent
import org.koitharu.kotatsu.parsers.model.Manga

/** How sure a match is, from how alike the titles (and authors) are. */
enum class MatchConfidence { LOW, MEDIUM, HIGH }

/**
 * @param copy keep the old entry and add the new one next to it instead of replacing it.
 * @param progress carry read history, bookmarks, update tracking and tracker links.
 * @param preferences carry per-manga settings (reading mode, colour filter, cover and title overrides).
 * @param removeDownloads delete the downloaded chapters of the old entry afterwards. Cannot be undone.
 * @param deepSearch also search with cleaned-up and shortened titles, for sources that title things differently.
 * @param extraQuery appended to every search query.
 * @param prioritizeChapters pick the match with the most chapters; otherwise the closest title wins.
 * @param minConfidence automatic runs skip entries whose best match is less sure than this.
 */
data class MigrationOptions(
	val copy: Boolean = false,
	val progress: Boolean = true,
	val preferences: Boolean = true,
	val removeDownloads: Boolean = false,
	val deepSearch: Boolean = false,
	val extraQuery: String? = null,
	val prioritizeChapters: Boolean = true,
	val minConfidence: MatchConfidence = MatchConfidence.LOW,
) {

	fun putInto(intent: Intent): Intent = intent
		.putExtra(EXTRA_COPY, copy)
		.putExtra(EXTRA_PROGRESS, progress)
		.putExtra(EXTRA_PREFERENCES, preferences)
		.putExtra(EXTRA_REMOVE_DOWNLOADS, removeDownloads)
		.putExtra(EXTRA_DEEP, deepSearch)
		.putExtra(EXTRA_QUERY, extraQuery)
		.putExtra(EXTRA_PRIORITIZE_CHAPTERS, prioritizeChapters)
		.putExtra(EXTRA_MIN_CONFIDENCE, minConfidence.ordinal)

	companion object {

		private const val EXTRA_COPY = "opt_copy"
		private const val EXTRA_PROGRESS = "opt_progress"
		private const val EXTRA_PREFERENCES = "opt_preferences"
		private const val EXTRA_REMOVE_DOWNLOADS = "opt_remove_downloads"
		private const val EXTRA_DEEP = "opt_deep"
		private const val EXTRA_QUERY = "opt_query"
		private const val EXTRA_PRIORITIZE_CHAPTERS = "opt_prioritize_chapters"
		private const val EXTRA_MIN_CONFIDENCE = "opt_min_confidence"

		fun from(intent: Intent): MigrationOptions {
			val defaults = MigrationOptions()
			return MigrationOptions(
				copy = intent.getBooleanExtra(EXTRA_COPY, defaults.copy),
				progress = intent.getBooleanExtra(EXTRA_PROGRESS, defaults.progress),
				preferences = intent.getBooleanExtra(EXTRA_PREFERENCES, defaults.preferences),
				removeDownloads = intent.getBooleanExtra(EXTRA_REMOVE_DOWNLOADS, defaults.removeDownloads),
				deepSearch = intent.getBooleanExtra(EXTRA_DEEP, defaults.deepSearch),
				extraQuery = intent.getStringExtra(EXTRA_QUERY),
				prioritizeChapters = intent.getBooleanExtra(EXTRA_PRIORITIZE_CHAPTERS, defaults.prioritizeChapters),
				minConfidence = MatchConfidence.entries.getOrElse(
					intent.getIntExtra(EXTRA_MIN_CONFIDENCE, 0),
				) { MatchConfidence.LOW },
			)
		}
	}
}

private const val HIGH_SCORE = 0.92f
private const val MEDIUM_SCORE = 0.75f
private const val AUTHOR_BONUS = 0.05f

/** 1 when equal, 0 when nothing is shared. Normalized Levenshtein distance. */
internal fun similarity(a: String, b: String): Float {
	if (a == b) return 1f
	if (a.isEmpty() || b.isEmpty()) return 0f
	var prev = IntArray(b.length + 1) { it }
	var cur = IntArray(b.length + 1)
	for (i in 1..a.length) {
		cur[0] = i
		for (j in 1..b.length) {
			val cost = if (a[i - 1] == b[j - 1]) 0 else 1
			cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
		}
		val swap = prev
		prev = cur
		cur = swap
	}
	return 1f - prev[b.length].toFloat() / maxOf(a.length, b.length)
}

/** Closest title pair (titles and alternative titles of both), nudged up when an author is shared. */
fun matchScore(seed: Manga, candidate: Manga): Float {
	var best = 0f
	val candidateTitles = candidate.normalizedTitles()
	for (a in seed.normalizedTitles()) {
		for (b in candidateTitles) {
			best = maxOf(best, similarity(a, b))
		}
	}
	val sharesAuthor = seed.authors.isNotEmpty() && seed.authors.any { author ->
		candidate.authors.any { it.equals(author, ignoreCase = true) }
	}
	return if (sharesAuthor) minOf(1f, best + AUTHOR_BONUS) else best
}

fun confidenceOf(score: Float): MatchConfidence = when {
	score >= HIGH_SCORE -> MatchConfidence.HIGH
	score >= MEDIUM_SCORE -> MatchConfidence.MEDIUM
	else -> MatchConfidence.LOW
}
