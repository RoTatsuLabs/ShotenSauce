package org.koitharu.kotatsu.backup.local.ui.backup

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.widget.Toast
import androidx.annotation.CheckResult
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.backup.local.data.LocalBackupRepository
import org.koitharu.kotatsu.backup.local.domain.BackupJobs
import org.koitharu.kotatsu.backup.local.domain.BackupSection
import org.koitharu.kotatsu.backup.local.ui.BaseBackupRestoreService
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.util.CompositeResult
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.toUriOrNull
import org.koitharu.kotatsu.core.util.progress.Progress
import java.io.FileNotFoundException
import java.util.zip.ZipOutputStream
import javax.inject.Inject

@AndroidEntryPoint
@SuppressLint("InlinedApi")
class BackupService : BaseBackupRestoreService() {

	override val notificationTag = TAG
	override val isRestoreService = false

	@Inject
	lateinit var repository: LocalBackupRepository

	override suspend fun IntentJobContext.processIntent(intent: Intent) {
		setForeground(
			FOREGROUND_NOTIFICATION_ID,
			buildNotification(Progress.INDETERMINATE),
			ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
		)
		val destination = intent.getStringExtra(AppRouter.KEY_DATA)?.toUriOrNull()
			?: throw FileNotFoundException()
		val sections = intent.getStringArrayExtra(KEY_SECTIONS)
			?.mapNotNullTo(HashSet()) { BackupSection.byEntryName(it) }
			?: BackupSection.entries.toSet()
		runExclusive(BackupJobs.Kind.BACKUP) {
			val progress = MutableStateFlow(Progress.INDETERMINATE)
			val progressUpdateJob = launch {
				progress.collect {
					BackupJobs.update(it)
					if (applicationContext.checkNotificationPermission(CHANNEL_ID)) {
						notificationManager.notify(FOREGROUND_NOTIFICATION_ID, buildNotification(it))
					}
				}
			}
			try {
				val stream = contentResolver.openOutputStream(destination) ?: throw FileNotFoundException()
				ZipOutputStream(stream.buffered(64 * 1024)).use { output ->
					repository.createBackup(output, progress, sections)
				}
			} catch (e: Throwable) {
				try {
					DocumentFile.fromSingleUri(applicationContext, destination)?.delete()
				} catch (e2: Throwable) {
					e.addSuppressed(e2)
				}
				throw e
			}
			progressUpdateJob.cancelAndJoin()
			contentResolver.notifyChange(destination, null)
			showResultNotification(destination, CompositeResult.success())
			withContext(Dispatchers.Main) {
				Toast.makeText(this@BackupService, R.string.backup_saved, Toast.LENGTH_SHORT).show()
			}
		}
	}

	private fun IntentJobContext.buildNotification(progress: Progress) =
		buildProgressNotification(R.string.creating_backup, android.R.drawable.stat_sys_upload, progress)

	companion object {

		private const val TAG = "BACKUP"
		private const val FOREGROUND_NOTIFICATION_ID = 33
		private const val KEY_SECTIONS = "sections"

		@CheckResult
		fun start(context: Context, uri: Uri, sections: Set<BackupSection>? = null): Boolean = try {
			val intent = Intent(context, BackupService::class.java)
			intent.putExtra(AppRouter.KEY_DATA, uri.toString())
			if (sections != null) {
				intent.putExtra(KEY_SECTIONS, sections.map { it.entryName }.toTypedArray())
			}
			ContextCompat.startForegroundService(context, intent)
			true
		} catch (e: Exception) {
			e.printStackTraceDebug()
			false
		}
	}
}
