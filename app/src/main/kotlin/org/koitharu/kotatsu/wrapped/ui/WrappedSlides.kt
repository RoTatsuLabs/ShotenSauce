@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package org.koitharu.kotatsu.wrapped.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.asDisplayTitle
import org.koitharu.kotatsu.settings.compose.asHero
import org.koitharu.kotatsu.stats.ui.formatDurationShort
import org.koitharu.kotatsu.wrapped.data.WrappedReport
import org.koitharu.kotatsu.wrapped.domain.WrappedData
import org.koitharu.kotatsu.wrapped.domain.WrappedPersona
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.LocalTime
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.TimeUnit
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.em
import kotlin.math.roundToLong
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextAlign

private val NIGHT_HOURS = setOf(22, 23, 0, 1, 2)

// ───────────────────────────── Intro ─────────────────────────────

@Composable
internal fun IntroSlide(report: WrappedReport) {
	val data = report.data
	val p = WrappedSlide.Intro.palette()
	val reveal = rememberReveal()
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(data.year.toString(), p.fg.copy(alpha = 0.14f))
			DecorShape(MaterialShapes.Cookie9Sided, 380.dp, Alignment.TopEnd, DpOffset(90.dp, (-60).dp), p.accent.copy(alpha = 0.28f))
		},
	) {
		HeroNumber(
			text = data.year.toString(),
			color = p.accent,
			maxSize = 150.sp,
			modifier = Modifier
				.fillMaxWidth()
				.revealed(reveal),
		)
		Spacer(Modifier.height(28.dp))
		StaggeredText(
			text = stringResource(R.string.wrapped_title),
			color = p.fg,
			maxSize = 56.sp,
			delayMs = 120,
		)
		Spacer(Modifier.height(14.dp))
		Text(
			text = stringResource(R.string.wrapped_label, data.year),
			style = MaterialTheme.typography.titleMedium,
			color = MaterialTheme.colorScheme.onPrimary,
			modifier = Modifier
				.entering(520)
				.clip(CircleShape)
				.background(p.accent)
				.padding(horizontal = 16.dp, vertical = 6.dp),
		)
		Spacer(Modifier.height(20.dp))
		Text(
			text = stringResource(R.string.wrapped_intro_subtitle),
			style = MaterialTheme.typography.titleLarge,
			color = p.soft,
			modifier = Modifier.entering(680),
		)
		Spacer(Modifier.height(28.dp))
		FlowRow(
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			HintChip(stringResource(R.string.wrapped_intro_tap), p, Modifier.entering(860))
			HintChip(stringResource(R.string.wrapped_intro_hold), p, Modifier.entering(1000))
		}
	}
}

@Composable
private fun HintChip(text: String, p: SlidePalette, modifier: Modifier = Modifier) {
	Text(
		text = text,
		style = MaterialTheme.typography.labelLarge,
		color = p.fg,
		modifier = modifier
			.clip(CircleShape)
			.background(p.panel)
			.padding(horizontal = 14.dp, vertical = 8.dp),
	)
}

// ───────────────────────────── Time ─────────────────────────────

/** The remark for the hours counted so far: it moves on as the number passes each mark. */
private fun countRemark(hours: Long): Int = when {
	hours < 10L -> R.string.wrapped_count_remark_1
	hours < 50L -> R.string.wrapped_count_remark_2
	hours < 150L -> R.string.wrapped_count_remark_3
	else -> R.string.wrapped_count_remark_4
}

@Composable
internal fun TimeSlide(data: WrappedData) {
	val p = WrappedSlide.Time.palette()
	val reveal = rememberReveal()
	val env = LocalStoryEnv.current
	val resources = LocalContext.current.resources
	val hours = TimeUnit.MILLISECONDS.toHours(data.totalDuration)
	val inHours = hours >= 1L
	val value = if (inHours) hours else TimeUnit.MILLISECONDS.toMinutes(data.totalDuration)
	val progress = remember(value) { Animatable(if (env.reduceMotion) 1f else 0f) }
	LaunchedEffect(progress) {
		progress.animateTo(1f, tween(durationMillis = 4_500, delayMillis = 500, easing = FastOutSlowInEasing))
	}
	// Both change far less often than the progress does, so only they redraw the card
	val shown by remember(value) { derivedStateOf { (value * progress.value.toDouble()).roundToLong() } }
	val remark by remember(value) { derivedStateOf { countRemark(if (inHours) shown else 0L) } }
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(monthName(data.busiestMonth).uppercase(), p.fg.copy(alpha = 0.14f))
		},
	) {
		Text(
			text = stringResource(R.string.wrapped_time_lead, data.year),
			style = MaterialTheme.typography.titleLarge,
			color = p.soft,
			modifier = Modifier.revealed(reveal),
		)
		val style = MaterialTheme.typography.displayLarge.asHero(tabularNumbers = true)
			.copy(lineHeight = 1.05.em, letterSpacing = 0.em, color = p.accent)
		val measurer = rememberTextMeasurer()
		val density = LocalDensity.current
		BoxWithConstraints(
			Modifier
				.fillMaxWidth()
				.entering(150),
		) {
			val available = with(density) { maxWidth.toPx() }
			// Sized for the last number, so the digits do not change size while they count
			val size = remember(value, available, density.fontScale) {
				val full = measurer.measure(formatCount(value), style.copy(fontSize = 168.sp)).size.width
				if (full > available) (168f * available / full).sp else 168.sp
			}
			Text(
				text = formatCount(shown),
				style = style.copy(fontSize = size),
				maxLines = 1,
				softWrap = false,
			)
		}
		Text(
			text = pluralStringResource(
				if (inHours) R.plurals.wrapped_time_hours else R.plurals.wrapped_time_minutes,
				value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
			),
			style = MaterialTheme.typography.displaySmall.asHero(),
			color = p.fg,
			modifier = Modifier.entering(360),
		)
		Spacer(Modifier.height(10.dp))
		AnimatedContent(
			targetState = remark,
			transitionSpec = {
				(fadeIn(tween(400)) + slideInVertically(tween(500, easing = GlideEasing)) { it / 2 })
					.togetherWith(fadeOut(tween(200)) + slideOutVertically(tween(300)) { -it / 2 })
			},
			modifier = Modifier
				.fillMaxWidth()
				.entering(480),
			label = "remark",
		) { res ->
			Text(
				text = stringResource(res),
				style = MaterialTheme.typography.headlineMedium.asHero(tabularNumbers = false),
				color = p.fg,
			)
		}
		if (hours >= 24L) {
			Spacer(Modifier.height(14.dp))
			Text(
				text = stringResource(R.string.wrapped_time_days, (hours / 24).toInt(), (hours % 24).toInt()),
				style = MaterialTheme.typography.titleMedium,
				color = p.soft,
				modifier = Modifier.entering(540),
			)
		}
		Spacer(Modifier.height(28.dp))
		MonthBars(data, p, chartDescription = stringResource(R.string.wrapped_time_chart))
		Spacer(Modifier.height(14.dp))
		Text(
			text = stringResource(
				R.string.wrapped_time_month,
				monthName(data.busiestMonth),
				formatDurationShort(resources, data.monthlyDuration[data.busiestMonth]).replace(' ', '\u00A0'),
			),
			style = MaterialTheme.typography.bodyLarge,
			color = p.soft,
			modifier = Modifier.entering(1400),
		)
	}
}

