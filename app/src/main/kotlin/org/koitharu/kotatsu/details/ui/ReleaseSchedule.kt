package org.koitharu.kotatsu.details.ui

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A guess at how often a title gets new chapters, taken from the dates of the latest ones. */
internal sealed interface ReleaseSchedule {

	/** Chapters mostly come out on the same day of the week. */
	data class Weekly(val day: DayOfWeek) : ReleaseSchedule

	/** Chapters come out about every [days] days. */
	data class Every(val days: Int) : ReleaseSchedule

	companion object {

		private const val MIN_RELEASES = 5
		private const val SAMPLE = 12
		private const val WEEKDAY_SHARE = 0.6f
		private const val STALE_DAYS = 90L
		private const val MAX_INTERVAL = 60

		fun detect(
			uploadDates: Collection<Long>,
			zone: ZoneId = ZoneId.systemDefault(),
			today: LocalDate = LocalDate.now(zone),
		): ReleaseSchedule? {
			val days = uploadDates.asSequence()
				.filter { it > 0L }
				.map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
				.distinct()
				.sortedDescending()
				.take(SAMPLE)
				.toList()
			if (days.size < MIN_RELEASES) return null
			// A title that has stopped updating has no schedule to speak of
			if (days.first().toEpochDay() < today.toEpochDay() - STALE_DAYS) return null
			val byWeekday = days.groupingBy { it.dayOfWeek }.eachCount()
			val top = byWeekday.maxByOrNull { it.value }
			if (top != null && top.value.toFloat() / days.size >= WEEKDAY_SHARE) return Weekly(top.key)
			val gaps = days.zipWithNext { a, b -> (a.toEpochDay() - b.toEpochDay()).toInt() }.sorted()
			val median = gaps[gaps.size / 2]
			return if (median in 1..MAX_INTERVAL) Every(median) else null
		}
	}
}
