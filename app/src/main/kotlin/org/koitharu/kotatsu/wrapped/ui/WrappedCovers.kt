package org.koitharu.kotatsu.wrapped.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil3.ImageLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.wrapped.data.WrappedReport
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** How many covers the story keeps on stage. They are the same covers from the first card to the last. */
internal const val COVER_SLOTS = 12

internal const val HERO_TAPE = 0
internal const val HERO_WALL = 1
internal const val HERO_WINNER = 2

/**
 * The covers of the stage, one per slot. The most read titles come first, in order, so that a card
 * that lists them can put each cover on its own row; the rest of the collage follows, and the list
 * repeats to fill every slot. Empty when the report has no cover at all.
 */
internal fun coverSlots(report: WrappedReport): List<Manga> {
	val ordered = LinkedHashMap<Long, Manga>()
	report.data.topTitles.forEach { title -> report.manga[title.mangaId]?.let { ordered.putIfAbsent(title.mangaId, it) } }
	collageCovers(report).forEach { ordered.putIfAbsent(it.id, it) }
	report.manga.values.forEach { ordered.putIfAbsent(it.id, it) }
	val distinct = ordered.values.toList()
	if (distinct.isEmpty()) return emptyList()
	return List(COVER_SLOTS) { distinct[it % distinct.size] }
}

/** How the covers are arranged on a card. They fly from the arrangement of one card to the next. */
internal sealed interface CoverMode {

	/** Off the end side of the screen, out of sight. */
	data object Away : CoverMode

	/** One column of round covers that scrolls steadily up the end side. */
	data object Column : CoverMode

	/** Two columns of tilted covers that drift in opposite directions. */
	data object Tiles : CoverMode

	/** Each cover sits where the card [card] says, through [coverAnchor]. */
	data class Anchored(val card: Int) : CoverMode
}

internal fun WrappedSlide.coverMode(heroAct: Int): CoverMode = when (this) {
	// The top title's card is three acts long: a tape of covers, a wall of them, then the one
	WrappedSlide.Hero -> when (heroAct) {
		HERO_TAPE -> CoverMode.Column
		HERO_WALL -> CoverMode.Tiles
		else -> CoverMode.Anchored(ordinal)
	}
	WrappedSlide.Titles -> CoverMode.Anchored(ordinal)
	else -> CoverMode.Away
}

/** A place a card has set aside for a cover, in screen coordinates. */
@Immutable
internal class CoverAnchor(
	val bounds: Rect,
	/** How round the corners are, from `0f` (square) to `0.5f` (a circle), read every frame. */
	val corner: () -> Float,
)

@Stable
internal class CoverAnchors {
	val items = mutableStateMapOf<Int, CoverAnchor>()
}

internal val LocalCoverAnchors = staticCompositionLocalOf<CoverAnchors?> { null }

/**
 * Marks this box as the place for the cover in [slot] on [card]. The box stays empty: the cover of
 * the story's stage flies here and settles into it. Keep it free of transforms from its parents,
 * because only changes of layout move the place.
 */
@Composable
internal fun Modifier.coverAnchor(card: WrappedSlide, slot: Int, corner: () -> Float = { 0.16f }): Modifier {
	val anchors = LocalCoverAnchors.current ?: return this
	val key = card.ordinal * 100 + slot
	DisposableEffect(anchors, key) { onDispose { anchors.items.remove(key) } }
	return onGloballyPositioned { anchors.items[key] = CoverAnchor(it.boundsInRoot(), corner) }
}

@Immutable
private class CoverFrame(
	val x: Float,
	val y: Float,
	val w: Float,
	val h: Float,
	val corner: Float,
	val rotation: Float,
	val alpha: Float,
)

private fun mix(a: CoverFrame, b: CoverFrame, t: Float) = CoverFrame(
	x = lerp(a.x, b.x, t),
	y = lerp(a.y, b.y, t),
	w = max(1f, lerp(a.w, b.w, t)),
	h = max(1f, lerp(a.h, b.h, t)),
	corner = lerp(a.corner, b.corner, t).coerceIn(0f, 0.5f),
	rotation = lerp(a.rotation, b.rotation, t),
	alpha = lerp(a.alpha, b.alpha, t).coerceIn(0f, 1f),
)