@Composable
private fun MonthBars(
	data: WrappedData,
	p: SlidePalette,
	chartDescription: String,
) {
	val peak = data.monthlyDuration.max().coerceAtLeast(1L)
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.entering(700)
			.clip(RoundedCornerShape(28.dp))
			.background(p.panel)
			.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp)
			.semantics { contentDescription = chartDescription },
	) {
		Text(
			text = chartDescription,
			style = MaterialTheme.typography.labelLarge,
			color = p.soft,
			modifier = Modifier.settling(850),
		)
		Spacer(Modifier.height(12.dp))
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.height(140.dp),
			horizontalArrangement = Arrangement.spacedBy(6.dp),
			verticalAlignment = Alignment.Bottom,
		) {
			data.monthlyDuration.forEachIndexed { month, duration ->
				val fraction = (duration.toFloat() / peak).coerceIn(0f, 1f)
				val grow = rememberReveal(delayMs = 900 + month * 45)
				Box(
					modifier = Modifier
						.weight(1f)
						.height((140f * fraction).coerceAtLeast(4f).dp)
						.graphicsLayer {
							scaleY = grow.value.coerceIn(0f, 1.1f)
							transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
						}
						.clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
						.background(if (month == data.busiestMonth) p.accent else p.fg.copy(alpha = 0.35f)),
				)
			}
		}
		Spacer(Modifier.height(8.dp))
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			for (month in 0 until 12) {
				Text(
					text = monthInitial(month),
					modifier = Modifier
						.weight(1f)
						.settling(950 + month * 45),
					style = MaterialTheme.typography.labelSmall,
					color = if (month == data.busiestMonth) p.accent else p.soft,
					fontWeight = if (month == data.busiestMonth) FontWeight.ExtraBold else FontWeight.Medium,
					maxLines = 1,
					softWrap = false,
					textAlign = androidx.compose.ui.text.style.TextAlign.Center,
				)
			}
		}
	}
}

// ───────────────────────────── Chapters ─────────────────────────────

@Composable
internal fun ChaptersSlide(report: WrappedReport) {
	val data = report.data
	val p = WrappedSlide.Chapters.palette()
	val reveal = rememberReveal()
	val resources = LocalContext.current.resources
	val showPages = data.pages > 0
	val value = (if (showPages) data.pages else data.chapters).toLong()
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(
				pluralStringResource(
					if (showPages) R.plurals.wrapped_pages_unit else R.plurals.wrapped_chapters_unit,
					value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
				).uppercase(),
				p.fg.copy(alpha = 0.14f),
			)
		},
	) {
		Text(
			text = stringResource(if (showPages) R.string.wrapped_pages_lead else R.string.wrapped_chapters_lead),
			style = MaterialTheme.typography.titleLarge,
			color = p.soft,
			modifier = Modifier.revealed(reveal),
		)
		RollingNumber(
			value = value,
			color = p.fg,
			maxSize = 168.sp,
			delayMs = 150,
			modifier = Modifier.entering(150),
		)
		Text(
			text = pluralStringResource(
				if (showPages) R.plurals.wrapped_pages_unit else R.plurals.wrapped_chapters_unit,
				value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
			),
			style = MaterialTheme.typography.displaySmall.asHero(),
			color = p.fg,
			modifier = Modifier.entering(360),
		)
		if (showPages && data.chapters > 0) {
			Spacer(Modifier.height(12.dp))
			Text(
				text = stringResource(
					R.string.wrapped_chapters_across,
					resources.getQuantityString(R.plurals.chapters, data.chapters, data.chapters),
				),
				style = MaterialTheme.typography.titleMedium,
				color = p.soft,
				modifier = Modifier.entering(500),
			)
		}
		if (data.novelDuration in 1 until data.totalDuration) {
			Spacer(Modifier.height(16.dp))
			FormatSplit(data, p, Modifier.entering(620))
		}
		Spacer(Modifier.height(28.dp))
		Column(
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				StatTile(
					value = formatCount(data.titlesRead.toLong()),
					label = stringResource(R.string.wrapped_tile_titles),
					background = p.accent,
					content = MaterialTheme.colorScheme.onTertiary,
					modifier = Modifier
						.weight(1f)
						.entering(760),
				)
				StatTile(
					value = formatCount(data.newTitles.toLong()),
					label = stringResource(R.string.wrapped_tile_new),
					background = p.panel,
					content = p.fg,
					modifier = Modifier
						.weight(1f)
						.entering(880),
				)
			}
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				StatTile(
					value = formatCount(data.activeDays.toLong()),
					label = stringResource(R.string.wrapped_tile_days),
					background = p.panel,
					content = p.fg,
					modifier = Modifier
						.weight(1f)
						.entering(1000),
				)
				StatTile(
					value = formatDurationShort(resources, data.longestSession),
					label = stringResource(R.string.wrapped_tile_longest),
					background = p.panel,
					content = p.fg,
					modifier = Modifier
						.weight(1f)
						.entering(1120),
				)
			}
		}
	}
}

@Composable
private fun StatTile(
	value: String,
	label: String,
	background: Color,
	content: Color,
	modifier: Modifier = Modifier,
) {
	Column(
		modifier = modifier
			.heightIn(min = 112.dp)
			.clip(RoundedCornerShape(28.dp))
			.background(background)
			.padding(18.dp),
		verticalArrangement = Arrangement.SpaceBetween,
	) {
		HeroNumber(
			text = value,
			color = content,
			maxSize = 40.sp,
			modifier = Modifier
				.fillMaxWidth()
				.settling(1150),
		)
		Spacer(Modifier.height(8.dp))
		Text(
			text = label,
			style = MaterialTheme.typography.labelLarge,
			color = content,
			modifier = Modifier.settling(1300),
		)
	}
}

// ───────────────────────────── Titles ─────────────────────────────

/** How the reading time divides between comics and novels, only shown when there is a bit of both. */
@Composable
private fun FormatSplit(data: WrappedData, p: SlidePalette, modifier: Modifier = Modifier) {
	val novel = Math.round(data.novelDuration * 100f / data.totalDuration).coerceIn(1, 99)
	val comics = 100 - novel
	val grow = rememberReveal(delayMs = 800)
	val label = stringResource(R.string.wrapped_format_split, comics, novel)
	Column(modifier.clearAndSetSemantics { contentDescription = label }) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.height(12.dp)
				.graphicsLayer {
					scaleX = grow.value.coerceIn(0f, 1f)
					transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
				}
				.clip(CircleShape),
			horizontalArrangement = Arrangement.spacedBy(3.dp),
		) {
			Box(
				Modifier
					.weight(comics.toFloat())
					.fillMaxHeight()
					.background(p.accent),
			)
			Box(
				Modifier
					.weight(novel.toFloat())
					.fillMaxHeight()
					.background(p.fg.copy(alpha = 0.55f)),
			)
		}
		Spacer(Modifier.height(8.dp))
		Text(
			text = label,
			style = MaterialTheme.typography.labelLarge,
			color = p.soft,
			modifier = Modifier.settling(950),
		)
	}
}

