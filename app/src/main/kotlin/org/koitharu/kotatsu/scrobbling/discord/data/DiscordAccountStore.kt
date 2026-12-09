package org.koitharu.kotatsu.scrobbling.discord.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.koitharu.kotatsu.core.prefs.AppSettings
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** The stored Discord account, tokens included. */
data class DiscordAccount(
	val accessToken: String,
	val refreshToken: String?,
	/** Epoch milliseconds, or 0 when unknown. */
	val expiresAtMillis: Long,
	val userName: String?,
) {

	// Keeps the tokens out of logs and crash reports.
	override fun toString(): String = "DiscordAccount(userName=$userName)"
}

/**
 * Keeps the Discord account in its own preferences file, with every value sealed by an AES-GCM key
 * from the Android Keystore. The file is excluded from Auto Backup and device transfer (see
 * `backup_rules.xml` and `data_extraction_rules.xml`), and the key never leaves the device, so a
 * restored copy could not be read anyway. Whatever cannot be decrypted counts as signed out.
 */
@Singleton
class DiscordAccountStore @Inject constructor(
	@ApplicationContext private val context: Context,
	private val settings: AppSettings,
) {

	private val lock = Any()
	private val state: MutableStateFlow<DiscordAccount?> by lazy { MutableStateFlow(load()) }

	/** The current account, or null when signed out. */
	val account: StateFlow<DiscordAccount?>
		get() = state

	/**
	 * Stores [account]. The account is kept for this session even when it cannot be written, so
	 * signing in never fails on a broken Keystore; it is then lost on the next start.
	 */
	fun save(account: DiscordAccount) = synchronized(lock) {
		state.value = account
		persist(account)
	}

	private fun persist(account: DiscordAccount) {
		try {
			prefs().edit()
				.putString(KEY_ACCESS_TOKEN, seal(KEY_ACCESS_TOKEN, account.accessToken))
				.putString(KEY_REFRESH_TOKEN, account.refreshToken?.let { seal(KEY_REFRESH_TOKEN, it) })
				.putString(KEY_EXPIRES_AT, seal(KEY_EXPIRES_AT, account.expiresAtMillis.toString()))
				.putString(KEY_USER_NAME, account.userName?.let { seal(KEY_USER_NAME, it) })
				.apply()
		} catch (e: Exception) {
			Log.w(TAG, "Could not persist the Discord account", e)
			wipe()
		}
	}

	fun clear() = synchronized(lock) {
		state.value = null
		wipe()
	}

	private fun load(): DiscordAccount? = synchronized(lock) {
		val stored = try {
			read()
		} catch (e: Exception) {
			// A restored file, a new device or a key that was invalidated: start signed out.
			Log.w(TAG, "Discord account is unreadable, signing out", e)
			wipe()
			deleteKey()
			null
		}
		migrateLegacy(stored)
	}

	/** Moves an account out of the default preferences, where it used to be saved in plain text. */
	private fun migrateLegacy(stored: DiscordAccount?): DiscordAccount? {
		if (!settings.hasLegacyDiscordAccount()) return stored
		val legacy = settings.readLegacyDiscordAccount()
		try {
			if (stored != null || legacy == null) return stored
			persist(legacy)
			return legacy
		} finally {
			// The plain-text copy goes in every case: it is what Auto Backup used to carry away.
			settings.removeLegacyDiscordAccount()
		}
	}

	private fun read(): DiscordAccount? {
		val prefs = prefs()
		val access = prefs.getString(KEY_ACCESS_TOKEN, null) ?: return null
		return DiscordAccount(
			accessToken = open(KEY_ACCESS_TOKEN, access),
			refreshToken = prefs.getString(KEY_REFRESH_TOKEN, null)?.let { open(KEY_REFRESH_TOKEN, it) },
			expiresAtMillis = prefs.getString(KEY_EXPIRES_AT, null)?.let { open(KEY_EXPIRES_AT, it).toLong() } ?: 0L,
			userName = prefs.getString(KEY_USER_NAME, null)?.let { open(KEY_USER_NAME, it) },
		)
	}

	private fun prefs(): SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

	private fun wipe() {
		try {
			prefs().edit().clear().apply()
		} catch (e: Exception) {
			Log.w(TAG, "Could not clear the Discord account", e)
		}
	}

	/** Output is base64 of the 12-byte IV followed by the ciphertext and tag. [name] is bound as AAD. */
	private fun seal(name: String, plain: String): String {
		val cipher = Cipher.getInstance(TRANSFORMATION)
		cipher.init(Cipher.ENCRYPT_MODE, secretKey())
		cipher.updateAAD(name.toByteArray())
		val sealed = cipher.doFinal(plain.toByteArray())
		return Base64.encodeToString(cipher.iv + sealed, Base64.NO_WRAP)
	}

	private fun open(name: String, value: String): String {
		val bytes = Base64.decode(value, Base64.NO_WRAP)
		require(bytes.size > IV_SIZE) { "Sealed value is too short" }
		val cipher = Cipher.getInstance(TRANSFORMATION)
		cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_SIZE))
		cipher.updateAAD(name.toByteArray())
		return String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE))
	}

	private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

	private fun secretKey(): SecretKey {
		(keyStore().getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
		val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
		generator.init(
			KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
				.setBlockModes(KeyProperties.BLOCK_MODE_GCM)
				.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
				.setKeySize(256)
				.build(),
		)
		return generator.generateKey()
	}

	private fun deleteKey() {
		try {
			keyStore().deleteEntry(KEY_ALIAS)
		} catch (e: Exception) {
			Log.w(TAG, "Could not delete the Discord key", e)
		}
	}

	companion object {

		/** Also named in `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml`. */
		const val PREFS_NAME = "discord_account"

		private const val TAG = "DiscordAccountStore"
		private const val ANDROID_KEYSTORE = "AndroidKeyStore"
		private const val KEY_ALIAS = "discord_account_key"
		private const val TRANSFORMATION = "AES/GCM/NoPadding"
		private const val IV_SIZE = 12
		private const val TAG_BITS = 128

		private const val KEY_ACCESS_TOKEN = "access_token"
		private const val KEY_REFRESH_TOKEN = "refresh_token"
		private const val KEY_EXPIRES_AT = "expires_at"
		private const val KEY_USER_NAME = "user_name"
	}
}