private class CoverSlot {
	val progress = Animatable(1f)
	var from by mutableStateOf<CoverFrame?>(null)
	var mode by mutableStateOf<CoverMode>(CoverMode.Away)
	var last: CoverFrame? = null
}

private fun away(slot: Int, w: Float, h: Float, d: Float): CoverFrame {
	val side = 64f * d
	return CoverFrame(
		x = w + 24f * d,
		y = h * (0.12f + 0.7f * slot / (COVER_SLOTS - 1)),
		w = side,
		h = side,
		corner = 0.5f,
		rotation = 0f,
		alpha = 0f,
	)
}

private fun column(slot: Int, w: Float, h: Float, d: Float, clock: Float): CoverFrame {
	val side = 132f * d
	val step = side * 1.12f
	val count = min(COVER_SLOTS, ceil(h / step).toInt() + 2)
	if (slot >= count) return away(slot, w, h, d)
	val loop = step * count
	// A steady 70 dp a second, however tall the screen is
	var raw = (step * slot - 70f * d * clock) % loop
	if (raw < 0f) raw += loop
	val y = raw - step
	// The covers run along a bow like a tape between two reels: they come in from beyond the edge at
	// the top, swing in to the middle of the screen and out again at the bottom, leaning along the curve
	val reach = 70f * d
	val t = ((y + side / 2f) / h).coerceIn(0f, 1f)
	val bow = 1f - sin(PI.toFloat() * t)
	val slope = -PI.toFloat() * cos(PI.toFloat() * t) * reach / h
	val lean = Math.toDegrees(atan(slope.toDouble())).toFloat()
	return CoverFrame(w - 16f * d - side + bow * reach, y, side, side, 0.5f, lean, 1f)
}

private fun tiles(slot: Int, w: Float, h: Float, d: Float, clock: Float): CoverFrame {
	val width = w * 0.40f
	val height = width * 1.38f
	val step = height * 1.1f
	val region = h * 0.64f
	val count = min(COVER_SLOTS / 2, ceil((region + height) / step).toInt() + 1)
	val column = slot % 2
	val index = slot / 2
	if (index >= count) return away(slot, w, h, d)
	val loop = step * count
	val shift = if (column == 0) 0f else step * 0.5f
	// One column climbs, the other sinks, so the two never line up
	val moved = if (column == 0) step * index - 34f * d * clock + shift else step * index + 26f * d * clock + shift
	var raw = moved % loop
	if (raw < 0f) raw += loop
	val y = raw - step
	// Soft at both ends of the region so a tile never ends on a hard edge
	val edge = height * 0.5f
	val alpha = min((y + height) / edge, (region - y) / edge).coerceIn(0f, 1f)
	return CoverFrame(
		x = if (column == 0) w * 0.05f else w * 0.55f,
		y = y,
		w = width,
		h = height,
		corner = (18f * d / width).coerceAtMost(0.5f),
		rotation = if (column == 0) -9f else 11f,
		alpha = alpha,
	)
}

private fun anchored(card: Int, slot: Int, w: Float, h: Float, d: Float, anchors: CoverAnchors, origin: Offset): CoverFrame {
	val anchor = anchors.items[card * 100 + slot] ?: return away(slot, w, h, d)
	val bounds = anchor.bounds
	return CoverFrame(
		x = bounds.left - origin.x,
		y = bounds.top - origin.y,
		w = bounds.width,
		h = bounds.height,
		corner = anchor.corner().coerceIn(0f, 0.5f),
		// A sticker is never stuck on quite straight
		rotation = ((slot % 3) - 1) * 2.5f,
		alpha = 1f,
	)
}

/**
 * The covers of the whole story, kept on one stage behind the words. A card does not bring covers
 * of its own: it says how they are arranged, and the covers that are already on screen fly there,
 * one after the other, so one card seems to grow out of the one before.
 */