@Composable
internal fun TitlesSlide(report: WrappedReport) {
	val data = report.data
	val p = WrappedSlide.Titles.palette()
	val reveal = rememberReveal()
	val resources = LocalContext.current.resources
	val top = data.topTitles
	val first = top.first()
	val firstName = report.manga[first.mangaId]?.title.orEmpty()
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(stringResource(R.string.wrapped_titles_title).uppercase(), p.fg.copy(alpha = 0.14f))
		},
	) {
		Text(
			text = stringResource(R.string.wrapped_titles_title),
			style = MaterialTheme.typography.displaySmall.asHero(),
			color = p.accent,
			modifier = Modifier.revealed(reveal),
		)
		if (firstName.isNotEmpty()) {
			Spacer(Modifier.height(10.dp))
			Text(
				text = stringResource(R.string.wrapped_titles_lead, firstName, formatDurationShort(resources, first.duration)),
				style = MaterialTheme.typography.titleMedium,
				color = p.soft,
				maxLines = 3,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.entering(200),
			)
		}
		Spacer(Modifier.height(22.dp))
		Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
			top.forEachIndexed { index, title ->
				val delay = rememberReveal(delayMs = 120 + index * 90)
				val manga = report.manga[title.mangaId]
				val big = 28.dp
				val small = 4.dp
				val shape = RoundedCornerShape(
					topStart = if (index == 0) big else small,
					topEnd = if (index == 0) big else small,
					bottomStart = if (index == top.lastIndex) big else small,
					bottomEnd = if (index == top.lastIndex) big else small,
				)
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.fadedIn(delay)
						.clip(shape)
						.background(p.panel)
						.padding(horizontal = 16.dp, vertical = 12.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(14.dp),
				) {
					Text(
						text = (index + 1).toString(),
						style = MaterialTheme.typography.headlineMedium.asHero(tabularNumbers = true),
						color = p.accent,
						modifier = Modifier
							.width(26.dp)
							.revealed(delay, rise = 14.dp),
						maxLines = 1,
					)
					// The cover is on the story's stage; this is the place it flies to
					Box(
						Modifier
							.size(width = 48.dp, height = 68.dp)
							.then(if (manga != null) Modifier.coverAnchor(WrappedSlide.Titles, index) { 0.2f } else Modifier),
					)
					Column(
						Modifier
							.weight(1f)
							.revealed(delay, rise = 14.dp),
					) {
						Text(
							text = manga?.title ?: "",
							style = MaterialTheme.typography.titleMedium,
							color = p.fg,
							maxLines = 2,
							overflow = TextOverflow.Ellipsis,
						)
						Spacer(Modifier.height(2.dp))
						Text(
							text = titleDetail(resources, title.duration, title.chapters, title.pages),
							style = MaterialTheme.typography.bodyMedium,
							color = p.soft,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
				}
			}
		}
	}
}

// ───────────────────────────── Genres ─────────────────────────────

@Composable
internal fun GenresSlide(report: WrappedReport) {
	val data = report.data
	val p = WrappedSlide.Genres.palette()
	val reveal = rememberReveal()
	val genres = data.topGenres
	val top = genres.first()
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(top.name.uppercase(), p.fg.copy(alpha = 0.14f))
		},
	) {
		Text(
			text = stringResource(R.string.wrapped_genres_lead),
			style = MaterialTheme.typography.titleLarge,
			color = p.soft,
			modifier = Modifier.revealed(reveal),
		)
		StaggeredText(
			text = top.name,
			color = p.accent,
			maxSize = 80.sp,
			delayMs = 120,
		)
		Spacer(Modifier.height(8.dp))
		Text(
			text = stringResource(R.string.wrapped_genres_share, (top.share * 100f).toInt().coerceAtLeast(1)),
			style = MaterialTheme.typography.titleMedium,
			color = p.soft,
			modifier = Modifier.entering(480),
		)
		Spacer(Modifier.height(30.dp))
		Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
			genres.forEachIndexed { index, genre ->
				val fraction = (genre.share / top.share).coerceIn(0f, 1f)
				val row = rememberReveal(delayMs = 640 + index * 120)
				Column(Modifier.revealed(row, rise = 18.dp)) {
					Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
						Text(
							text = genre.name,
							style = MaterialTheme.typography.titleSmall,
							color = p.fg,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier.weight(1f),
						)
						Text(
							text = "${(genre.share * 100f).toInt().coerceAtLeast(1)}%",
							style = MaterialTheme.typography.titleSmall.asHero(tabularNumbers = true),
							color = p.fg,
						)
					}
					Spacer(Modifier.height(6.dp))
					Box(
						Modifier
							.fillMaxWidth()
							.height(14.dp)
							.clip(RoundedCornerShape(7.dp))
							.background(p.faint),
					) {
						Box(
							Modifier
								.fillMaxWidth((fraction * row.value).coerceIn(0f, 1f))
								.fillMaxHeight()
								.clip(RoundedCornerShape(7.dp))
								.background(if (index == 0) p.accent else p.fg.copy(alpha = 0.72f)),
						)
					}
				}
			}
		}
		if (data.newGenres.isNotEmpty()) {
			Spacer(Modifier.height(28.dp))
			Text(
				text = stringResource(R.string.wrapped_genres_new),
				style = MaterialTheme.typography.labelLarge,
				color = p.soft,
				modifier = Modifier.entering(1300),
			)
			Spacer(Modifier.height(10.dp))
			FlowRow(
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				verticalArrangement = Arrangement.spacedBy(8.dp),
			) {
				data.newGenres.forEachIndexed { index, name ->
					Text(
						text = name,
						style = MaterialTheme.typography.labelLarge,
						color = p.fg,
						modifier = Modifier
							.entering(1420 + index * 110)
							.border(1.dp, p.fg.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
							.padding(horizontal = 14.dp, vertical = 6.dp),
					)
				}
			}
		}
	}
}

// ───────────────────────────── Rhythm ─────────────────────────────

@Composable
internal fun RhythmSlide(data: WrappedData) {
	val p = WrappedSlide.Rhythm.palette()
	val grid = rememberReveal(delayMs = 500)
	val description = stringResource(R.string.wrapped_rhythm_desc, data.year, data.activeDays, data.longestStreak)
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(weekdayFull(data.busiestDay).uppercase(), p.fg.copy(alpha = 0.14f))
		},
	) {
		StaggeredText(
			text = stringResource(R.string.wrapped_rhythm_title),
			color = p.accent,
			maxSize = 40.sp,
		)
		Spacer(Modifier.height(10.dp))
		Text(
			text = stringResource(R.string.wrapped_rhythm_days, data.activeDays, data.daysElapsed),
			style = MaterialTheme.typography.titleMedium,
			color = p.soft,
			modifier = Modifier.entering(320),
		)
		Spacer(Modifier.height(20.dp))
		YearHeatmap(
			levels = data.dayLevels,
			p = p,
			description = description,
			reveal = grid,
		)
		Spacer(Modifier.height(20.dp))
		Row(
			modifier = Modifier.fillMaxWidth(),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			SmallStat(data.longestStreak.toString(), stringResource(R.string.wrapped_stat_streak), p, Modifier.weight(1f).entering(1100), rolling = data.longestStreak.toLong())
			SmallStat(weekdayName(data.busiestDay), stringResource(R.string.wrapped_stat_busiest_day), p, Modifier.weight(1f).entering(1240))
			SmallStat(hourLabel(data.peakHour), stringResource(R.string.wrapped_stat_peak_hour), p, Modifier.weight(1f).entering(1380))
		}
	}
}

