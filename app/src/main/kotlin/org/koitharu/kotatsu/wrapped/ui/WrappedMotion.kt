@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package org.koitharu.kotatsu.wrapped.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.settings.compose.asHero
import java.text.NumberFormat
import kotlin.math.floor

// ───────────────────────────── The shape that travels ─────────────────────────────

/** Where the one big shape sits on a card, what it looks like and which way it is turned. */
@Immutable
internal class StageSpec(
	val polygon: RoundedPolygon,
	val size: Dp,
	/** Centre, as a fraction of the screen's width and height. */
	val cx: Float,
	val cy: Float,
	val color: Color,
	val turn: Float,
)

internal fun WrappedSlide.stageSpec(p: SlidePalette): StageSpec = when (this) {
	WrappedSlide.Intro -> StageSpec(MaterialShapes.Cookie12Sided, 420.dp, 0.90f, 0.10f, p.fg.copy(alpha = 0.09f), 0f)
	WrappedSlide.Time -> StageSpec(MaterialShapes.Cookie6Sided, 360.dp, 0.92f, 0.16f, p.accent.copy(alpha = 0.11f), 30f)
	WrappedSlide.Chapters -> StageSpec(MaterialShapes.Flower, 340.dp, 0.04f, 0.20f, p.fg.copy(alpha = 0.09f), -20f)
	WrappedSlide.Rewind -> StageSpec(MaterialShapes.Sunny, 360.dp, 0.10f, 0.14f, p.accent.copy(alpha = 0.11f), 20f)
	WrappedSlide.Reveal -> StageSpec(MaterialShapes.Burst, 400.dp, 0.50f, 0.84f, p.fg.copy(alpha = 0.07f), -10f)
	WrappedSlide.Hero -> StageSpec(MaterialShapes.Cookie12Sided, 460.dp, 0.50f, 0.34f, p.accent.copy(alpha = 0.12f), 10f)
	WrappedSlide.Moments -> StageSpec(MaterialShapes.Gem, 320.dp, 0.92f, 0.12f, p.accent.copy(alpha = 0.11f), 25f)
	WrappedSlide.Titles -> StageSpec(MaterialShapes.Clover4Leaf, 320.dp, 0.94f, 0.08f, p.accent.copy(alpha = 0.10f), 45f)
	WrappedSlide.Genres -> StageSpec(MaterialShapes.SoftBurst, 380.dp, 0.96f, 0.88f, p.fg.copy(alpha = 0.08f), 0f)
	WrappedSlide.Rhythm -> StageSpec(MaterialShapes.Pentagon, 300.dp, 0.92f, 0.10f, p.accent.copy(alpha = 0.10f), -15f)
	WrappedSlide.Persona -> StageSpec(MaterialShapes.Cookie9Sided, 400.dp, 0.08f, 0.20f, p.fg.copy(alpha = 0.14f), 15f)
	WrappedSlide.Summary -> StageSpec(MaterialShapes.Cookie12Sided, 360.dp, 0.06f, 0.10f, p.fg.copy(alpha = 0.09f), 0f)
}

private fun blend(a: StageSpec, b: StageSpec, t: Float): StageSpec = StageSpec(
	polygon = if (t >= 0.5f) b.polygon else a.polygon,
	size = lerp(a.size, b.size, t),
	cx = lerp(a.cx, b.cx, t),
	cy = lerp(a.cy, b.cy, t),
	color = lerp(a.color, b.color, t.coerceIn(0f, 1f)),
	turn = lerp(a.turn, b.turn, t),
)

/**
 * One shape for the whole story. Instead of every card bringing its own decoration, this one
 * shape morphs into the next card's shape while it slides, resizes and changes colour, on a
 * spring that overshoots a little. [slideKey] says when the card changed.
 */
@Composable
internal fun ShapeStage(slideKey: Int, target: StageSpec, modifier: Modifier = Modifier) {
	val env = LocalStoryEnv.current
	val latest by rememberUpdatedState(target)
	val progress = remember { Animatable(1f) }
	var from by remember { mutableStateOf(target) }
	var to by remember { mutableStateOf(target) }

	LaunchedEffect(slideKey) {
		// Whatever is on screen right now, even half way, is where the next move starts from
		val t = progress.value
		from = if (t >= 1f) to else blend(from, to, t)
		to = latest
		if (env.reduceMotion) {
			progress.snapTo(1f)
		} else {
			progress.snapTo(0f)
			progress.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow))
		}
	}

	val morph = remember(from.polygon, to.polygon) { Morph(from.polygon, to.polygon) }
	val path = remember { Path() }
	val spin: State<Float> = if (env.reduceMotion) {
		remember { mutableFloatStateOf(0f) }
	} else {
		rememberInfiniteTransition(label = "stageSpin").animateFloat(
			initialValue = 0f,
			targetValue = 360f,
			animationSpec = infiniteRepeatable(tween(80_000, easing = LinearEasing), RepeatMode.Restart),
			label = "stageSpinAngle",
		)
	}
	Canvas(
		modifier
			.fillMaxSize()
			.clearAndSetSemantics { },
	) {
		val t = progress.value
		val a = from
		val b = to
		val side = lerp(a.size.toPx(), b.size.toPx(), t)
		val centreX = lerp(a.cx, b.cx, t) * size.width
		val centreY = lerp(a.cy, b.cy, t) * size.height
		path.rewind()
		morph.toPath(t.coerceIn(0f, 1f), path)
		withTransform({
			translate(centreX - side / 2f, centreY - side / 2f)
			rotate(spin.value + lerp(a.turn, b.turn, t), Offset(side / 2f, side / 2f))
			scale(side, side, Offset.Zero)
		}) {
			drawPath(path, lerp(a.color, b.color, t.coerceIn(0f, 1f)))
		}
	}
}

