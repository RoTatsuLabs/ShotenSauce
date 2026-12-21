package org.koitharu.kotatsu.wrapped.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.scaleIn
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.getValue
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
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.ui.dialog.ExpressivePillButton
import java.io.File
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.settings.compose.asHero
import org.koitharu.kotatsu.wrapped.data.WrappedReport

/** How long an unattended card stays before the next one comes in. */
private const val SLIDE_MILLIS = 9_000

/** The top title's card holds the longest: it is three scenes in one. */
private const val HERO_MILLIS = 15_000

/** When the top title's card moves to its second and third act. */
private const val HERO_WALL_AT = 3_600f / HERO_MILLIS
private const val HERO_WINNER_AT = 6_200f / HERO_MILLIS

/** How long the last card stays in a recorded video before it ends. */
private const val RECORD_END_MILLIS = 4_500L

/** Fraction of the width, from the leading edge, where a tap goes back instead of forward. */
private const val BACK_ZONE = 0.3f

/** How long the elements of a card take to fly out while the next card is already coming in. */
private const val EXIT_MILLIS = 800

@Composable
internal fun WrappedScreen(
	state: WrappedUiState,
	imageLoader: ImageLoader,
	onClose: () -> Unit,
	onShare: (Bitmap, Int, Int?) -> Unit,
	onSave: (Bitmap, Int, Int?) -> Unit,
	onVideo: (File, Int) -> Unit,
	onVideoFailed: () -> Unit,
) {
	val env = rememberStoryEnv()
	CompositionLocalProvider(LocalStoryEnv provides env) {
		when (state) {
			WrappedUiState.Loading -> LoadingScreen()
			WrappedUiState.Empty -> EmptyScreen(onClose)
			is WrappedUiState.Ready -> Story(state.report, imageLoader, onShare, onSave, onVideo, onVideoFailed)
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
	onShare: (Bitmap, Int, Int?) -> Unit,
	onSave: (Bitmap, Int, Int?) -> Unit,
	onVideo: (File, Int) -> Unit,
	onVideoFailed: () -> Unit,
) {
	val context = LocalContext.current
	var tint by remember(report) { mutableStateOf<Color?>(null) }
	LaunchedEffect(report) {
		val cover = report.data.topTitles.firstOrNull()?.let { report.manga[it.mangaId] }
		tint = cover?.let { coverTint(context, imageLoader, it) }
	}
	CompositionLocalProvider(LocalCoverTint provides tint) {
		StoryBody(report, imageLoader, onShare, onSave, onVideo, onVideoFailed)
	}
}

@OptIn(ExperimentalAnimationApi::class)
@Composable
private fun StoryBody(
	report: WrappedReport,
	imageLoader: ImageLoader,
	onShare: (Bitmap, Int, Int?) -> Unit,
	onSave: (Bitmap, Int, Int?) -> Unit,
	onVideo: (File, Int) -> Unit,
	onVideoFailed: () -> Unit,
) {
	val env = LocalStoryEnv.current
	val data = report.data
	// A card with nothing to show is left out rather than shown empty
	val slides = remember(report) {
		WrappedSlide.entries.filter {
			when (it) {
				WrappedSlide.Titles, WrappedSlide.Hero -> data.topTitles.isNotEmpty()
				WrappedSlide.Genres -> data.topGenres.isNotEmpty()
				WrappedSlide.Moments -> data.firstAt > 0L
				WrappedSlide.Compare -> data.novelDuration > 0L && data.totalDuration > data.novelDuration
				WrappedSlide.Best -> data.bestDayDuration > 0L
				WrappedSlide.Favorite -> data.favoriteOpens >= 2 && report.manga[data.favoriteTitle] != null
				else -> true
			}
		}
	}
	var index by rememberSaveable { mutableIntStateOf(0) }
	var held by remember { mutableStateOf(false) }
	// A long press opens the Save and Share pill and keeps the card still until it is closed
	var actions by remember { mutableStateOf(false) }
	// Playing the story through once, from the first card, while it is written to a video
	var recording by remember { mutableStateOf(false) }
	val layer = rememberGraphicsLayer()
	val context = LocalContext.current
	val haptic = LocalHapticFeedback.current
	val tilt = rememberTilt(enabled = !env.reduceMotion && !recording)
	val last = index >= slides.lastIndex
	// Each card gets its own timer; holding the screen freezes it where it is
	val progress = remember(index) { Animatable(0f) }
	val scope = rememberCoroutineScope()
	// Which way the story is moving, so the words come in from the side they are coming from
	var direction by remember { mutableIntStateOf(1) }
	val anchors = remember { CoverAnchors() }
	val covers = remember(report) { coverSlots(report) }
	// With only a few covers there is no tape or wall to show, so the top title comes straight out
	val montage = remember(report) { collageCovers(report).size >= MIN_COVERS }
	var heroAct by remember { mutableIntStateOf(HERO_TAPE) }

	// Every way of changing card goes through here. The card on screen starts to leave at once, its
	// elements flying out in order, while the next one is already coming in
	fun go(target: Int) {
		val to = target.coerceIn(0, slides.lastIndex)
		if (to == index) return
		direction = if (to > index) 1 else -1
		// Set only on the way in: a card that is leaving keeps the act it was on
		if (slides[to] == WrappedSlide.Hero) {
			heroAct = if (montage && (env.autoplay || recording)) HERO_TAPE else HERO_WINNER
		}
		index = to
	}

	LaunchedEffect(index) {
		actions = false
		// A soft tick for every card, but not for the first and not into a recording
		if (index > 0 && !recording) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
	}
	BackHandler(enabled = actions || recording) {
		if (recording) recording = false else actions = false
	}

	LaunchedEffect(index, held, actions, env.autoplay, recording) {
		if ((!env.autoplay && !recording) || last || held || actions) return@LaunchedEffect
		val millis = if (slides[index.coerceIn(0, slides.lastIndex)] == WrappedSlide.Hero) HERO_MILLIS else SLIDE_MILLIS
		val remaining = ((1f - progress.value) * millis).toInt().coerceAtLeast(1)
		progress.animateTo(1f, tween(remaining, easing = LinearEasing))
		go(index + 1)
	}

	// The acts follow the card's own timer, so holding the screen holds them too. Without a timer
	// the card shows its last act right away
	LaunchedEffect(index, env.autoplay, recording, montage) {
		if (slides.getOrNull(index) != WrappedSlide.Hero) return@LaunchedEffect
		snapshotFlow {
			val at = progress.value
			when {
				!montage || (!env.autoplay && !recording) || at >= HERO_WINNER_AT -> HERO_WINNER
				at >= HERO_WALL_AT -> HERO_WALL
				else -> HERO_TAPE
			}
		}.collect { heroAct = it }
	}

	// Starts over from the first card and plays the story through, once, into a video
	val startRecording: () -> Unit = {
		if (!recording) {
			actions = false
			index = 0
			recording = true
		}
	}

	// The video: the story plays through from the first card and every frame of it goes to the encoder
	LaunchedEffect(recording) {
		if (!recording) return@LaunchedEffect
		val file = WrappedExport.videoFile(context, data.year)
		var recorder: WrappedRecorder? = null
		try {
			// A frame for the first card to settle, then the size of what is on screen
			withFrameNanos { }
			val (width, height) = WrappedRecorder.fit(layer.size.width, layer.size.height)
			val active = WrappedRecorder(file, width, height)
			recorder = active
			coroutineScope {
				val frames = launch {
					while (isActive) {
						withFrameNanos { }
						val picture = layer.toImageBitmap().asAndroidBitmap()
						withContext(Dispatchers.Default) { active.write(picture) }
					}
				}
				snapshotFlow { index }.first { it >= slides.lastIndex }
				delay(RECORD_END_MILLIS)
				frames.cancelAndJoin()
			}
			withContext(Dispatchers.Default) { active.finish() }
			onVideo(file, data.year)
		} catch (e: CancellationException) {
			recorder?.abort()
			throw e
		} catch (_: Throwable) {
			recorder?.abort()
			onVideoFailed()
		} finally {
			recording = false
		}
	}

	val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
	val current = index.coerceIn(0, slides.lastIndex)
	// 0 to 1 with every card change, for the camera settling onto the covers
	val push = remember { Animatable(1f) }
	LaunchedEffect(current) {
		if (env.reduceMotion) return@LaunchedEffect
		push.snapTo(0f)
		push.animateTo(1f, tween(1600, easing = GlideEasing))
	}
	val palette = slides[current].palette()

	Box(
		modifier = Modifier
			.fillMaxSize()
			.pointerInput(slides.size) {
				detectTapGestures(
					onPress = {
						if (!recording) {
							held = true
							tryAwaitRelease()
							held = false
						}
					},
					onLongPress = {
						if (!recording && slides[index.coerceIn(0, slides.lastIndex)] != WrappedSlide.Summary) {
							haptic.performHapticFeedback(HapticFeedbackType.LongPress)
							actions = true
						}
					},
					onTap = { at ->
						when {
							recording -> Unit
							// A tap anywhere closes the pill instead of changing card
							actions -> actions = false
							else -> {
								val edge = size.width * BACK_ZONE
								val back = if (rtl) at.x > size.width - edge else at.x < edge
								go(if (back) index - 1 else index + 1)
							}
						}
					},
				)
			},
	) {
		// Everything that is part of a card is drawn through one layer, which is what a saved
		// picture and a recorded frame are taken from. The bars and buttons stay out of it
		Box(
			modifier = Modifier
				.fillMaxSize()
				.drawWithContent {
					layer.record { this@drawWithContent.drawContent() }
					drawLayer(layer)
				}
				.storyBackground(current, palette.bg, palette.bg2),
		) {
			// The one shape that travels from card to card
			ShapeStage(slideKey = current, target = slides[current].stageSpec(palette), tilt = tilt)
			AnimatedContent(
				targetState = current,
				modifier = Modifier.fillMaxSize(),
				transitionSpec = {
					if (env.reduceMotion) {
						EnterTransition.None togetherWith ExitTransition.None
					} else {
						// The card that leaves and the one that arrives overlap: the words of one fly out
						// to a side while the words of the other fly in from it, so there is no empty
						// moment between them. Only the light changes here; all movement belongs to the
						// elements, so a place kept for a cover never moves under it
						fadeIn(tween(520, delayMillis = 460)) togetherWith fadeOut(tween(360, delayMillis = EXIT_MILLIS - 360))
					}
				},
				label = "wrappedSlide",
			) { i ->
				// A card that is leaving plays its exit by itself, in step with the transition
				val cardExit = transition.animateFloat(
					transitionSpec = { if (env.reduceMotion) snap() else tween(EXIT_MILLIS, easing = LinearEasing) },
					label = "slideExit",
				) { if (it == EnterExitState.PostExit) 1f else 0f }
				CompositionLocalProvider(
					LocalStoryExit provides cardExit,
					LocalTilt provides tilt,
					LocalStoryDirection provides direction,
					LocalCoverAnchors provides anchors,
				) {
					Box(Modifier.fillMaxSize()) {
						when (slides[i]) {
							WrappedSlide.Intro -> IntroSlide(report)
							WrappedSlide.Time -> TimeSlide(data)
							WrappedSlide.Hero -> HeroSlide(report, heroAct)
							WrappedSlide.Titles -> TitlesSlide(report)
							WrappedSlide.Compare -> CompareSlide(data)
							WrappedSlide.Best -> BestSlide(report)
							WrappedSlide.Favorite -> FavoriteSlide(report, imageLoader)
							WrappedSlide.Chapters -> ChaptersSlide(report)
							WrappedSlide.Genres -> GenresSlide(report)
							WrappedSlide.Rhythm -> RhythmSlide(data)
							WrappedSlide.Moments -> MomentsSlide(report)
							WrappedSlide.Persona -> PersonaSlide(report)
							WrappedSlide.Summary -> SummarySlide(report, imageLoader, onShare, onSave, onRecord = startRecording, recording = recording)
						}
					}
				}
			}
			// The covers fly from the arrangement of one card to the next, over the cards' panels
			// and the whole stage pushes in a little as the card changes, then settles, like a camera move
			Box(
				Modifier
					.fillMaxSize()
					.graphicsLayer {
						// Starts a little closer and settles to rest at full size: it never grows past where it ends
						val zoom = 1f + 0.06f * (1f - push.value)
						scaleX = zoom
						scaleY = zoom
					},
			) {
				CoverStage(covers, imageLoader, slides[current].coverMode(heroAct), anchors)
			}
		}
		TopBar(
			year = data.year,
			count = slides.size,
			index = current,
			autoplay = env.autoplay || recording,
			progress = { progress.value },
			palette = palette,
			showSteps = env.touchExploration,
			onPrevious = { go(index - 1) },
			onNext = { go(index + 1) },
		)
		HoldActions(
			visible = actions,
			canSave = WrappedExport.canSaveToGallery,
			onShare = {
				actions = false
				scope.launch { onShare(layer.toImageBitmap().asAndroidBitmap(), data.year, current + 1) }
			},
			onSave = {
				actions = false
				scope.launch { onSave(layer.toImageBitmap().asAndroidBitmap(), data.year, current + 1) }
			},
		)
		RecordingBadge(visible = recording, onCancel = { recording = false })
	}
}

/** The pill that a long press on a card opens: its picture, for sharing or for the gallery. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BoxScope.HoldActions(visible: Boolean, canSave: Boolean, onShare: () -> Unit, onSave: () -> Unit) {
	AnimatedVisibility(
		visible = visible,
		modifier = Modifier
			.align(Alignment.BottomCenter)
			.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
			.padding(start = 24.dp, end = 24.dp, bottom = 28.dp),
		enter = fadeIn(tween(160)) +
			slideInVertically(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)) { it } +
			scaleIn(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow), initialScale = 0.8f),
		exit = fadeOut(tween(120)) + slideOutVertically(tween(160)) { it / 2 },
	) {
		Surface(
			shape = RoundedCornerShape(36.dp),
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
			contentColor = MaterialTheme.colorScheme.onSurface,
			shadowElevation = 8.dp,
		) {
			Row(
				modifier = Modifier.padding(8.dp),
				horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				ExpressivePillButton(
					text = stringResource(R.string.share),
					icon = painterResource(R.drawable.ic_share),
					modifier = Modifier.weight(1f),
					onClick = onShare,
				)
				if (canSave) {
					ExpressivePillButton(
						text = stringResource(R.string.wrapped_save_image),
						icon = painterResource(R.drawable.ic_download),
						modifier = Modifier.weight(1f),
						primary = false,
						onClick = onSave,
					)
				}
			}
		}
	}
}

/** Shown while the story is being recorded. It is not part of the picture that is recorded. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BoxScope.RecordingBadge(visible: Boolean, onCancel: () -> Unit) {
	AnimatedVisibility(
		visible = visible,
		modifier = Modifier
			.align(Alignment.TopCenter)
			.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
			.padding(top = 36.dp),
		enter = fadeIn(tween(200)) + scaleIn(spring(dampingRatio = Spring.DampingRatioNoBouncy), initialScale = 0.8f),
		exit = fadeOut(tween(160)),
	) {
		Surface(
			shape = RoundedCornerShape(28.dp),
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
			contentColor = MaterialTheme.colorScheme.onSurface,
			shadowElevation = 6.dp,
		) {
			Row(
				modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(10.dp),
			) {
				LoadingIndicator(modifier = Modifier.size(32.dp))
				Text(
					text = stringResource(R.string.wrapped_video_recording),
					style = MaterialTheme.typography.labelLarge,
				)
				TextButton(onClick = onCancel) {
					Text(stringResource(android.R.string.cancel))
				}
			}
		}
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
		}
	}
}
