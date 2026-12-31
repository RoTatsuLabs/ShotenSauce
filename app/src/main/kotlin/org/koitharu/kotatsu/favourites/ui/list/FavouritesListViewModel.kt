package org.koitharu.kotatsu.favourites.ui.list

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import org.koitharu.kotatsu.tracker.work.TrackWorker
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeGridScale
import org.koitharu.kotatsu.core.prefs.observeTitleTapToRead
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import javax.inject.Inject

@HiltViewModel
class FavouritesListViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	settings: AppSettings,
	controllerFactory: FavouritesPageController.Factory,
	private val trackScheduler: TrackWorker.Scheduler,
) : BaseViewModel() {

	val onActionDone = MutableEventFlow<ReversibleAction>()

	val page = controllerFactory.create(
		categoryId = savedStateHandle[AppRouter.KEY_ID] ?: NO_ID,
		parentScope = viewModelScope,
		callbacks = object : FavouritesPageController.Callbacks {
			override fun onActionDone(action: ReversibleAction) = onActionDone.call(action)
			override fun onError(error: Throwable) = errorEvent.call(error)
		},
	)

	val gridScale = settings.observeGridScale(viewModelScope + Dispatchers.Default)

	val isTitleTapToReadEnabled = settings.observeTitleTapToRead(viewModelScope + Dispatchers.Default)

	/** True while the tracker is checking titles for new chapters. */
	val isUpdating: StateFlow<Boolean> = trackScheduler.observeWorkState().map { it.isRunning }
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, false)

	/** Pulling the list down checks every title of this category for new chapters. */
	fun onRefresh() {
		page.onRefresh()
		trackScheduler.startForCategory(page.categoryId)
	}
}
