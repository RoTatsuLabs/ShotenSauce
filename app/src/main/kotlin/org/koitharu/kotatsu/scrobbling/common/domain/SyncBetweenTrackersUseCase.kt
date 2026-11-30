package org.koitharu.kotatsu.scrobbling.common.domain

import dagger.Reusable
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import javax.inject.Inject

/**
 * Levels the trackers a title is linked to by the user's priority order: for each of chapter, rating
 * and status, the highest ranked tracker that has a value is the source, and the others take it.
 * A tracker that is already ahead on chapters keeps them.
 */
@Reusable
class SyncBetweenTrackersUseCase @Inject constructor(
	private val settings: AppSettings,
) {

	suspend operator fun invoke(remotes: List<Pair<Scrobbler, ScrobblingEntity>>) {
		if (!settings.isTrackerSyncEnabled || remotes.size < 2) {
			return
		}
		val order = settings.trackerPriority
		val ranked = remotes.sortedBy { (scrobbler, _) ->
			order.indexOf(scrobbler.scrobblerService).takeIf { it >= 0 } ?: Int.MAX_VALUE
		}
		val chapter = ranked.firstOrNull { (_, entity) -> entity.chapter > 0 }?.second?.chapter
		val rating = ranked.firstOrNull { (_, entity) -> entity.rating > 0f }?.second?.rating
		val status = ranked.firstNotNullOfOrNull { (scrobbler, entity) -> scrobbler.statusOf(entity.status) }
		for ((scrobbler, entity) in ranked) {
			runCatchingCancellable {
				scrobbler.adopt(entity.mangaId, chapter, rating, status)
			}.onFailure {
				it.printStackTraceDebug()
			}
		}
	}
}
