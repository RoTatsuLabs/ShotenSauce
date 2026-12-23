package org.koitharu.kotatsu.settings

import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import android.widget.Toast
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.secret.BackupPasswordException
import org.koitharu.kotatsu.secret.SecretBackup
import org.koitharu.kotatsu.secret.SecretAutoBackup
import org.koitharu.kotatsu.secret.SecretGate
import org.koitharu.kotatsu.secret.SecretImporter
import org.koitharu.kotatsu.secret.SecretSpace
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.InfoSettingsItem
import org.koitharu.kotatsu.settings.compose.ListSettingsItem
import org.koitharu.kotatsu.settings.compose.MultiChoiceDialog
import org.koitharu.kotatsu.settings.compose.SegmentedSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import javax.inject.Inject
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.collectAsState
import org.koitharu.kotatsu.core.ui.compose.InfoBlock

/** Settings of the secret space itself. Only reachable from inside the secret space. */
@AndroidEntryPoint
class SecretSettingsFragment : BaseComposeSettingsFragment(R.string.secret_space) {

	@Inject
	lateinit var secretImporter: SecretImporter

	private var backupPassword: CharArray? = null
	private val autoRevision = mutableIntStateOf(0)
	private var pendingDays = 7

	private val folderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
		uri?.let(::setUpAutoBackup)
	}

	private val exportLauncher = registerForActivityResult(
		ActivityResultContracts.CreateDocument("application/octet-stream"),
	) { uri -> uri?.let(::exportBackup) ?: clearPassword() }

	private val importLauncher = registerForActivityResult(
		ActivityResultContracts.OpenDocument(),
	) { uri -> uri?.let(::importBackup) ?: clearPassword() }

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				val info by isHelpVisible.collectAsState()
				SecretScreen(
					isInfoOpen = info,
					onImportFromMain = ::importFromMain,
					onChangePin = { SecretGate.changePin(requireActivity()) },
					onChangeCode = { SecretGate.changeCode(requireActivity()) },
					onUnlockMethod = { SecretGate.setBiometric(requireActivity(), it) },
					onLockNow = { SecretSpace.leave(requireActivity()) },
					onDelete = { SecretGate.deleteSpace(requireActivity()) },
					onDuress = { SecretGate.duressPin(requireActivity(), it) },
					onShowLog = { SecretGate.showLog(requireActivity(), it) },
					onExport = {
						SecretGate.askPassword(requireActivity(), confirm = true) { password ->
							backupPassword = password
							exportLauncher.launch("shotensauce-secret.ssbk")
						}
					},
					autoRevision = autoRevision.intValue,
					onAutoBackup = ::onAutoBackup,
					onImport = {
						MaterialAlertDialogBuilder(requireContext())
							.setMessage(R.string.secret_backup_import_confirm)
							.setNegativeButton(android.R.string.cancel, null)
							.setPositiveButton(android.R.string.ok) { _, _ ->
								SecretGate.askPassword(requireActivity(), confirm = false) { password ->
									backupPassword = password
									importLauncher.launch(arrayOf("*/*"))
								}
							}
							.show()
					},
				)
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		addInfoButton()
	}

	private fun onAutoBackup() {
		if (SecretSpace.isDecoy) return
		if (SecretAutoBackup.isEnabled) {
			val items = arrayOf(
				getString(R.string.secret_auto_backup_now),
				getString(R.string.secret_auto_backup_interval),
				getString(R.string.secret_auto_backup_turn_off),
			)
			MaterialAlertDialogBuilder(requireContext())
				.setTitle(R.string.secret_auto_backup)
				.setItems(items) { _, which ->
					when (which) {
						0 -> runAutoBackupNow()
						1 -> chooseInterval { days ->
							SecretAutoBackup.days = days
							autoRevision.intValue++
						}
						else -> {
							SecretAutoBackup.disable()
							autoRevision.intValue++
						}
					}
				}
				.show()
		} else {
			chooseInterval { days ->
				pendingDays = days
				folderLauncher.launch(null)
			}
		}
	}

	private fun chooseInterval(onChosen: (Int) -> Unit) {
		val options = listOf(
			1 to R.string.secret_auto_backup_daily,
			7 to R.string.secret_auto_backup_weekly,
			30 to R.string.secret_auto_backup_monthly,
		)
		MaterialAlertDialogBuilder(requireContext())
			.setTitle(R.string.secret_auto_backup_interval)
			.setItems(options.map { getString(it.second) }.toTypedArray()) { _, which -> onChosen(options[which].first) }
			.show()
	}

	private fun setUpAutoBackup(folder: Uri) {
		val context = requireContext().applicationContext
		context.contentResolver.takePersistableUriPermission(
			folder,
			Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
		)
		SecretGate.askPassword(requireActivity(), confirm = true) { password ->
			lifecycleScope.launch {
				withContext(Dispatchers.IO) { SecretAutoBackup.enable(folder, password, pendingDays) }
				password.fill(' ')
				autoRevision.intValue++
				runAutoBackupNow()
			}
		}
	}

	private fun runAutoBackupNow() {
		val context = requireContext().applicationContext
		Toast.makeText(context, R.string.secret_backup_running, Toast.LENGTH_SHORT).show()
		lifecycleScope.launch {
			val ok = withContext(Dispatchers.IO) { SecretAutoBackup.runNow(SecretSpace.mainContext) }
			autoRevision.intValue++
			Toast.makeText(
				context,
				if (ok) R.string.secret_backup_done else R.string.secret_auto_backup_failed,
				Toast.LENGTH_LONG,
			).show()
		}
	}

	private fun clearPassword() {
		backupPassword?.fill(' ')
		backupPassword = null
	}

	private fun exportBackup(uri: Uri) {
		val password = backupPassword ?: return
		val context = requireContext().applicationContext
		Toast.makeText(context, R.string.secret_backup_running, Toast.LENGTH_SHORT).show()
		lifecycleScope.launch {
			val message = runCatching {
				withContext(Dispatchers.IO) {
					val out = checkNotNull(context.contentResolver.openOutputStream(uri))
					out.use { SecretBackup.export(SecretSpace.mainContext, password, it) }
				}
			}.fold(
				onSuccess = { context.getString(R.string.secret_backup_done) },
				onFailure = { it.getDisplayMessage(context.resources) },
			)
			clearPassword()
			Toast.makeText(context, message, Toast.LENGTH_LONG).show()
		}
	}

	private fun importBackup(uri: Uri) {
		val password = backupPassword ?: return
		val activity = requireActivity()
		val context = activity.applicationContext
		Toast.makeText(context, R.string.secret_backup_running, Toast.LENGTH_SHORT).show()
		lifecycleScope.launch {
			val error = runCatching {
				withContext(Dispatchers.IO) {
					SecretBackup.stage(SecretSpace.mainContext, password) {
						checkNotNull(context.contentResolver.openInputStream(uri))
					}
				}
			}.exceptionOrNull()
			clearPassword()
			if (error == null) {
				Toast.makeText(context, R.string.secret_backup_restoring, Toast.LENGTH_LONG).show()
				SecretSpace.leave(activity)
			} else {
				val text = if (error is BackupPasswordException) {
					context.getString(R.string.secret_backup_wrong)
				} else {
					error.getDisplayMessage(context.resources)
				}
				Toast.makeText(context, text, Toast.LENGTH_LONG).show()
			}
		}
	}

	private fun importFromMain(sections: Set<SecretImporter.Section>) {
		Toast.makeText(requireContext(), R.string.secret_import_running, Toast.LENGTH_SHORT).show()
		val context = requireContext().applicationContext
		lifecycleScope.launch {
			val message = runCatching { secretImporter.import(sections) }.fold(
				onSuccess = { context.getString(R.string.secret_import_done) },
				onFailure = { it.getDisplayMessage(context.resources) },
			)
			Toast.makeText(context, message, Toast.LENGTH_LONG).show()
		}
	}
}

