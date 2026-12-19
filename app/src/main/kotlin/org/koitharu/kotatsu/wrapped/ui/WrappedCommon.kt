@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.koitharu.kotatsu.wrapped.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
	Rewind,
	Reveal,
	Hero,
	Titles,
	Chapters,
	Genres,
	Rhythm,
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
		WrappedSlide.Time -> SlidePalette(cs.surface, cs.onSurface, cs.primary, cs.surfaceContainer, bg2 = cs.surfaceContainerHigh)
		WrappedSlide.Chapters -> SlidePalette(
			cs.tertiaryContainer, cs.onTertiaryContainer, cs.tertiary, cs.onTertiaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.tertiaryContainer, cs.tertiary, 0.28f),
		)
		WrappedSlide.Rewind -> SlidePalette(
			cs.secondaryContainer, cs.onSecondaryContainer, cs.primary, cs.onSecondaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.secondaryContainer, cs.primary, 0.22f),
		)
		WrappedSlide.Reveal -> SlidePalette(
			cs.inverseSurface, cs.inverseOnSurface, cs.inversePrimary, cs.inverseOnSurface.copy(alpha = 0.12f),
			bg2 = lerp(cs.inverseSurface, cs.primary, 0.22f),
		)
		WrappedSlide.Hero -> {
			val top = tint?.let { coverBackground(it, cs.surface, cs.onSurface) } ?: cs.surfaceContainerHigh
			SlidePalette(top, cs.onSurface, cs.primary, cs.surfaceContainer, bg2 = cs.surface)
		}
		WrappedSlide.Titles -> SlidePalette(cs.surface, cs.onSurface, cs.primary, cs.surfaceContainer, bg2 = cs.surfaceContainerHigh)
		WrappedSlide.Moments -> SlidePalette(
			cs.tertiaryContainer, cs.onTertiaryContainer, cs.tertiary, cs.onTertiaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.tertiaryContainer, cs.tertiary, 0.24f),
		)
		WrappedSlide.Genres -> SlidePalette(
			cs.secondaryContainer, cs.onSecondaryContainer, cs.primary, cs.onSecondaryContainer.copy(alpha = 0.12f),
			bg2 = lerp(cs.secondaryContainer, cs.secondary, 0.26f),
		)
		WrappedSlide.Rhythm -> SlidePalette(cs.surface, cs.onSurface, cs.primary, cs.surfaceContainer, bg2 = cs.surfaceContainerHigh)
		WrappedSlide.Persona -> SlidePalette(
			cs.primary, cs.onPrimary, cs.onPrimary, cs.onPrimary.copy(alpha = 0.14f),
			bg2 = lerp(cs.primary, cs.secondary, 0.34f),
		)
		WrappedSlide.Summary -> SlidePalette(
			cs.primaryContainer, cs.onPrimaryContainer, cs.primary, cs.surfaceContainerHigh,
			bg2 = lerp(cs.primaryContainer, cs.primary, 0.22f),
		)
	}
}

/** The colour of the top title's cover, shared with every card that tints itself with it. */
internal val LocalCoverTint = staticCompositionLocalOf<Color?> { null }

/** How far through leaving the current card the story is, `0f..1f`. Elements fly out in order. */
internal val LocalStoryExit = staticCompositionLocalOf<State<Float>> { NoExit }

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
	Box(Modifier.fillMaxSize()) {
		decor()
		BoxWithConstraints(Modifier.fillMaxSize()) {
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
	turnSeconds: Int = 80,
	reverse: Boolean = false,
) {
	val env = LocalStoryEnv.current
	val enter = rememberReveal(delayMs = 80)
	val path = remember(polygon) { Path().also { Morph(polygon, polygon).toPath(0f, it) } }
	val angle = if (env.reduceMotion) {
		0f
	} else {
		val transition = rememberInfiniteTransition(label = "decor")
		val turn by transition.animateFloat(
			initialValue = 0f,
			targetValue = if (reverse) -360f else 360f,
			animationSpec = infiniteRepeatable(tween(turnSeconds * 1000, easing = LinearEasing), RepeatMode.Restart),
			label = "decorTurn",
		)
		turn
	}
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
internal fun rememberReveal(delayMs: Int = 0): Reveal {
	val env = LocalStoryEnv.current
	val progress = remember { Animatable(if (env.reduceMotion) 1f else 0f) }
	LaunchedEffect(Unit) {
		if (!env.reduceMotion) {
			delay(delayMs.toLong())
			// A springy settle that overshoots a little, so elements land rather than just stop
			progress.animateTo(1f, spring(dampingRatio = 0.66f, stiffness = Spring.StiffnessLow))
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
	val order = (progress as? Reveal)?.order ?: 0
	return graphicsLayer {
		val p = progress.value
		// Leaving mirrors arriving: the elements that came in first go out first
		val out = (exit.value * 1.7f - order * 0.12f).coerceIn(0f, 1f)
		alpha = (p * 1.8f).coerceIn(0f, 1f) * (1f - out)
		translationY = (1f - p) * rise.toPx() - out * 36.dp.toPx()
		val scale = (0.94f + 0.06f * p) * (1f - 0.04f * out)
		scaleX = scale
		scaleY = scale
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
	val phase: State<Float> = if (env.reduceMotion) {
		remember { mutableFloatStateOf(0.3f) }
	} else {
		rememberInfiniteTransition(label = "backdrop").animateFloat(
			initialValue = 0f,
			targetValue = 1f,
			animationSpec = infiniteRepeatable(tween(90_000, easing = LinearEasing), RepeatMode.Restart),
			label = "backdropPhase",
		)
	}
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
