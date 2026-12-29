package org.koitharu.kotatsu.scrobbling.importer

import kotlinx.coroutines.Job
import android.widget.Toast
import android.content.Context
import androidx.room.withTransaction
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toEntities
import org.koitharu.kotatsu.core.db.entity.toEntity
import org.koitharu.kotatsu.core.model.getPreferredBranch
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.secret.SecretSpace
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.autotrack.TrackerRateLimiter
import org.koitharu.kotatsu.scrobbling.common.domain.LinkScrobblerUseCase
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import org.koitharu.kotatsu.scrobbling.common.domain.TrackedEntry
import org.koitharu.kotatsu.scrobbling.common.domain.TrackerCall
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.domain.SearchV2Helper
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.scrobbling.common.domain.findRemoteProgressIndex
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Brings the titles of the user's tracker lists into favourites, in two steps like Link your library: a scan
 * looks every entry up in the enabled sources, then the ticked ones are added and linked. Anything that is not
 * in favourites yet is looked at again on the next scan, so a title that found no source before gets another chance.
 */
@Singleton
class TrackerImporter @Inject constructor(
	@ApplicationContext private val context: Context,
	private val scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
	private val db: MangaDatabase,
	private val settings: AppSettings,
	private val favourites: FavouritesRepository,
	private val sources: MangaSourcesRepository,
	private val searchFactory: SearchV2Helper.Factory,
	private val linkScrobbler: LinkScrobblerUseCase,
	private val mangaDataRepository: MangaDataRepository,
	private val mangaRepositoryFactory: MangaRepository.Factory,
	private val historyRepository: HistoryRepository,
	private val limiter: TrackerRateLimiter,
	private val workManager: WorkManager,
	val store: TrackerImportStore,
) {

	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private val _session = MutableStateFlow(ImportSession())
	val session: StateFlow<ImportSession> = _session.asStateFlow()

	init {
		scope.launch { keepSessionSaved() }
	}

	/** Signed-in trackers that can hand over their list. */
	fun trackers(): List<ScrobblerService> = scrobblers.filter { it.isEnabled }.map { it.scrobblerService }

	/** Brings back the last scan after the app was closed, then saves every change to it. */
	@OptIn(FlowPreview::class)
	private suspend fun keepSessionSaved() {
		store.load()
		val saved = store.state.value.session
		if (_session.value.phase == ImportPhase.IDLE && saved.items.isNotEmpty()) {
			// A run that was cut short leaves its results to pick from, not a spinner
			_session.value = saved.copy(phase = if (saved.phase == ImportPhase.DONE) ImportPhase.DONE else ImportPhase.READY)
		}
		_session.debounce(SAVE_DELAY_MS).collect { current ->
			if (!current.isBusy) store.update { it.copy(session = current) }
		}
	}

	/** Starts a scan in the background; the results show up in [session] and on the screen whenever it is opened. */
	fun scan(services: Set<Int>, statuses: Set<String>) {
		if (SecretSpace.isActive || _session.value.isBusy) return
		_session.value = ImportSession(phase = ImportPhase.SCANNING)
		TrackerImportWorker.startScan(workManager, services, statuses)
	}

	/** Adds the ticked titles in the background. */
	fun add() {
		if (_session.value.isBusy) return
		_session.update { it.copy(phase = ImportPhase.ADDING, done = 0, total = it.checkedCount) }
		TrackerImportWorker.startAdd(workManager)
	}

	fun cancel() {
		TrackerImportWorker.cancel(workManager)
		// A run waiting for a connection never gets to wrap up on its own
		_session.update { if (it.isBusy) it.copy(phase = ImportPhase.READY) else it }
	}

	/** Back to the setup page. */
	fun reset() {
		if (!_session.value.isBusy) _session.value = ImportSession()
	}

	/** The scan itself, run by [TrackerImportWorker]. */
	suspend fun performScan(services: Set<Int>, statuses: Set<String>) {
		_session.value = ImportSession(phase = ImportPhase.SCANNING)
		try {
			store.load()
			runScan(services, statuses)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			e.printStackTraceDebug()
		} finally {
			_session.update { it.copy(phase = ImportPhase.READY) }
			saveNow()
		}
	}

	/** Adding the ticked titles, run by [TrackerImportWorker]. */
	suspend fun performAdd() {
		store.load()
		// The app may have been killed since the scan: the results wait in the store
		if (_session.value.items.isEmpty()) {
			val saved = store.state.value.session
			if (saved.items.isNotEmpty()) _session.value = saved
		}
		val todo = _session.value.items.filter { it.checked && it.chosen != null }
		_session.update { it.copy(phase = ImportPhase.ADDING, done = 0, total = todo.size) }
		val categories = HashMap<String, Long>()
		var added = 0
		try {
			for (item in todo) {
				currentCoroutineContext().ensureActive()
				val candidate = item.candidates[item.chosen ?: continue]
				val linked = runCatchingCancellable { addItem(item, candidate, categories) }
					.onFailure { it.printStackTraceDebug() }
					.getOrNull()
				if (linked != null) {
					added++
					// A title that could not be linked stays out of "handled", so the next scan offers it again
					if (linked) store.update { it.copy(handled = it.handled + item.key) }
					_session.update { s -> s.copy(items = s.items.filterNot { it.key == item.key }) }
				}
				_session.update { it.copy(done = it.done + 1) }
			}
		} finally {
			_session.update { it.copy(phase = ImportPhase.DONE, added = it.added + added) }
			saveNow()
		}
	}

	private suspend fun saveNow() = withContext(NonCancellable) {
		val current = _session.value
		store.update { it.copy(session = current) }
	}

	fun toggle(key: String) = edit(key) { if (it.chosen != null) it.copy(checked = !it.checked) else it }

	fun toggleAll(checked: Boolean) = _session.update { s ->
		s.copy(items = s.items.map { if (it.chosen != null) it.copy(checked = checked) else it })
	}

	private var picking: Job? = null

	/** The item the user last picked a title for, so the search it was opened from can close. */
	var lastPickedKey: String? = null
		private set

	/**
	 * [pickFound] outliving the screen it was tapped on: loading the chapters takes a while, and leaving
	 * the search meanwhile must not throw the pick away.
	 */
	fun pickInBackground(key: String, found: Manga, onPicked: () -> Unit) {
		if (picking?.isActive == true) return
		picking = scope.launch(Dispatchers.Main) {
			toast(context.getString(R.string.tracker_import_picking, found.title))
			if (pickFound(key, found)) {
				lastPickedKey = key
				toast(context.getString(R.string.tracker_import_picked, found.title))
				onPicked()
			} else {
				toast(context.getString(R.string.tracker_import_pick_empty))
			}
		}
	}

	/** Called when a new search for [key] starts, so an earlier pick does not close it at once. */
	fun forgetPick(key: String) {
		if (lastPickedKey == key) lastPickedKey = null
	}

	private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

	/**
	 * Picks [manga], found by the user's own search, for the item [key]: it joins the candidates and is chosen
	 * and ticked, so it moves to the matched list.
	 *
	 * The chapters are loaded first, since a title without any is of no use for the import.
	 * @return `false` when the title could not be loaded or has no chapters, and nothing was picked
	 */
	suspend fun pickFound(key: String, found: Manga): Boolean {
		val manga = runCatchingCancellable { mangaRepositoryFactory.create(found.source).getDetails(found) }
			.onFailure { it.printStackTraceDebug() }
			.getOrNull()
		if (manga == null || manga.chapters.isNullOrEmpty()) return false
		store.load()
		if (_session.value.items.isEmpty()) {
			val saved = store.state.value.session
			if (saved.items.isNotEmpty()) {
				_session.value = saved.copy(phase = if (saved.phase == ImportPhase.DONE) ImportPhase.DONE else ImportPhase.READY)
			}
		}
		// Kept in the database like the scan results, so the add finds it without searching again
		db.withTransaction {
			val tags = manga.tags.toEntities()
			db.getTagsDao().upsert(tags)
			db.getMangaDao().upsert(manga.toEntity(), tags)
		}
		val candidate = ImportCandidate(manga.id, manga.title, manga.source.getTitle(context), manga.coverUrl)
		edit(key) { item ->
			val existing = item.candidates.indexOfFirst { it.mangaId == candidate.mangaId }
			if (existing >= 0) {
				item.copy(chosen = existing, checked = true)
			} else {
				item.copy(candidates = listOf(candidate) + item.candidates, chosen = 0, checked = true)
			}
		}
		saveNow()
		return true
	}

	/** Drops the item [key] from the results and keeps later scans from offering it again. */
	suspend fun skip(key: String) {
		store.update { it.copy(handled = it.handled + key) }
		_session.update { s -> s.copy(items = s.items.filterNot { it.key == key }) }
		saveNow()
	}

	fun pick(key: String, index: Int) = edit(key) {
		if (index in it.candidates.indices) it.copy(chosen = index, checked = true) else it
	}

	private fun edit(key: String, block: (ImportItem) -> ImportItem) = _session.update { s ->
		s.copy(items = s.items.map { if (it.key == key) block(it) else it })
	}

	private suspend fun runScan(services: Set<Int>, statuses: Set<String>) {
		val queue = ArrayList<Pair<Scrobbler, TrackedEntry>>()
		for (scrobbler in scrobblers.filter { it.isEnabled && it.scrobblerService.id in services }) {
			val service = scrobbler.scrobblerService
			val list = runCatchingCancellable { scrobbler.loadList() }
				.onFailure { it.printStackTraceDebug() }
				.getOrNull() ?: continue
			for (entry in list) {
				val status = entry.status ?: continue
				if (status.name !in statuses) continue
				val key = "${service.id}:${entry.manga.id}"
				if (key in store.state.value.handled) continue
				if (db.getScrobblingDao().findMangaIdByTarget(service.id, entry.manga.id) != null) {
					store.update { it.copy(handled = it.handled + key) }
					continue
				}
				queue.add(scrobbler to entry)
			}
		}
		_session.update { it.copy(total = queue.size, done = 0) }
		for ((scrobbler, entry) in queue) {
			currentCoroutineContext().ensureActive()
			val item = runCatchingCancellable { lookUp(scrobbler.scrobblerService.id, entry) }
				.onFailure { it.printStackTraceDebug() }
				.getOrElse { failed(scrobbler.scrobblerService.id, entry) }
			_session.update { it.copy(items = it.items + item, done = it.done + 1) }
		}
	}

	private fun failed(serviceId: Int, entry: TrackedEntry) = baseItem(serviceId, entry, emptyList(), null)

	private suspend fun lookUp(serviceId: Int, entry: TrackedEntry): ImportItem {
		val found = search(entry.manga)
		val pick = SourceMatch.pick(entry.manga, found)
		val related = SourceMatch.related(entry.manga, found, MAX_CANDIDATES)
		val all = (listOfNotNull(pick) + related).distinctBy { it.id }
		// Kept in the database so a candidate can be added later without searching again
		db.withTransaction {
			for (manga in all) {
				val tags = manga.tags.toEntities()
				db.getTagsDao().upsert(tags)
				db.getMangaDao().upsert(manga.toEntity(), tags)
			}
		}
		return baseItem(serviceId, entry, all, if (pick != null) 0 else null)
	}

	private fun baseItem(serviceId: Int, entry: TrackedEntry, found: List<Manga>, chosen: Int?) = ImportItem(
		key = "$serviceId:${entry.manga.id}",
		service = serviceId,
		remoteId = entry.manga.id,
		title = entry.manga.name,
		cover = entry.manga.cover,
		chapter = entry.chapter,
		type = SourceMatch.typeOf(entry.manga).name,
		candidates = found.map { ImportCandidate(it.id, it.title, it.source.getTitle(context), it.coverUrl) },
		chosen = chosen,
		checked = chosen != null,
	)

	/** @return whether the title is now tracked on the service it came from. */
	private suspend fun addItem(item: ImportItem, candidate: ImportCandidate, categories: MutableMap<String, Long>): Boolean {
		val scrobbler = scrobblers.first { it.scrobblerService.id == item.service }
		val manga = checkNotNull(mangaDataRepository.findMangaById(candidate.mangaId, withChapters = false))
		val type = ImportType.entries.first { it.name == item.type }
		return addEntry(scrobbler, type, manga, categories, item.remoteId, item.chapter)
	}

	private suspend fun search(entry: ScrobblerManga): List<Manga> {
		val novel = SourceMatch.typeOf(entry) == ImportType.NOVEL
		val enabled = sources.getEnabledSources().filter { it.isNovelSource == novel }.take(MAX_SOURCES)
		val found = ArrayList<Manga>()
		for (query in SourceMatch.queries(entry)) {
			for (batch in enabled.chunked(PARALLEL)) {
				coroutineScope {
					batch.map { source ->
						async {
							runCatchingCancellable { searchFactory.create(source)(query, SearchKind.SIMPLE)?.manga }
								.onFailure { it.printStackTraceDebug() }
								.getOrNull().orEmpty()
						}
					}.awaitAll()
				}.forEach { found.addAll(it.take(MAX_PER_SOURCE)) }
			}
			if (SourceMatch.pick(entry, found) != null) break
		}
		return found.distinctBy { it.id }
	}

	private suspend fun addEntry(
		scrobbler: Scrobbler,
		type: ImportType,
		manga: Manga,
		categories: MutableMap<String, Long>,
		remoteId: Long,
		remoteChapter: Int,
	): Boolean {
		// Search results often leave the release status out, the details have it
		val details = if (settings.trackerImportMode == AppSettings.TRACKER_IMPORT_PER_STATUS) {
			runCatchingCancellable { mangaRepositoryFactory.create(manga.source).getDetails(manga) }
				.onFailure { it.printStackTraceDebug() }
				.getOrNull()
		} else {
			null
		}
		favourites.addToCategory(categoryFor(type, details?.state ?: manga.state, categories), listOf(manga))
		val service = scrobbler.scrobblerService
		val call: TrackerCall = { block ->
			limiter.awaitBackground(service)
			block()
		}
		// The title is already a favourite here, so a tracker hiccup only leaves it unlinked
		val linked = runCatchingCancellable { linkScrobbler(scrobbler, manga, remoteId, call, isBulk = true) }
			.onFailure { it.printStackTraceDebug() }
			.isSuccess
		if (linked) {
			runCatchingCancellable { pullProgress(service, manga, remoteChapter, details) }
				.onFailure { it.printStackTraceDebug() }
		}
		return linked
	}

	/** Moves the reading history to the chapter the tracker has, so the app starts where the list stands. */
	private suspend fun pullProgress(
		service: ScrobblerService,
		manga: Manga,
		fallbackChapter: Int,
		loadedDetails: Manga?,
	) {
		if (!settings.isScrobblingProgressSyncEnabled || settings.isIncognitoModeEnabled(manga.isNsfw())) return
		val remoteChapter = db.getScrobblingDao().find(service.id, manga.id)?.chapter?.takeIf { it > 0 } ?: fallbackChapter
		if (remoteChapter <= 0) return
		val details = loadedDetails ?: mangaRepositoryFactory.create(manga.source).getDetails(manga)
		val branch = details.getPreferredBranch(historyRepository.getOne(details))
		val chapters = details.getChapters(branch).orEmpty()
		val index = findRemoteProgressIndex(chapters, remoteChapter)
		if (index >= 0) historyRepository.advanceFromTracking(details, chapters, index)
	}

	private suspend fun categoryFor(type: ImportType, state: MangaState?, cache: MutableMap<String, Long>): Long =
		when (settings.trackerImportMode) {
			AppSettings.TRACKER_IMPORT_EXISTING -> existingOrTitled(
				settings.trackerImportCategory,
				context.getString(R.string.tracker_import_category_default),
				cache,
			)

			AppSettings.TRACKER_IMPORT_PER_TYPE -> typeCategory(type, cache)

			else -> stateCategory(state, cache)
		}

	/** A category picked for this release status, or one named after it; unknown ones share the default. */
	private suspend fun stateCategory(state: MangaState?, cache: MutableMap<String, Long>): Long {
		val known = ImportState.entries.firstOrNull { it.state == state }
			?: return titled(context.getString(R.string.tracker_import_category_default), cache)
		return existingOrTitled(
			settings.trackerImportStateCategory(known.name),
			context.getString(known.titleResId),
			cache,
		)
	}

	/** A category picked for this type, or one named after the type when none was. */
	private suspend fun typeCategory(type: ImportType, cache: MutableMap<String, Long>): Long = existingOrTitled(
		settings.trackerImportTypeCategory(type.name),
		context.getString(type.titleResId),
		cache,
	)

	private suspend fun existingOrTitled(chosen: Long, title: String, cache: MutableMap<String, Long>): Long =
		if (chosen > 0 && favourites.observeCategories().first().any { it.id == chosen }) chosen else titled(title, cache)

	private suspend fun titled(title: String, cache: MutableMap<String, Long>): Long {
		cache[title]?.let { return it }
		val existing = favourites.observeCategories().first().firstOrNull { it.title.equals(title, ignoreCase = true) }
		val id = existing?.id ?: favourites.createCategory(
			title = title,
			sortOrder = ListSortOrder.NEWEST,
			isTrackerEnabled = false,
			isNewChaptersDownloadEnabled = false,
			isVisibleOnShelf = true,
		).id
		cache[title] = id
		return id
	}

	private companion object {

		const val SAVE_DELAY_MS = 1_500L
		const val MAX_SOURCES = 12
		const val PARALLEL = 4
		const val MAX_PER_SOURCE = 8
		const val MAX_CANDIDATES = 8
	}
}
