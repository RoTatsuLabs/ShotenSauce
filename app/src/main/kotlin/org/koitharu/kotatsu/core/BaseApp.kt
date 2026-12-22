package org.koitharu.kotatsu.core

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.view.Display
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Environment
import androidx.annotation.WorkerThread
import android.os.Build
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.hilt.work.HiltWorkerFactory
import androidx.room.InvalidationTracker
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import okhttp3.internal.platform.PlatformRegistry
import org.acra.ACRA
import org.acra.config.dialog
import org.acra.data.StringFormat
import org.acra.ktx.initAcra
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.logs.AppLogger
import org.koitharu.kotatsu.core.logs.UserActionLogger
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.core.os.AppValidator
import org.koitharu.kotatsu.core.os.RomCompat
import org.koitharu.kotatsu.settings.sources.catalog.EXTENSION_APK_PREFIX
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.DefaultActivityLifecycleCallbacks
import org.koitharu.kotatsu.core.ui.dialog.CrashDialogActivity
import org.koitharu.kotatsu.core.util.ext.applyNightMode
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.core.os.AppIconManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.mihon.ExtensionCrashGuard
import org.koitharu.kotatsu.parsers.util.suspendlazy.getOrNull
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordRpcManager
import org.koitharu.kotatsu.secret.SecretSpace
import org.koitharu.kotatsu.settings.compose.DropSauceFonts
import org.koitharu.kotatsu.settings.work.WorkScheduleManager
import org.koitharu.kotatsu.widget.common.WidgetThemeWatcher
import org.koitharu.kotatsu.scrobbling.smartcategories.SmartCategoriesController
import org.koitharu.kotatsu.core.db.DatabaseGuard
import javax.inject.Inject
import javax.inject.Provider

@HiltAndroidApp
open class BaseApp : Application(), Configuration.Provider {

	@Inject
	lateinit var databaseObserversProvider: Provider<Set<@JvmSuppressWildcards InvalidationTracker.Observer>>

	@Inject
	lateinit var activityLifecycleCallbacks: Set<@JvmSuppressWildcards ActivityLifecycleCallbacks>

	@Inject
	lateinit var database: Provider<MangaDatabase>

	@Inject
	lateinit var settings: AppSettings

	@Inject
	lateinit var appLogger: AppLogger

	@Inject
	lateinit var workerFactory: HiltWorkerFactory

	@Inject
	lateinit var appValidator: AppValidator

	@Inject
	lateinit var workScheduleManager: WorkScheduleManager

	@Inject
	lateinit var smartCategories: SmartCategoriesController

	@Inject
	lateinit var localMangaIndexProvider: Provider<LocalMangaIndex>

	@Inject
	@LocalStorageChanges
	lateinit var localStorageChanges: MutableSharedFlow<LocalManga?>

	private val widgetThemeWatcher by lazy { WidgetThemeWatcher(this) }

	override val workManagerConfiguration: Configuration
		get() = Configuration.Builder()
			.setWorkerFactory(workerFactory)
			.build()

	/** Drops history not touched for the number of days set in the privacy settings. */
	private suspend fun clearOldHistory() {
		val days = settings.historyAutoClearDays
		if (days <= 0) return
		val cutoff = System.currentTimeMillis() - days * 86_400_000L
		runCatching { database.get().getHistoryDao().deleteOlderThan(cutoff) }
	}

