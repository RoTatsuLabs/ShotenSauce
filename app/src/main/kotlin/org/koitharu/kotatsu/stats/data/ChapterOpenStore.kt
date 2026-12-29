package org.koitharu.kotatsu.stats.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * How often each chapter was opened again, per year. Kept in its own preferences file rather than the
 * database, so it needs no schema version that could clash with upstream's.
 */
@Singleton
class ChapterOpenStore @Inject constructor(
	@ApplicationContext context: Context,
) {

	private val prefs: SharedPreferences by lazy {
		context.getSharedPreferences("chapter_opens", Context.MODE_PRIVATE)
	}

	@Synchronized
	fun record(mangaId: Long, chapterId: Long, startedAt: Long, endedAt: Long) {
		val year = Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()).year
		val key = "$year:$mangaId:$chapterId"
		val previous = prefs.getString(key, null)?.let { parse(mangaId, chapterId, it) }
		val next = previous.afterVisit(mangaId, chapterId, startedAt, endedAt) ?: return
		prefs.edit { putString(key, "${next.count},${next.lastAt}") }
	}

	/** Chapters of [year] that were opened more than once, the most opened and then latest first. */
	@Synchronized
	fun reopened(year: Int): List<ChapterOpens> = prefs.all.mapNotNull { (key, value) ->
		val parts = key.split(':')
		if (parts.size != 3 || parts[0].toIntOrNull() != year) return@mapNotNull null
		val mangaId = parts[1].toLongOrNull() ?: return@mapNotNull null
		val chapterId = parts[2].toLongOrNull() ?: return@mapNotNull null
		(value as? String)?.let { parse(mangaId, chapterId, it) }?.takeIf { it.count >= 2 }
	}.sortedWith(compareByDescending<ChapterOpens> { it.count }.thenByDescending { it.lastAt })

	/** Carries the reopen counts over to the matching chapters of another source. */
	@Synchronized
	fun move(oldId: Long, newId: Long, chapterIds: Map<Long, Long>) = prefs.edit {
		for ((key, value) in entriesOf(oldId)) {
			val (year, _, chapter) = key.split(':')
			val newChapter = chapterIds[chapter.toLongOrNull()] ?: continue
			putString("$year:$newId:$newChapter", value)
			remove(key)
		}
	}

	@Synchronized
	fun entriesOf(mangaId: Long): Map<String, String> = prefs.all.mapNotNull { (key, value) ->
		if (key.split(':').getOrNull(1) != mangaId.toString()) return@mapNotNull null
		(value as? String)?.let { key to it }
	}.toMap()

	@Synchronized
	fun restore(mangaId: Long, entries: Map<String, String>) = prefs.edit {
		entriesOf(mangaId).keys.forEach(::remove)
		entries.forEach(::putString)
	}

	@Synchronized
	fun clear() = prefs.edit { clear() }

	private fun parse(mangaId: Long, chapterId: Long, value: String): ChapterOpens? {
		val count = value.substringBefore(',').toIntOrNull() ?: return null
		val lastAt = value.substringAfter(',').toLongOrNull() ?: return null
		return ChapterOpens(mangaId, chapterId, count, lastAt)
	}
}
