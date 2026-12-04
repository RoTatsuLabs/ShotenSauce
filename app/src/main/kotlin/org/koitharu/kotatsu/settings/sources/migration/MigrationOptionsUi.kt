package org.koitharu.kotatsu.settings.sources.migration

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.alternatives.domain.EntryStatus
import org.koitharu.kotatsu.alternatives.domain.MatchConfidence
import org.koitharu.kotatsu.alternatives.domain.MigrationOptions
import org.koitharu.kotatsu.alternatives.domain.MigrationReport
import org.koitharu.kotatsu.alternatives.domain.ReportEntry
import org.koitharu.kotatsu.settings.compose.SettingsSwitch

/** Collapsible block on the sources step: copy or replace, what to carry over, and how to search. */
@Composable
internal fun MigrationOptionsPanel(
	options: MigrationOptions,
	isManualReview: Boolean,
	onChange: (MigrationOptions) -> Unit,
	onOpenPresets: () -> Unit,
) {
	var expanded by remember { mutableStateOf(false) }
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable { expanded = !expanded }
			.padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text = stringResource(R.string.migration_options),
			style = MaterialTheme.typography.bodyLarge,
			color = MaterialTheme.colorScheme.onSurface,
			modifier = Modifier.weight(1f),
		)
		TextButton(onClick = onOpenPresets) {
			Text(stringResource(R.string.migration_presets))
		}
		Text(
			text = if (expanded) "▴" else "▾",
			style = MaterialTheme.typography.titleMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
	if (expanded) {
		OptionSwitchRow(
			title = R.string.migration_opt_copy,
			summary = R.string.migration_opt_copy_summary,
			checked = options.copy,
			onChange = { onChange(options.copy(copy = it)) },
		)
		OptionSwitchRow(
			title = R.string.migration_opt_progress,
			summary = R.string.migration_opt_progress_summary,
			checked = options.progress,
			onChange = { onChange(options.copy(progress = it)) },
		)
		OptionSwitchRow(
			title = R.string.migration_opt_prefs,
			summary = R.string.migration_opt_prefs_summary,
			checked = options.preferences,
			onChange = { onChange(options.copy(preferences = it)) },
		)
		OptionSwitchRow(
			title = R.string.migration_opt_remove_downloads,
			summary = R.string.migration_opt_remove_downloads_summary,
			checked = options.removeDownloads,
			onChange = { onChange(options.copy(removeDownloads = it)) },
		)
		OptionSwitchRow(
			title = R.string.migration_opt_deep,
			summary = R.string.migration_opt_deep_summary,
			checked = options.deepSearch,
			onChange = { onChange(options.copy(deepSearch = it)) },
		)
		OptionSwitchRow(
			title = R.string.migration_opt_chapters,
			summary = R.string.migration_opt_chapters_summary,
			checked = options.prioritizeChapters,
			onChange = { onChange(options.copy(prioritizeChapters = it)) },
		)
		OutlinedTextField(
			value = options.extraQuery.orEmpty(),
			onValueChange = { onChange(options.copy(extraQuery = it.ifBlank { null })) },
			label = { Text(stringResource(R.string.migration_opt_query)) },
			singleLine = true,
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 24.dp, vertical = 8.dp),
		)
		if (!isManualReview) {
			Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
				Text(
					text = stringResource(R.string.migration_opt_confidence),
					style = MaterialTheme.typography.bodyLarge,
					color = MaterialTheme.colorScheme.onSurface,
				)
				Text(
					text = stringResource(R.string.migration_opt_confidence_summary),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				Spacer(Modifier.padding(top = 8.dp))
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					for (level in MatchConfidence.entries) {
						FilterChip(
							selected = options.minConfidence == level,
							onClick = { onChange(options.copy(minConfidence = level)) },
							label = { Text(stringResource(level.label())) },
						)
					}
				}
			}
		}
	}
	HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

private fun MatchConfidence.label(): Int = when (this) {
	MatchConfidence.LOW -> R.string.migration_confidence_any
	MatchConfidence.MEDIUM -> R.string.migration_confidence_medium
	MatchConfidence.HIGH -> R.string.migration_confidence_high
}

@Composable
private fun OptionSwitchRow(
	title: Int,
	summary: Int,
	checked: Boolean,
	onChange: (Boolean) -> Unit,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable { onChange(!checked) }
			.padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Column(modifier = Modifier.weight(1f)) {
			Text(
				text = stringResource(title),
				style = MaterialTheme.typography.bodyLarge,
				color = MaterialTheme.colorScheme.onSurface,
			)
			Text(
				text = stringResource(summary),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
		}
		Spacer(Modifier.width(12.dp))
		SettingsSwitch(checked = checked, onCheckedChange = onChange)
	}
}

