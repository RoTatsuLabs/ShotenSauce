package org.koitharu.kotatsu.secret

import org.koitharu.kotatsu.core.util.NativeLib

/** PBKDF2-HMAC-SHA256 in native code: the 120k rounds behind a PIN or a backup password. */
object NativeCrypto {

	/**
	 * Returns the derived key, or null when the library is missing or the password has non-ASCII
	 * characters (the caller then derives it the old way, so a password never yields a new key).
	 */
	fun derive(password: CharArray, salt: ByteArray, iterations: Int, bits: Int): ByteArray? {
		if (!NativeLib.isLoaded || password.any { it.code > 0x7F }) return null
		val bytes = ByteArray(password.size) { password[it].code.toByte() }
		return try {
			pbkdf2(bytes, salt, iterations, bits)
		} catch (_: UnsatisfiedLinkError) {
			null
		} finally {
			bytes.fill(0)
		}
	}

	@JvmStatic
	private external fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, bits: Int): ByteArray?
}
