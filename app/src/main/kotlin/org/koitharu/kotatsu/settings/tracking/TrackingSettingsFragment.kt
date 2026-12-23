package org.koitharu.kotatsu.settings.tracking

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.scrobbling.autotrack.AutoTrackStore
import org.koitharu.kotatsu.scrobbling.autotrack.AutoTrackWorker
import org.koitharu.kotatsu.scrobbling.autotrack.AutoTracker
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackFragment
import org.koitharu.kotatsu.scrobbling.common.domain.TrackerPriority
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.TrackerTitleLanguage
import org.koitharu.kotatsu.scrobbling.common.ui.ScrobblerAuthHelper
import org.koitharu.kotatsu.settings.TrackerPrioritySettingsFragment
import org.koitharu.kotatsu.settings.SettingsActivity
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.ListSettingsItem
import org.koitharu.kotatsu.settings.compose.NavigationSettingsItem
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.ChoiceDialog
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsGroupScope
import org.koitharu.kotatsu.settings.compose.SettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SettingsSwitch
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberIntPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import javax.inject.Inject
import androidx.compose.animation.AnimatedVisibility
import org.koitharu.kotatsu.core.ui.compose.InfoBlock

@AndroidEntryPoint
class TrackingSettingsFragment : BaseComposeSettingsFragment(R.string.tracking_options) {

	@Inject
	lateinit var autoTracker: AutoTracker

	@Inject
	lateinit var autoTrackScheduler: AutoTrackWorker.Scheduler

	@Inject
	lateinit var autoTrackStore: AutoTrackStore

	@Inject
	lateinit var database: MangaDatabase

	@Inject
	lateinit var scrobblerAuthHelper: ScrobblerAuthHelper

