package org.koitharu.kotatsu.settings.compose

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.settings.SettingsActivity

/**
 * Window-Y based scroll request used by settings-search highlighting. The scaffold provides an
 * implementation; a highlighted [SettingsItem] passes its own window Y so the scaffold scrolls it
 * comfortably into view. (We do NOT use bringIntoViewRequester — it proved unreliable here.)
 */
val LocalSettingsHighlightScroll = compositionLocalOf<(Float) -> Unit> { {} }
val LocalSettingsScrollToTop = compositionLocalOf<(Float) -> Unit> { {} }

/**
 * Top-level container for every redesigned settings screen.
 *
 * Uses a plain scrolling [Column] (not a LazyColumn) so EVERY row is composed and laid out even
 * when off-screen — that is what lets settings-search reliably scroll to and highlight an option
 * anywhere on the page. Settings screens are short enough that non-lazy composition is fine.
 */
@Composable
fun SettingsScaffold(
	modifier: Modifier = Modifier,
	pullReveal: PullReveal? = null,
	content: SettingsListScope.() -> Unit,
) {
	val scope = SettingsListScope()
	scope.content()

	val scrollState = rememberScrollState()
	val activity = LocalContext.current.findSettingsActivity()
	LaunchedEffect(activity, scrollState) {
		activity?.appBar?.setExpanded(scrollState.value == 0, false)
	}
	val coroutineScope = rememberCoroutineScope()
	val viewportTop = remember { mutableFloatStateOf(0f) }
	val viewportHeight = remember { mutableIntStateOf(0) }
	val scrollTo = remember(scrollState, coroutineScope) {
		{ windowY: Float ->
			val bias = viewportHeight.intValue * 0.28f
			val target = (scrollState.value + (windowY - viewportTop.floatValue) - bias)
				.toInt()
				.coerceIn(0, scrollState.maxValue)
			coroutineScope.launch { scrollState.animateScrollTo(target) }
			Unit
		}
	}
	val scrollToTop = remember(scrollState, coroutineScope) {
		{ windowY: Float ->
			val target = (scrollState.value + windowY - viewportTop.floatValue)
				.toInt().coerceIn(0, scrollState.maxValue)
			coroutineScope.launch { scrollState.animateScrollTo(target) }
			Unit
		}
	}

	val pull = rememberPullState(pullReveal, scrollState)

	Box(
		modifier = modifier
			.fillMaxSize()
			.nestedScroll(rememberNestedScrollInteropConnection())
			.then(if (pullReveal != null) Modifier.nestedScroll(pull.connection) else Modifier)
			.onGloballyPositioned {
				viewportTop.floatValue = it.positionInWindow().y
				viewportHeight.intValue = it.size.height
			}
			.clipToBounds(),
	) {
		if (pullReveal != null) {
			PullCardHost(pullReveal, pull)
		}
		CompositionLocalProvider(
			LocalSettingsHighlightScroll provides scrollTo,
			LocalSettingsScrollToTop provides scrollToTop,
		) {
			Column(
				modifier = Modifier
					.fillMaxSize()
					.graphicsLayer { translationY = pull.distance.floatValue }
					.padding(horizontal = 16.dp)
					// Rounded top so content scrolling under the app bar is cut with the same
					// radius as the setting cards instead of a flat line.
					.clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
					.verticalScroll(scrollState)
					.padding(top = 8.dp, bottom = 24.dp),
			) {
				scope.items.forEach { item ->
					Box(Modifier.fillMaxWidth()) { item() }
				}
			}
		}
	}
}

private tailrec fun Context.findSettingsActivity(): SettingsActivity? = when (this) {
	is SettingsActivity -> this
	is ContextWrapper -> baseContext.findSettingsActivity()
	else -> null
}

/** Minimal builder mirroring the old `LazyListScope.item { }` call sites used across screens. */
class SettingsListScope {
	internal val items = mutableListOf<@Composable () -> Unit>()
	fun item(content: @Composable () -> Unit) {
		items += content
	}
}

