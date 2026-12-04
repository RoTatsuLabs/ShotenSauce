package org.koitharu.kotatsu.alternatives.domain

import kotlinx.coroutines.flow.MutableStateFlow

enum class EntryStatus { MIGRATED, COPIED, NO_MATCH, LOW_CONFIDENCE, FAILED, UNDONE }

/** One library entry in a finished batch. [snapshot] is what undoing it needs and is gone once undone. */
data class ReportEntry(
	val mangaId: Long,
	val title: String,
	val status: EntryStatus,
	val toTitle: String? = null,
	val toSource: String? = null,
	val score: Float? = null,
	val snapshot: MigrationSnapshot? = null,
)

/** The last batch, kept for the migration screen to show, retry and undo. Lives as long as the process. */
class MigrationReport(
	val entries: List<ReportEntry>,
	val targets: List<String>,
	val options: MigrationOptions,
) {
	val retryable: List<ReportEntry>
		get() = entries.filter { it.status == EntryStatus.FAILED || it.status == EntryStatus.NO_MATCH }

	val undoable: List<ReportEntry>
		get() = entries.filter { it.snapshot != null && (it.status == EntryStatus.MIGRATED || it.status == EntryStatus.COPIED) }

	fun withUndone(ids: Set<Long>) = MigrationReport(
		entries = entries.map {
			if (it.mangaId in ids && it.snapshot != null) it.copy(status = EntryStatus.UNDONE, snapshot = null) else it
		},
		targets = targets,
		options = options,
	)

	fun count(status: EntryStatus) = entries.count { it.status == status }

	companion object {
		val last = MutableStateFlow<MigrationReport?>(null)
	}
}
