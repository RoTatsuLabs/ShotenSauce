package org.koitharu.kotatsu.secret

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Thrown when a backup cannot be opened: the password is wrong or the file is damaged. */
class BackupPasswordException : IOException("Wrong password or damaged backup")

/**
 * Saves the whole secret space into one file: a zip encrypted with AES-256 (CBC) under a key derived from a
 * password, followed by an HMAC. An import only stages the data; it is put in place on the next start of the
 * main space, when no database of the secret space is open.
 */
internal object SecretBackup {

	private val MAGIC = "SSBK1".toByteArray()
	private const val ITERATIONS = 120_000
	private const val MAC_SIZE = 32
	private const val SALT_SIZE = 16
	private const val IV_SIZE = 16
	private const val HEADER_SIZE = 5 + SALT_SIZE + IV_SIZE
	private const val STAGE = ".ss_restore.zip"
	private const val STAGE_TMP = ".ss_restore.tmp"
	private const val INPUT_TMP = ".ss_restore.in"
	private const val GATE_FILE = "ss_gate.xml"
	private const val PREFIX_STORAGE = "i/"
	private const val PREFIX_EXTERNAL = "x/"
	private val STORAGE_DIRS = listOf("databases", "shared_prefs", "files")

	/** Writes the backup of the secret space. [context] is the plain app context. */
	fun export(context: Context, password: CharArray, out: OutputStream) {
		val salt = random(SALT_SIZE)
		export(context, salt, deriveKeys(password, salt), out)
	}

	/** A salt and the keys the password gives with it, for backups that are made later without asking for the password. */
	fun newKeys(password: CharArray): Pair<ByteArray, ByteArray> = random(SALT_SIZE).let { it to deriveKeys(password, it) }

