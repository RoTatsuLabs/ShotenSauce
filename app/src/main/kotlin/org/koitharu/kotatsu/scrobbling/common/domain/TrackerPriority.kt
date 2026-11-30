package org.koitharu.kotatsu.scrobbling.common.domain

import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService

/** The order the trackers win in when they disagree, stored as comma separated service ids. */
object TrackerPriority {

	val DEFAULT: List<ScrobblerService> = listOf(
		ScrobblerService.ANILIST,
		ScrobblerService.MAL,
		ScrobblerService.KITSU,
		ScrobblerService.SHIKIMORI,
		ScrobblerService.COMICK,
		ScrobblerService.MANGABAKA,
	)

	val DEFAULT_STRING: String = serialize(DEFAULT)

	/** The saved order, with any service it does not mention added at the end. */
	fun parse(value: String?): List<ScrobblerService> {
		val saved = value.orEmpty().split(',').mapNotNull { part ->
			part.trim().toIntOrNull()?.let { id -> ScrobblerService.entries.find { it.id == id } }
		}.distinct()
		return saved + DEFAULT.filterNot { it in saved } + ScrobblerService.entries.filterNot { it in saved || it in DEFAULT }
	}

	fun serialize(order: List<ScrobblerService>): String = order.joinToString(",") { it.id.toString() }
}