/** Sits behind the list and is uncovered as the list is pulled down. Kept apart so a pull only redraws this. */
@Composable
private fun BoxScope.PullCardHost(pullReveal: PullReveal, pull: PullState) {
	Box(
		modifier = Modifier
			.align(Alignment.TopCenter)
			.fillMaxWidth()
			.padding(horizontal = 16.dp, vertical = 8.dp)
			.height(PULL_CARD_HEIGHT)
			.graphicsLayer {
				val cardHeight = (PULL_CARD_HEIGHT + 16.dp).toPx()
				translationY = pull.distance.floatValue - cardHeight
				alpha = (pull.distance.floatValue / pull.threshold).coerceIn(0f, 1f)
			},
	) {
		pullReveal.content(pull.progress())
	}
}

/**
 * A card revealed by pulling a settings screen down from the top. Releasing past the threshold
 * calls [onTrigger]. It is a shortcut, never the only way in: the same target should also be
 * reachable from a normal row on the screen.
 */
class PullReveal(
	val onTrigger: () -> Unit,
	/** Draws the card. `progress` runs from 0 to 1, where 1 means "release now opens it". */
	val content: @Composable (progress: Float) -> Unit,
)

private val PULL_CARD_HEIGHT = 112.dp
private val PULL_THRESHOLD = 120.dp
private val PULL_MAX = 168.dp

private class PullState(
	val distance: androidx.compose.runtime.MutableFloatState,
	val threshold: Float,
	val connection: NestedScrollConnection,
) {
	fun progress(): Float = (distance.floatValue / threshold).coerceIn(0f, 1f)
}

@Composable
private fun rememberPullState(pullReveal: PullReveal?, scrollState: androidx.compose.foundation.ScrollState): PullState {
	val density = LocalDensity.current
	val haptics = LocalHapticFeedback.current
	val reduceMotion = !LocalContext.current.isAnimationsEnabled
	val latest = rememberUpdatedState(pullReveal)
	val distance = remember { mutableFloatStateOf(0f) }
	val threshold = with(density) { PULL_THRESHOLD.toPx() }
	val maxPull = with(density) { PULL_MAX.toPx() }
	val animator = remember { Animatable(0f) }
	// A short tick tells the user the page is ready to open, before they let go
	LaunchedEffect(threshold) {
		snapshotFlow { distance.floatValue >= threshold }
			.distinctUntilChanged()
			.collect { armed -> if (armed) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
	}

	val connection = remember(scrollState, threshold, maxPull, reduceMotion) {
		object : NestedScrollConnection {
			override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
				if (latest.value == null || source != NestedScrollSource.UserInput) return Offset.Zero
				val current = distance.floatValue
				if (available.y < 0f && current > 0f) {
					// Dragging back up first gives the pulled distance back
					val raw = maxOf(available.y, -current / PULL_RESISTANCE)
					distance.floatValue = (current + raw * PULL_RESISTANCE).coerceAtLeast(0f)
					return Offset(0f, raw)
				}
				return Offset.Zero
			}

			override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
				if (latest.value == null || source != NestedScrollSource.UserInput) return Offset.Zero
				// Only what the list could not scroll any further is a pull
				if (available.y > 0f && scrollState.value == 0) {
					distance.floatValue = (distance.floatValue + available.y * PULL_RESISTANCE).coerceAtMost(maxPull)
					return Offset(0f, available.y)
				}
				return Offset.Zero
			}

			override suspend fun onPreFling(available: Velocity): Velocity {
				val current = distance.floatValue
				if (current <= 0f) return Velocity.Zero
				val open = current >= threshold
				if (reduceMotion) {
					distance.floatValue = 0f
				} else {
					animator.snapTo(current)
					animator.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f)) { distance.floatValue = value }
				}
				distance.floatValue = 0f
				if (open) latest.value?.let { it.onTrigger() }
				return available
			}
		}
	}
	return remember(connection) { PullState(distance, threshold, connection) }
}

/** How much of a finger's travel becomes pull, so the page feels like it has weight. */
private const val PULL_RESISTANCE = 0.5f
