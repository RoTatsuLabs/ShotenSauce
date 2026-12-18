package org.koitharu.kotatsu.secret

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.core.content.edit
import androidx.core.content.getSystemService
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import eu.kanade.tachiyomi.util.lang.Hash
import org.koitharu.kotatsu.core.prefs.AppSettings
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * A second, fully separate copy of the app data. The space is chosen per process: entering or leaving
 * restarts the app, and the process then runs either on the normal storage or on [SecretContext].
 */
object SecretSpace {

	internal const val EXTERNAL_DIR = ".secret"
	private const val MARKER = ".ss_enter"
	private const val WIPE = ".ss_wipe"
	private const val MARKER_TTL_MS = 30_000L
	private const val DEFAULT_LEAVE_DELAY_MS = 2_000L
	private const val KEY_LEAVE_DELAY = "leave_delay"
	private const val GATE_PREFS = "ss_gate"
	private const val KEY_HASH = "hash"
	private const val KEY_SALT = "salt"
	private const val KEY_BIOMETRIC = "bio"
	private const val KEY_HOLD_ENTRY = "hold_entry"
	private const val KEY_DECOY = "decoy"
	private const val KEY_SEEDED = "ss_seeded"
	private const val KEY_ITERATIONS = "iter"
	private const val KEY_WIPE_AFTER = "wipe_after"
	private const val KEY_LOG = "intrusions"
	private const val DURESS = "d_"
	private const val CODE = "c_"
	private const val ARM_MS = 5 * 60_000L
	private const val MAX_LOG = 20
	private const val KEY_FAILS = "fails"
	private const val KEY_LOCKED_UNTIL = "locked_until"
	private const val PBKDF2_ITERATIONS = 120_000
	private const val FREE_ATTEMPTS = 4
	private const val MAX_LOCK_MS = 15 * 60_000L
	private val SEED_SKIP = setOf(
		AppSettings.KEY_HIDE_FAVOURITES_IN_BROWSE,
		// Nothing from the secret space may be sent to an outside tracker
		AppSettings.KEY_AUTO_TRACK_FAVOURITES,
		AppSettings.KEY_BACKUP_SECTIONS,
	)

	/** True when the current process runs in the secret space. */
	@Volatile
	var isActive = false
		private set

	// The application's base context, which lives as long as the process does.
	@SuppressLint("StaticFieldLeak")
	private lateinit var raw: Context
	private val handler = Handler(Looper.getMainLooper())

	/**
	 * The context the system handed to the application, or null outside the secret space. The system
	 * casts the application's base context to its own `ContextImpl` before it starts a receiver, and
	 * the secret wrapper is not one, so the application answers that lookup with this one instead.
	 */
	internal val systemContext: Context?
		get() = if (isActive && ::raw.isInitialized) raw else null

	/** Called from `Application.attachBaseContext`; returns the context the app should run on. */
	fun attach(base: Context): Context {
		raw = base
		if (!isMainProcess(base)) {
			return base
		}
		val marker = markerFile(base)
		if (marker.exists()) {
			isActive = System.currentTimeMillis() - marker.lastModified() < MARKER_TTL_MS
			marker.delete()
		}
		if (!isActive) {
			SecretBackup.applyStaged(base)
			wipeIfRequested(base)
			SecretAutoBackup.runIfDue(base)
			return base
		}
		return SecretContext(base).also { seedSettings(base, it) }
	}

	/** Marks the secret space as set up and keeps sandbox extensions on. */
	private fun seedSettings(base: Context, secret: Context) {
		val name = base.packageName + "_preferences"
		val target = secret.getSharedPreferences(name, Context.MODE_PRIVATE)
		if (target.contains(KEY_SEEDED)) {
			return
		}
		target.edit {
			putBoolean(AppSettings.KEY_PRIVATE_INSTALLER, true)
			putBoolean(KEY_SEEDED, true)
		}
	}

	/** Copies the look and reading settings of the main app into the secret space. Nothing private goes along. */
	fun copyMainSettings() {
		val name = raw.packageName + "_preferences"
		val source = raw.getSharedPreferences(name, Context.MODE_PRIVATE).all
		val target = SecretContext(raw).getSharedPreferences(name, Context.MODE_PRIVATE)
		target.edit {
			for ((key, value) in source) {
				if (!AppSettings.isSyncableKey(key) || key in SEED_SKIP) continue
				when (value) {
					is Boolean -> putBoolean(key, value)
					is Int -> putInt(key, value)
					is Long -> putLong(key, value)
					is Float -> putFloat(key, value)
					is String -> putString(key, value)
					is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
				}
			}
			putBoolean(AppSettings.KEY_PRIVATE_INSTALLER, true)
		}
	}

