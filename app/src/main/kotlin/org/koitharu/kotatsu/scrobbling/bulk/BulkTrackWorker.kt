package org.koitharu.kotatsu.scrobbling.bulk

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.trySetForeground
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.autotrack.TitleMatch
import org.koitharu.kotatsu.scrobbling.autotrack.TrackerRateLimitedException
import org.koitharu.kotatsu.scrobbling.autotrack.TrackerRateLimiter
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem.LinkState
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackItem.Match
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackState.Phase
import org.koitharu.kotatsu.scrobbling.common.domain.LinkScrobblerUseCase
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import org.koitharu.kotatsu.scrobbling.common.domain.TrackerCall
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import androidx.appcompat.R as appcompatR

/**
 * Runs whichever step [BulkTrackStore] is on. Scanning only searches and writes nothing to the tracker;
 * linking writes only the titles the user ticked. Both skip what they already handled, so a run that was
 * stopped (or the app being killed) simply carries on next time.
 */
@HiltWorker
class BulkTrackWorker @AssistedInject constructor(
	@Assisted context: Context,
	@Assisted params: WorkerParameters,
	private val store: BulkTrackStore,
	private val scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
	private val db: MangaDatabase,
	private val mangaDataRepository: MangaDataRepository,
	private val linkScrobblerUseCase: LinkScrobblerUseCase,
	private val workManager: WorkManager,
	private val limiter: TrackerRateLimiter,
) : CoroutineWorker(context, params) {

	private val notificationManager by lazy { NotificationManagerCompat.from(applicationContext) }

	override suspend fun doWork(): Result {
		store.load()
		val state = store.state.value
		// Signed out since: the screen shows the step as paused until the user signs back in
		val scrobbler = scrobblers.find { it.scrobblerService.id == state.service && it.isEnabled }
			?: return Result.success()
		trySetForeground()
		try {
			when (state.phase) {
				Phase.SCANNING -> scan(scrobbler)
				Phase.LINKING -> link(scrobbler)
				else -> Unit
			}
		} finally {
			notificationManager.cancel(FOREGROUND_ID)
		}
		return Result.success()
	}

	private suspend fun scan(scrobbler: Scrobbler) {
		val call = pacedCall(scrobbler.scrobblerService)
		var errorsInRow = 0
		// Titles that failed before may fail every time (a query the tracker rejects): they never count
		// toward stopping, or a scan with a few of them could never finish
		val failedBefore = store.state.value.items.filter { it.match == Match.ERROR }.mapTo(HashSet()) { it.mangaId }
		for (mangaId in db.scanQueue(store.state.value)) {
			if (!scrobbler.isEnabled) return
			val manga = mangaDataRepository.findMangaById(mangaId, withChapters = false) ?: continue
			val item = runCatchingCancellable {
				scanOne(scrobbler, manga, call)
			}.onFailure {
				it.printStackTraceDebug()
			}.getOrElse {
				manga.toItem(Match.ERROR, emptyList())
			}
			// Several failures in a row means the connection or the login is gone, not these titles:
			// stop as paused, and Continue searches the failed ones again
			errorsInRow = when {
				item.match != Match.ERROR -> 0
				mangaId in failedBefore -> errorsInRow
				else -> errorsInRow + 1
			}
			store.update { state ->
				// Two library copies of one work would fight over progress on the same entry
				val clash = item.match == Match.EXACT && state.items.any {
					it.match == Match.EXACT && it.choice?.id == item.choice?.id
				}
				val saved = if (clash) {
					val other = state.items.first { it.match == Match.EXACT && it.choice?.id == item.choice?.id }
					item.copy(match = Match.DUPLICATE, isChecked = false, duplicateOf = other.title)
				} else {
					item
				}
				// Replaces a failed search of the same title, and guards against an overlapping old run
				state.copy(items = state.items.filterNot { it.mangaId == saved.mangaId } + saved)
			}
			if (errorsInRow >= MAX_ERRORS_IN_ROW) return
			updateProgressNotification(R.string.bulk_track_scanning)
		}
		store.update { it.copy(phase = Phase.REVIEW) }
		val items = store.state.value.items
		val ticked = items.count { it.isChecked }
		notifyDone(
			title = R.string.bulk_track_scan_done,
			text = applicationContext.resources.getQuantityString(R.plurals.bulk_track_matched, ticked, ticked) +
				" · " + applicationContext.resources.getQuantityString(
				R.plurals.bulk_track_needs_you,
				items.count { !it.isDone },
				items.count { !it.isDone },
			),
		)
	}

	private suspend fun scanOne(scrobbler: Scrobbler, manga: Manga, call: TrackerCall): BulkTrackItem {
		val type = if (manga.source.isNovelSource) ScrobblerMangaType.NOVEL else ScrobblerMangaType.MANGA
		val found = LinkedHashMap<Long, ScrobblerManga>()
		var exact: ScrobblerManga? = null
		// The title first, then its look-alike spellings and alternative titles, only while nothing is clear
		for (query in TitleMatch.searchQueries(manga)) {
			call { scrobbler.findManga(query, 0, type).forEach { found.putIfAbsent(it.id, it) } }
			exact = TitleMatch.pick(manga, found.values.toList())
			if (exact != null) break
		}
		val results = found.values.toList()
		// Shikimori's search only returns comics, so a novel's "exact" match is its manga: never pre-tick that
		if (type.isNovel && scrobbler.scrobblerService == ScrobblerService.SHIKIMORI) exact = null
		// The nearest entry leads the list when nothing is clear; ones that cannot be the same work (another
		// type, Boys' Love against Girls' Love) go last. All stay saved, so tapping the row still shows them.
		val closest = exact ?: TitleMatch.closest(manga, results)
		val ordered = results.partition { !TitleMatch.conflicts(manga, it) }.let { it.first + it.second }
		val candidates = (listOfNotNull(closest) + ordered).distinctBy { it.id }
		return when {
			closest == null -> manga.toItem(Match.NOT_FOUND, candidates)
			exact == null -> manga.toItem(Match.UNSURE, candidates)
			else -> {
				val otherId = db.getScrobblingDao().findMangaIdByTarget(scrobbler.scrobblerService.id, exact.id)
				if (otherId == null) {
					manga.toItem(Match.EXACT, candidates, isChecked = true)
				} else {
					manga.toItem(Match.DUPLICATE, candidates, duplicateOf = db.getMangaDao().find(otherId)?.manga?.title)
				}
			}
		}
	}

	private suspend fun link(scrobbler: Scrobbler) {
		val call = pacedCall(scrobbler.scrobblerService)
		val queue = store.state.value.items.filter { it.isChecked && it.link != LinkState.LINKED }
		for (queued in queue) {
			if (!scrobbler.isEnabled) return
			// The user may have unticked or relinked it while the run was going
			val item = store.state.value.items.find { it.mangaId == queued.mangaId }
			if (item == null || !item.isChecked || item.link == LinkState.LINKED) continue
			val target = item.choice ?: continue
			val result = runCatchingCancellable {
				val manga = checkNotNull(mangaDataRepository.findMangaById(item.mangaId, withChapters = true))
				linkScrobblerUseCase(scrobbler, manga, target.id, call, isBulk = true)
			}.onFailure {
				it.printStackTraceDebug()
			}
			store.updateItem(item.mangaId) {
				it.copy(
					// The row shows what was really linked, even if another result was picked meanwhile
					candidates = if (result.isSuccess) listOf(target) + it.candidates.filterNot { c -> c.id == target.id } else it.candidates,
					link = if (result.isSuccess) LinkState.LINKED else LinkState.FAILED,
					isNew = result.getOrDefault(false),
				)
			}
			updateProgressNotification(R.string.bulk_track_linking)
		}
		store.update { it.copy(phase = Phase.DONE) }
		val linked = store.state.value.items.count { it.link == LinkState.LINKED }
		notifyDone(
			title = R.string.bulk_track_link_done,
			text = applicationContext.resources.getQuantityString(R.plurals.bulk_track_linked, linked, linked),
		)
	}

	private fun Manga.toItem(
		match: Match,
		candidates: List<ScrobblerManga>,
		isChecked: Boolean = false,
		duplicateOf: String? = null,
	) = BulkTrackItem(
		mangaId = id,
		title = title,
		coverUrl = coverUrl,
		source = source.name,
		match = match,
		candidates = candidates.take(MAX_CANDIDATES).map { it.toCandidate() },
		isChecked = isChecked,
		duplicateOf = duplicateOf,
	)

	/**
	 * Every call waits for the shared tracker limiter, which keeps budget for what the user does by hand.
	 * If the tracker still says "slow down" (or the limiter is holding back for a long timeout), the call
	 * waits as long as asked and tries again, so a run never skips titles over it.
	 */
	private fun pacedCall(service: ScrobblerService): TrackerCall = { block ->
		var attempt = 0
		while (true) {
			try {
				limiter.awaitBackground(service)
				block()
				break
			} catch (e: TrackerRateLimitedException) {
				if (++attempt > MAX_RETRIES) throw e
				delay((e.retryAfterSeconds * 1_000L).coerceIn(1_000L, MAX_RETRY_DELAY))
			} catch (e: TooManyRequestExceptions) {
				if (++attempt > MAX_RETRIES) throw e
				delay(e.getRetryDelay().takeIf { it > 0 } ?: DEFAULT_RETRY_DELAY)
			}
		}
	}

	override suspend fun getForegroundInfo(): ForegroundInfo {
		val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
			.setName(applicationContext.getString(R.string.bulk_track))
			.setShowBadge(false)
			.setVibrationEnabled(false)
			.setSound(null, null)
			.setLightsEnabled(false)
			.build()
		notificationManager.createNotificationChannel(channel)
		val isLinking = store.state.value.phase == Phase.LINKING
		val notification = buildProgressNotification(if (isLinking) R.string.bulk_track_linking else R.string.bulk_track_scanning)
		return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			ForegroundInfo(FOREGROUND_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
		} else {
			ForegroundInfo(FOREGROUND_ID, notification)
		}
	}

	private fun buildProgressNotification(title: Int) = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
		.setContentTitle(applicationContext.getString(title))
		.setPriority(NotificationCompat.PRIORITY_MIN)
		.setCategory(NotificationCompat.CATEGORY_PROGRESS)
		.setSilent(true)
		.setOngoing(true)
		.setOnlyAlertOnce(true)
		.setSmallIcon(R.drawable.general_notification)
		.setContentIntent(screenIntent())
		.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
		.addAction(
			appcompatR.drawable.abc_ic_clear_material,
			applicationContext.getString(android.R.string.cancel),
			workManager.createCancelPendingIntent(id),
		).apply {
			val progress = store.state.value.progress()
			setProgress(progress.total, progress.done, progress.total == 0)
		}.build()

	private fun updateProgressNotification(title: Int) {
		if (applicationContext.checkNotificationPermission(CHANNEL_ID)) {
			notificationManager.notify(FOREGROUND_ID, buildProgressNotification(title))
		}
	}

	private fun notifyDone(title: Int, text: String) {
		if (!applicationContext.checkNotificationPermission(CHANNEL_ID)) return
		val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
			.setContentTitle(applicationContext.getString(title))
			.setContentText(text)
			.setSmallIcon(R.drawable.general_notification)
			.setAutoCancel(true)
			.setContentIntent(screenIntent())
			.build()
		notificationManager.notify(DONE_ID, notification)
	}

	private fun screenIntent() = PendingIntentCompat.getActivity(
		applicationContext,
		0,
		AppRouter.bulkTrackIntent(applicationContext),
		0,
		false,
	)

	companion object {

		private const val NAME = "bulk_track"
		private const val CHANNEL_ID = "bulk_track"
		// 41 and 42 belong to backups, TTS and Kotatsu migration
		private const val FOREGROUND_ID = 51
		private const val DONE_ID = 52
		private const val MAX_CANDIDATES = 8
		// About a minute's lockout each time, so this rides out roughly 20 minutes of a busy tracker
		private const val MAX_RETRIES = 20
		private const val DEFAULT_RETRY_DELAY = 60_000L
		private const val MAX_RETRY_DELAY = 300_000L
		private const val MAX_ERRORS_IN_ROW = 3

		fun start(workManager: WorkManager) {
			val request = OneTimeWorkRequestBuilder<BulkTrackWorker>()
				.setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
				.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
				.build()
			// The step to run lives in the store, so a new run always takes over from an old one
			workManager.enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
		}

		fun cancel(workManager: WorkManager) {
			workManager.cancelUniqueWork(NAME)
		}

		/** Whether a run is going or waiting (for a network connection, say). */
		fun observeIsActive(workManager: WorkManager): Flow<Boolean> =
			workManager.getWorkInfosForUniqueWorkFlow(NAME).map { infos -> infos.any { !it.state.isFinished } }
	}
}

