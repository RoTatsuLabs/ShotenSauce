package org.koitharu.kotatsu.wrapped.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.ui.image.coverBlur
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.core.util.ext.toBitmapOrNull
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.wrapped.data.WrappedReport

/** Fewest covers a card needs before it is worth showing covers on it at all. */
internal const val MIN_COVERS = 3

/** The covers the report was able to load, the most read first. */
internal fun collageCovers(report: WrappedReport): List<Manga> {
	val ordered = report.data.collage.mapNotNull { report.manga[it] }
	return (ordered.ifEmpty { report.manga.values.toList() }).take(8)
}

/** The size every cover is decoded at, wide enough for the biggest card and the same wherever it is shown. */
private const val COVER_WIDTH = 640
private const val COVER_HEIGHT = 900

/**
 * The one request every card uses for a cover. It names its own size and its own memory entry: asked
 * for at whatever size a card happens to be at that moment, a cover that grows from a small place
 * would be decoded small and then stretched, and a thumbnail from the lists would be reused for it.
 */
internal fun wrappedCoverRequest(context: Context, manga: Manga): ImageRequest =
	ImageRequest.Builder(context)
		.data(manga.coverUrl)
		.size(COVER_WIDTH, COVER_HEIGHT)
		.memoryCacheKey("wrapped:${manga.id}")
		.mangaSourceExtra(manga.source)
		.stableMangaCoverKey(manga, manga.coverUrl)
		.build()

/** A cover at full strength. One the reader chose to blur is blurred here too. */
@Composable
internal fun CoverImage(manga: Manga, imageLoader: ImageLoader, modifier: Modifier) {
	val context = LocalContext.current
	AsyncImage(
		model = remember(manga) { wrappedCoverRequest(context, manga) },
		imageLoader = imageLoader,
		contentDescription = null,
		contentScale = ContentScale.Crop,
		// Covers are scaled while they fly from card to card; the default filter turns that into jagged edges
		filterQuality = FilterQuality.High,
		modifier = modifier.coverBlur(manga),
	)
}

/**
 * The colour of a cover, for tinting a card. Pixels that are nearly white, black or grey are
 * ignored so one bright, saturated area decides it. Null when the cover cannot be read or has
 * no colour to speak of.
 */
internal suspend fun coverTint(context: Context, imageLoader: ImageLoader, manga: Manga): Color? =
	withContext(Dispatchers.Default) {
		try {
			val url = manga.coverUrl ?: return@withContext null
			val result = imageLoader.execute(
				ImageRequest.Builder(context)
					.data(url)
					.size(48, 48)
					.allowHardware(false)
					.mangaSourceExtra(manga.source)
					.stableMangaCoverKey(manga, url)
					.build(),
			)
			val decoded = result.toBitmapOrNull() ?: return@withContext null
			val readable = if (decoded.config == Bitmap.Config.HARDWARE) {
				decoded.copy(Bitmap.Config.ARGB_8888, false)
			} else {
				decoded
			} ?: return@withContext null
			val small = Bitmap.createScaledBitmap(readable, 16, 16, true)
			var r = 0.0
			var g = 0.0
			var b = 0.0
			var weight = 0.0
			val hsv = FloatArray(3)
			for (y in 0 until small.height) {
				for (x in 0 until small.width) {
					val argb = small.getPixel(x, y)
					if ((argb ushr 24) < 200) continue
					android.graphics.Color.colorToHSV(argb, hsv)
					val s = hsv[1]
					val v = hsv[2]
					if (v < 0.18f || s < 0.15f) continue
					val w = (s * v).toDouble()
					r += ((argb shr 16) and 0xFF) * w
					g += ((argb shr 8) and 0xFF) * w
					b += (argb and 0xFF) * w
					weight += w
				}
			}
			if (weight < 0.5) {
				null
			} else {
				Color((r / weight / 255.0).toFloat(), (g / weight / 255.0).toFloat(), (b / weight / 255.0).toFloat())
			}
		} catch (e: kotlinx.coroutines.CancellationException) {
			throw e
		} catch (_: Throwable) {
			null
		}
	}