	/** Wraps an activity base context so it uses the same storage as the application. */
	fun wrap(context: Context): Context = if (isActive) SecretContext(context) else context

	/** Locks the space (restarts into the main app) once the app has been in the background for a moment. */
	fun watchBackground(app: Application) {
		if (!isActive) {
			return
		}
		ProcessLifecycleOwner.get().lifecycle.addObserver(
			object : DefaultLifecycleObserver {
				override fun onStart(owner: LifecycleOwner) {
					handler.removeCallbacksAndMessages(null)
				}

				override fun onStop(owner: LifecycleOwner) {
					val delay = leaveDelayMs
					if (delay >= 0) {
						handler.postDelayed({ exit(app) }, delay)
					}
				}
			},
		)
	}

	/** The storage of the main space, for importing data into the secret space. */
	internal val mainContext: Context
		get() = raw

	val isRestartProcess: Boolean
		get() = processName().endsWith(":secret_restart")

	/** How long the app may stay in the background before the space locks; negative means never. */
	var leaveDelayMs: Long
		get() = gate().getLong(KEY_LEAVE_DELAY, DEFAULT_LEAVE_DELAY_MS)
		set(value) = gate().edit(commit = true) { putLong(KEY_LEAVE_DELAY, value) }

	/** Size of the data stored in the secret space. */
	fun usedBytes(base: Context): Long {
		var total = 0L
		val dirs = listOf(base.filesDir, base.cacheDir, base.noBackupFilesDir, base.getDatabasePath("x").parentFile) +
			base.getExternalFilesDirs(null).filterNotNull()
		for (dir in dirs.filterNotNull()) {
			total += dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
		}
		return total
	}

	val hasPin: Boolean
		get() = gate().getString(KEY_HASH, null) != null

	/** True while the empty space opened by the duress PIN is running. */
	val isDecoy: Boolean
		get() = gate().getBoolean(KEY_DECOY, false)

	/** Hidden inside the decoy, which has to look like a space that never had one. */
	val hasDuressPin: Boolean
		get() = !isDecoy && gate().getString(DURESS + KEY_HASH, null) != null

	/** True when the secret space is opened by holding Incognito, the old way, instead of the code in the search bar. */
	var isHoldEntry: Boolean
		get() = gate().getBoolean(KEY_HOLD_ENTRY, false)
		set(value) = gate().edit(commit = true) { putBoolean(KEY_HOLD_ENTRY, value) }

	val hasCode: Boolean
		get() = gate().getString(CODE + KEY_HASH, null) != null

	@Volatile
	private var armedUntil = 0L

	/**
	 * Arms the setup: the next search sent from the search bar opens it. Does nothing, and returns false,
	 * once both the PIN and the secret code exist, so a finished setup leaves no trace to trigger.
	 */
	fun arm(): Boolean {
		if (isActive || (hasPin && hasCode)) {
			return false
		}
		armedUntil = System.currentTimeMillis() + ARM_MS
		return true
	}

	/** True once after [arm], as long as it has not run out. */
	fun consumeArm(): Boolean {
		val armed = System.currentTimeMillis() < armedUntil
		armedUntil = 0L
		return armed
	}

	fun setCode(code: String) {
		// Nothing the decoy changes may reach the real space
		if (!isDecoy) store(CODE, code)
	}

	/** Whether [text] is the secret code typed in the search bar. */
	fun isCode(text: String): Boolean = text.length >= 6 && hasCode && !isHoldEntry && matches(CODE, text.trim())

