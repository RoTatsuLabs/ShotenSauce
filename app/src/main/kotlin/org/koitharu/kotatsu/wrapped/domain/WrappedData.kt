package org.koitharu.kotatsu.wrapped.domain

import java.time.DayOfWeek

/** One reading session, stripped of everything the recap does not need. */
data class WrappedSession(
	val mangaId: Long,
	val startedAt: Long,
	val duration: Long,
	val pages: Int,
	val chapters: Int,
)

/** The reader type shown on the second to last card. Picked by [WrappedCalculator.pickPersona]. */
enum class WrappedPersona {
	BOOKWORM,
	NIGHT_OWL,
	EARLY_BIRD,
	MARATHONER,
	DEVOTEE,
	WEEKEND,
	EXPLORER,
	STEADY,
}

data class WrappedTitle(
	val mangaId: Long,
	val duration: Long,
	val chapters: Int,
	val pages: Int,
)

data class WrappedGenre(
	val name: String,
	val duration: Long,
	/** Share of all tagged reading time, `0f..1f`. A title with several tags splits its time between them. */
	val share: Float,
)

/** Everything the Wrapped slides show, computed once so no two cards can disagree. */
data class WrappedData(
	val year: Int,
	val totalDuration: Long,
	val chapters: Int,
	val pages: Int,
	val sessionCount: Int,
	val titlesRead: Int,
	/** Titles whose very first session falls inside [year]. */
	val newTitles: Int,
	val activeDays: Int,
	/** Days of [year] that have passed, so a half-finished year is not measured against 365. */
	val daysElapsed: Int,
	val longestStreak: Int,
	val longestSession: Long,
	/** Twelve entries, January first. */
	val monthlyDuration: List<Long>,
	val busiestMonth: Int,
	val topTitles: List<WrappedTitle>,
	val topGenres: List<WrappedGenre>,
	val newGenres: List<String>,
	/** `[month][day]`, each `0..4`: how much was read that day. */
	val dayLevels: List<List<Int>>,
	val busiestDay: DayOfWeek,
	val peakHour: Int,
	/** Twenty-four entries, midnight first. */
	val hourlyDuration: List<Long>,
	val persona: WrappedPersona,
	/** The one number the persona text quotes: a percentage, a number of days or of minutes. */
	val personaValue: Int,
	/** Time, chapters and titles that were novels. They share every other number with the comics. */
	val novelDuration: Long = 0L,
	val novelChapters: Int = 0,
	val novelTitles: Int = 0,
	/** Up to ten titles, most read first. Only used to decorate the cards with covers. */
	val collage: List<Long> = emptyList(),
	/** The title read on the most different days, with that number of days. `0L` when there was none. */
	val rewindTitle: Long = 0L,
	val rewindDays: Int = 0,
	/** The first session of the year, and the title it was about. `0L` when there was none. */
	val firstAt: Long = 0L,
	val firstTitle: Long = 0L,
	/** The title behind [longestSession]. */
	val longestSessionTitle: Long = 0L,
	/** The day with the most reading, as an epoch day, and its time. `0L` when there was none. */
	val bestDay: Long = 0L,
	val bestDayDuration: Long = 0L,
	/** The title with the most chapters finished in a single day, and how many. `0` when none. */
	val bingeTitle: Long = 0L,
	val bingeChapters: Int = 0,
	/** The chapter opened again most often: its title, number or name, and visits. `0` when none was. */
	val favoriteTitle: Long = 0L,
	val favoriteChapterNumber: Float = 0f,
	val favoriteChapterName: String = "",
	val favoriteOpens: Int = 0,
) {
	val isEmpty: Boolean
		get() = totalDuration <= 0L
}