private val WIPE_LIMITS = listOf(0, 5, 10, 15)
private val LOCK_DELAYS = listOf(-1L, 0L, 15_000L, 30_000L, 60_000L, 300_000L)

@Composable
private fun SecretScreen(
	isInfoOpen: Boolean,
	onImportFromMain: (Set<SecretImporter.Section>) -> Unit,
	onChangePin: () -> Unit,
	onChangeCode: () -> Unit,
	onUnlockMethod: (Boolean) -> Boolean,
	onLockNow: () -> Unit,
	onDelete: () -> Unit,
	onDuress: (() -> Unit) -> Unit,
	onShowLog: (() -> Unit) -> Unit,
	onExport: () -> Unit,
	autoRevision: Int,
	onAutoBackup: () -> Unit,
	onImport: () -> Unit,
) {
	val context = LocalContext.current.applicationContext
	var leaveDelay by remember { mutableLongStateOf(SecretSpace.leaveDelayMs) }
	val usedBytes by produceState<Long?>(null) {
		value = withContext(Dispatchers.IO) { SecretSpace.usedBytes(context) }
	}
	var duress by remember { mutableStateOf(SecretSpace.hasDuressPin) }
	var logCount by remember { mutableIntStateOf(SecretSpace.intrusionLog.size) }
	var wipeAfter by remember { mutableIntStateOf(SecretSpace.wipeAfterFails) }
	var biometric by remember { mutableStateOf(SecretSpace.isBiometricEnabled) }
	var holdEntry by remember { mutableStateOf(SecretSpace.isHoldEntry) }
	var showImportDialog by remember { mutableStateOf(false) }
	if (showImportDialog) {
		val sections = SecretImporter.Section.entries
		MultiChoiceDialog(
			title = stringResource(R.string.secret_import),
			entries = sections.map { stringResource(it.titleResId) },
			selectedIndices = emptySet(),
			onConfirm = { indices ->
				if (indices.isNotEmpty()) {
					onImportFromMain(indices.mapTo(HashSet()) { sections[it] })
				}
			},
			onDismiss = { showImportDialog = false },
		)
	}
	SettingsScaffold {
		item {
			AnimatedVisibility(visible = isInfoOpen) {
				InfoBlock(text = stringResource(R.string.secret_info))
			}
		}
		item {
			SettingsGroup(title = stringResource(R.string.secret_unlock)) {
				item { pos ->
					SegmentedSettingsItem(
						title = stringResource(R.string.secret_unlock_method),
						labels = listOf(
							stringResource(R.string.secret_method_fingerprint),
							stringResource(R.string.secret_method_pin),
						),
						selectedIndex = if (biometric) 0 else 1,
						onSelected = { biometric = onUnlockMethod(it == 0) },
						icon = R.drawable.ic_shield,
						shape = pos.shape,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.secret_change_pin),
						onClick = onChangePin,
						icon = R.drawable.ic_pin,
						shape = pos.shape,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.secret_code_title),
						subtitle = stringResource(R.string.secret_code_summary),
						onClick = onChangeCode,
						icon = R.drawable.ic_search,
						shape = pos.shape,
					)
				}
				item { pos ->
					SegmentedSettingsItem(
						title = stringResource(R.string.secret_entry_method),
						labels = listOf(
							stringResource(R.string.secret_entry_code),
							stringResource(R.string.secret_entry_hold),
						),
						selectedIndex = if (holdEntry) 1 else 0,
						onSelected = {
							holdEntry = it == 1
							SecretSpace.isHoldEntry = holdEntry
						},
						icon = R.drawable.ic_incognito,
						shape = pos.shape,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.secret_duress_pin),
						subtitle = stringResource(
							if (duress) R.string.secret_duress_set else R.string.secret_duress_summary,
						),
						onClick = { onDuress { duress = SecretSpace.hasDuressPin } },
						icon = R.drawable.ic_eye_off,
						shape = pos.shape,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.secret_log_title),
						subtitle = if (logCount == 0) {
							stringResource(R.string.secret_log_none)
						} else {
							stringResource(R.string.secret_log_count, logCount)
						},
						onClick = { onShowLog { logCount = SecretSpace.intrusionLog.size } },
						icon = R.drawable.ic_alert_outline,
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = stringResource(R.string.secret_privacy)) {
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.secret_auto_lock),
						entries = listOf(
							stringResource(R.string.secret_lock_never),
							stringResource(R.string.secret_lock_immediately),
							stringResource(R.string.secret_lock_15s),
							stringResource(R.string.secret_lock_30s),
							stringResource(R.string.secret_lock_1m),
							stringResource(R.string.secret_lock_5m),
						),
						entryValues = LOCK_DELAYS.map { it.toString() },
						selectedValue = leaveDelay.toString(),
						onValueChange = {
							leaveDelay = it.toLong()
							SecretSpace.leaveDelayMs = leaveDelay
						},
						icon = R.drawable.ic_timer,
						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.secret_wipe_after),
						entries = listOf(
							stringResource(R.string.secret_wipe_off),
							stringResource(R.string.secret_wipe_tries, 5),
							stringResource(R.string.secret_wipe_tries, 10),
							stringResource(R.string.secret_wipe_tries, 15),
						),
						entryValues = WIPE_LIMITS.map { it.toString() },
						selectedValue = wipeAfter.toString(),
						onValueChange = {
							wipeAfter = it.toInt()
							SecretSpace.wipeAfterFails = wipeAfter
						},
						icon = R.drawable.ic_delete,
						shape = pos.shape,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.secret_lock_now),
						subtitle = stringResource(R.string.secret_lock_now_summary),
						onClick = onLockNow,
						icon = R.drawable.ic_lock,
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = stringResource(R.string.secret_data)) {
				item { pos ->
					InfoSettingsItem(
						title = stringResource(R.string.secret_storage_used),
						subtitle = usedBytes?.let { Formatter.formatFileSize(context, it) }
							?: stringResource(R.string.loading_),
						icon = R.drawable.ic_storage,
						shape = pos.shape,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.secret_import),
						subtitle = stringResource(R.string.secret_import_summary),
						icon = R.drawable.ic_download,
						shape = pos.shape,
						onClick = { showImportDialog = true },
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.secret_backup_export),
						subtitle = stringResource(R.string.secret_backup_export_summary),
						onClick = onExport,
						icon = R.drawable.ic_upload_file,
						shape = pos.shape,
					)
				}
				if (!SecretSpace.isDecoy) item { pos ->
					val summary = remember(autoRevision) {
						if (!SecretAutoBackup.isEnabled) {
							context.getString(R.string.secret_auto_backup_off)
						} else {
							val every = context.getString(
								when {
									SecretAutoBackup.days <= 1 -> R.string.secret_auto_backup_daily
									SecretAutoBackup.days <= 7 -> R.string.secret_auto_backup_weekly
									else -> R.string.secret_auto_backup_monthly
								},
							)
							val last = SecretAutoBackup.lastTime
							when {
								SecretAutoBackup.lastFailed -> context.getString(R.string.secret_auto_backup_failed_summary, every)
								last == 0L -> context.getString(R.string.secret_auto_backup_on, every, context.getString(R.string.secret_auto_backup_never))
								else -> context.getString(
									R.string.secret_auto_backup_on,
									every,
									android.text.format.DateUtils.getRelativeTimeSpanString(last).toString(),
								)
							}
						}
					}
					ActionSettingsItem(
						title = stringResource(R.string.secret_auto_backup),
						subtitle = summary,
						onClick = onAutoBackup,
						icon = R.drawable.ic_cloud_sync,
						shape = pos.shape,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.secret_backup_import),
						subtitle = stringResource(R.string.secret_backup_import_summary),
						onClick = onImport,
						icon = R.drawable.ic_file_zip,
						shape = pos.shape,
					)
				}
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.secret_delete),
						subtitle = stringResource(R.string.secret_delete_summary),
						onClick = onDelete,
						icon = R.drawable.ic_delete_forever,
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
	}
}
