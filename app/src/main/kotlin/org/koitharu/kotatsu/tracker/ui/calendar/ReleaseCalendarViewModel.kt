package org.koitharu.kotatsu.tracker.ui.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import org.koitharu.kotatsu.core.db.MangaDatabase
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject

/** Chapters of favourites by the day they went up, one week at a time. */
@HiltViewModel
class ReleaseCalendarViewModel @Inject constructor(
	private val db: MangaDatabase,
) : ViewModel() {

	private val zone: ZoneId = ZoneId.systemDefault()

	/** First day of the shown week, the locale's first day of week is not used so Monday starts it. */
	val weekStart = MutableStateFlow(LocalDate.now(zone).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))

	val selectedDay = MutableStateFlow(LocalDate.now(zone))

	/** The week's chapters grouped by day, newest first within a day. Null while loading. */
	val week: StateFlow<Map<LocalDate, List<CalendarChapterRow>>?> = weekStart.flatMapLatest { start ->
		flow {
			emit(null)
			val from = start.atStartOfDay(zone).toInstant().toEpochMilli()
			val to = start.plusDays(DAYS_IN_WEEK).atStartOfDay(zone).toInstant().toEpochMilli()
			val rows = db.getChaptersDao().findUploadedBetween(from, to)
			emit(rows.groupBy { java.time.Instant.ofEpochMilli(it.uploadDate).atZone(zone).toLocalDate() })
		}
	}.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

	fun shiftWeek(weeks: Long) {
		val start = weekStart.value.plusWeeks(weeks)
		weekStart.value = start
		val today = LocalDate.now(zone)
		// Land on today when it is in the new week, otherwise on the first day
		selectedDay.value = if (today >= start && today < start.plusDays(DAYS_IN_WEEK)) today else start
	}

	fun selectDay(day: LocalDate) {
		selectedDay.value = day
	}

	private companion object {

		const val DAYS_IN_WEEK = 7L
	}
}