/** Library titles in the session's categories that are neither linked to its tracker nor scanned yet. */
suspend fun MangaDatabase.scanQueue(state: BulkTrackState): List<Long> {
	val linked = getScrobblingDao().findMangaIds(state.service).toHashSet()
	// A search that failed counts as not scanned, so continuing tries it again
	val scanned = state.items.filter { it.match != Match.ERROR }.mapTo(HashSet()) { it.mangaId }
	return getFavouritesDao().findMangaIdsInCategories(state.categoryIds).filter { it !in linked && it !in scanned }
}

fun ScrobblerManga.toCandidate() = BulkTrackCandidate(
	id = id,
	name = name,
	cover = cover,
	url = url,
	kind = kind,
	year = year,
	chapters = chapters,
)

/** Done / total for the step the session is on. */
fun BulkTrackState.progress(): BulkTrackProgress = when (phase) {
	Phase.LINKING, Phase.DONE -> {
		val queued = items.filter { it.isChecked || it.link != LinkState.NONE }
		BulkTrackProgress(done = queued.count { it.link != LinkState.NONE }, total = queued.size)
	}

	else -> BulkTrackProgress(done = items.size, total = scanTotal.coerceAtLeast(items.size))
}

data class BulkTrackProgress(val done: Int, val total: Int)
