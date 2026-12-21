@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.koitharu.kotatsu.wrapped.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import kotlinx.coroutines.delay
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.settings.compose.asHero

/** The cards of the story, in the order they are shown. */
internal enum class WrappedSlide {
	Intro,
	Time,
	Hero,
	Titles,
	Chapters,
	Genres,
	Compare,
	Rhythm,
	Best,
	Favorite,
	Moments,
	Persona,
	Summary,
}

/** What the viewer's device asks of an animated, auto-advancing screen. */
@Immutable
internal class StoryEnv(
	val reduceMotion: Boolean,
	val touchExploration: Boolean,
) {

	/** Cards advance on their own only when nothing asks for calm: no reduced motion, no screen reader. */
	val autoplay: Boolean
		get() = !reduceMotion && !touchExploration
}

/** A long ease out: quick to leave, then gliding in to rest. Everything that arrives in Wrapped uses it. */
internal val GlideEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

internal val LocalStoryEnv = staticCompositionLocalOf { StoryEnv(reduceMotion = false, touchExploration = false) }

@Composable
internal fun rememberStoryEnv(): StoryEnv {
	val context = LocalContext.current
	val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
	var touch by remember { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
	DisposableEffect(manager) {
		val listener = AccessibilityManager.TouchExplorationStateChangeListener { touch = it }
		manager?.addTouchExplorationStateChangeListener(listener)
		onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
	}
	return StoryEnv(reduceMotion = !context.isAnimationsEnabled, touchExploration = touch)
}

/** The colours of one card. Everything comes from the app's own scheme, so a custom palette carries over. */
@Immutable
internal class SlidePalette(
	val bg: Color,
	val fg: Color,
	val accent: Color,
	/** A panel that sits on [bg]. */
	val panel: Color,
	/** The colour the background fades to at the bottom. */
	val bg2: Color = bg,
) {
	val soft: Color get() = fg.copy(alpha = 0.82f)
	val faint: Color get() = fg.copy(alpha = 0.16f)
}

@Composable
internal fun WrappedSlide.palette(): SlidePalette {
	val cs = MaterialTheme.colorScheme
	// The colour of the top title's cover, once it has been read; null until then or if it has none
	val tint = LocalCoverTint.current
	return when (this) {
		WrappedSlide.Intro -> SlidePalette(
			cs.primaryContainer, cs.onPrimaryContainer, cs.primary, cs.onPrimaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.primaryContainer, cs.primary, 0.28f),
		)
		WrappedSlide.Time -> SlidePalette(
			cs.tertiary, cs.onTertiary, cs.onTertiary, cs.onTertiary.copy(alpha = 0.14f),
			bg2 = lerp(cs.tertiary, cs.primary, 0.3f),
		)
		WrappedSlide.Chapters -> SlidePalette(
			cs.tertiaryContainer, cs.onTertiaryContainer, cs.tertiary, cs.onTertiaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.tertiaryContainer, cs.tertiary, 0.28f),
		)
		WrappedSlide.Hero -> {
			val top = tint?.let { coverBackground(it, cs.surface, cs.onSurface) } ?: cs.surfaceContainerHigh
			SlidePalette(top, cs.onSurface, cs.primary, cs.surfaceContainer, bg2 = cs.surface)
		}
		WrappedSlide.Titles -> SlidePalette(
			cs.secondary, cs.onSecondary, cs.onSecondary, cs.onSecondary.copy(alpha = 0.14f),
			bg2 = lerp(cs.secondary, cs.tertiary, 0.3f),
		)
		WrappedSlide.Compare -> SlidePalette(
			cs.secondaryContainer, cs.onSecondaryContainer, cs.secondary, cs.onSecondaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.secondaryContainer, cs.tertiaryContainer, 0.5f),
		)
		WrappedSlide.Best -> SlidePalette(
			cs.tertiary, cs.onTertiary, cs.onTertiary, cs.onTertiary.copy(alpha = 0.14f),
			bg2 = lerp(cs.tertiary, cs.secondary, 0.4f),
		)
		WrappedSlide.Favorite -> SlidePalette(
			cs.primaryContainer, cs.onPrimaryContainer, cs.primary, cs.onPrimaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.primaryContainer, cs.secondary, 0.3f),
		)
		WrappedSlide.Moments -> SlidePalette(
			cs.tertiaryContainer, cs.onTertiaryContainer, cs.tertiary, cs.onTertiaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.tertiaryContainer, cs.tertiary, 0.24f),
		)
		WrappedSlide.Genres -> SlidePalette(
			cs.secondaryContainer, cs.onSecondaryContainer, cs.primary, cs.onSecondaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.secondaryContainer, cs.secondary, 0.26f),
		)
		WrappedSlide.Rhythm -> SlidePalette(
			cs.primaryContainer, cs.onPrimaryContainer, cs.primary, cs.onPrimaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.primaryContainer, cs.tertiaryContainer, 0.4f),
		)
		WrappedSlide.Persona -> SlidePalette(
			cs.primary, cs.onPrimary, cs.onPrimary, cs.onPrimary.copy(alpha = 0.14f),
			bg2 = lerp(cs.primary, cs.secondary, 0.34f),
		)
		WrappedSlide.Summary -> SlidePalette(
			cs.primary, cs.onPrimary, cs.onPrimary, cs.onPrimary.copy(alpha = 0.14f),
			bg2 = lerp(cs.primary, cs.tertiary, 0.5f),
		)
	}
}