@Composable
private fun SmallStat(value: String, label: String, p: SlidePalette, modifier: Modifier = Modifier, rolling: Long? = null) {
	Column(
		modifier = modifier
			.clip(RoundedCornerShape(16.dp))
			.background(p.panel)
			.padding(horizontal = 12.dp, vertical = 14.dp),
	) {
		if (rolling != null) {
			RollingNumber(value = rolling, color = p.accent, maxSize = 30.sp, delayMs = 500)
		} else {
			HeroNumber(text = value, color = p.accent, maxSize = 30.sp, modifier = Modifier.fillMaxWidth())
		}
		Spacer(Modifier.height(6.dp))
		Text(
			text = label,
			style = MaterialTheme.typography.labelMedium,
			color = p.soft,
		)
	}
}

@Composable
private fun YearHeatmap(
	levels: List<List<Int>>,
	p: SlidePalette,
	description: String,
	reveal: androidx.compose.runtime.State<Float>,
	modifier: Modifier = Modifier,
) {
	val measurer = rememberTextMeasurer()
	val labelStyle = MaterialTheme.typography.labelSmall.copy(color = p.soft, fontSize = 10.sp)
	val months = remember { (0 until 12).map { monthInitial(it) } }
	val colors = remember(p) {
		listOf(p.fg.copy(alpha = 0.10f), p.accent.copy(alpha = 0.30f), p.accent.copy(alpha = 0.55f), p.accent.copy(alpha = 0.80f), p.accent)
	}
	val rowHeight = 15.dp
	val rowGap = 3.dp
	Canvas(
		modifier = modifier
			.fillMaxWidth()
			.height(rowHeight * 12 + rowGap * 11)
			.semantics { contentDescription = description },
	) {
		val labelWidth = 18.dp.toPx()
		val row = rowHeight.toPx()
		val gap = rowGap.toPx()
		val cell = (size.width - labelWidth) / 31f
		val inner = cell * 0.78f
		val corner = CornerRadius(inner * 0.3f)
		for ((month, days) in levels.withIndex()) {
			// Months come in one after another, each sliding in from the right
			val rowIn = (reveal.value * 1.8f - month * 0.07f).coerceIn(0f, 1f)
			val slide = (1f - rowIn) * 24.dp.toPx()
			val y = month * (row + gap)
			val label = measurer.measure(months[month], labelStyle)
			drawText(label, topLeft = Offset(0f, y + (row - label.size.height) / 2f), alpha = rowIn)
			for ((day, level) in days.withIndex()) {
				val tone = colors[level.coerceIn(0, 4)]
				drawRoundRect(
					color = tone.copy(alpha = tone.alpha * rowIn),
					topLeft = Offset(labelWidth + day * cell + slide, y + row * 0.1f),
					size = Size(inner, row * 0.8f),
					cornerRadius = corner,
				)
			}
		}
	}
}

// ───────────────────────────── Persona ─────────────────────────────

@Composable
internal fun PersonaSlide(report: WrappedReport) {
	val data = report.data
	val p = WrappedSlide.Persona.palette()
	val reveal = rememberReveal()
	val chart = rememberReveal(delayMs = 950)
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(stringResource(personaName(data.persona)).uppercase(), p.fg.copy(alpha = 0.09f))
		},
	) {
		Text(
			text = stringResource(R.string.wrapped_persona_lead),
			style = MaterialTheme.typography.titleLarge,
			color = p.fg,
			modifier = Modifier.revealed(reveal),
		)
		StaggeredText(
			text = stringResource(personaName(data.persona)),
			color = p.fg,
			maxSize = 76.sp,
			delayMs = 150,
		)
		Spacer(Modifier.height(16.dp))
		Text(
			text = stringResource(personaBody(data.persona), data.personaValue),
			style = MaterialTheme.typography.titleMedium,
			color = p.fg,
			modifier = Modifier.entering(560),
		)
		Spacer(Modifier.height(28.dp))
		HourBars(data, p, chart)
	}
}

@Composable
private fun HourBars(data: WrappedData, p: SlidePalette, reveal: androidx.compose.runtime.State<Float>) {
	val peak = data.hourlyDuration.max().coerceAtLeast(1L)
	val title = stringResource(R.string.wrapped_persona_chart)
	val description = stringResource(R.string.wrapped_persona_chart_desc, hourLabel(data.peakHour))
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.entering(760)
			.clip(RoundedCornerShape(28.dp))
			.background(p.panel)
			.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp)
			.semantics { contentDescription = description },
	) {
		Text(
			text = title,
			style = MaterialTheme.typography.labelLarge,
			color = p.fg,
			modifier = Modifier.settling(900),
		)
		Spacer(Modifier.height(12.dp))
		Canvas(
			Modifier
				.fillMaxWidth()
				.height(96.dp),
		) {
			val gap = 3.dp.toPx()
			val bar = (size.width - gap * 23) / 24f
			for (hour in 0 until 24) {
				// Hours rise one after another instead of all at once
				val rise = (reveal.value * 1.6f - hour * 0.025f).coerceIn(0f, 1f)
				val h = (data.hourlyDuration[hour].toFloat() / peak * size.height * rise).coerceAtLeast(3.dp.toPx())
				drawRoundRect(
					color = if (hour in NIGHT_HOURS) p.fg else p.fg.copy(alpha = 0.45f),
					topLeft = Offset(hour * (bar + gap), size.height - h),
					size = Size(bar, h),
					cornerRadius = CornerRadius(bar / 2.5f),
				)
			}
		}
		Spacer(Modifier.height(8.dp))
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
			for (hour in listOf(0, 6, 12, 18)) {
				Text(
					text = hourLabel(hour),
					style = MaterialTheme.typography.labelSmall,
					color = p.fg,
					maxLines = 1,
					modifier = Modifier.settling(1300 + hour * 20),
				)
			}
		}
	}
}

private fun personaName(persona: WrappedPersona): Int = when (persona) {
	WrappedPersona.BOOKWORM -> R.string.wrapped_persona_bookworm
	WrappedPersona.NIGHT_OWL -> R.string.wrapped_persona_night_owl
	WrappedPersona.EARLY_BIRD -> R.string.wrapped_persona_early_bird
	WrappedPersona.MARATHONER -> R.string.wrapped_persona_marathoner
	WrappedPersona.DEVOTEE -> R.string.wrapped_persona_devotee
	WrappedPersona.WEEKEND -> R.string.wrapped_persona_weekend
	WrappedPersona.EXPLORER -> R.string.wrapped_persona_explorer
	WrappedPersona.STEADY -> R.string.wrapped_persona_steady
}

private fun personaBody(persona: WrappedPersona): Int = when (persona) {
	WrappedPersona.BOOKWORM -> R.string.wrapped_persona_bookworm_body
	WrappedPersona.NIGHT_OWL -> R.string.wrapped_persona_night_owl_body
	WrappedPersona.EARLY_BIRD -> R.string.wrapped_persona_early_bird_body
	WrappedPersona.MARATHONER -> R.string.wrapped_persona_marathoner_body
	WrappedPersona.DEVOTEE -> R.string.wrapped_persona_devotee_body
	WrappedPersona.WEEKEND -> R.string.wrapped_persona_weekend_body
	WrappedPersona.EXPLORER -> R.string.wrapped_persona_explorer_body
	WrappedPersona.STEADY -> R.string.wrapped_persona_steady_body
}

// ───────────────────────────── Summary ─────────────────────────────

/** What the buttons under the poster take, so the poster keeps clear of them. */
private val POSTER_BUTTONS = 96.dp

