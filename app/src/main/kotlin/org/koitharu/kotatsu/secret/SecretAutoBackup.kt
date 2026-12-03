package org.koitharu.kotatsu.secret

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import androidx.documentfile.provider.DocumentFile
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Backs the secret space up on its own, into a folder the user picked. It runs in the main space, shortly after
 * the app starts (which is also what leaving the secret space leads to), so there is no worker and no
 * notification that could give the space away. The password is never stored: its derived keys are kept
 * wrapped by a key of the Android Keystore, and the files open with the password like any other backup.
 */
internal object SecretAutoBackup {

	private const val KEY_URI = "ab_uri"
	private const val KEY_DAYS = "ab_days"
	private const val KEY_KEYS = "ab_keys"
	private const val KEY_LAST = "ab_last"
	private const val KEY_FAILED = "ab_failed"
	private const val ALIAS = "ss_auto_backup"
	private const val PREFIX = "shotensauce-secret-"
	private const val SUFFIX = ".ssbk"
	private const val KEEP = 5
	private const val DAY_MS = 24 * 60 * 60 * 1000L
	private const val START_DELAY_MS = 20_000L
	private const val SALT_SIZE = 16
	private const val GCM_TAG_BITS = 128

	val isEnabled: Boolean
		get() = with(SecretSpace.gate()) { getString(KEY_URI, null) != null && getString(KEY_KEYS, null) != null }

	/** Days between two backups. */
	var days: Int
		get() = SecretSpace.gate().getInt(KEY_DAYS, 7)
		set(value) = SecretSpace.gate().edit(commit = true) { putInt(KEY_DAYS, value) }

	/** When the last backup went through, or 0. */
	val lastTime: Long
		get() = SecretSpace.gate().getLong(KEY_LAST, 0L)

	val lastFailed: Boolean
		get() = SecretSpace.gate().getBoolean(KEY_FAILED, false)

	fun enable(treeUri: Uri, password: CharArray, days: Int) {
		val (salt, keys) = SecretBackup.newKeys(password)
		val wrapped = wrap(salt + keys)
		SecretSpace.gate().edit(commit = true) {
			putString(KEY_URI, treeUri.toString())
			putString(KEY_KEYS, Base64.encodeToString(wrapped, Base64.NO_WRAP))
			putInt(KEY_DAYS, days)
			remove(KEY_LAST)
			remove(KEY_FAILED)
		}
	}

	fun disable() {
		SecretSpace.gate().edit(commit = true) {
			remove(KEY_URI)
			remove(KEY_KEYS)
			remove(KEY_DAYS)
			remove(KEY_LAST)
			remove(KEY_FAILED)
		}
		runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
	}

	/** Called in the main space on start: starts a backup in the background when one is due. */
	fun runIfDue(base: Context) {
		val gate = SecretSpace.gate()
		// No space (or a duress one) means nothing worth backing up
		if (!isEnabled || gate.getString("hash", null) == null || gate.getBoolean("decoy", false)) return
		val due = System.currentTimeMillis() - lastTime >= days.coerceAtLeast(1) * DAY_MS
		if (!due) return
		Thread {
			// Waits for the app to finish starting; a content resolver is not ready in attachBaseContext
			runCatching { Thread.sleep(START_DELAY_MS) }
			runNow(base)
		}.start()
	}

	/** Makes a backup now. [context] is the plain app context. Returns whether it worked. */
	fun runNow(context: Context): Boolean {
		val gate = SecretSpace.gate()
		val uri = gate.getString(KEY_URI, null)?.let(Uri::parse)
		val blob = gate.getString(KEY_KEYS, null)
		val ok = runCatching {
			val plain = unwrap(Base64.decode(checkNotNull(blob), Base64.NO_WRAP))
			val salt = plain.copyOfRange(0, SALT_SIZE)
			val keys = plain.copyOfRange(SALT_SIZE, plain.size)
			val folder = checkNotNull(DocumentFile.fromTreeUri(context, checkNotNull(uri)))
			check(folder.canWrite()) { "The backup folder is not writable" }
			val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
			val file = checkNotNull(folder.createFile("application/octet-stream", "$PREFIX$stamp$SUFFIX"))
			try {
				checkNotNull(context.contentResolver.openOutputStream(file.uri)).use {
					SecretBackup.export(context, salt, keys, it)
				}
			} catch (e: Throwable) {
				file.delete()
				throw e
			}
			rotate(folder)
		}.isSuccess
		gate.edit(commit = true) {
			putBoolean(KEY_FAILED, !ok)
			if (ok) putLong(KEY_LAST, System.currentTimeMillis())
		}
		return ok
	}

	/** Keeps the newest [KEEP] backups of the folder. */
	private fun rotate(folder: DocumentFile) {
		folder.listFiles()
			.filter { it.name?.let { name -> name.startsWith(PREFIX) && name.endsWith(SUFFIX) } == true }
			.sortedByDescending { it.name }
			.drop(KEEP)
			.forEach { it.delete() }
	}

	private fun key(): SecretKey {
		val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
		(store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
		return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
			init(
				KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
					.setBlockModes(KeyProperties.BLOCK_MODE_GCM)
					.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
					.setKeySize(256)
					.build(),
			)
		}.generateKey()
	}

	private fun wrap(data: ByteArray): ByteArray {
		val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
		return cipher.iv + cipher.doFinal(data)
	}

	private fun unwrap(blob: ByteArray): ByteArray {
		val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
			init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, blob.copyOfRange(0, 12)))
		}
		return cipher.doFinal(blob, 12, blob.size - 12)
	}
}
