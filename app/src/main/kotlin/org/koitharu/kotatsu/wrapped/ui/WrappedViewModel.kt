package org.koitharu.kotatsu.wrapped.ui

import android.content.Context
import coil3.ImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.wrapped.data.WrappedReport
import org.koitharu.kotatsu.wrapped.data.WrappedRepository
import javax.inject.Inject

sealed interface WrappedUiState {
	data object Loading : WrappedUiState
	data object Empty : WrappedUiState
	class Ready(val report: WrappedReport) : WrappedUiState
}

@HiltViewModel
class WrappedViewModel @Inject constructor(
	private val repository: WrappedRepository,
	private val imageLoader: ImageLoader,
	@ApplicationContext private val context: Context,
) : BaseViewModel() {

	private val _state = MutableStateFlow<WrappedUiState>(WrappedUiState.Loading)
	val state: StateFlow<WrappedUiState> = _state

	/**
	 * Every cover the story shows is decoded before it starts, so none pops in half way through a card.
	 * Slow or missing covers are not waited for: the story starts after a few seconds regardless.
	 */
	private suspend fun preloadCovers(report: WrappedReport) {
		withTimeoutOrNull(PRELOAD_MILLIS) {
			report.manga.values.map { manga ->
				async { runCatching { imageLoader.execute(wrappedCoverRequest(context, manga)) } }
			}.awaitAll()
		}
	}

	init {
		launchJob(Dispatchers.Default) {
			// Loading forever is worse than "nothing to show", so a failed read ends in the empty state
			val report = try {
				repository.load()
			} catch (e: CancellationException) {
				throw e
			} catch (_: Exception) {
				null
			}
			if (report != null) preloadCovers(report)
			_state.value = if (report == null) WrappedUiState.Empty else WrappedUiState.Ready(report)
		}
	}

	private companion object {
		const val PRELOAD_MILLIS = 4_000L
	}
}