/** The colour of the top title's cover, shared with every card that tints itself with it. */
internal val LocalCoverTint = staticCompositionLocalOf<Color?> { null }

/** How far through leaving the current card the story is, `0f..1f`. Elements fly out in order. */
internal val LocalStoryExit = staticCompositionLocalOf<State<Float>> { NoExit }

/** Which way the story is moving: `1` forwards, `-1` back. Words come in from that side and leave towards the other. */
internal val LocalStoryDirection = staticCompositionLocalOf { 1 }

private val NoExit: State<Float> = mutableFloatStateOf(0f)

/**
 * Mixes [cover] into [surface] as far as the text colour [onSurface] stays readable on the result,
 * so a loud cover tints the card without ever making it hard to read.
 */
internal fun coverBackground(cover: Color, surface: Color, onSurface: Color): Color {
	for (amount in floatArrayOf(0.42f, 0.30f, 0.20f, 0.10f)) {
		val mixed = lerp(surface, cover, amount)
		if (androidx.core.graphics.ColorUtils.calculateContrast(onSurface.toArgb(), mixed.toArgb()) >= 4.5) return mixed
	}
	return surface
}

/**
 * One card: the background, some decoration and a column of content pinned to the bottom. The
 * column scrolls when the text is scaled up far enough to not fit, instead of being cut off.
 */
@Composable
internal fun SlideFrame(
	palette: SlidePalette,
	decor: @Composable BoxScope.() -> Unit = {},
	content: @Composable ColumnScope.() -> Unit,
) {
	val insets = WindowInsets.safeDrawing.asPaddingValues()
	val direction = LocalLayoutDirection.current
	val rtl = direction == LayoutDirection.Rtl
	val startInset = if (rtl) insets.calculateRightPadding(direction) else insets.calculateLeftPadding(direction)
	val endInset = if (rtl) insets.calculateLeftPadding(direction) else insets.calculateRightPadding(direction)
	val tilt = LocalTilt.current
	Box(Modifier.fillMaxSize()) {
		// The decoration is behind the words, so it moves against the tilt and the words with it
		Box(
			Modifier
				.fillMaxSize()
				.graphicsLayer {
					translationX = -tilt.value.x * 16.dp.toPx()
					translationY = -tilt.value.y * 16.dp.toPx()
				},
		) {
			decor()
		}
		BoxWithConstraints(
			Modifier
				.fillMaxSize()
				.graphicsLayer {
					translationX = tilt.value.x * 5.dp.toPx()
					translationY = tilt.value.y * 5.dp.toPx()
				},
		) {
			val frameHeight = maxHeight
			Column(
				modifier = Modifier
					.fillMaxWidth()
					.verticalScroll(rememberScrollState())
					.heightIn(min = frameHeight)
					.padding(
						PaddingValues(
							start = 24.dp + startInset,
							end = 24.dp + endInset,
							top = TOP_BAR_CLEARANCE + insets.calculateTopPadding(),
							bottom = 32.dp + insets.calculateBottomPadding(),
						),
					),
				verticalArrangement = Arrangement.Bottom,
				content = content,
			)
		}
	}
}

/** Room reserved above the content for the progress bars and the close button. */
internal val TOP_BAR_CLEARANCE = 96.dp

/**
 * A number big enough to be the point of the card. It shrinks to fit the line instead of wrapping
 * or overflowing, so a large font size or a long number cannot break the layout.
 */
@Composable
internal fun HeroNumber(
	text: String,
	color: Color,
	maxSize: TextUnit,
	modifier: Modifier = Modifier,
	maxLines: Int = 1,
	description: String = text,
) {
	BasicText(
		text = text,
		modifier = modifier.clearAndSetSemantics { contentDescription = description },
		style = MaterialTheme.typography.displayLarge.asHero(tabularNumbers = maxLines == 1).copy(
			color = color,
			lineHeight = 1.05.em,
			letterSpacing = (-0.03).em,
		),
		maxLines = maxLines,
		softWrap = maxLines > 1,
		overflow = TextOverflow.Ellipsis,
		autoSize = TextAutoSize.StepBased(minFontSize = 28.sp, maxFontSize = maxSize, stepSize = 2.sp),
	)
}