/** Saved setups: tap one to load it, or save the current sources and options under a name. */
@Composable
internal fun PresetDialog(
	presets: List<MigrationPreset>,
	onApply: (MigrationPreset) -> Unit,
	onDelete: (String) -> Unit,
	onSave: (String) -> Unit,
	onDismiss: () -> Unit,
) {
	var name by remember { mutableStateOf("") }
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(stringResource(R.string.migration_presets)) },
		text = {
			Column {
				Row(verticalAlignment = Alignment.CenterVertically) {
					OutlinedTextField(
						value = name,
						onValueChange = { name = it },
						label = { Text(stringResource(R.string.migration_preset_name)) },
						singleLine = true,
						modifier = Modifier.weight(1f),
					)
					Spacer(Modifier.width(8.dp))
					Button(
						onClick = {
							onSave(name)
							name = ""
						},
						enabled = name.isNotBlank(),
					) {
						Text(stringResource(R.string.save))
					}
				}
				Spacer(Modifier.padding(top = 12.dp))
				if (presets.isEmpty()) {
					Text(
						text = stringResource(R.string.migration_preset_empty),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				} else {
					LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
						items(presets, key = { it.name }) { preset ->
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.clickable {
										onApply(preset)
										onDismiss()
									},
								verticalAlignment = Alignment.CenterVertically,
							) {
								Text(
									text = preset.name,
									style = MaterialTheme.typography.bodyLarge,
									color = MaterialTheme.colorScheme.onSurface,
									maxLines = 1,
									overflow = TextOverflow.Ellipsis,
									modifier = Modifier
										.weight(1f)
										.padding(vertical = 12.dp),
								)
								TextButton(onClick = { onDelete(preset.name) }) {
									Text(stringResource(R.string.delete))
								}
							}
						}
					}
				}
			}
		},
		confirmButton = {
			TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
		},
	)
}

/** What the last migration did, with undo and a retry for the entries that failed or found nothing. */
@Composable
internal fun MigrationReportCard(
	report: MigrationReport,
	onDetails: () -> Unit,
	onRetry: () -> Unit,
	onUndoAll: () -> Unit,
	onDismiss: () -> Unit,
) {
	val done = report.count(EntryStatus.MIGRATED) + report.count(EntryStatus.COPIED)
	val unmatched = report.count(EntryStatus.NO_MATCH) + report.count(EntryStatus.LOW_CONFIDENCE)
	Surface(
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		shape = MaterialTheme.shapes.large,
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 16.dp, vertical = 8.dp),
	) {
		Column(modifier = Modifier.padding(16.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(
					text = stringResource(R.string.migration_report_title),
					style = MaterialTheme.typography.titleSmall,
					color = MaterialTheme.colorScheme.onSurface,
					modifier = Modifier.weight(1f),
				)
				TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
			}
			Text(
				text = stringResource(R.string.migration_summary, done, unmatched, report.count(EntryStatus.FAILED)),
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
			)
			Spacer(Modifier.padding(top = 8.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				OutlinedButton(onClick = onDetails) { Text(stringResource(R.string.details)) }
				if (report.retryable.isNotEmpty()) {
					OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.migration_retry_failed)) }
				}
				if (report.undoable.isNotEmpty()) {
					OutlinedButton(onClick = onUndoAll) { Text(stringResource(R.string.migration_undo_all)) }
				}
			}
		}
	}
}

@Composable
internal fun MigrationReportDialog(
	report: MigrationReport,
	onUndo: (ReportEntry) -> Unit,
	onDismiss: () -> Unit,
) {
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(stringResource(R.string.migration_report_title)) },
		text = {
			LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
				items(report.entries, key = { it.mangaId }) { entry ->
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.padding(vertical = 6.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Column(modifier = Modifier.weight(1f)) {
							Text(
								text = entry.title,
								style = MaterialTheme.typography.bodyLarge,
								color = MaterialTheme.colorScheme.onSurface,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
							)
							val target = listOfNotNull(
								entry.toSource,
								entry.score?.let { stringResource(R.string.migration_match_percent, (it * 100).toInt()) },
							).joinToString(" · ")
							Text(
								text = listOf(stringResource(entry.status.label()), target)
									.filter { it.isNotEmpty() }
									.joinToString(" · "),
								style = MaterialTheme.typography.bodySmall,
								color = if (entry.status == EntryStatus.FAILED) {
									MaterialTheme.colorScheme.error
								} else {
									MaterialTheme.colorScheme.onSurfaceVariant
								},
								maxLines = 2,
								overflow = TextOverflow.Ellipsis,
							)
						}
						if (entry.snapshot != null) {
							TextButton(onClick = { onUndo(entry) }) { Text(stringResource(R.string.undo)) }
						}
					}
				}
			}
		},
		confirmButton = {
			TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
		},
	)
}

private fun EntryStatus.label(): Int = when (this) {
	EntryStatus.MIGRATED -> R.string.migration_status_migrated
	EntryStatus.COPIED -> R.string.migration_status_copied
	EntryStatus.NO_MATCH -> R.string.nothing_found
	EntryStatus.LOW_CONFIDENCE -> R.string.migration_status_low
	EntryStatus.FAILED -> R.string.error_occurred
	EntryStatus.UNDONE -> R.string.migration_undone
}