// ───────────────────────────── Words that arrive one by one ─────────────────────────────

/**
 * A headline whose words rise into place one after another. The size is picked so the longest
 * word fits the width, because a word is never broken across lines.
 */
@Composable
internal fun StaggeredText(
	text: String,
	color: Color,
	maxSize: TextUnit,
	modifier: Modifier = Modifier,
	minSize: TextUnit = 28.sp,
	delayMs: Int = 0,
	stepMs: Int = 90,
) {
	val words = remember(text) { text.split(' ').filter { it.isNotEmpty() } }
	val fontScale = LocalDensity.current.fontScale
	BoxWithConstraints(
		modifier
			.fillMaxWidth()
			.clearAndSetSemantics { contentDescription = text },
	) {
		val longest = words.maxOfOrNull { it.length }?.coerceAtLeast(1) ?: 1
		val fit = maxWidth.value / (longest * 0.62f) / fontScale
		val size = fit.coerceIn(minSize.value, maxSize.value).sp
		val style = MaterialTheme.typography.displayLarge.asHero().copy(
			fontSize = size,
			lineHeight = 1.02.em,
			letterSpacing = (-0.03).em,
			color = color,
		)
		FlowRow(horizontalArrangement = Arrangement.spacedBy((size.value * 0.22f).dp)) {
			words.forEachIndexed { index, word ->
				val reveal = rememberReveal(delayMs + index * stepMs)
				Text(
					text = word,
					style = style,
					maxLines = 1,
					softWrap = false,
					modifier = Modifier.revealed(reveal, rise = 44.dp),
				)
			}
		}
	}
}

// ───────────────────────────── A number that rolls into place ─────────────────────────────

private class RollLayout(
	val glyphs: List<androidx.compose.ui.text.TextLayoutResult>,
	val digits: List<androidx.compose.ui.text.TextLayoutResult>,
	val widths: List<Int>,
	val height: Int,
) {
	val total: Int get() = widths.sum()
}

/**
 * A number whose digits roll like an odometer, each one a little after the one before, ending on
 * the real value. It shrinks to fit the width. Under reduced motion it is just the number.
 */
@Composable
internal fun RollingNumber(
	value: Long,
	color: Color,
	maxSize: TextUnit,
	modifier: Modifier = Modifier,
	delayMs: Int = 100,
) {
	val env = LocalStoryEnv.current
	val text = remember(value) { NumberFormat.getIntegerInstance().format(value) }
	val measurer = rememberTextMeasurer()
	val density = LocalDensity.current
	val base = MaterialTheme.typography.displayLarge.asHero(tabularNumbers = true).copy(
		lineHeight = 1.em,
		letterSpacing = 0.em,
		color = color,
	)
	BoxWithConstraints(modifier.fillMaxWidth()) {
		val availablePx = with(density) { maxWidth.toPx() }
		val layout = remember(text, availablePx, maxSize, density.fontScale) {
			val full = measurer.measure(text, base.copy(fontSize = maxSize))
			val scale = if (full.size.width > availablePx) availablePx / full.size.width else 1f
			val style = base.copy(fontSize = (maxSize.value * scale).sp)
			val glyphs = text.map { measurer.measure(it.toString(), style) }
			val digits = (0..9).map { measurer.measure(it.toString(), style) }
			val digitWidth = digits.maxOf { it.size.width }
			RollLayout(
				glyphs = glyphs,
				digits = digits,
				widths = text.mapIndexed { i, c -> if (c.isDigit()) digitWidth else glyphs[i].size.width },
				height = digits.maxOf { it.size.height },
			)
		}
		val targets = remember(text) { text.map { if (it.isDigit()) it.digitToInt() + 10f else 1f } }
		val spins = remember(text, env.reduceMotion) {
			targets.map { Animatable(if (env.reduceMotion) it else 0f) }
		}
		LaunchedEffect(spins) {
			if (env.reduceMotion) return@LaunchedEffect
			coroutineScope {
				spins.forEachIndexed { index, spin ->
					launch {
						delay(delayMs + index * 110L)
						spin.animateTo(targets[index], tween(1000 + index * 90, easing = FastOutSlowInEasing))
					}
				}
			}
		}
		Canvas(
			Modifier
				.size(with(density) { layout.total.toDp() }, with(density) { layout.height.toDp() })
				.clipToBounds()
				.clearAndSetSemantics { contentDescription = text },
		) {
			val h = layout.height.toFloat()
			var x = 0f
			text.forEachIndexed { i, c ->
				val a = spins[i].value
				if (c.isDigit()) {
					val whole = floor(a)
					val frac = a - whole
					val d0 = whole.toInt().mod(10)
					val d1 = (d0 + 1) % 10
					drawText(layout.digits[d0], topLeft = Offset(x, -frac * h))
					drawText(layout.digits[d1], topLeft = Offset(x, (1f - frac) * h))
				} else {
					drawText(layout.glyphs[i], topLeft = Offset(x, 0f), alpha = a.coerceIn(0f, 1f))
				}
				x += layout.widths[i]
			}
		}
	}
}