@Composable
internal fun CoverStage(
	covers: List<Manga>,
	imageLoader: ImageLoader,
	mode: CoverMode,
	anchors: CoverAnchors,
	modifier: Modifier = Modifier,
) {
	if (covers.isEmpty()) return
	val env = LocalStoryEnv.current
	val density = LocalDensity.current.density
	val slots = remember { List(COVER_SLOTS) { CoverSlot() } }
	var area by remember { mutableStateOf(IntSize.Zero) }
	var origin by remember { mutableStateOf(Offset.Zero) }
	// How long the covers that scroll have been running, in seconds. They keep one speed all along, so
	// the card never seems to slow down or stall
	val clock = remember { mutableFloatStateOf(0f) }

	LaunchedEffect(mode, env.reduceMotion) {
		if (env.reduceMotion || (mode != CoverMode.Column && mode != CoverMode.Tiles)) return@LaunchedEffect
		clock.floatValue = 0f
		val start = withFrameNanos { it }
		while (true) {
			withFrameNanos { clock.floatValue = (it - start) / 1_000_000_000f }
		}
	}

	LaunchedEffect(mode) {
		slots.forEachIndexed { index, slot ->
			when {
				env.reduceMotion -> {
					slot.from = null
					slot.mode = mode
					slot.progress.snapTo(1f)
				}
				// Already heading there, perhaps interrupted half way: finish the trip
				slot.mode == mode -> if (slot.progress.value < 1f) {
					launch { slot.progress.animateTo(1f, tween(1100, easing = GlideEasing)) }
				}
				else -> launch {
					// One cover after the other, the first slots first
					delay(index * 45L)
					slot.from = slot.last
					slot.mode = mode
					slot.progress.snapTo(0f)
					slot.progress.animateTo(1f, tween(1100, easing = GlideEasing))
				}
			}
		}
	}

	val fill = MaterialTheme.colorScheme.surfaceContainerHighest
	Box(
		modifier
			.fillMaxSize()
			.onGloballyPositioned { origin = it.positionInRoot() }
			.onSizeChanged { area = it }
			.clearAndSetSemantics { },
	) {
		slots.forEachIndexed { index, slot ->
			val frameOf: () -> CoverFrame = {
				val w = area.width.toFloat()
				val h = area.height.toFloat()
				val to = when (val where = slot.mode) {
					CoverMode.Away -> away(index, w, h, density)
					CoverMode.Column -> column(index, w, h, density, clock.floatValue)
					CoverMode.Tiles -> tiles(index, w, h, density, clock.floatValue)
					is CoverMode.Anchored -> anchored(where.card, index, w, h, density, anchors, origin)
				}
				val from = slot.from
				val t = slot.progress.value
				val frame = if (from == null || t >= 1f) to else mix(from, to, t)
				slot.last = frame
				frame
			}
			Box(
				Modifier
					.layout { measurable, constraints ->
						val frame = frameOf()
						val placeable = measurable.measure(
							Constraints.fixed(frame.w.roundToInt().coerceAtLeast(1), frame.h.roundToInt().coerceAtLeast(1)),
						)
						layout(constraints.maxWidth, constraints.maxHeight) {
							placeable.place(frame.x.roundToInt(), frame.y.roundToInt())
						}
					}
					.graphicsLayer {
						val frame = frameOf()
						alpha = frame.alpha
						rotationZ = frame.rotation
						shape = RoundedCornerShape(CornerSize(frame.corner * min(frame.w, frame.h)))
						clip = true
					}
					.background(fill)
					.drawWithContent {
						drawContent()
						// The white edge of a sticker, drawn inside the clip so it is never cut off
						val frame = frameOf()
						val edge = 2.dp.toPx()
						val radius = frame.corner * min(frame.w, frame.h)
						drawRoundRect(
							color = Color.White,
							topLeft = Offset(edge / 2, edge / 2),
							size = Size(size.width - edge, size.height - edge),
							cornerRadius = CornerRadius(radius),
							style = Stroke(edge),
						)
					},
			) {
				CoverImage(covers[index % covers.size], imageLoader, Modifier.fillMaxSize())
			}
		}
	}
}
