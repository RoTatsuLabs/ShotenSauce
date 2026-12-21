package org.koitharu.kotatsu.wrapped.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import java.io.File

/** Writes the summary card to a PNG, either for the share sheet or into the gallery. */
internal object WrappedExport {

	fun writeToCache(context: Context, bitmap: Bitmap, year: Int, card: Int? = null): File {
		val dir = File(context.cacheDir, "wrapped").apply { mkdirs() }
		val file = File(dir, fileName(year, card))
		file.outputStream().use { bitmap.toSoftware().compress(Bitmap.CompressFormat.PNG, 100, it) }
		return file
	}

	/** Only Android 10 and up can add to Pictures without asking for storage access. */
	val canSaveToGallery: Boolean
		get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

	fun saveToGallery(context: Context, bitmap: Bitmap, year: Int, card: Int? = null): Boolean {
		if (!canSaveToGallery) return false
		val resolver = context.contentResolver
		val values = ContentValues().apply {
			put(MediaStore.Images.Media.DISPLAY_NAME, fileName(year, card))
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

	/** Adds the recorded video to Movies. */
	fun saveVideo(context: Context, source: File, year: Int): Boolean {
		if (!canSaveToGallery) return false
		val resolver = context.contentResolver
		val values = ContentValues().apply {
			put(MediaStore.Video.Media.DISPLAY_NAME, "shoten-wrapped-$year.mp4")
			put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
			put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ShotenSauce")
			put(MediaStore.Video.Media.IS_PENDING, 1)
		}
		val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
		return try {
			val out = resolver.openOutputStream(uri) ?: error("No output stream")
			out.use { sink -> source.inputStream().use { it.copyTo(sink) } }
			values.clear()
			values.put(MediaStore.Video.Media.IS_PENDING, 0)
			resolver.update(uri, values, null, null)
			true
		} catch (_: Exception) {
			resolver.delete(uri, null, null)
			false
		} finally {
			source.delete()
		}
	}

	/** The file the recorder writes into before it is moved to Movies. */
	fun videoFile(context: Context, year: Int): File {
		val dir = File(context.cacheDir, "wrapped").apply { mkdirs() }
		return File(dir, "shoten-wrapped-$year.mp4")
	}

	private fun fileName(year: Int, card: Int?) =
		if (card == null) "shoten-wrapped-$year.png" else "shoten-wrapped-$year-card$card.png"

	/** A layer capture can be a hardware bitmap; copy it so every encoder can read the pixels. */
	private fun Bitmap.toSoftware(): Bitmap =
		if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) ?: this else this
}
