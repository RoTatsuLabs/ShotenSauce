package org.koitharu.kotatsu.settings.work

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.backup.local.ui.periodical.PeriodicalBackupWorker
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.extensions.install.ExtensionUpdateWorker
import org.koitharu.kotatsu.lnreader.LnPluginManager
import org.koitharu.kotatsu.scrobbling.autotrack.AutoPauseWorker
import org.koitharu.kotatsu.settings.about.AppUpdateWorker
import org.koitharu.kotatsu.suggestions.ui.SuggestionsWorker
import org.koitharu.kotatsu.tracker.work.TrackWorker
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkScheduleManager @Inject constructor(
	private val settings: AppSettings,
	private val suggestionScheduler: SuggestionsWorker.Scheduler,
	private val trackerScheduler: TrackWorker.Scheduler,
	private val backupScheduler: PeriodicalBackupWorker.Scheduler,
	private val extensionUpdateScheduler: ExtensionUpdateWorker.Scheduler,
	private val autoPauseScheduler: AutoPauseWorker.Scheduler,
	@ApplicationContext private val context: Context,
	private val appUpdateScheduler: AppUpdateWorker.Scheduler,
) : SharedPreferences.OnSharedPreferenceChangeListener {

	override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
		when (key) {
			AppSettings.KEY_TRACKER_ENABLED,
			AppSettings.KEY_TRACKER_FREQUENCY,
			AppSettings.KEY_TRACKER_WIFI_ONLY -> updateWorker(
				scheduler = trackerScheduler,
				isEnabled = settings.isTrackerEnabled,
				force = key != AppSettings.KEY_TRACKER_ENABLED,
			)

			AppSettings.KEY_SUGGESTIONS,
			AppSettings.KEY_SUGGESTIONS_WIFI_ONLY -> updateWorker(
				scheduler = suggestionScheduler,
				isEnabled = settings.isSuggestionsEnabled,
				force = key != AppSettings.KEY_SUGGESTIONS,
			)

			AppSettings.KEY_BACKUP_PERIODICAL_ENABLED,
			AppSettings.KEY_BACKUP_PERIODICAL_FREQ,
			AppSettings.KEY_BACKUP_PERIODICAL_OUTPUT,
			AppSettings.KEY_BACKUP_TELEGRAM_ENABLED,
			AppSettings.KEY_BACKUP_TELEGRAM_FREQ,
			AppSettings.KEY_BACKUP_TELEGRAM_CHAT_ID -> updateWorker(
				scheduler = backupScheduler,
				isEnabled = settings.isBackupWorkNeeded,
				force = true,
			)

			AppSettings.KEY_AUTO_PAUSE_STALE -> updateWorker(
				scheduler = autoPauseScheduler,
				isEnabled = settings.isAutoPauseStale,
				force = false,
			)

			AppSettings.KEY_APP_AUTO_UPDATE -> updateWorker(
				scheduler = appUpdateScheduler,
				isEnabled = appUpdateScheduler.isEnabled,
				force = false,
			)

			AppSettings.KEY_AUTO_UPDATE_EXTENSIONS,
			AppSettings.KEY_SHIZUKU_INSTALLER,
			AppSettings.KEY_EXTENSION_UPDATE_NOTIFICATIONS,
			AppSettings.KEY_PRIVATE_INSTALLER -> {
				val enabled = isExtensionUpdateWorkerNeeded()
				updateWorker(extensionUpdateScheduler, enabled, force = false)
				if (enabled) {
					processLifecycleScope.launch(Dispatchers.Default) {
			// Jobs left queued by the removed Google Drive sync would never run again.
			cancelLegacySyncWork()
						extensionUpdateScheduler.startNow()
					}
				}
			}
		}
	}

	private fun cancelLegacySyncWork() {
		val workManager = androidx.work.WorkManager.getInstance(context)
		workManager.cancelUniqueWork("gdrive_sync_periodic")
		workManager.cancelUniqueWork("gdrive_sync_soon")
	}

	fun init() {
		settings.subscribe(this)
		processLifecycleScope.launch(Dispatchers.Default) {
			updateWorkerImpl(trackerScheduler, settings.isTrackerEnabled, true)
			updateWorkerImpl(suggestionScheduler, settings.isSuggestionsEnabled, true)
			updateWorkerImpl(autoPauseScheduler, settings.isAutoPauseStale, force = false)
			updateWorkerImpl(
				scheduler = backupScheduler,
				isEnabled = settings.isBackupWorkNeeded,
				force = false,
			)
			val extensionUpdatesEnabled = isExtensionUpdateWorkerNeeded()
			updateWorkerImpl(appUpdateScheduler, appUpdateScheduler.isEnabled, force = false)
			// Forced, so the older once-a-day schedule is replaced.
			updateWorkerImpl(extensionUpdateScheduler, extensionUpdatesEnabled, force = true)
			if (extensionUpdatesEnabled) {
				extensionUpdateScheduler.startNow()
			}
		}
	}

	private fun isExtensionUpdateWorkerNeeded(): Boolean =
		settings.isAutoUpdateExtensionsEnabled || settings.isExtensionUpdateNotificationsEnabled

	private fun updateWorker(scheduler: PeriodicWorkScheduler, isEnabled: Boolean, force: Boolean) {
		processLifecycleScope.launch(Dispatchers.Default) {
			updateWorkerImpl(scheduler, isEnabled, force)
		}
	}

	private suspend fun updateWorkerImpl(scheduler: PeriodicWorkScheduler, isEnabled: Boolean, force: Boolean) {
		if (force || scheduler.isScheduled() != isEnabled) {
			if (isEnabled) {
				scheduler.schedule()
			} else {
				scheduler.unschedule()
			}
		}
	}
}
