package org.koitharu.kotatsu.scrobbling.common.domain.model

/** One title of the user's own list on a tracker, with the status and progress the tracker holds for it. */
data class TrackerListEntry(
	val manga: ScrobblerManga,
	/** The status as the service names it; [Scrobbler] turns it into a [ScrobblingStatus]. */
	val status: String?,
	val chapter: Int,
)
