package org.koitharu.kotatsu.wrapped

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.wrapped.domain.WrappedCalculator
import org.koitharu.kotatsu.wrapped.domain.WrappedPersona
import org.koitharu.kotatsu.wrapped.domain.WrappedSession
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class WrappedCalculatorTest {

	private val zone = ZoneId.of("UTC")
	private val min = TimeUnit.MINUTES.toMillis(1)

	private fun at(y: Int, m: Int, d: Int, h: Int, mi: Int = 0): Long =
		LocalDateTime.of(y, m, d, h, mi).atZone(zone).toInstant().toEpochMilli()

	private fun session(id: Long, start: Long, minutes: Long, chapters: Int = 1, pages: Int = 20) =
		WrappedSession(id, start, minutes * min, pages, chapters)

	private fun run(sessions: List<WrappedSession>, tags: Map<Long, List<String>> = emptyMap()) =
		WrappedCalculator.calculate(2026, sessions, { tags[it].orEmpty() }, zone, LocalDate.of(2026, 12, 14))

	@Test
	fun totalsOnlyCountTheYear() {
		val data = run(
			listOf(
				session(1, at(2025, 12, 31, 23, 30), 30),
				session(1, at(2026, 1, 1, 10), 60, chapters = 3, pages = 50),
				session(2, at(2026, 6, 5, 12), 30, chapters = 2, pages = 40),
				session(2, at(2027, 1, 1, 0), 30),
			),
		)
		assertEquals(90 * min, data.totalDuration)
		assertEquals(5, data.chapters)
		assertEquals(90, data.pages)
		assertEquals(2, data.titlesRead)
		assertEquals(2, data.sessionCount)
		assertEquals(60 * min, data.longestSession)
	}

	@Test
	fun novelsCountEverywhereExceptPages() {
		val sessions = listOf(
			session(1, at(2026, 2, 1, 10), 30, chapters = 2, pages = 40),
			session(2, at(2026, 2, 2, 10), 90, chapters = 5, pages = 500),
		)
		val data = WrappedCalculator.calculate(
			2026, sessions, { emptyList() }, zone, LocalDate.of(2026, 12, 14), isNovel = { it == 2L },
		)
		assertEquals(120 * min, data.totalDuration)
		assertEquals(7, data.chapters)
		// the novel's 500 "pages" are not pages
		assertEquals(40, data.pages)
		assertEquals(90 * min, data.novelDuration)
		assertEquals(5, data.novelChapters)
		assertEquals(1, data.novelTitles)
		assertEquals(WrappedPersona.BOOKWORM to 75, data.persona to data.personaValue)
	}

	@Test
	fun noNovelsMeansNoNovelNumbers() {
		val data = run(listOf(session(1, at(2026, 2, 1, 10), 30)))
		assertEquals(0L, data.novelDuration)
		assertEquals(0, data.novelTitles)
		assertTrue(data.persona != WrappedPersona.BOOKWORM)
	}

	@Test
	fun newTitlesAreTheOnesFirstReadThisYear() {
		val data = run(
			listOf(
				session(1, at(2025, 5, 1, 10), 20),
				session(1, at(2026, 2, 1, 10), 20),
				session(2, at(2026, 3, 1, 10), 20),
				session(3, at(2026, 3, 2, 10), 20),
			),
		)
		assertEquals(3, data.titlesRead)
		assertEquals(2, data.newTitles)
	}

	@Test
	fun topTitlesAreRankedByTimeAndCapped() {
		val sessions = (1L..7L).map { id -> session(id, at(2026, 4, id.toInt(), 12), id * 10) }
		val data = run(sessions)
		assertEquals(listOf(7L, 6L, 5L, 4L, 3L), data.topTitles.map { it.mangaId })
	}

	@Test
	fun streakIsTheLongestRunOfConsecutiveDays() {
		val days = listOf(1, 2, 3, 10, 11, 12, 13, 20)
		val data = run(days.map { session(1, at(2026, 5, it, 9), 10) })
		assertEquals(4, data.longestStreak)
		assertEquals(8, data.activeDays)
	}

	@Test
	fun streakCrossesMonthBoundaries() {
		val data = run(
			listOf(
				session(1, at(2026, 1, 30, 9), 10),
				session(1, at(2026, 1, 31, 9), 10),
				session(1, at(2026, 2, 1, 9), 10),
			),
		)
		assertEquals(3, data.longestStreak)
	}

	@Test
	fun aSessionPastTheTopOfTheHourIsSplit() {
		val hours = LongArray(24)
		WrappedCalculator.spreadOverHours(session(1, at(2026, 3, 3, 22, 50), 30), zone, hours)
		assertEquals(10 * min, hours[22])
		assertEquals(20 * min, hours[23])
	}

	@Test
	fun aSessionAcrossMidnightLandsInBothDays() {
		val hours = LongArray(24)
		WrappedCalculator.spreadOverHours(session(1, at(2026, 3, 3, 23, 40), 40), zone, hours)
		assertEquals(20 * min, hours[23])
		assertEquals(20 * min, hours[0])
	}

	@Test
	fun peakHourAndBusiestDay() {
		val data = run(
			listOf(
				session(1, at(2026, 8, 2, 23), 50), // a Sunday
				session(1, at(2026, 8, 3, 9), 10),
			),
		)
		assertEquals(23, data.peakHour)
		assertEquals(DayOfWeek.SUNDAY, data.busiestDay)
	}

	@Test
	fun monthlyDurationAndBusiestMonth() {
		val data = run(
			listOf(
				session(1, at(2026, 3, 5, 9), 30),
				session(1, at(2026, 3, 6, 9), 30),
				session(1, at(2026, 9, 6, 9), 45),
			),
		)
		assertEquals(60 * min, data.monthlyDuration[2])
		assertEquals(45 * min, data.monthlyDuration[8])
		assertEquals(2, data.busiestMonth)
		assertEquals(12, data.monthlyDuration.size)
	}

	@Test
	fun dayLevelsFollowTimeReadThatDay() {
		val data = run(
			listOf(
				session(1, at(2026, 2, 1, 9), 5),
				session(1, at(2026, 2, 2, 9), 30),
				session(1, at(2026, 2, 3, 9), 60),
				session(1, at(2026, 2, 4, 9), 120),
			),
		)
		assertEquals(28, data.dayLevels[1].size)
		assertEquals(listOf(1, 2, 3, 4, 0), data.dayLevels[1].take(5))
	}

	@Test
	fun genreSharesSplitATitlesTimeBetweenItsTags() {
		val data = run(
			listOf(
				session(1, at(2026, 4, 1, 9), 60),
				session(2, at(2026, 4, 2, 9), 60),
			),
			tags = mapOf(1L to listOf("Action", "Fantasy"), 2L to listOf("action")),
		)
		val action = data.topGenres.first()
		assertEquals("Action", action.name)
		assertEquals(0.75f, action.share, 0.001f)
		assertEquals(0.25f, data.topGenres[1].share, 0.001f)
		assertEquals(1f, data.topGenres.sumOf { it.share.toDouble() }.toFloat(), 0.001f)
	}

	@Test
	fun newGenresAreTheOnesNotSeenBeforeTheYear() {
		val data = run(
			listOf(
				session(1, at(2025, 4, 1, 9), 60),
				session(2, at(2026, 4, 2, 9), 60),
			),
			tags = mapOf(1L to listOf("Action"), 2L to listOf("ACTION", "Mystery")),
		)
		assertEquals(listOf("Mystery"), data.newGenres)
	}

	@Test
	fun untaggedTitlesDoNotBreakTheGenres() {
		val data = run(listOf(session(1, at(2026, 4, 1, 9), 60)))
		assertTrue(data.topGenres.isEmpty())
	}

	@Test
	fun personaPicksTheMostUnusualHabitFirst() {
		fun p(night: Float = 0f, early: Float = 0f, weekend: Float = 0f, avg: Long = 10, streak: Int = 1, days: Int = 10, nt: Int = 0, tr: Int = 10) =
			WrappedCalculator.pickPersona(night, early, weekend, avg * min, streak, days, 340, nt, tr)
		assertEquals(WrappedPersona.BOOKWORM to 60, WrappedCalculator.pickPersona(0.9f, 0f, 0f, 10 * min, 1, 10, 340, 0, 10, novelShare = 0.6f))
		assertEquals(WrappedPersona.NIGHT_OWL to 61, p(night = 0.61f, early = 0.5f))
		assertEquals(WrappedPersona.EARLY_BIRD, p(early = 0.4f).first)
		assertEquals(WrappedPersona.MARATHONER to 55, p(avg = 55))
		assertEquals(WrappedPersona.DEVOTEE to 30, p(streak = 30))
		assertEquals(WrappedPersona.DEVOTEE, p(days = 250).first)
		assertEquals(WrappedPersona.WEEKEND, p(weekend = 0.7f).first)
		assertEquals(WrappedPersona.EXPLORER to 40, p(nt = 40, tr = 60))
		assertEquals(WrappedPersona.STEADY to 10, p())
	}

	@Test
	fun nothingReadGivesAnEmptyRecap() {
		val data = run(emptyList())
		assertTrue(data.isEmpty)
		assertEquals(0, data.titlesRead)
		assertEquals(12, data.dayLevels.size)
		assertEquals(0, data.longestStreak)
	}

	@Test
	fun rewindIsTheTitleReadOnTheMostDifferentDays() {
		val data = run(
			listOf(
				// Title 1: five days, little time each. Title 2: one long day.
				session(1, at(2026, 3, 1, 10), 10),
				session(1, at(2026, 3, 2, 10), 10),
				session(1, at(2026, 3, 3, 10), 10),
				session(1, at(2026, 3, 4, 10), 10),
				session(1, at(2026, 3, 5, 10), 10),
				session(1, at(2026, 3, 5, 20), 10),
				session(2, at(2026, 3, 6, 10), 300),
			),
		)
		assertEquals(1L, data.rewindTitle)
		// Two sessions on the same day are still one day
		assertEquals(5, data.rewindDays)
	}

	@Test
	fun rewindTiesGoToTheTitleReadLonger() {
		val data = run(
			listOf(
				session(1, at(2026, 3, 1, 10), 10),
				session(1, at(2026, 3, 2, 10), 10),
				session(2, at(2026, 3, 1, 12), 30),
				session(2, at(2026, 3, 2, 12), 30),
			),
		)
		assertEquals(2L, data.rewindTitle)
		assertEquals(2, data.rewindDays)
	}

	@Test
	fun firstSessionAndLongestSittingNameTheirTitles() {
		val data = run(
			listOf(
				session(7, at(2026, 5, 9, 18), 20),
				session(3, at(2026, 2, 14, 21), 15),
				session(9, at(2026, 8, 1, 9), 95),
				session(4, at(2025, 12, 30, 9), 500),
			),
		)
		assertEquals(3L, data.firstTitle)
		assertEquals(at(2026, 2, 14, 21), data.firstAt)
		assertEquals(9L, data.longestSessionTitle)
		assertEquals(95 * min, data.longestSession)
	}

	@Test
	fun anEmptyYearHasNoRewindFirstOrLongest() {
		val data = run(emptyList())
		assertEquals(0L, data.rewindTitle)
		assertEquals(0, data.rewindDays)
		assertEquals(0L, data.firstAt)
		assertEquals(0L, data.firstTitle)
		assertEquals(0L, data.longestSessionTitle)
	}

	@Test
	fun daysElapsedStopsAtTodayForTheCurrentYear() {
		assertEquals(LocalDate.of(2026, 12, 14).dayOfYear, run(emptyList()).daysElapsed)
		val past = WrappedCalculator.calculate(2024, emptyList(), { emptyList() }, zone, LocalDate.of(2026, 12, 14))
		assertEquals(366, past.daysElapsed)
	}
}
