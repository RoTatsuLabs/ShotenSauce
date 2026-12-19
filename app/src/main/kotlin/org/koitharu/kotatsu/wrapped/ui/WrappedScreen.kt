package org.koitharu.kotatsu.wrapped.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.settings.compose.asHero
import org.koitharu.kotatsu.wrapped.data.WrappedReport

/** How long an unattended card stays before the next one comes in. */
private const val SLIDE_MILLIS = 6_000

/** The suspense card is a beat, not a read. */
private const val REVEAL_MILLIS = 3_600

/** Fraction of the width, from the leading edge, where a tap goes back instead of forward. */
private const val BACK_ZONE = 0.3f

/** How long the elements of a card take to fly out before the next one arrives. */
private const val EXIT_MILLIS = 300

@Composable
internal fun WrappedScreen(
	state: WrappedUiState,
	imageLoader: ImageLoader,
	onClose: () -> Unit,
	onShare: (Bitmap, Int) -> Unit,
	onSave: (Bitmap, Int) -> Unit,
) {
	val env = rememberStoryEnv()
	CompositionLocalProvider(LocalStoryEnv provides env) {
		when (state) {
			WrappedUiState.Loading -> LoadingScreen()
			WrappedUiState.Empty -> EmptyScreen(onClose)
			is WrappedUiState.Ready -> Story(state.report, imageLoader, onClose, onShare, onSave)
		}
	}
}

@Composable
private fun LoadingScreen() {
	Box(
		modifier = Modifier
			.fillMaxSize()
			.background(MaterialTheme.colorScheme.surface),
		contentAlignment = Alignment.Center,
	) {
		CircularProgressIndicator()
	}
}

@Composable
private fun EmptyScreen(onClose: () -> Unit) {
	val cs = MaterialTheme.colorScheme
	Box(
		modifier = Modifier
			.fillMaxSize()
			.background(cs.surface)
			.windowInsetsPadding(WindowInsets.safeDrawing)
			.padding(24.dp),
		contentAlignment = Alignment.Center,
	) {
		Column(horizontalAlignment = Alignment.CenterHorizontally) {
			Text(
				text = stringResource(R.string.wrapped_empty_title),
				style = MaterialTheme.typography.headlineMedium.asHero(),
				color = cs.onSurface,
				textAlign = TextAlign.Center,
			)
			Spacer(Modifier.height(12.dp))
			Text(
				text = stringResource(R.string.wrapped_empty_body),
				style = MaterialTheme.typography.bodyLarge,
				color = cs.onSurfaceVariant,
				textAlign = TextAlign.Center,
			)
			Spacer(Modifier.height(28.dp))
			Button(onClick = onClose, modifier = Modifier.heightIn(min = 56.dp)) {
				Text(stringResource(R.string.close), style = MaterialTheme.typography.labelLarge)
			}
		}
	}
}

/** Reads the colour of the top title's cover once, off the main thread, and hands it to every card. */
@Composable
private fun Story(
	report: WrappedReport,
	imageLoader: ImageLoader,
	onClose: () -> Unit,
	onShare: (Bitmap, Int) -> Unit,
	onSave: (Bitmap, Int) -> Unit,
) {
	val context = LocalContext.current
	var tint by remember(report) { mutableStateOf<Color?>(null) }
	LaunchedEffect(report) {
		val cover = report.data.topTitles.firstOrNull()?.let { report.manga[it.mangaId] }
		tint = cover?.let { coverTint(context, imageLoader, it) }
	}
	CompositionLocalProvider(LocalCoverTint provides tint) {
		StoryBody(report, imageLoader, onClose, onShare, onSave)
	}
}

/** The exit of a card that has already left: everything stays out of sight while it fades away. */
private val Gone: State<Float> = mutableFloatStateOf(1f)

