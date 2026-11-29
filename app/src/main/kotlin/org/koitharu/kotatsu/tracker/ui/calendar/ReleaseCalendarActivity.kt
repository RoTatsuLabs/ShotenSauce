package org.koitharu.kotatsu.tracker.ui.calendar

import android.os.Bundle
import android.view.View
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ext.consumeAllSystemBarsInsets
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.databinding.ActivityReleaseCalendarBinding
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

/** A week of new chapters from the favourites, by the day each went up. */
@AndroidEntryPoint
class ReleaseCalendarActivity : BaseActivity<ActivityReleaseCalendarBinding>() {

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel by viewModels<ReleaseCalendarViewModel>()
	private val bottomInset = mutableIntStateOf(0)

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivityReleaseCalendarBinding.inflate(layoutInflater))
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)
		setTitle(R.string.release_calendar)
		viewBinding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		viewBinding.composeView.setContent {
			DropSauceTheme {
				val density = LocalDensity.current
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
					bottomInset = with(density) { bottomInset.intValue.toDp() },
				)
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.systemBarsInsets
		viewBinding.root.setPadding(bars.left, bars.top, bars.right, 0)
		bottomInset.intValue = bars.bottom
		return insets.consumeAllSystemBarsInsets()
	}
}