	/** Same file as the password version: the password opens it, since the keys come from the same salt. */
	fun export(context: Context, salt: ByteArray, keys: ByteArray, out: OutputStream) {
		val storage = context.createDeviceProtectedStorageContext()
		checkpointDatabases(File(storage.dataDir, "databases"))
		val iv = random(IV_SIZE)
		val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(keys.copyOfRange(32, 64), "HmacSHA256")) }
		val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
			init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.copyOfRange(0, 32), "AES"), IvParameterSpec(iv))
		}
		out.write(MAGIC)
		out.write(salt)
		out.write(iv)
		mac.update(MAGIC)
		mac.update(salt)
		mac.update(iv)
		val macOut = object : OutputStream() {
			override fun write(b: Int) {
				mac.update(b.toByte())
				out.write(b)
			}

			override fun write(b: ByteArray, off: Int, len: Int) {
				mac.update(b, off, len)
				out.write(b, off, len)
			}

			override fun flush() = out.flush()
		}
		val encrypted = javax.crypto.CipherOutputStream(macOut, cipher)
		ZipOutputStream(encrypted).use { zip ->
			for (name in STORAGE_DIRS) {
				val dir = File(storage.dataDir, name)
				addTree(zip, dir, storage.dataDir, PREFIX_STORAGE) { it.name != GATE_FILE }
			}
			externalRoot(context)?.let { addTree(zip, it, it, PREFIX_EXTERNAL) { true } }
		}
		out.write(mac.doFinal())
		out.flush()
	}

	/**
	 * Checks and decrypts a backup into a staging file. Throws [BackupPasswordException] when the password is
	 * wrong or the file is damaged.
	 */
	fun stage(context: Context, password: CharArray, source: () -> InputStream) {
		val dir = context.createDeviceProtectedStorageContext().noBackupFilesDir.apply { mkdirs() }
		val input = File(dir, INPUT_TMP)
		val tmp = File(dir, STAGE_TMP)
		try {
			source().use { src -> input.outputStream().use { src.copyTo(it) } }
			val total = input.length()
			if (total < HEADER_SIZE + MAC_SIZE + 1) {
				throw BackupPasswordException()
			}
			val header = ByteArray(HEADER_SIZE)
			input.inputStream().use { it.readFully(header) }
			if (!header.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
				throw BackupPasswordException()
			}
			val salt = header.copyOfRange(MAGIC.size, MAGIC.size + SALT_SIZE)
			val iv = header.copyOfRange(MAGIC.size + SALT_SIZE, HEADER_SIZE)
			val keys = deriveKeys(password, salt)
			val bodyEnd = total - MAC_SIZE
			val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(keys.copyOfRange(32, 64), "HmacSHA256")) }
			val expected = ByteArray(MAC_SIZE)
			input.inputStream().use { stream ->
				var left = bodyEnd
				val buffer = ByteArray(64 * 1024)
				while (left > 0) {
					val read = stream.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
					if (read < 0) throw BackupPasswordException()
					mac.update(buffer, 0, read)
					left -= read
				}
				stream.readFully(expected)
			}
			if (!MessageDigest.isEqual(mac.doFinal(), expected)) {
				throw BackupPasswordException()
			}
			val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
				init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.copyOfRange(0, 32), "AES"), IvParameterSpec(iv))
			}
			input.inputStream().use { stream ->
				stream.skipFully(HEADER_SIZE.toLong())
				javax.crypto.CipherInputStream(LimitedInputStream(stream, bodyEnd - HEADER_SIZE), cipher).use { plain ->
					tmp.outputStream().use { plain.copyTo(it) }
				}
			}
			val stage = File(dir, STAGE)
			stage.delete()
			if (!tmp.renameTo(stage)) {
				throw IOException("Cannot stage the backup")
			}
		} finally {
			input.delete()
			tmp.delete()
		}
	}

	/** Puts a staged backup in place. Runs in the main space on start, before anything opens the secret data. */
	fun applyStaged(base: Context) {
		val storage = base.createDeviceProtectedStorageContext()
		val stage = File(storage.noBackupFilesDir, STAGE)
		if (!stage.exists()) {
			return
		}
		runCatching {
			val gate = File(storage.dataDir, "shared_prefs/$GATE_FILE")
			val gateBytes = gate.takeIf { it.exists() }?.readBytes()
			for (name in STORAGE_DIRS + "cache" + "code_cache") {
				File(storage.dataDir, name).deleteRecursively()
			}
			val external = externalRoot(base)
			external?.deleteRecursively()
			ZipInputStream(stage.inputStream().buffered()).use { zip ->
				var entry: ZipEntry? = zip.nextEntry
				while (entry != null) {
					if (!entry.isDirectory) {
						val target = resolve(entry.name, storage.dataDir, external)
						if (target != null) {
							target.parentFile?.mkdirs()
							target.outputStream().use { zip.copyTo(it) }
						}
					}
					entry = zip.nextEntry
				}
			}
			gateBytes?.let {
				gate.parentFile?.mkdirs()
				gate.writeBytes(it)
			}
		}
		stage.delete()
	}

	private fun resolve(name: String, dataDir: File, external: File?): File? {
		val (root, relative) = when {
			name.startsWith(PREFIX_STORAGE) -> dataDir to name.removePrefix(PREFIX_STORAGE)
			name.startsWith(PREFIX_EXTERNAL) -> (external ?: return null) to name.removePrefix(PREFIX_EXTERNAL)
			else -> return null
		}
		val target = File(root, relative)
		val rootPath = root.canonicalPath + File.separator
		if (!target.canonicalPath.startsWith(rootPath)) {
			return null
		}
		if (root == dataDir && STORAGE_DIRS.none { relative.startsWith("$it/") }) {
			return null
		}
		return target
	}

	private fun externalRoot(context: Context): File? =
		context.getExternalFilesDirs(null).firstOrNull { it != null }?.let { File(it, SecretSpace.EXTERNAL_DIR) }

	private fun addTree(zip: ZipOutputStream, dir: File, base: File, prefix: String, accept: (File) -> Boolean) {
		if (!dir.exists()) {
			return
		}
		dir.walkTopDown().filter { it.isFile && accept(it) }.forEach { file ->
			zip.putNextEntry(ZipEntry(prefix + file.relativeTo(base).path.replace(File.separatorChar, '/')))
			file.inputStream().use { it.copyTo(zip) }
			zip.closeEntry()
		}
	}

	/** Moves pending writes of the databases into the main files, so the copy is consistent. */
	private fun checkpointDatabases(dir: File) {
		dir.listFiles()?.filter { f -> f.isFile && listOf("-wal", "-shm", "-journal").none { f.name.endsWith(it) } }
			?.forEach { file ->
				runCatching {
					SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
						db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
					}
				}
			}
	}

	private fun deriveKeys(password: CharArray, salt: ByteArray): ByteArray =
		NativeCrypto.derive(password, salt, ITERATIONS, 512)
			?: SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
				.generateSecret(PBEKeySpec(password, salt, ITERATIONS, 512))
				.encoded

	private fun random(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }

	private fun InputStream.readFully(target: ByteArray) {
		var offset = 0
		while (offset < target.size) {
			val read = read(target, offset, target.size - offset)
			if (read < 0) throw BackupPasswordException()
			offset += read
		}
	}

	private fun InputStream.skipFully(count: Long) {
		var left = count
		while (left > 0) {
			val skipped = skip(left)
			if (skipped <= 0) throw BackupPasswordException()
			left -= skipped
		}
	}

	private class LimitedInputStream(source: InputStream, private var left: Long) : FilterInputStream(source) {

		override fun read(): Int {
			if (left <= 0) return -1
			val value = super.read()
			if (value >= 0) left--
			return value
		}

		override fun read(b: ByteArray, off: Int, len: Int): Int {
			if (left <= 0) return -1
			val read = super.read(b, off, minOf(len.toLong(), left).toInt())
			if (read > 0) left -= read
			return read
		}
	}
}