@OptIn(ExperimentalAnimationApi::class)
@Composable
private fun StoryBody(
	report: WrappedReport,
	imageLoader: ImageLoader,
	onClose: () -> Unit,
	onShare: (Bitmap, Int) -> Unit,
	onSave: (Bitmap, Int) -> Unit,
) {
	val env = LocalStoryEnv.current
	val data = report.data
	// A card with nothing to show is left out rather than shown empty
	val slides = remember(report) {
		val covers = collageCovers(report).size
		WrappedSlide.entries.filter {
			when (it) {
				WrappedSlide.Titles, WrappedSlide.Hero -> data.topTitles.isNotEmpty()
				WrappedSlide.Reveal -> data.topTitles.isNotEmpty() && covers >= MIN_COVERS
				WrappedSlide.Rewind -> report.hasRewind()
				WrappedSlide.Genres -> data.topGenres.isNotEmpty()
				WrappedSlide.Moments -> data.firstAt > 0L
				else -> true
			}
		}
	}
	var index by rememberSaveable { mutableIntStateOf(0) }
	var held by remember { mutableStateOf(false) }
	val last = index >= slides.lastIndex
	// Each card gets its own timer; holding the screen freezes it where it is
	val progress = remember(index) { Animatable(0f) }
	val scope = rememberCoroutineScope()
	val exit = remember { Animatable(0f) }
	var leaving by remember { mutableStateOf(false) }

	// Every way of changing card goes through here, so the elements of the card on screen always
	// fly out in order first, and a second tap while that happens is ignored
	fun go(target: Int) {
		val to = target.coerceIn(0, slides.lastIndex)
		if (to == index || leaving) return
		scope.launch {
			leaving = true
			if (!env.reduceMotion) exit.animateTo(1f, tween(EXIT_MILLIS, easing = FastOutLinearInEasing))
			index = to
			exit.snapTo(0f)
			leaving = false
		}
	}

	LaunchedEffect(index, held, env.autoplay) {
		if (!env.autoplay || last || held) return@LaunchedEffect
		val millis = if (slides[index.coerceIn(0, slides.lastIndex)] == WrappedSlide.Reveal) REVEAL_MILLIS else SLIDE_MILLIS
		val remaining = ((1f - progress.value) * millis).toInt().coerceAtLeast(1)
		progress.animateTo(1f, tween(remaining, easing = LinearEasing))
		go(index + 1)
	}

	val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
	val current = index.coerceIn(0, slides.lastIndex)
	val palette = slides[current].palette()
	// One background for the whole story, so colour flows from card to card instead of cutting
	val colorSpec = if (env.reduceMotion) snap<Color>() else tween<Color>(560, easing = FastOutSlowInEasing)
	val top = animateColorAsState(palette.bg, colorSpec, label = "wrappedBackground")
	val bottom = animateColorAsState(palette.bg2, colorSpec, label = "wrappedBackgroundEnd")

	Box(
		modifier = Modifier
			.fillMaxSize()
			.drawBehind { drawRect(Brush.verticalGradient(listOf(top.value, bottom.value))) }
			.pointerInput(slides.size) {
				detectTapGestures(
					onPress = {
						held = true
						tryAwaitRelease()
						held = false
					},
					onTap = { at ->
						val edge = size.width * BACK_ZONE
						val back = if (rtl) at.x > size.width - edge else at.x < edge
						go(if (back) index - 1 else index + 1)
					},
				)
			},
	) {
		// The one shape that travels from card to card
		ShapeStage(slideKey = current, target = slides[current].stageSpec(palette))
		AnimatedContent(
			targetState = current,
			modifier = Modifier.fillMaxSize(),
			transitionSpec = {
				if (env.reduceMotion) {
					EnterTransition.None togetherWith ExitTransition.None
				} else {
					// The elements have already left by now. The new card springs in from the side it
					// is reached from; going back plays it in reverse
					val dir = if (targetState > initialState) 1 else -1
					val enter = slideInHorizontally(
						animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
					) { dir * it / 5 } +
						scaleIn(
							animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
							initialScale = 0.94f,
						) +
						fadeIn(tween(200, delayMillis = 60))
					enter togetherWith fadeOut(tween(140))
				}
			},
			label = "wrappedSlide",
		) { i ->
			// Only the card that is current plays the exit; one that has already left stays empty
			val cardExit: State<Float> = if (i == current) exit.asState() else Gone
			CompositionLocalProvider(LocalStoryExit provides cardExit) {
				when (slides[i]) {
					WrappedSlide.Intro -> IntroSlide(report)
					WrappedSlide.Time -> TimeSlide(data)
					WrappedSlide.Rewind -> RewindSlide(report, imageLoader)
					WrappedSlide.Reveal -> RevealSlide(report, imageLoader)
					WrappedSlide.Hero -> HeroSlide(report, imageLoader)
					WrappedSlide.Titles -> TitlesSlide(report, imageLoader)
					WrappedSlide.Chapters -> ChaptersSlide(report)
					WrappedSlide.Genres -> GenresSlide(report)
					WrappedSlide.Rhythm -> RhythmSlide(data)
					WrappedSlide.Moments -> MomentsSlide(report)
					WrappedSlide.Persona -> PersonaSlide(report)
					WrappedSlide.Summary -> SummarySlide(report, imageLoader, onShare, onSave)
				}
			}
		}
		TopBar(
			year = data.year,
			count = slides.size,
			index = current,
			autoplay = env.autoplay,
			progress = { progress.value },
			palette = palette,
			showSteps = env.touchExploration,
			onPrevious = { go(index - 1) },
			onNext = { go(index + 1) },
			onClose = onClose,
		)
	}
}

