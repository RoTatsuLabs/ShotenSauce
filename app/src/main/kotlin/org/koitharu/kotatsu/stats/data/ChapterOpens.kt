package org.koitharu.kotatsu.stats.data

/** How many separate visits one chapter got in one year, and when the last one ended. */
data class ChapterOpens(
	val mangaId: Long,
	val chapterId: Long,
	val count: Int,
	val lastAt: Long,
)

/** A visit shorter than this is flicking past, not reading. */
private const val MIN_VISIT_MILLIS = 15_000L

/** Coming back sooner than this is the same visit: a pause, a rotation, a glance at another app. */
private const val SAME_VISIT_MILLIS = 30 * 60_000L

/**
 * The record of a chapter after a visit from [startedAt] to [endedAt], or `null` when the visit was
 * too short to count. [previous] is what was known before it.
 */
fun ChapterOpens?.afterVisit(mangaId: Long, chapterId: Long, startedAt: Long, endedAt: Long): ChapterOpens? {
	if (endedAt - startedAt < MIN_VISIT_MILLIS) return null
	val count = when {
		this == null -> 1
		startedAt - lastAt < SAME_VISIT_MILLIS -> count
		else -> count + 1
	}
	return ChapterOpens(mangaId, chapterId, count, endedAt)
}
