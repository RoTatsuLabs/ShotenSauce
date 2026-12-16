package org.koitharu.kotatsu.wrapped.domain

import java.time.LocalDate
import java.time.Month

/** When the Wrapped card is promoted on Explore: December, and only for a year that has reading in it. */
object WrappedSeason {

	/**
	 * The year to promote on [today], or null outside the season.
	 * [latestReadYear] is the year of the most recent reading session, null when nothing was ever read.
	 */
	fun promotedYear(today: LocalDate, latestReadYear: Int?): Int? =
		today.year.takeIf { today.month == Month.DECEMBER && latestReadYear == today.year }
}