	override fun onCreate() {
		super.onCreate()
		DropSauceFonts.useSystemFont = settings.isSystemFontEnabled
		PlatformRegistry.applicationContext = this // TODO replace with OkHttp.initialize
		if (ACRA.isACRASenderServiceProcess() || SecretSpace.isRestartProcess) {
			return
		}
		SecretSpace.watchBackground(this)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
			// The system keeps it between launches; this only catches up after a restore or sync, off the main thread.
			processLifecycleScope.launch(Dispatchers.Default) { applyNightMode(settings.theme) }
		} else {
			applyNightMode(settings.theme)
		}
		settings.subscribe(widgetThemeWatcher)
		appLogger.setEnabled(settings.isVerboseLoggingEnabled)
		// Keep default platform security provider.
		setupActivityLifecycleCallbacks()
		DiscordRpcManager.trackActivities(this)
		processLifecycleScope.launch(Dispatchers.IO) {
			ensureLinksAliasEnabled()
			cleanupDownloadedExtensionApks()
		}
		processLifecycleScope.launch(Dispatchers.Default) {
			ACRA.errorReporter.putCustomData("isOriginalApp", appValidator.isOriginalApp.getOrNull().toString())
			ACRA.errorReporter.putCustomData("isMiui", RomCompat.isMiui.getOrNull().toString())
		}
		processLifecycleScope.launch(Dispatchers.Default) {
			setupDatabaseObservers()
			localStorageChanges.collect(localMangaIndexProvider.get())
		}
		processLifecycleScope.launch(Dispatchers.IO) {
			DatabaseGuard.notifyIfRecovered(this@BaseApp)
			DatabaseGuard.snapshotIfDue(this@BaseApp, database.get())
			clearOldHistory()
		}
		if (!SecretSpace.isActive) {
			workScheduleManager.init()
			smartCategories.start(processLifecycleScope)
		}
		// Swapping the launcher icon closes the app's task, so it only happens once the app is left.
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStop(owner: LifecycleOwner) {
				processLifecycleScope.launch(Dispatchers.Default) { AppIconManager.apply(this@BaseApp, settings) }
			}
		})
	}

	/**
	 * The secret space's storage, or null in the main space. The application keeps the real context
	 * as its base, because Android casts that base to its own `ContextImpl` when it starts a receiver
	 * or a service (a widget update, say), and the secret wrapper is not one. Storage is redirected
	 * by the overrides below instead.
	 */
	private var secretStorage: Context? = null

	override fun attachBaseContext(base: Context) {
		val wrapped = SecretSpace.attach(base)
		secretStorage = wrapped.takeIf { it !== base }
		super.attachBaseContext(base)
		if (ACRA.isACRASenderServiceProcess() || SecretSpace.isRestartProcess) {
			return
		}
		secretStorage?.let(::dropStaleCrashReports)
		initAcra {
			buildConfigClass = CrashBuildInfo::class.java
			reportFormat = StringFormat.JSON
			
			dialog {
				// CrashDialogActivity brings its own title/text/buttons
				reportDialogClass = CrashDialogActivity::class.java
			}
		}
		ExtensionCrashGuard.install()
	}

	/**
	 * A crash report is written to the storage of the process that crashed, but the dialog that shows it
	 * runs in another process, on the normal storage, and cannot delete it. In the secret space the report
	 * of a crash would stay and come back on every visit, long after the crash was fixed. The dialog of a
	 * crash opens right when it happens, so whatever is left from an earlier run is only stale.
	 */
	private fun dropStaleCrashReports(storage: Context) {
		for (name in arrayOf("ACRA-unapproved", "ACRA-approved")) {
			runCatching {
				storage.getDir(name, Context.MODE_PRIVATE).listFiles()?.forEach { it.delete() }
			}
		}
	}

	@WorkerThread
	private fun setupDatabaseObservers() {
		val tracker = database.get().invalidationTracker
		databaseObserversProvider.get().forEach {
			tracker.addObserver(it)
		}
	}

	private fun setupActivityLifecycleCallbacks() {
		activityLifecycleCallbacks.forEach {
			registerActivityLifecycleCallbacks(it)
		}
		// Verbose logging: which screens, sheets and dialogs the user moves through, and what they tap.
		// Installed for every activity; each line is only written while a log is being recorded.
		registerActivityLifecycleCallbacks(object : DefaultActivityLifecycleCallbacks {
			override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
				UserActionLogger.install(activity)
				(activity as? FragmentActivity)?.supportFragmentManager?.registerFragmentLifecycleCallbacks(
					object : FragmentManager.FragmentLifecycleCallbacks() {
						override fun onFragmentResumed(fm: FragmentManager, f: Fragment) = breadcrumb("Screen") {
							"${activity.javaClass.simpleName} > ${f.javaClass.simpleName}"
						}
					},
					true,
				)
			}

			override fun onActivityResumed(activity: Activity) = breadcrumb("Screen") {
				activity.javaClass.simpleName
			}
		})
	}

	@WorkerThread
	private fun ensureLinksAliasEnabled() {
		runCatching {
			val prefs = getSharedPreferences(STARTUP_PREFS, MODE_PRIVATE)
			if (prefs.getBoolean(KEY_LINKS_ALIAS_MIGRATED, false)) {
				return
			}
			// Link handling is no longer a setting; re-enable the alias for users who turned it off before.
			val linksAlias = ComponentName(this, "org.koitharu.kotatsu.details.ui.DetailsByLinkActivity")
			if (packageManager.getComponentEnabledSetting(linksAlias) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
				packageManager.setComponentEnabledSetting(
					linksAlias,
					PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
					PackageManager.DONT_KILL_APP,
				)
			}
			prefs.edit { putBoolean(KEY_LINKS_ALIAS_MIGRATED, true) }
		}
	}

	@WorkerThread
	private fun cleanupDownloadedExtensionApks() {
		runCatching {
			cacheDir.listFiles()?.forEach { file ->
				if (file.isFile && file.name.startsWith(EXTENSION_APK_PREFIX)) {
					file.delete()
				}
			}
			// Older builds downloaded extensions into the external files dir; drop the leftovers.
			getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
				?.listFiles()
				?.forEach { file ->
					if (file.isFile && file.name.endsWith(".apk", ignoreCase = true)) {
						file.delete()
					}
				}
		}
	}

	private companion object {
		const val STARTUP_PREFS = "app_startup_state"
		const val KEY_LINKS_ALIAS_MIGRATED = "links_alias_migrated"
	}

	// Every storage location the secret space redirects (see SecretContext), for the application context

	override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
		secretStorage?.getSharedPreferences(name, mode) ?: super.getSharedPreferences(name, mode)

	override fun deleteSharedPreferences(name: String?): Boolean =
		secretStorage?.deleteSharedPreferences(name) ?: super.deleteSharedPreferences(name)

	override fun getDatabasePath(name: String?): File =
		secretStorage?.getDatabasePath(name) ?: super.getDatabasePath(name)

	override fun openOrCreateDatabase(
		name: String?,
		mode: Int,
		factory: SQLiteDatabase.CursorFactory?,
	): SQLiteDatabase = secretStorage?.openOrCreateDatabase(name, mode, factory)
		?: super.openOrCreateDatabase(name, mode, factory)

	override fun openOrCreateDatabase(
		name: String?,
		mode: Int,
		factory: SQLiteDatabase.CursorFactory?,
		errorHandler: DatabaseErrorHandler?,
	): SQLiteDatabase = secretStorage?.openOrCreateDatabase(name, mode, factory, errorHandler)
		?: super.openOrCreateDatabase(name, mode, factory, errorHandler)

	override fun deleteDatabase(name: String?): Boolean =
		secretStorage?.deleteDatabase(name) ?: super.deleteDatabase(name)

	override fun databaseList(): Array<String> = secretStorage?.databaseList() ?: super.databaseList()

	override fun getFilesDir(): File = secretStorage?.filesDir ?: super.getFilesDir()

	override fun getNoBackupFilesDir(): File = secretStorage?.noBackupFilesDir ?: super.getNoBackupFilesDir()

	override fun getCacheDir(): File = secretStorage?.cacheDir ?: super.getCacheDir()

	override fun getCodeCacheDir(): File = secretStorage?.codeCacheDir ?: super.getCodeCacheDir()

	override fun getDir(name: String?, mode: Int): File =
		secretStorage?.getDir(name, mode) ?: super.getDir(name, mode)

	override fun getFileStreamPath(name: String?): File =
		secretStorage?.getFileStreamPath(name) ?: super.getFileStreamPath(name)

	override fun openFileInput(name: String?): FileInputStream =
		secretStorage?.openFileInput(name) ?: super.openFileInput(name)

	override fun openFileOutput(name: String?, mode: Int): FileOutputStream =
		secretStorage?.openFileOutput(name, mode) ?: super.openFileOutput(name, mode)

	override fun deleteFile(name: String?): Boolean = secretStorage?.deleteFile(name) ?: super.deleteFile(name)

	override fun fileList(): Array<String> = secretStorage?.fileList() ?: super.fileList()

	override fun getExternalFilesDir(type: String?): File? {
		val secret = secretStorage ?: return super.getExternalFilesDir(type)
		return secret.getExternalFilesDir(type)
	}

	override fun getExternalFilesDirs(type: String?): Array<File?> =
		secretStorage?.getExternalFilesDirs(type) ?: super.getExternalFilesDirs(type)

	override fun getExternalCacheDir(): File? {
		val secret = secretStorage ?: return super.getExternalCacheDir()
		return secret.externalCacheDir
	}

	override fun getExternalCacheDirs(): Array<File?> =
		secretStorage?.externalCacheDirs ?: super.getExternalCacheDirs()

	override fun createConfigurationContext(overrideConfiguration: android.content.res.Configuration): Context {
		val created = super.createConfigurationContext(overrideConfiguration)
		return if (secretStorage != null) SecretSpace.wrap(created) else created
	}

	override fun createDisplayContext(display: Display): Context {
		val created = super.createDisplayContext(display)
		return if (secretStorage != null) SecretSpace.wrap(created) else created
	}
}