@Composable
internal fun SummarySlide(
	report: WrappedReport,
	imageLoader: ImageLoader,
	onShare: (android.graphics.Bitmap, Int, Int?) -> Unit,
	onSave: (android.graphics.Bitmap, Int, Int?) -> Unit,
	onRecord: () -> Unit,
	recording: Boolean,
) {
	val data = report.data
	val cs = MaterialTheme.colorScheme
	val fg = cs.onPrimary
	val late = rememberReveal(delayMs = 240)
	val layer = rememberGraphicsLayer()
	val scope = rememberCoroutineScope()
	val insets = WindowInsets.safeDrawing.asPaddingValues()
	val direction = LocalLayoutDirection.current
	Box(Modifier.fillMaxSize()) {
		// The poster is the whole screen, and the picture that is shared is this same layer, so what
		// is on screen is what leaves the app
		Box(
			modifier = Modifier
				.fillMaxSize()
				.drawWithContent {
					layer.record { this@drawWithContent.drawContent() }
					drawLayer(layer)
				},
		) {
			// A picture is not resized by the reader's font size
			CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
				SharePoster(report, imageLoader, insets)
			}
		}
		Confetti(listOf(cs.tertiaryContainer, cs.secondaryContainer, cs.onPrimary, cs.inversePrimary))
		// The buttons are not part of a recorded video
		if (!recording) Row(
			modifier = Modifier
				.align(Alignment.BottomCenter)
				.fillMaxWidth()
				.padding(
					start = 24.dp + insets.calculateStartPadding(direction),
					end = 24.dp + insets.calculateEndPadding(direction),
					bottom = 20.dp + insets.calculateBottomPadding(),
				)
				.revealed(late),
			horizontalArrangement = Arrangement.spacedBy(10.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			// The poster is the primary colour, so the buttons take the colour of its text
			Button(
				onClick = { scope.launch { onShare(layer.toBitmap(), data.year, null) } },
				modifier = Modifier
					.weight(1f)
					.heightIn(min = 56.dp),
				colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = cs.primary),
			) {
				Icon(painterResource(R.drawable.ic_share), contentDescription = null, modifier = Modifier.size(20.dp))
				Spacer(Modifier.width(10.dp))
				Text(stringResource(R.string.share), style = MaterialTheme.typography.labelLarge)
			}
			if (WrappedExport.canSaveToGallery) {
				OutlinedIconButton(
					onClick = { scope.launch { onSave(layer.toBitmap(), data.year, null) } },
					modifier = Modifier.size(56.dp),
					border = androidx.compose.foundation.BorderStroke(1.dp, fg.copy(alpha = 0.6f)),
					colors = IconButtonDefaults.outlinedIconButtonColors(contentColor = fg),
				) {
					Icon(
						painterResource(R.drawable.ic_download),
						contentDescription = stringResource(R.string.wrapped_save_image),
						modifier = Modifier.size(22.dp),
					)
				}
				// The whole story, from the first card, as a video
				OutlinedIconButton(
					onClick = onRecord,
					modifier = Modifier.size(56.dp),
					border = androidx.compose.foundation.BorderStroke(1.dp, fg.copy(alpha = 0.6f)),
					colors = IconButtonDefaults.outlinedIconButtonColors(contentColor = fg),
				) {
					Icon(
						painterResource(R.drawable.ic_play_circle),
						contentDescription = stringResource(R.string.wrapped_save_video),
						modifier = Modifier.size(22.dp),
					)
				}
			}
		}
	}
}

private suspend fun androidx.compose.ui.graphics.layer.GraphicsLayer.toBitmap(): android.graphics.Bitmap =
	toImageBitmap().asAndroidBitmap()

