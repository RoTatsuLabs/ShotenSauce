package org.koitharu.kotatsu.mtl.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.koitharu.kotatsu.mtl.model.LocalFont
import org.koitharu.kotatsu.mtl.model.newId
import org.koitharu.kotatsu.mtl.render.FontProvider
import java.io.File

/** TTF and OTF files the reader picked, copied into the app's own storage. */
object ImportedFonts {

	private const val FOLDER = "fonts"
	private const val MAX_BYTES = 32L * 1024 * 1024

	/** Returns the new font, or null when [uri] is not a usable font file. Blocking. */
	fun add(context: Context, repository: SettingsRepository, uri: Uri): LocalFont? {
		val id = newId("local")
		val file = File(File(context.filesDir, FOLDER).apply { mkdirs() }, "$id.ttf")
		val copied = runCatching {
			checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
				file.outputStream().use { output ->
					val buffer = ByteArray(64 * 1024)
					var total = 0L
					while (true) {
						val count = input.read(buffer)
						if (count < 0) break
						total += count
						check(total <= MAX_BYTES)
						output.write(buffer, 0, count)
					}
				}
			}
			isFont(file)
		}.getOrDefault(false)
		if (!copied) {
			file.delete()
			return null
		}
		val font = LocalFont(id, label(context, uri) ?: id, file.name)
		save(repository, repository.localFontList() + font)
		return font
	}

	fun remove(context: Context, repository: SettingsRepository, id: String) {
		val fonts = repository.localFontList()
		fonts.firstOrNull { it.id == id }?.let { File(File(context.filesDir, FOLDER), it.file).delete() }
		save(repository, fonts.filterNot { it.id == id })
		FontProvider.forget(id)
	}

	private fun save(repository: SettingsRepository, fonts: List<LocalFont>) {
		repository.localFonts = fonts.joinToString("\n") { "${it.id}|${it.label}|${it.file}" }
	}

	private fun isFont(file: File): Boolean {
		val header = ByteArray(4)
		if (file.inputStream().use { it.read(header) } != header.size) return false
		val tag = String(header, Charsets.ISO_8859_1)
		return tag == "OTTO" || tag == "true" || tag == "ttcf" || tag == "\u0000\u0001\u0000\u0000"
	}

	private fun label(context: Context, uri: Uri): String? = runCatching {
		context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
			if (it.moveToFirst()) it.getString(0) else null
		}
	}.getOrNull()
		?.substringBeforeLast('.')
		?.replace(Regex("[|\\r\\n]"), " ")
		?.trim()
		?.takeIf { it.isNotEmpty() }
}
