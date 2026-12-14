package org.koitharu.kotatsu.wrapped.ui

import dagger.hilt.android.lifecycle.HiltViewModel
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
) : BaseViewModel() {

	private val _state = MutableStateFlow<WrappedUiState>(WrappedUiState.Loading)
	val state: StateFlow<WrappedUiState> = _state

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
			_state.value = if (report == null) WrappedUiState.Empty else WrappedUiState.Ready(report)
		}
	}
}
