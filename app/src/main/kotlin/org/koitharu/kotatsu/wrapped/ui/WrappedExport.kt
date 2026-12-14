package org.koitharu.kotatsu.wrapped.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import java.io.File

/** Writes the summary card to a PNG, either for the share sheet or into the gallery. */
internal object WrappedExport {

	fun writeToCache(context: Context, bitmap: Bitmap, year: Int): File {
		val dir = File(context.cacheDir, "wrapped").apply { mkdirs() }
		val file = File(dir, fileName(year))
		file.outputStream().use { bitmap.toSoftware().compress(Bitmap.CompressFormat.PNG, 100, it) }
		return file
	}

	/** Only Android 10 and up can add to Pictures without asking for storage access. */
	val canSaveToGallery: Boolean
		get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

	fun saveToGallery(context: Context, bitmap: Bitmap, year: Int): Boolean {
		if (!canSaveToGallery) return false
		val resolver = context.contentResolver
		val values = ContentValues().apply {
			put(MediaStore.Images.Media.DISPLAY_NAME, fileName(year))
			put(MediaStore.Images.Media.MIME_TYPE, "image/png")
			put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ShotenSauce")
			put(MediaStore.Images.Media.IS_PENDING, 1)
		}
		val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
		return try {
			val written = resolver.openOutputStream(uri)?.use {
				bitmap.toSoftware().compress(Bitmap.CompressFormat.PNG, 100, it)
			} ?: false
			check(written)
			values.clear()
			values.put(MediaStore.Images.Media.IS_PENDING, 0)
			resolver.update(uri, values, null, null)
			true
		} catch (_: Exception) {
			resolver.delete(uri, null, null)
			false
		}
	}

	private fun fileName(year: Int) = "shoten-wrapped-$year.png"

	/** A layer capture can be a hardware bitmap; copy it so every encoder can read the pixels. */
	private fun Bitmap.toSoftware(): Bitmap =
		if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) ?: this else this
}