	private val autoTrackStatus = MutableStateFlow<String?>(null)
	private val reviewCount = MutableStateFlow(0)
	private val autoTrackProgress = MutableStateFlow<AutoTrackWorker.Progress?>(null)

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				val status by autoTrackStatus.collectAsState()
				val reviewTotal by reviewCount.collectAsState()
				val progress by autoTrackProgress.collectAsState()
				// Opened fresh each time, so it already reflects the trackers signed in on the Services screen
				val tracked = remember { ScrobblerService.entries.filter { scrobblerAuthHelper.isAuthorized(it) }.toSet() }
				val info by isHelpVisible.collectAsState()
				TrackingScreen(
					isInfoOpen = info,
					tracked = tracked,
					autoTrackStatus = status,
					autoTrackProgress = progress,
					reviewCount = reviewTotal,
					onTrackUntracked = ::resendProgress,
					onOpenBulkTrack = {
						(activity as? SettingsActivity)?.openFragment(
							BulkTrackFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
					onCancelTrack = { viewLifecycleOwner.lifecycleScope.launch { autoTrackScheduler.stop() } },
					onOpenImport = {
						(activity as? SettingsActivity)?.openFragment(
							TrackerImportSettingsFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
					onOpenPriority = {
						(activity as? SettingsActivity)?.openFragment(
							TrackerPrioritySettingsFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
					onOpenSmartCategories = {
						(activity as? SettingsActivity)?.openFragment(
							SmartCategoriesSettingsFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
					onOpenSmartStatus = {
						(activity as? SettingsActivity)?.openFragment(
							SmartStatusSettingsFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
					onOpenReview = {
						(activity as? SettingsActivity)?.openFragment(
							TrackReviewFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
				)
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		addInfoButton()
		// Picking an entry by hand (or un-favouriting) changes the review list while this screen stays open
		database.invalidationTracker.createFlow("scrobblings", "favourites").observe(viewLifecycleOwner) {
			reviewCount.value = autoTracker.pendingReview().size
		}
		autoTrackScheduler.observe().observe(viewLifecycleOwner) { progress ->
			reviewCount.value = autoTracker.pendingReview().size
			autoTrackProgress.value = progress
			autoTrackStatus.value = when {
				progress == null -> autoTrackStore.lastSummary?.let {
					getString(R.string.auto_track_summary, it.tracked, it.needsReview, it.failed)
				} ?: getString(R.string.auto_track_idle)

				progress.isWaiting -> getString(R.string.auto_track_waiting)
				else -> getString(R.string.auto_track_progress, progress.done, progress.total)
			}
		}
	}

	override fun onResume() {
		super.onResume()
		viewLifecycleOwner.lifecycleScope.launch {
			reviewCount.value = withContext(Dispatchers.Default) { autoTracker.pendingReview().size }
		}
	}

	private fun showInfo(@StringRes title: Int, message: String) {
		val context = context ?: return
		showConfirmDialog(
			context = context,
			icon = R.drawable.ic_sync,
			title = context.getString(title),
			message = message,
			onConfirm = {},
		)
	}

	/** Picks every favourite up again: tracked ones get their progress sent once more, loose ones a search. */
	private fun resendProgress() {
		viewLifecycleOwner.lifecycleScope.launch {
			if (autoTracker.enabledScrobblers.isEmpty()) {
				showInfo(R.string.auto_track_resend, getString(R.string.auto_track_no_trackers))
				return@launch
			}
			autoTrackScheduler.start(scope = AutoTracker.Scope.ALL)
		}
	}
}

@Composable
private fun TrackingScreen(
	isInfoOpen: Boolean,
	tracked: Set<ScrobblerService>,
	autoTrackStatus: String?,
	autoTrackProgress: AutoTrackWorker.Progress?,
	reviewCount: Int,
	onTrackUntracked: () -> Unit,
	onOpenBulkTrack: () -> Unit,
	onCancelTrack: () -> Unit,
	onOpenImport: () -> Unit,
	onOpenPriority: () -> Unit,
	onOpenSmartCategories: () -> Unit,
	onOpenSmartStatus: () -> Unit,
	onOpenReview: () -> Unit,
) {
	var autoTrack by rememberBooleanPref(AppSettings.KEY_AUTO_TRACK_FAVOURITES, false)
	var autoPause by rememberBooleanPref(AppSettings.KEY_AUTO_PAUSE_STALE, false)
	var autoPauseDays by rememberIntPref(AppSettings.KEY_AUTO_PAUSE_DAYS, AppSettings.AUTO_PAUSE_DEFAULT_DAYS)
	var syncTrackers by rememberBooleanPref(AppSettings.KEY_TRACKER_SYNC, false)
	val priorityValue by rememberStringPref(AppSettings.KEY_TRACKER_PRIORITY, TrackerPriority.DEFAULT_STRING)
	val priority = TrackerPriority.parse(priorityValue)
	var trackerTitleLanguage by rememberStringPref(
		AppSettings.KEY_TRACKER_TITLE_LANGUAGE,
		TrackerTitleLanguage.ENGLISH.name,
	)
	val dialogContext = LocalContext.current
	var showPauseDialog by remember { mutableStateOf(false) }
	val pauseDayOptions = remember { listOf(30, 60, 90, 180) }
	if (showPauseDialog) {
		ChoiceDialog(
			title = stringResource(R.string.auto_pause_after),
			entries = pauseDayOptions.map { dialogContext.getString(R.string.auto_pause_days, it) },
			selectedIndex = pauseDayOptions.indexOf(autoPauseDays),
			onSelect = { index ->
				autoPauseDays = pauseDayOptions[index]
				autoPause = true
			},
			onDismiss = { showPauseDialog = false },
			icon = R.drawable.ic_history,
		)
	}

	SettingsScaffold {
		item {
			AnimatedVisibility(visible = isInfoOpen) {
				InfoBlock(text = stringResource(R.string.tracking_info))
			}
		}
		item {
			SettingsGroup {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.auto_track_favourites),
						subtitle = stringResource(R.string.auto_track_favourites_summary),
						checked = autoTrack,
						onCheckedChange = { autoTrack = it },
						icon = R.drawable.ic_heart_outline,
						shape = pos.shape,
						main = true,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = stringResource(R.string.tracking_section_progress)) {
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.smart_reading_status),
						subtitle = stringResource(R.string.smart_reading_status_summary),
						icon = R.drawable.ic_eye_check,
						shape = pos.shape,
						onClick = onOpenSmartStatus,
					)
				}
				item { pos ->
					// Split row: the row picks the number of days, the switch turns pausing on or off
					SettingsItem(
						title = stringResource(R.string.auto_pause_stale),
						subtitle = if (autoPause) {
							stringResource(R.string.auto_pause_stale_after_summary, autoPauseDays)
						} else {
							stringResource(R.string.auto_pause_stale_summary)
						},
						icon = R.drawable.ic_eye_off,
						shape = pos.shape,
						onClick = { showPauseDialog = true },
						trailing = {
							Row(verticalAlignment = Alignment.CenterVertically) {
								VerticalDivider(modifier = Modifier.height(32.dp))
								Spacer(Modifier.width(14.dp))
								SettingsSwitch(
									checked = autoPause,
									onCheckedChange = { autoPause = it },
								)
							}
						},
					)
				}
			}
		}
		val titleLanguageItem: SettingsGroupScope.() -> Unit = {
			item { pos ->
				val languages = TrackerTitleLanguage.entries
				ListSettingsItem(
					title = stringResource(R.string.tracker_title_language),
					entries = languages.map { stringResource(it.titleResId) },
					entryValues = languages.map { it.name },
					selectedValue = trackerTitleLanguage,
					onValueChange = { trackerTitleLanguage = it },
					icon = R.drawable.ic_tracker_language,
					shape = pos.shape,
				)
			}
		}
		// Nothing to reconcile with fewer than two trackers signed in
		if (tracked.size >= 2) item {
			SettingsGroup(title = stringResource(R.string.tracking_section_sync)) {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.sync_between_trackers),
						subtitle = stringResource(R.string.sync_between_trackers_summary),
						checked = syncTrackers,
						onCheckedChange = { syncTrackers = it },
						icon = R.drawable.ic_compare_arrows,
						shape = pos.shape,
					)
				}
				if (syncTrackers) {
					item { pos ->
						ActionSettingsItem(
							title = stringResource(R.string.tracker_priority),
							subtitle = priority.filter { it in tracked }
								.joinToString(" > ") { dialogContext.getString(it.titleResId) },
							icon = R.drawable.ic_sort,
							shape = pos.shape,
							onClick = onOpenPriority,
						)
					}
				}
				titleLanguageItem()
			}
		}
		if (tracked.size < 2) item {
			SettingsGroup { titleLanguageItem() }
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = stringResource(R.string.tracking_section_actions)) {
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.smart_categories),
						subtitle = stringResource(R.string.smart_categories_entry_summary),
						icon = R.drawable.ic_smart_category,
						shape = pos.shape,
						onClick = onOpenSmartCategories,
					)
				}
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.bulk_track),
						subtitle = stringResource(R.string.bulk_track_summary),
						icon = R.drawable.ic_bulk_track,
						shape = pos.shape,
						onClick = onOpenBulkTrack,
					)
				}
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.tracker_import),
						subtitle = stringResource(R.string.tracker_import_summary),
						icon = R.drawable.ic_download,
						shape = pos.shape,
						onClick = onOpenImport,
					)
				}
				item { pos ->
					SettingsItem(
						title = stringResource(R.string.auto_track_resend),
						subtitle = autoTrackStatus,
						icon = R.drawable.ic_restart,
						shape = pos.shape,
						// A pass is already running: starting another would only queue behind it
						onClick = { if (autoTrackProgress == null) onTrackUntracked() },
						below = if (autoTrackProgress != null) {
							{
								androidx.compose.foundation.layout.Row(
									verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
								) {
									if (autoTrackProgress.isWaiting || autoTrackProgress.total <= 0) {
										LinearProgressIndicator(modifier = Modifier.weight(1f))
									} else {
										LinearProgressIndicator(
											progress = { autoTrackProgress.done.toFloat() / autoTrackProgress.total },
											modifier = Modifier.weight(1f),
										)
									}
									androidx.compose.material3.TextButton(onClick = onCancelTrack) {
										androidx.compose.material3.Text(stringResource(android.R.string.cancel))
									}
								}
							}
						} else {
							null
						},
					)
				}
				if (reviewCount > 0) {
					item { pos ->
						NavigationSettingsItem(
							title = stringResource(R.string.auto_track_review),
							subtitle = pluralStringResource(R.plurals.auto_track_review_count, reviewCount, reviewCount),
							icon = R.drawable.ic_search,
							shape = pos.shape,
							onClick = onOpenReview,
						)
					}
				}
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
	}
}
