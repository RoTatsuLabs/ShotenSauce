package org.koitharu.kotatsu.tracker.ui.calendar

import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import javax.inject.Inject

/** A week of new chapters from the favourites, by the day each went up. */
@AndroidEntryPoint
class ReleaseCalendarActivity : CollapsingComposeActivity() {

	override val isListPage: Boolean
		get() = false

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel by viewModels<ReleaseCalendarViewModel>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setTitle(R.string.release_calendar)
		setPageContent { bottomInset ->
			val weekStart by viewModel.weekStart.collectAsState()
			val selectedDay by viewModel.selectedDay.collectAsState()
			val week by viewModel.week.collectAsState()
			ReleaseCalendarScreen(
				weekStart = weekStart,
				selectedDay = selectedDay,
				week = week,
				imageLoader = coil,
				onShiftWeek = viewModel::shiftWeek,
				onSelectDay = viewModel::selectDay,
				onOpenManga = { id -> router.openDetails(id) },
				bottomInset = bottomInset,
			)
		}
	}
}