/** The outline of [polygon] as a path in the unit square, for drawing it at any size. */
internal fun polygonPath(polygon: RoundedPolygon): Path = Path().also { Morph(polygon, polygon).toPath(0f, it) }

/** A slow-turning Material shape, drawn behind the content as decoration. */
@Composable
internal fun BoxScope.DecorShape(
	polygon: RoundedPolygon,
	size: Dp,
	alignment: Alignment,
	offset: DpOffset,
	color: Color,
	reverse: Boolean = false,
) {
	val env = LocalStoryEnv.current
	val enter = rememberReveal(delayMs = 80)
	val path = remember(polygon) { Path().also { Morph(polygon, polygon).toPath(0f, it) } }
	// One slow turn while the card is read, then it rests. Nothing here goes on forever
	val turn = remember { Animatable(0f) }
	LaunchedEffect(Unit) {
		if (!env.reduceMotion) turn.animateTo(if (reverse) -75f else 75f, tween(8000, easing = FastOutSlowInEasing))
	}
	val angle = turn.value
	Canvas(
		Modifier
			.align(alignment)
			.offset(offset.x, offset.y)
			.size(size)
			.graphicsLayer {
				val p = enter.value
				val grow = 0.5f + 0.5f * p
				scaleX = grow
				scaleY = grow
				alpha = p.coerceIn(0f, 1f)
			}
			.clearAndSetSemantics { },
	) {
		val s = this.size.minDimension
		withTransform({
			rotate(angle, Offset(s / 2f, s / 2f))
			scale(s, s, Offset.Zero)
		}) {
			drawPath(path, color)
		}
	}
}

/**
 * Fades, lifts and scales content in once when its card appears. The value can pass `1f` for a
 * moment (it springs), so clamp it before using it as a fraction. Reads as `1f` straight away
 * under reduced motion.
 */
@Composable
internal fun rememberReveal(delayMs: Int = 0, durationMs: Int? = null): Reveal {
	val env = LocalStoryEnv.current
	val progress = remember { Animatable(if (env.reduceMotion) 1f else 0f) }
	LaunchedEffect(Unit) {
		if (!env.reduceMotion) {
			delay(delayMs.toLong())
			// A long glide that eases out, so elements flow in and rest. A
			// given duration is a long, even ease instead, for the cards that take their time
			progress.animateTo(
				1f,
				if (durationMs == null) {
					tween(900, easing = GlideEasing)
				} else {
					tween(durationMs, easing = FastOutSlowInEasing)
				},
			)
		}
	}
	return remember(delayMs) { Reveal(progress.asState(), order = (delayMs / 90).coerceAtMost(9)) }
}

/** The progress of one element coming in, plus its place in the order elements go in and out. */
@Stable
internal class Reveal(private val state: State<Float>, val order: Int) : State<Float> {
	override val value: Float get() = state.value
}

@Composable
internal fun Modifier.revealed(progress: State<Float>, rise: Dp = 28.dp): Modifier {
	val exit = LocalStoryExit.current
	val side = LocalStoryDirection.current * (if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1)
	val order = (progress as? Reveal)?.order ?: 0
	return graphicsLayer {
		val p = progress.value
		// Leaving mirrors arriving: the elements that came in first go out first
		val out = (exit.value * 1.7f - order * 0.12f).coerceIn(0f, 1f)
		alpha = (p * 1.8f).coerceIn(0f, 1f) * (1f - out)
		translationY = (1f - p) * rise.toPx() - out * 12.dp.toPx()
		// In from the side the story is coming from, out towards the other
		translationX = side * ((1f - p) * 44.dp.toPx() - out * 96.dp.toPx())
		// Up out of the depth on the way in, on towards the viewer on the way out
		val scale = (0.84f + 0.16f * p) * (1f + 0.22f * out)
		scaleX = scale
		scaleY = scale
	}
}

/** Brings this element in on its own beat, [delayMs] after its card appears. */
@Composable
internal fun Modifier.entering(delayMs: Int, rise: Dp = 22.dp): Modifier = revealed(rememberReveal(delayMs), rise)

/**
 * For what sits inside a panel: it fades and lifts a little after the panel has arrived, without
 * moving sideways, so nothing is ever cut off by the panel's edge. The panel takes care of leaving.
 */
@Composable
internal fun Modifier.settling(delayMs: Int): Modifier {
	val progress = rememberReveal(delayMs)
	return graphicsLayer {
		alpha = progress.value.coerceIn(0f, 1f)
		translationY = (1f - progress.value) * 10.dp.toPx()
	}
}

/**
 * Fades a whole panel in and out with its card, without moving it, so that a place kept for a cover
 * inside the panel stays where it is.
 */
