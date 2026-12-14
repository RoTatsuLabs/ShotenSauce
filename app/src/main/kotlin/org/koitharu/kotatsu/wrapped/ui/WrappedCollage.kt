package org.koitharu.kotatsu.wrapped.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.ui.image.coverBlur
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.core.util.ext.toBitmapOrNull
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.wrapped.data.WrappedReport
import kotlin.math.ceil

/** Fewest covers a card needs before it is worth showing covers on it at all. */
internal const val MIN_COVERS = 3

/** The covers the report was able to load, the most read first. */
internal fun collageCovers(report: WrappedReport): List<Manga> {
	val ordered = report.data.collage.mapNotNull { report.manga[it] }
	return (ordered.ifEmpty { report.manga.values.toList() }).take(8)
}

/** A cover at full strength. One the reader chose to blur is blurred here too. */
@Composable
internal fun CoverImage(manga: Manga, imageLoader: ImageLoader, modifier: Modifier) {
	val context = LocalContext.current
	AsyncImage(
		model = remember(manga) {
			ImageRequest.Builder(context)
				.data(manga.coverUrl)
				.crossfade(true)
				.mangaSourceExtra(manga.source)
				.stableMangaCoverKey(manga, manga.coverUrl)
				.build()
		},
		imageLoader = imageLoader,
		contentDescription = null,
		contentScale = ContentScale.Crop,
		modifier = modifier.coverBlur(manga),
	)
}

/** A looping `0f..1f` that is a plain state, so reading it in a graphics layer never recomposes. */
@Composable
private fun loopPhase(durationMillis: Int, label: String): State<Float> {
	val env = LocalStoryEnv.current
	return if (env.reduceMotion) {
		remember { mutableFloatStateOf(0f) }
	} else {
		rememberInfiniteTransition(label = label).animateFloat(
			initialValue = 0f,
			targetValue = 1f,
			animationSpec = infiniteRepeatable(tween(durationMillis, easing = LinearEasing), RepeatMode.Restart),
			label = label,
		)
	}
}

/**
 * "Again and again": one column of equal, full-strength round covers down the end side of the
 * card, scrolling steadily upwards without a break. The covers arrive one after another from the
 * side and fly off to it when the card is left. Decoration only, hidden from screen readers.
 */
@Composable
internal fun BoxScope.CoverColumn(covers: List<Manga>, imageLoader: ImageLoader, side: Dp = 132.dp) {
	if (covers.isEmpty()) return
	val exit = LocalStoryExit.current
	BoxWithConstraints(
		Modifier
			.align(Alignment.CenterEnd)
			.fillMaxSize()
			.clipToBounds()
			.clearAndSetSemantics { },
	) {
		val step = side * 1.12f
		val count = ceil(maxHeight.value / step.value).toInt() + 2
		val loop = step * count
		// A steady 46 dp a second, however tall the screen is
		val phase = loopPhase((loop.value / 46f * 1000f).toInt().coerceAtLeast(4_000), "coverColumn")
		repeat(count) { index ->
			val enter = rememberReveal(120 + index * 90)
			CoverImage(
				manga = covers[index % covers.size],
				imageLoader = imageLoader,
				modifier = Modifier
					.align(Alignment.TopEnd)
					.offset(x = -(16.dp))
					.size(side)
					.graphicsLayer {
						val loopPx = loop.toPx()
						val raw = (step.toPx() * index - phase.value * loopPx) % loopPx
						translationY = (if (raw < 0f) raw + loopPx else raw) - step.toPx()
						// In from the end side with a little overshoot, out to the same side
						val fly = (1f - enter.value) * side.toPx() * 1.4f + exit.value * exit.value * side.toPx() * 1.6f
						translationX = fly
						val grow = 0.72f + 0.28f * enter.value
						scaleX = grow
						scaleY = grow
					}
					.clip(CircleShape),
			)
		}
	}
}

/**
 * "Which one…": big, full-strength tilted covers in two columns that drift in opposite
 * directions through the upper part of the card. They drop in one by one and fly off to either
 * side when the card is left. Decoration only, hidden from screen readers.
 */
@Composable
internal fun BoxScope.CoverTiles(covers: List<Manga>, imageLoader: ImageLoader) {
	if (covers.isEmpty()) return
	val exit = LocalStoryExit.current
	BoxWithConstraints(
		Modifier
			.align(Alignment.TopStart)
			.fillMaxSize()
			.clipToBounds()
			.clearAndSetSemantics { },
	) {
		val width = maxWidth * 0.40f
		val height = width * 1.38f
		val step = height * 1.1f
		val region = maxHeight * 0.64f
		val count = ceil((region.value + height.value) / step.value).toInt() + 1
		val loop = step * count
		val down = loopPhase((loop.value / 26f * 1000f).toInt().coerceAtLeast(4_000), "tilesDown")
		val up = loopPhase((loop.value / 34f * 1000f).toInt().coerceAtLeast(4_000), "tilesUp")
		for (column in 0..1) {
			val phase = if (column == 0) up else down
			val tilt = if (column == 0) -9f else 11f
			repeat(count) { index ->
				val enter = rememberReveal(160 + index * 110 + column * 70)
				val pick = (index * 2 + column) % covers.size
				CoverImage(
					manga = covers[pick],
					imageLoader = imageLoader,
					modifier = Modifier
						.align(Alignment.TopStart)
						.offset(x = if (column == 0) maxWidth * 0.05f else maxWidth * 0.55f, y = 0.dp)
						.size(width = width, height = height)
						.graphicsLayer {
							val loopPx = loop.toPx()
							val offsetPx = if (column == 0) 0f else step.toPx() * 0.5f
							val raw = if (column == 0) {
								// This column climbs
								(step.toPx() * index - phase.value * loopPx + offsetPx) % loopPx
							} else {
								// This one sinks, so the two never line up
								(step.toPx() * index + phase.value * loopPx + offsetPx) % loopPx
							}
							val y = (if (raw < 0f) raw + loopPx else raw) - step.toPx()
							translationY = y
							// Soft at both ends of the region so a tile never ends on a hard edge
							val edge = height.toPx() * 0.5f
							val top = (y + height.toPx()) / edge
							val bottom = (region.toPx() - y) / edge
							alpha = minOf(top, bottom, 1f).coerceIn(0f, 1f) * enter.value.coerceIn(0f, 1f)
							rotationZ = tilt + (1f - enter.value) * (if (column == 0) -26f else 26f)
							val grow = 0.6f + 0.4f * enter.value
							scaleX = grow
							scaleY = grow
							translationX = (if (column == 0) -1f else 1f) * exit.value * exit.value * maxWidth.toPx()
						}
						.clip(RoundedCornerShape(18.dp)),
				)
			}
		}
	}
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