/**
 * The picture that leaves the app, drawn as the whole screen: the top three fanned out, then the
 * numbers of the year in tiles. A cover the reader chose to blur is blurred here too, so the
 * picture never carries artwork they hid. On a short screen the covers shrink first.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SharePoster(report: WrappedReport, imageLoader: ImageLoader, insets: PaddingValues) {
	val data = report.data
	val cs = MaterialTheme.colorScheme
	val fg = cs.onPrimary
	val direction = LocalLayoutDirection.current
	val hours = TimeUnit.MILLISECONDS.toHours(data.totalDuration)
	val inHours = hours >= 1L
	val time = if (inHours) hours else TimeUnit.MILLISECONDS.toMinutes(data.totalDuration)
	val top = data.topTitles.take(3).mapNotNull { report.manga[it.mangaId] }
	val big = remember { polygonPath(MaterialShapes.Cookie9Sided) }
	val burst = remember { polygonPath(MaterialShapes.Sunny) }
	// The poster grows out of the story's own background instead of covering it, and its parts
	// arrive one after the other
	val inShell = rememberReveal(durationMs = 1100)
	val inHead = rememberReveal(120)
	val inCovers = rememberReveal(240, durationMs = 1100)
	val inName = rememberReveal(520)
	val sky = remember(cs.primary, cs.tertiary, cs.secondary) {
		Brush.verticalGradient(
			listOf(cs.primary, lerp(cs.primary, cs.tertiary, 0.5f), lerp(cs.primary, cs.secondary, 0.4f)),
		)
	}
	Box(
		modifier = Modifier
			.fillMaxSize()
			.drawBehind {
				val grow = inShell.value.coerceIn(0f, 1f)
				drawRect(sky, alpha = grow)
				drawPoster(burst, Offset(-size.width * 0.15f, size.height * 0.06f), size.width * 1.3f, fg.copy(alpha = 0.08f * grow))
				drawPoster(big, Offset(size.width * 0.58f, size.height * 0.78f), size.width * 0.66f, fg.copy(alpha = 0.08f * grow))
			},
	) {
		BoxWithConstraints(
			modifier = Modifier
				.fillMaxSize()
				.padding(
					start = 24.dp + insets.calculateStartPadding(direction),
					end = 24.dp + insets.calculateEndPadding(direction),
					top = TOP_BAR_CLEARANCE + insets.calculateTopPadding(),
					bottom = POSTER_BUTTONS + insets.calculateBottomPadding(),
				),
		) {
			val room = maxHeight
			val ranked = room >= 600.dp
			val tall = if (room >= 560.dp) 148.dp else 124.dp
			// What everything but the covers takes, so the covers get the rest
			val taken = 204.dp + tall + if (ranked) 48.dp else 0.dp
			val fan = (room - taken).coerceAtMost(minOf(maxWidth * 0.58f, 224.dp)).coerceAtLeast(96.dp)
			Column(
				modifier = Modifier.fillMaxSize(),
				horizontalAlignment = Alignment.CenterHorizontally,
				verticalArrangement = Arrangement.SpaceBetween,
			) {
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.revealed(inHead),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.SpaceBetween,
				) {
					Text(
						text = stringResource(R.string.app_name),
						style = MaterialTheme.typography.titleMedium.asDisplayTitle(),
						color = fg,
					)
					Text(
						text = stringResource(R.string.wrapped_summary_title, data.year),
						style = MaterialTheme.typography.labelLarge,
						color = cs.primary,
						maxLines = 1,
						modifier = Modifier
							.padding(start = 12.dp)
							.clip(CircleShape)
							.background(fg)
							.padding(horizontal = 14.dp, vertical = 7.dp),
					)
				}
				PosterFan(top, imageLoader, fan, inCovers)
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.revealed(inName),
					horizontalAlignment = Alignment.CenterHorizontally,
				) {
					Text(
						text = top.firstOrNull()?.title.orEmpty(),
						style = MaterialTheme.typography.titleLarge.asHero(tabularNumbers = false),
						color = fg,
						textAlign = TextAlign.Center,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
					)
					if (ranked) {
						top.drop(1).forEachIndexed { index, manga ->
							Text(
								text = "#" + (index + 2) + "  " + manga.title,
								style = MaterialTheme.typography.bodyMedium,
								color = fg.copy(alpha = 0.82f),
								textAlign = TextAlign.Center,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
								modifier = Modifier
									.padding(top = 4.dp)
									.entering(660 + index * 120),
							)
						}
					}
				}
				Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.height(tall),
						horizontalArrangement = Arrangement.spacedBy(10.dp),
					) {
						// The hours are the headline, so their tile is the solid one
						Column(
							modifier = Modifier
								.weight(1.25f)
								.fillMaxHeight()
								.entering(860)
								.clip(RoundedCornerShape(32.dp))
								.background(fg)
								.padding(horizontal = 18.dp),
							verticalArrangement = Arrangement.Center,
						) {
							HeroNumber(
								text = formatCount(time),
								color = cs.primary,
								maxSize = 68.sp,
								modifier = Modifier.fillMaxWidth(),
							)
							Text(
								text = pluralStringResource(
									if (inHours) R.plurals.wrapped_time_hours else R.plurals.wrapped_time_minutes,
									time.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
								),
								style = MaterialTheme.typography.titleMedium,
								color = cs.primary,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
							)
						}
						Column(
							modifier = Modifier
								.weight(1f)
								.fillMaxHeight(),
							verticalArrangement = Arrangement.spacedBy(10.dp),
						) {
							PosterStat(
								formatCount(data.chapters.toLong()),
								pluralStringResource(R.plurals.wrapped_chapters_unit, data.chapters),
								fg,
								Modifier
									.fillMaxWidth()
									.weight(1f)
									.entering(980),
							)
							PosterStat(
								data.longestStreak.toString(),
								stringResource(R.string.wrapped_summary_streak),
								fg,
								Modifier
									.fillMaxWidth()
									.weight(1f)
									.entering(1100),
							)
						}
					}
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.height(76.dp),
						horizontalArrangement = Arrangement.spacedBy(10.dp),
					) {
						PosterStat(
							formatCount(data.newTitles.toLong()),
							stringResource(R.string.wrapped_summary_new),
							fg,
							Modifier
								.weight(1f)
								.fillMaxHeight()
								.entering(1220),
						)
						Column(
							modifier = Modifier
								.weight(2f)
								.fillMaxHeight()
								.entering(1340)
								.clip(RoundedCornerShape(38.dp))
								.background(cs.tertiaryContainer)
								.padding(horizontal = 22.dp),
							verticalArrangement = Arrangement.Center,
						) {
							Text(
								text = stringResource(personaName(data.persona)),
								style = MaterialTheme.typography.titleMedium.asDisplayTitle(),
								color = cs.onTertiaryContainer,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
							)
							data.topGenres.firstOrNull()?.let { genre ->
								Text(
									text = stringResource(R.string.wrapped_summary_genre, genre.name),
									style = MaterialTheme.typography.labelMedium,
									color = cs.onTertiaryContainer,
									maxLines = 1,
									overflow = TextOverflow.Ellipsis,
								)
							}
						}
					}
				}
			}
		}
	}
}

/** The top three covers held like a hand of cards: the most read in front, the others behind it. */
@Composable
private fun PosterFan(
	top: List<Manga>,
	imageLoader: ImageLoader,
	height: Dp,
	open: androidx.compose.runtime.State<Float>,
) {
	Box(
		modifier = Modifier
			.fillMaxWidth()
			.height(height),
		contentAlignment = Alignment.Center,
	) {
		// Drawn back to front, so the first title lies on top
		for (rank in top.indices.reversed()) {
			val side = when (rank) {
				1 -> -1f
				2 -> 1f
				else -> 0f
			}
			val tall = if (rank == 0) height else height * 0.8f
			val shape = RoundedCornerShape(18.dp)
			CoverImage(
				manga = top[rank],
				imageLoader = imageLoader,
				modifier = Modifier
					.graphicsLayer {
						val t = open.value.coerceIn(0f, 1f)
						alpha = t
						translationX = side * (height * 0.54f).toPx() * t
						translationY = if (rank == 0) 0f else 8.dp.toPx() * t
						rotationZ = side * 10f * t
					}
					.size(width = tall * 0.7f, height = tall)
					.clip(shape)
					.border(2.dp, Color.White, shape),
			)
		}
	}
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPoster(
	path: androidx.compose.ui.graphics.Path,
	topLeft: Offset,
	size: Float,
	color: Color,
) {
	withTransform({
		translate(topLeft.x, topLeft.y)
		scale(size, size, Offset.Zero)
	}) {
		drawPath(path, color)
	}
}

/** One of the three small numbers under the hours. */
@Composable
private fun PosterStat(value: String, label: String, fg: Color, modifier: Modifier = Modifier) {
	Column(
		modifier = modifier
			.clip(RoundedCornerShape(20.dp))
			.background(fg.copy(alpha = 0.16f))
			.padding(horizontal = 14.dp),
		verticalArrangement = Arrangement.Center,
	) {
		HeroNumber(text = value, color = fg, maxSize = 28.sp, modifier = Modifier.fillMaxWidth())
		Text(
			text = label,
			style = MaterialTheme.typography.labelMedium,
			color = fg.copy(alpha = 0.85f),
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

// ───────────────────────────── Hero ─────────────────────────────

/** The top title in three acts on one card; [act] says which, and the covers move with it. */
@Composable
internal fun HeroSlide(report: WrappedReport, act: Int) {
	AnimatedContent(
		targetState = act,
		modifier = Modifier.fillMaxSize(),
		transitionSpec = { fadeIn(tween(520, delayMillis = 240)) togetherWith fadeOut(tween(280)) },
		label = "heroAct",
	) { shown ->
		when (shown) {
			HERO_TAPE -> HeroOpening(R.string.wrapped_rewind_title, maxSize = 56.sp)
			HERO_WALL -> HeroOpening(R.string.wrapped_reveal_title, maxSize = 64.sp)
			else -> HeroWinner(report)
		}
	}
}

/** A few big words while the covers play behind and beside them. */
@Composable
private fun HeroOpening(text: Int, maxSize: TextUnit) {
	val p = WrappedSlide.Hero.palette()
	SlideFrame(palette = p) {
		// The covers own the end side, so the words stay on the start side
		Column(Modifier.fillMaxWidth(0.58f)) {
			StaggeredText(
				text = stringResource(text),
				color = p.fg,
				maxSize = maxSize,
				delayMs = 300,
				stepMs = 240,
				soft = true,
			)
		}
	}
}

@Composable
private fun HeroWinner(report: WrappedReport) {
	val env = LocalStoryEnv.current
	val p = WrappedSlide.Hero.palette()
	val resources = LocalContext.current.resources
	val top = report.data.topTitles.first()
	val manga = report.manga[top.mangaId]
	val name = manga?.title.orEmpty()
	// One beat after another: the label, the cover flying in, the cover settling into a portrait,
	// the name and last the numbers
	val reveal = rememberReveal(durationMs = 900)
	val late = rememberReveal(delayMs = 2300, durationMs = 1000)
	val nameLate = rememberReveal(delayMs = 1400, durationMs = 1000)
	// The time read, like on the time card: hours once there is an hour, minutes before that
	val hours = TimeUnit.MILLISECONDS.toHours(top.duration)
	val inHours = hours >= 1L
	val amount = if (inHours) hours else TimeUnit.MILLISECONDS.toMinutes(top.duration)
	// The cover lands as a circle and settles into a rounded portrait
	var squared by remember { mutableStateOf(env.reduceMotion) }
	LaunchedEffect(Unit) {
		if (!env.reduceMotion) {
			delay(1100)
			squared = true
		}
	}
	val corner by animateIntAsState(
		targetValue = if (squared) 9 else 50,
		animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
		label = "heroCorner",
	)
	val aspect by animateFloatAsState(
		targetValue = if (squared) 0.72f else 1f,
		animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
		label = "heroAspect",
	)
	SlideFrame(palette = p) {
		Text(
			text = stringResource(R.string.wrapped_hero_label),
			style = MaterialTheme.typography.titleLarge,
			color = p.soft,
			modifier = Modifier.revealed(reveal),
		)
		Spacer(Modifier.height(16.dp))
		// The cover itself is on the story's stage. This is the place it flies to and settles in
		Box(
			modifier = Modifier
				.fillMaxWidth(0.6f)
				.aspectRatio(aspect)
				.coverAnchor(WrappedSlide.Hero, 0) { corner / 100f },
		)
		Spacer(Modifier.height(20.dp))
		if (name.split(' ').size <= 6) {
			StaggeredText(text = name, color = p.fg, maxSize = 44.sp, delayMs = 1400, stepMs = 200, soft = true)
		} else {
			Text(
				text = name,
				style = MaterialTheme.typography.headlineMedium.asHero(),
				color = p.fg,
				modifier = Modifier.revealed(nameLate),
			)
		}
		Spacer(Modifier.height(12.dp))
		RollingNumber(
			value = amount,
			color = p.accent,
			maxSize = 72.sp,
			modifier = Modifier.revealed(late),
			delayMs = 2400,
		)
		Text(
			text = pluralStringResource(
				if (inHours) R.plurals.wrapped_time_hours else R.plurals.wrapped_time_minutes,
				amount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
			),
			style = MaterialTheme.typography.titleLarge,
			color = p.fg,
			modifier = Modifier.revealed(late),
		)
		titleCount(resources, top.chapters, top.pages)?.let { count ->
			Spacer(Modifier.height(4.dp))
			Text(
				text = count,
				style = MaterialTheme.typography.titleMedium,
				color = p.soft,
				modifier = Modifier.revealed(late),
			)
		}
	}
}

// ───────────────────────────── Moments ─────────────────────────────

@Composable
internal fun MomentsSlide(report: WrappedReport) {
	val data = report.data
	val p = WrappedSlide.Moments.palette()
	val reveal = rememberReveal()
	val resources = LocalContext.current.resources
	val date = remember(data.firstAt) {
		Instant.ofEpochMilli(data.firstAt)
			.atZone(ZoneId.systemDefault())
			.toLocalDate()
			.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
	}
	val panels = buildList {
		add(Triple(stringResource(R.string.wrapped_moment_first), date, report.manga[data.firstTitle]?.title))
		if (data.longestSession > 0L) {
			add(
				Triple(
					stringResource(R.string.wrapped_tile_longest),
					formatDurationShort(resources, data.longestSession),
					report.manga[data.longestSessionTitle]?.title,
				),
			)
		}
		if (data.longestStreak >= 2) {
			add(Triple(stringResource(R.string.wrapped_stat_streak), data.longestStreak.toString(), null))
		}
	}
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(stringResource(R.string.wrapped_moments_title).uppercase(), p.fg.copy(alpha = 0.14f))
		},
	) {
		Text(
			text = stringResource(R.string.wrapped_moments_title),
			style = MaterialTheme.typography.displaySmall.asHero(),
			color = p.accent,
			modifier = Modifier.revealed(reveal),
		)
		Spacer(Modifier.height(22.dp))
		Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
			panels.forEachIndexed { index, (label, value, detail) ->
				val delay = rememberReveal(delayMs = 220 + index * 260)
				val big = 28.dp
				val small = 4.dp
				val shape = RoundedCornerShape(
					topStart = if (index == 0) big else small,
					topEnd = if (index == 0) big else small,
					bottomStart = if (index == panels.lastIndex) big else small,
					bottomEnd = if (index == panels.lastIndex) big else small,
				)
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.revealed(delay, rise = 16.dp)
						.clip(shape)
						.background(p.panel)
						.padding(horizontal = 20.dp, vertical = 16.dp),
				) {
					Text(
						text = label,
						style = MaterialTheme.typography.labelLarge,
						color = p.soft,
						modifier = Modifier.settling(360 + index * 260),
					)
					Text(
						text = value,
						style = MaterialTheme.typography.headlineLarge.asHero(tabularNumbers = false),
						color = p.fg,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.settling(440 + index * 260),
					)
					if (!detail.isNullOrEmpty()) {
						Text(
							text = detail,
							style = MaterialTheme.typography.bodyMedium,
							color = p.soft,
							maxLines = 2,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier.settling(520 + index * 260),
						)
					}
				}
			}
		}
	}
}

