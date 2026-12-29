package org.koitharu.kotatsu.wrapped.data

import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.stats.data.ChapterOpenStore
import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.wrapped.domain.WrappedCalculator
import org.koitharu.kotatsu.wrapped.domain.WrappedData
import org.koitharu.kotatsu.wrapped.domain.WrappedSession
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** The recap plus the titles behind its top list, so the screen can show their covers. */
class WrappedReport(
	val data: WrappedData,
	val manga: Map<Long, Manga>,
)

class WrappedRepository @Inject constructor(
	private val db: MangaDatabase,
	private val chapterOpens: ChapterOpenStore,
) {

	/**
	 * The year the recap covers: this year while it has any reading in it, otherwise the latest
	 * year there is. `null` when nothing was ever read, so the entry point can stay hidden.
	 */
	suspend fun getAvailableYear(zone: ZoneId = ZoneId.systemDefault()): Int? {
		val latest = db.getStatsDao().getLatestSessionStart() ?: return null
		return Instant.ofEpochMilli(latest).atZone(zone).year
	}

	suspend fun load(zone: ZoneId = ZoneId.systemDefault()): WrappedReport? {
		val dao = db.getStatsDao()
		// The recap only changes when a session is added, so opening it again costs nothing
		val latest = dao.getLatestSessionStart()
		cached?.let { if (it.latest == latest && it.zone == zone) return it.report }
		val report = compute(zone)
		cached = Cached(latest, zone, report)
		return report
	}

	private suspend fun compute(zone: ZoneId): WrappedReport? {
		val dao = db.getStatsDao()
		val rows = dao.getSessions(0L, emptySet())
		if (rows.isEmpty()) return null
		val sessions = rows.map { WrappedSession(it.mangaId, it.startedAt, it.duration, it.pages, it.chapters) }
		val year = Instant.ofEpochMilli(sessions.maxOf { it.startedAt }).atZone(zone).year
		// SQLite caps the number of variables in one statement, so a large library is read in slices
		val titles = HashMap<Long, Manga>()
		val tags = HashMap<Long, List<String>>()
		for (chunk in sessions.mapTo(LinkedHashSet()) { it.mangaId }.chunked(ID_CHUNK)) {
			for (entry in dao.findWithTags(chunk)) {
				tags[entry.manga.id] = entry.tags.map { it.title }
				titles[entry.manga.id] = entry.toManga()
			}
		}
		val calculated = WrappedCalculator.calculate(
			year = year,
			allSessions = sessions,
			tagsOf = { tags[it].orEmpty() },
			zone = zone,
			today = LocalDate.now(zone),
			isNovel = { titles[it]?.source?.isNovelSource == true },
		)
		if (calculated.isEmpty) return null
		val data = withFavoriteChapter(calculated, titles.keys)
		val wanted = (
			data.topTitles.map { it.mangaId } + data.collage +
				listOf(
					data.rewindTitle, data.firstTitle, data.longestSessionTitle,
					data.bingeTitle, data.favoriteTitle,
				)
			).filter { it != 0L }.distinct()
		val shown = wanted.mapNotNull { id -> titles[id]?.let { id to it } }.toMap()
		return WrappedReport(data, shown)
	}

	/** The most reopened chapter whose name is still known, for a title read this year. */
	private suspend fun withFavoriteChapter(data: WrappedData, read: Set<Long>): WrappedData {
		for (opens in chapterOpens.reopened(data.year)) {
			if (opens.mangaId !in read) continue
			val chapter = db.getChaptersDao().findAll(opens.mangaId)
				.firstOrNull { it.chapterId == opens.chapterId } ?: continue
			return data.copy(
				favoriteTitle = opens.mangaId,
				favoriteChapterNumber = chapter.number,
				favoriteChapterName = chapter.title,
				favoriteOpens = opens.count,
			)
		}
		return data
	}

	/** For changes that move sessions between titles without adding one, such as a migration. */
	fun invalidate() {
		cached = null
	}

	private class Cached(val latest: Long?, val zone: ZoneId, val report: WrappedReport?)

	private companion object {
		const val ID_CHUNK = 500

		/** Kept for the life of the process; a new session changes the key and so drops it. */
		@Volatile
		var cached: Cached? = null
	}
}