@Composable
internal fun Modifier.fadedIn(progress: State<Float>): Modifier {
	val exit = LocalStoryExit.current
	val order = (progress as? Reveal)?.order ?: 0
	return graphicsLayer {
		val out = (exit.value * 1.7f - order * 0.12f).coerceIn(0f, 1f)
		alpha = (progress.value * 1.8f).coerceIn(0f, 1f) * (1f - out)
	}
}

/** Counts from zero up to [target] when the card opens; just [target] under reduced motion. */
@Composable
internal fun rememberCountUp(target: Long): Long {
	val env = LocalStoryEnv.current
	val progress = remember(target) { Animatable(if (env.reduceMotion) 1f else 0f) }
	LaunchedEffect(target) {
		if (!env.reduceMotion) progress.animateTo(1f, tween(1000, easing = FastOutSlowInEasing))
	}
	return (target * progress.value).toLong()
}

/**
 * Huge words stacked in rows that drift in opposite directions behind a card, like type on a
 * moving wall. It is texture, not content, so it is hidden from screen readers and stands still
 * under reduced motion.
 */
@Composable
internal fun BoxScope.BackdropWords(word: String, color: Color) {
	val env = LocalStoryEnv.current
	val measurer = androidx.compose.ui.text.rememberTextMeasurer()
	val style = MaterialTheme.typography.displayLarge.asHero().copy(
		fontSize = 108.sp,
		letterSpacing = (-0.04).em,
		lineHeight = 1.em,
	)
	val layout = remember(word, style) { measurer.measure(word, style) }
	// The rows slide in as the card arrives and come to rest, instead of running on forever
	val drift = remember { Animatable(if (env.reduceMotion) 0.12f else 0f) }
	LaunchedEffect(Unit) {
		if (!env.reduceMotion) drift.animateTo(0.12f, tween(9000, easing = FastOutSlowInEasing))
	}
	val phase: State<Float> = drift.asState()
	Canvas(
		Modifier
			.fillMaxSize()
			.clearAndSetSemantics { },
	) {
		val w = layout.size.width.toFloat().coerceAtLeast(1f)
		val h = layout.size.height.toFloat()
		val step = w + w * 0.2f
		val rowHeight = h * 0.86f
		val rows = (size.height / rowHeight).toInt() + 2
		for (row in 0 until rows) {
			val direction = if (row % 2 == 0) 1f else -1f
			var x = (phase.value * step * 3f * direction) % step - step
			val y = row * rowHeight - h * 0.25f
			while (x < size.width) {
				drawText(layout, color = color, topLeft = Offset(x, y))
				x += step
			}
		}
	}
}

/**
 * A short burst of confetti, once, when the last card arrives. Forty flat pieces fall from the top
 * on their own paths and fade out; nothing loops and nothing is blurred. Skipped under reduced motion.
 */
@Composable
internal fun Confetti(colors: List<Color>, modifier: Modifier = Modifier) {
	val env = LocalStoryEnv.current
	if (env.reduceMotion || colors.isEmpty()) return
	val fall = remember { Animatable(0f) }
	LaunchedEffect(Unit) {
		delay(700)
		fall.animateTo(1f, tween(3200, easing = LinearEasing))
	}
	// Fixed seeds, so every viewing looks the same and no random state is kept
	val pieces = remember {
		List(40) { i ->
			val a = ((i * 7919) % 1000) / 1000f
			val b = ((i * 104729) % 1000) / 1000f
			val c = ((i * 15485863) % 1000) / 1000f
			Triple(a, b, c)
		}
	}
	Canvas(
		modifier
			.fillMaxSize()
			.clearAndSetSemantics { },
	) {
		val t = fall.value
		if (t <= 0f || t >= 1f) return@Canvas
		pieces.forEachIndexed { i, (a, b, c) ->
			val speed = 0.7f + b * 0.6f
			val y = (t * speed * 1.25f - c * 0.25f) * size.height
			val x = a * size.width + kotlin.math.sin((t * 6f + c * 6f)) * 18.dp.toPx()
			val alpha = (1f - ((t - 0.65f) / 0.35f).coerceIn(0f, 1f))
			if (y < -20f || y > size.height) return@forEachIndexed
			rotate(degrees = t * 360f * (if (i % 2 == 0) 1f else -1f) * (0.5f + c), pivot = Offset(x, y)) {
				drawRoundRect(
					color = colors[i % colors.size].copy(alpha = alpha),
					topLeft = Offset(x - 5.dp.toPx(), y - 8.dp.toPx()),
					size = Size(10.dp.toPx(), 16.dp.toPx()),
					cornerRadius = CornerRadius(3.dp.toPx()),
				)
			}
		}
	}
}