// ───────────────────────────── Compare ─────────────────────────────

/** Comics against novels, only when the year had a bit of both. */
@Composable
internal fun CompareSlide(data: WrappedData) {
	val p = WrappedSlide.Compare.palette()
	val reveal = rememberReveal()
	val grow = rememberReveal(delayMs = 500)
	val resources = LocalContext.current.resources
	val comicTime = (data.totalDuration - data.novelDuration).coerceAtLeast(0L)
	val share = comicTime.toFloat() / data.totalDuration.coerceAtLeast(1L)
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(stringResource(R.string.wrapped_compare_title).uppercase(), p.fg.copy(alpha = 0.14f))
		},
	) {
		Text(
			text = stringResource(R.string.wrapped_compare_title),
			style = MaterialTheme.typography.displaySmall.asHero(),
			color = p.accent,
			modifier = Modifier.revealed(reveal),
		)
		Spacer(Modifier.height(24.dp))
		// One bar, split where the reading time divides
		Row(
			Modifier
				.fillMaxWidth()
				.entering(300)
				.height(36.dp)
				.clip(CircleShape)
				.background(p.panel)
				.graphicsLayer {
					scaleX = grow.value.coerceIn(0f, 1f)
					transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
				},
		) {
			Box(
				Modifier
					.weight(share.coerceIn(0.04f, 0.96f))
					.fillMaxHeight()
					.background(p.accent),
			)
			Spacer(Modifier.weight((1f - share).coerceIn(0.04f, 0.96f)))
		}
		Spacer(Modifier.height(18.dp))
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			CompareTile(
				label = stringResource(R.string.wrapped_compare_comics),
				time = formatDurationShort(resources, comicTime),
				chapters = data.chapters - data.novelChapters,
				titles = data.titlesRead - data.novelTitles,
				p = p,
				delayMs = 800,
				modifier = Modifier.weight(1f),
			)
			CompareTile(
				label = stringResource(R.string.wrapped_compare_novels),
				time = formatDurationShort(resources, data.novelDuration),
				chapters = data.novelChapters,
				titles = data.novelTitles,
				p = p,
				delayMs = 1000,
				modifier = Modifier.weight(1f),
			)
		}
	}
}

