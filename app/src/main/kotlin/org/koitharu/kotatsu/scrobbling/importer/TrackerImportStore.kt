package org.koitharu.kotatsu.scrobbling.importer

import androidx.annotation.StringRes
import org.koitharu.kotatsu.R
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.model.MangaState
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the tracker import has already handled and what still waits for the user. Its own JSON file, kept
 * apart from Link your library and from the auto-track review, which are different jobs.
 */
@Singleton
class TrackerImportStore @Inject constructor(
	@ApplicationContext context: Context,
) {

	private val file = File(context.filesDir, "tracker_import.json")
	private val mutex = Mutex()
	private val json = Json { ignoreUnknownKeys = true }
	private var isLoaded = false
	private val _state = MutableStateFlow(TrackerImportState())
	val state: StateFlow<TrackerImportState> = _state.asStateFlow()

	suspend fun load() = mutex.withLock { ensureLoaded() }

	suspend fun update(transform: (TrackerImportState) -> TrackerImportState) = mutex.withLock {
		ensureLoaded()
		val updated = transform(_state.value)
		if (updated != _state.value) {
			_state.value = updated
			write(updated)
		}
	}

	private suspend fun ensureLoaded() {
		if (isLoaded) return
		_state.value = withContext(Dispatchers.IO) {
			runCatching {
				if (file.exists()) json.decodeFromString<TrackerImportState>(file.readText()) else TrackerImportState()
			}.onFailure { it.printStackTraceDebug() }.getOrDefault(TrackerImportState())
		}
		isLoaded = true
	}

	private suspend fun write(state: TrackerImportState) = withContext(Dispatchers.IO) {
		runCatching {
			val tmp = File(file.path + ".tmp")
			tmp.writeText(json.encodeToString(state))
			tmp.renameTo(file)
		}.onFailure { it.printStackTraceDebug() }
	}
}

@Serializable
data class TrackerImportState(
	/** Entries already added to favourites, as `service:id`. Everything else is looked at again on the next scan. */
	val handled: Set<String> = emptySet(),
	/** The last scan, kept so the results survive the app being closed or killed. */
	val session: ImportSession = ImportSession(),
)

enum class ImportType(@StringRes val titleResId: Int) {
	MANGA(R.string.content_type_manga),
	MANHWA(R.string.content_type_manhwa),
	MANHUA(R.string.content_type_manhua),
	NOVEL(R.string.content_type_novel),
}

/** Release status of a title, as its source reports it. */
enum class ImportState(val state: MangaState, @StringRes val titleResId: Int) {
	ONGOING(MangaState.ONGOING, R.string.state_ongoing),
	COMPLETED(MangaState.FINISHED, R.string.tracker_import_state_completed),
	HIATUS(MangaState.PAUSED, R.string.tracker_import_state_hiatus),
	CANCELED(MangaState.ABANDONED, R.string.tracker_import_state_canceled),
	UPCOMING(MangaState.UPCOMING, R.string.state_upcoming),
}

@Serializable
enum class ImportPhase { IDLE, SCANNING, READY, ADDING, DONE }

@Serializable
data class ImportCandidate(
	val mangaId: Long,
	val title: String,
	val source: String,
	val cover: String?,
)

/** One tracker list entry and the source titles found for it; [chosen] indexes [candidates]. */
@Serializable
data class ImportItem(
	val key: String,
	val service: Int,
	val remoteId: Long,
	val title: String,
	val cover: String?,
	val chapter: Int,
	/** One of the [ImportType] names. */
	val type: String,
	val candidates: List<ImportCandidate>,
	val chosen: Int?,
	val checked: Boolean,
)

@Serializable
data class ImportSession(
	val phase: ImportPhase = ImportPhase.IDLE,
	val items: List<ImportItem> = emptyList(),
	val done: Int = 0,
	val total: Int = 0,
	val added: Int = 0,
) {

	val isBusy: Boolean get() = phase == ImportPhase.SCANNING || phase == ImportPhase.ADDING

	val checkedCount: Int get() = items.count { it.checked && it.chosen != null }
}