	/** Fingerprint unless chosen otherwise, when the device has one set up. */
	var isBiometricEnabled: Boolean
		get() {
			val prefs = gate()
			return if (prefs.contains(KEY_BIOMETRIC)) {
				prefs.getBoolean(KEY_BIOMETRIC, false)
			} else {
				BiometricManager.from(raw).canAuthenticate(BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
			}
		}
		set(value) = gate().edit(commit = true) { putBoolean(KEY_BIOMETRIC, value) }

	/** Wrong PINs after which the secret space is deleted without any notice; 0 means never. */
	var wipeAfterFails: Int
		get() = gate().getInt(KEY_WIPE_AFTER, 0)
		set(value) = gate().edit(commit = true) { putInt(KEY_WIPE_AFTER, value) }

	/** Milliseconds left until another PIN attempt is allowed; 0 when not locked out. */
	val lockoutRemainingMs: Long
		get() = (gate().getLong(KEY_LOCKED_UNTIL, 0L) - System.currentTimeMillis()).coerceIn(0L, MAX_LOCK_MS)

	/** Times of the latest wrong PINs, oldest first. */
	val intrusionLog: List<Long>
		get() = gate().getString(KEY_LOG, "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }

	fun clearIntrusionLog() {
		gate().edit(commit = true) { remove(KEY_LOG) }
	}

	enum class PinResult { OK, DURESS, WRONG, LOCKED }

	/**
	 * Written synchronously on purpose: the app process is killed right after, and an asynchronous
	 * write would be lost, which made the space ask for a new PIN on every entry.
	 */
	fun setPin(pin: String) {
		if (isDecoy) return
		store("", pin) {
			putInt(KEY_FAILS, 0)
			putLong(KEY_LOCKED_UNTIL, 0L)
		}
	}

	/** Sets the PIN that opens an empty space and deletes the real one. Fails when it equals the real PIN. */
	fun setDuressPin(pin: String): Boolean {
		if (isDecoy) return true
		if (matches("", pin)) {
			return false
		}
		store(DURESS, pin)
		return true
	}

	fun removeDuressPin() {
		if (isDecoy) return
		gate().edit(commit = true) {
			remove(DURESS + KEY_HASH)
			remove(DURESS + KEY_SALT)
			remove(DURESS + KEY_ITERATIONS)
		}
	}

	/** Checks the PIN. Wrong tries are counted, logged and lock the check out for a growing time. */
	fun checkPin(pin: String, allowDuress: Boolean): PinResult {
		if (lockoutRemainingMs > 0) {
			return PinResult.LOCKED
		}
		val prefs = gate()
		if (matches("", pin)) {
			if (prefs.getInt(KEY_ITERATIONS, 0) == 0) {
				// Older versions kept a plain salted SHA-256; upgrade it on the first correct PIN
				setPin(pin)
			} else {
				resetFails()
			}
			return PinResult.OK
		}
		if (allowDuress && prefs.getString(DURESS + KEY_HASH, null) != null && matches(DURESS, pin)) {
			return PinResult.DURESS
		}
		registerFailure()
		return PinResult.WRONG
	}

	/** Inside the decoy the PIN that was typed to get in is the one that counts, and a miss is not recorded. */
	fun verifyPin(pin: String): Boolean = if (isDecoy) matches(DURESS, pin) else checkPin(pin, false) == PinResult.OK

	/** Opens the duress space: everything real is deleted first, then an empty space starts. */
	fun enterDecoy(activity: Activity) {
		wipeData(raw)
		gate().edit(commit = true) {
			putInt(KEY_FAILS, 0)
			putLong(KEY_LOCKED_UNTIL, 0L)
			remove(KEY_LOG)
		}
		// Backups of the decoy would push the real ones out of the folder
		SecretAutoBackup.disable()
		enter(activity, decoy = true)
	}

	private fun resetFails() {
		gate().edit(commit = true) {
			putInt(KEY_FAILS, 0)
			putLong(KEY_LOCKED_UNTIL, 0L)
		}
	}

	private fun registerFailure() {
		val prefs = gate()
		val fails = prefs.getInt(KEY_FAILS, 0) + 1
		val log = (intrusionLog + System.currentTimeMillis()).takeLast(MAX_LOG).joinToString(",")
		prefs.edit(commit = true) {
			putInt(KEY_FAILS, fails)
			putString(KEY_LOG, log)
			if (fails >= FREE_ATTEMPTS) {
				val wait = (30_000L shl (fails - FREE_ATTEMPTS).coerceAtMost(5)).coerceAtMost(MAX_LOCK_MS)
				putLong(KEY_LOCKED_UNTIL, System.currentTimeMillis() + wait)
			}
		}
		val limit = prefs.getInt(KEY_WIPE_AFTER, 0)
		if (limit > 0 && fails >= limit) {
			wipeSilently()
		}
	}

	/** Deletes the space and the PIN in the background, leaving a fresh, never-used space behind. */
	private fun wipeSilently() {
		gate().edit(commit = true) { clear() }
		wipeFile(raw).apply {
			parentFile?.mkdirs()
			writeText("1")
		}
		markerFile(raw).delete()
		wipeIfRequested(raw)
	}

	private fun store(prefix: String, pin: String, extra: SharedPreferences.Editor.() -> Unit = {}) {
		val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
		val hash = derive(pin, salt, PBKDF2_ITERATIONS).toHex()
		gate().edit(commit = true) {
			putString(prefix + KEY_SALT, salt.toHex())
			putInt(prefix + KEY_ITERATIONS, PBKDF2_ITERATIONS)
			putString(prefix + KEY_HASH, hash)
			extra()
		}
	}

	private fun matches(prefix: String, pin: String): Boolean {
		val prefs = gate()
		val saltText = prefs.getString(prefix + KEY_SALT, null) ?: return false
		val hash = prefs.getString(prefix + KEY_HASH, null) ?: return false
		val iterations = prefs.getInt(prefix + KEY_ITERATIONS, 0)
		return if (iterations == 0) {
			MessageDigest.isEqual(Hash.sha256(saltText + pin).toByteArray(), hash.toByteArray())
		} else {
			MessageDigest.isEqual(derive(pin, saltText.fromHex(), iterations), hash.fromHex())
		}
	}

	private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray =
		SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
			.generateSecret(PBEKeySpec(pin.toCharArray(), salt, iterations, 256))
			.encoded

	private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

	private fun String.fromHex() = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }

	/** Restarts the app into the secret space. */
	fun enter(activity: Activity, decoy: Boolean = false) {
		gate().edit(commit = true) { putBoolean(KEY_DECOY, decoy) }
		markerFile(raw).apply {
			parentFile?.mkdirs()
			writeText("1")
		}
		restart(activity)
	}

	/** Deletes everything in the secret space, including the PIN, then restarts into the main space. */
	fun delete(activity: Activity) {
		gate().edit(commit = true) { putBoolean(KEY_DECOY, false) }
		wipeFile(raw).apply {
			parentFile?.mkdirs()
			writeText("1")
		}
		markerFile(raw).delete()
		restart(activity)
	}

	/** Runs in the main space after a restart, once the secret process is gone. */
	private fun wipeIfRequested(base: Context) {
		val flag = wipeFile(base)
		if (!flag.exists()) {
			return
		}
		Thread {
			runCatching {
				wipeData(base)
				flag.delete()
			}
		}.start()
	}

	/** Deletes the data of the secret space, including its PIN. */
	private fun wipeData(base: Context) {
		val storage = base.createDeviceProtectedStorageContext()
		for (name in listOf("databases", "shared_prefs", "files", "cache", "code_cache")) {
			File(storage.dataDir, name).deleteRecursively()
		}
		storage.noBackupFilesDir.listFiles()?.filter { it.name != WIPE }?.forEach { it.deleteRecursively() }
		base.getExternalFilesDirs(null).forEach { dir -> dir?.let { File(it, EXTERNAL_DIR).deleteRecursively() } }
	}

	/** Restarts the app into the main space. */
	fun leave(activity: Activity) {
		gate().edit(commit = true) { putBoolean(KEY_DECOY, false) }
		markerFile(raw).delete()
		restart(activity)
	}

	private fun restart(activity: Activity) {
		val next = checkNotNull(raw.packageManager.getLaunchIntentForPackage(raw.packageName)).addFlags(
			Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
		)
		activity.startActivity(
			Intent(activity, SecretRestartActivity::class.java)
				.putExtra(SecretRestartActivity.EXTRA_NEXT, next)
				.putExtra(SecretRestartActivity.EXTRA_PID, Process.myPid())
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
		)
		activity.finish()
		Runtime.getRuntime().exit(0)
	}

	/** Drops all screens from recents and stops the process, so the next launch opens the main space. */
	private fun exit(app: Application) {
		app.getSystemService<ActivityManager>()?.appTasks?.forEach { it.finishAndRemoveTask() }
		Process.killProcess(Process.myPid())
	}

	internal fun gate() = raw.createDeviceProtectedStorageContext().getSharedPreferences(GATE_PREFS, Context.MODE_PRIVATE)

	private fun wipeFile(context: Context) = File(context.createDeviceProtectedStorageContext().noBackupFilesDir, WIPE)

	private fun markerFile(context: Context) = File(context.createDeviceProtectedStorageContext().noBackupFilesDir, MARKER)

	private fun isMainProcess(context: Context) = processName() == context.packageName

	private fun processName(): String = runCatching {
		File("/proc/self/cmdline").readText().substringBefore('\u0000').trim()
	}.getOrDefault("")
}
