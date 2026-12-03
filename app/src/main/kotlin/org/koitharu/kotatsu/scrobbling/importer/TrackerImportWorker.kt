package org.koitharu.kotatsu.scrobbling.importer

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
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.appcompat.R as appcompatR
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import org.koitharu.kotatsu.core.util.ext.trySetForeground

/**
 * Runs the scan or the add of [TrackerImporter] in the background, so it carries on with the app closed.
 * The progress lives in the importer's session, which this only mirrors into a notification.
 */
@HiltWorker
class TrackerImportWorker @AssistedInject constructor(
	@Assisted context: Context,
	@Assisted params: WorkerParameters,
	private val importer: TrackerImporter,
	private val workManager: WorkManager,
) : CoroutineWorker(context, params) {

	private val notificationManager by lazy { NotificationManagerCompat.from(applicationContext) }

	override suspend fun doWork(): Result {
		trySetForeground()
		try {
			coroutineScope {
				val progress = launch {
					importer.session.sample(NOTIFICATION_INTERVAL_MS).collect { updateProgress(it) }
				}
				try {
					when (inputData.getString(KEY_KIND)) {
						KIND_ADD -> importer.performAdd()
						else -> importer.performScan(
							services = inputData.getIntArray(KEY_SERVICES)?.toSet().orEmpty(),
							statuses = inputData.getNullableStringArray(KEY_STATUSES)?.filterNotNull()?.toSet().orEmpty(),
						)
					}
				} finally {
					progress.cancel()
				}
			}
		} finally {
			notificationManager.cancel(FOREGROUND_ID)
		}
		notifyDone(importer.session.value)
		return Result.success()
	}

	override suspend fun getForegroundInfo(): ForegroundInfo {
		val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
			.setName(applicationContext.getString(R.string.tracker_import))
			.setShowBadge(false)
			.setVibrationEnabled(false)
			.setSound(null, null)
			.setLightsEnabled(false)
			.build()
		notificationManager.createNotificationChannel(channel)
		val notification = buildProgressNotification(importer.session.value)
		return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			ForegroundInfo(FOREGROUND_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
		} else {
			ForegroundInfo(FOREGROUND_ID, notification)
		}
	}

	private fun buildProgressNotification(session: ImportSession) = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
		.setContentTitle(applicationContext.getString(R.string.tracker_import))
		.setContentText(progressText(session))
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
		)
		.setProgress(session.total, session.done, session.total == 0)
		.build()

	private fun progressText(session: ImportSession): String = applicationContext.getString(
		if (session.phase == ImportPhase.ADDING) R.string.tracker_import_adding_progress else R.string.bulk_track_scanning_progress,
		session.done,
		session.total,
	)

	private fun updateProgress(session: ImportSession) {
		if (applicationContext.checkNotificationPermission(CHANNEL_ID)) {
			notificationManager.notify(FOREGROUND_ID, buildProgressNotification(session))
		}
	}

	private fun notifyDone(session: ImportSession) {
		if (!applicationContext.checkNotificationPermission(CHANNEL_ID)) return
		val text = if (session.phase == ImportPhase.DONE) {
			applicationContext.resources.getQuantityString(R.plurals.tracker_import_added, session.added, session.added)
		} else {
			applicationContext.getString(R.string.tracker_import_scan_done, session.items.size)
		}
		val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
			.setContentTitle(applicationContext.getString(R.string.tracker_import))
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
		AppRouter.trackerImportIntent(applicationContext),
		0,
		false,
	)

	companion object {

		private const val NAME = "tracker_import"
		private const val CHANNEL_ID = "tracker_import"
		// 51 and 52 belong to Link your library
		private const val FOREGROUND_ID = 53
		private const val DONE_ID = 54
		private const val NOTIFICATION_INTERVAL_MS = 1_000L
		private const val KEY_KIND = "kind"
		private const val KEY_SERVICES = "services"
		private const val KEY_STATUSES = "statuses"
		private const val KIND_SCAN = "scan"
		private const val KIND_ADD = "add"

		fun startScan(workManager: WorkManager, services: Set<Int>, statuses: Set<String>) = enqueue(
			workManager,
			Data.Builder()
				.putString(KEY_KIND, KIND_SCAN)
				.putIntArray(KEY_SERVICES, services.toIntArray())
				.putStringArray(KEY_STATUSES, statuses.toTypedArray())
				.build(),
		)

		fun startAdd(workManager: WorkManager) = enqueue(workManager, Data.Builder().putString(KEY_KIND, KIND_ADD).build())

		fun cancel(workManager: WorkManager) {
			workManager.cancelUniqueWork(NAME)
		}

		private fun enqueue(workManager: WorkManager, data: Data) {
			val request = OneTimeWorkRequestBuilder<TrackerImportWorker>()
				.setInputData(data)
				.setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
				.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
				.build()
			workManager.enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
		}
	}
}