@Composable
private fun CompareTile(
	label: String,
	time: String,
	chapters: Int,
	titles: Int,
	p: SlidePalette,
	delayMs: Int,
	modifier: Modifier = Modifier,
) {
	val resources = LocalContext.current.resources
	val delay = rememberReveal(delayMs = delayMs)
	Column(
		modifier = modifier
			.revealed(delay, rise = 18.dp)
			.clip(RoundedCornerShape(28.dp))
			.background(p.panel)
			.padding(18.dp),
	) {
		Text(
			text = label,
			style = MaterialTheme.typography.labelLarge,
			color = p.soft,
			modifier = Modifier.settling(delayMs + 120),
		)
		Spacer(Modifier.height(6.dp))
		HeroNumber(
			text = time,
			color = p.fg,
			maxSize = 36.sp,
			modifier = Modifier
				.fillMaxWidth()
				.settling(delayMs + 220),
		)
		Spacer(Modifier.height(10.dp))
		Text(
			text = resources.getQuantityString(R.plurals.chapters, chapters, chapters),
			style = MaterialTheme.typography.bodyMedium,
			color = p.soft,
			modifier = Modifier.settling(delayMs + 320),
		)
		Text(
			text = "$titles " + stringResource(R.string.wrapped_tile_titles),
			style = MaterialTheme.typography.bodyMedium,
			color = p.soft,
			modifier = Modifier.settling(delayMs + 400),
		)
	}
}

// ───────────────────────────── Best day ─────────────────────────────

/** The day with the most reading, and the title that took the most chapters in one day. */
@Composable
internal fun BestSlide(report: WrappedReport) {
	val data = report.data
	val p = WrappedSlide.Best.palette()
	val reveal = rememberReveal()
	val resources = LocalContext.current.resources
	val date = remember(data.bestDay) {
		java.time.LocalDate.ofEpochDay(data.bestDay)
			.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
	}
	val binge = report.manga[data.bingeTitle]
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(stringResource(R.string.wrapped_best_title).uppercase(), p.fg.copy(alpha = 0.14f))
		},
	) {
		Text(
			text = stringResource(R.string.wrapped_best_title),
			style = MaterialTheme.typography.displaySmall.asHero(),
			color = p.accent,
			modifier = Modifier.revealed(reveal),
		)
		Spacer(Modifier.height(10.dp))
		Text(
			text = date,
			style = MaterialTheme.typography.titleLarge,
			color = p.fg,
			modifier = Modifier.entering(240),
		)
		Spacer(Modifier.height(14.dp))
		val big = rememberReveal(delayMs = 500)
		HeroNumber(
			text = formatDurationShort(resources, data.bestDayDuration),
			color = p.accent,
			maxSize = 64.sp,
			modifier = Modifier
				.fillMaxWidth()
				.revealed(big),
		)
		if (binge != null && data.bingeChapters >= 2) {
			Spacer(Modifier.height(26.dp))
			val tile = rememberReveal(delayMs = 1100)
			Column(
				Modifier
					.fillMaxWidth()
					.revealed(tile, rise = 18.dp)
					.clip(RoundedCornerShape(28.dp))
					.background(p.panel)
					.padding(horizontal = 20.dp, vertical = 16.dp),
			) {
				Text(
					text = stringResource(R.string.wrapped_best_binge),
					style = MaterialTheme.typography.labelLarge,
					color = p.soft,
					modifier = Modifier.settling(1220),
				)
				Text(
					text = resources.getQuantityString(R.plurals.chapters, data.bingeChapters, data.bingeChapters),
					style = MaterialTheme.typography.headlineLarge.asHero(tabularNumbers = false),
					color = p.fg,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.settling(1320),
				)
				Text(
					text = binge.title,
					style = MaterialTheme.typography.bodyMedium,
					color = p.soft,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.settling(1420),
				)
			}
		}
	}
}

// ───────────────────────────── Favorite chapter ─────────────────────────────

@Composable
internal fun FavoriteSlide(report: WrappedReport, imageLoader: ImageLoader) {
	val data = report.data
	val manga = report.manga[data.favoriteTitle] ?: return
	val p = WrappedSlide.Favorite.palette()
	val reveal = rememberReveal()
	val cover = rememberReveal(delayMs = 300)
	val number = data.favoriteChapterNumber
	val chapter = if (number > 0f) {
		val text = if (number % 1f == 0f) number.toInt().toString() else number.toString()
		stringResource(R.string.wrapped_favorite_chapter, text)
	} else {
		data.favoriteChapterName
	}
	SlideFrame(palette = p) {
		Text(
			text = stringResource(R.string.wrapped_favorite_title),
			style = MaterialTheme.typography.displaySmall.asHero(),
			color = p.accent,
			modifier = Modifier.revealed(reveal),
		)
		Spacer(Modifier.height(22.dp))
		CoverImage(
			manga = manga,
			imageLoader = imageLoader,
			modifier = Modifier
				.revealed(cover, rise = 24.dp)
				.width(180.dp)
				.aspectRatio(0.7f)
				.clip(RoundedCornerShape(20.dp))
				.border(2.dp, Color.White, RoundedCornerShape(20.dp)),
		)
		Spacer(Modifier.height(22.dp))
		Column {
			if (chapter.isNotBlank()) {
				Text(
					text = chapter,
					style = MaterialTheme.typography.headlineLarge.asHero(tabularNumbers = false),
					color = p.fg,
					modifier = Modifier.entering(820),
				)
			}
			Text(
				text = manga.title,
				style = MaterialTheme.typography.titleMedium,
				color = p.soft,
				modifier = Modifier.entering(960),
			)
			Spacer(Modifier.height(10.dp))
			Text(
				text = pluralStringResource(
					R.plurals.wrapped_favorite_opens,
					data.favoriteOpens,
					data.favoriteOpens,
				),
				style = MaterialTheme.typography.titleLarge,
				color = p.accent,
				modifier = Modifier.entering(1100),
			)
		}
	}
}

// ───────────────────────────── Formatting ─────────────────────────────

private fun titleCount(resources: android.content.res.Resources, chapters: Int, pages: Int): String? = when {
	chapters > 0 -> resources.getQuantityString(R.plurals.chapters, chapters, chapters)
	pages > 0 -> resources.getQuantityString(R.plurals.stats_pages, pages, pages)
	else -> null
}

private fun titleDetail(resources: android.content.res.Resources, duration: Long, chapters: Int, pages: Int): String {
	val time = formatDurationShort(resources, duration)
	return when {
		chapters > 0 -> "$time · " + resources.getQuantityString(R.plurals.chapters, chapters, chapters)
		pages > 0 -> "$time · " + resources.getQuantityString(R.plurals.stats_pages, pages, pages)
		else -> time
	}
}

internal fun formatCount(value: Long): String = java.text.NumberFormat.getIntegerInstance().format(value)

private fun monthName(index: Int): String =
	Month.of(index + 1).getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())

private fun weekdayFull(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, Locale.getDefault())

private fun monthInitial(index: Int): String =
	Month.of(index + 1).getDisplayName(TextStyle.NARROW_STANDALONE, Locale.getDefault())

private fun weekdayName(day: DayOfWeek): String = day.getDisplayName(TextStyle.SHORT, Locale.getDefault())

private fun hourLabel(hour: Int): String =
	LocalTime.of(hour, 0).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()))