@Composable
private fun TopBar(
	year: Int,
	count: Int,
	index: Int,
	autoplay: Boolean,
	progress: () -> Float,
	palette: SlidePalette,
	showSteps: Boolean,
	onPrevious: () -> Unit,
	onNext: () -> Unit,
	onClose: () -> Unit,
) {
	val position = stringResource(R.string.wrapped_card_position, index + 1, count)
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
			.padding(start = 16.dp, end = 8.dp, top = 12.dp),
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(end = 8.dp)
				.clearAndSetSemantics { contentDescription = position },
			horizontalArrangement = Arrangement.spacedBy(4.dp),
		) {
			repeat(count) { i ->
				Canvas(
					Modifier
						.weight(1f)
						.height(4.dp),
				) {
					val corner = CornerRadius(size.height / 2f)
					drawRoundRect(palette.fg.copy(alpha = 0.25f), cornerRadius = corner)
					val fraction = when {
						i < index -> 1f
						i == index -> if (autoplay && index < count - 1) progress() else 1f
						else -> 0f
					}
					if (fraction > 0f) {
						drawRoundRect(palette.fg, size = Size(size.width * fraction, size.height), cornerRadius = corner)
					}
				}
			}
		}
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = stringResource(R.string.wrapped_label, year),
				style = MaterialTheme.typography.titleSmall,
				color = palette.fg,
				modifier = Modifier
					.weight(1f)
					.padding(end = 8.dp),
				maxLines = 1,
			)
			if (showSteps) {
				IconButton(onClick = onPrevious, enabled = index > 0) {
					Icon(
						painter = painterResource(R.drawable.ic_arrow_back),
						contentDescription = stringResource(R.string.wrapped_previous),
						tint = palette.fg.copy(alpha = if (index > 0) 1f else 0.38f),
					)
				}
				IconButton(onClick = onNext, enabled = index < count - 1) {
					Icon(
						painter = painterResource(R.drawable.ic_arrow_forward),
						contentDescription = stringResource(R.string.wrapped_next),
						tint = palette.fg.copy(alpha = if (index < count - 1) 1f else 0.38f),
					)
				}
			}
			IconButton(onClick = onClose) {
				Icon(
					painter = painterResource(R.drawable.ic_close),
					contentDescription = stringResource(R.string.close),
					tint = palette.fg,
				)
			}
		}
	}
}
