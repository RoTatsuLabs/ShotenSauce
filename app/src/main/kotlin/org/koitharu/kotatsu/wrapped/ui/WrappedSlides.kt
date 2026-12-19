@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package org.koitharu.kotatsu.wrapped.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.layout.ContentScale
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
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.image.coverBlur
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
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

private val NIGHT_HOURS = setOf(22, 23, 0, 1, 2)

// ───────────────────────────── Intro ─────────────────────────────

@Composable
internal fun IntroSlide(report: WrappedReport) {
	val data = report.data
	val p = WrappedSlide.Intro.palette()
	val reveal = rememberReveal()
	val late = rememberReveal(delayMs = 220)
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(data.year.toString(), p.fg.copy(alpha = 0.07f))
		},
	) {
		Box(
			modifier = Modifier
				.revealed(reveal)
				.size(132.dp),
			contentAlignment = Alignment.Center,
		) {
			DecorShape(MaterialShapes.Cookie9Sided, 132.dp, Alignment.Center, DpOffset(0.dp, 0.dp), p.accent, 60)
			Icon(
				painter = painterResource(R.drawable.ic_auto_stories),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.onPrimary,
				modifier = Modifier.size(56.dp),
			)
		}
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
				.revealed(late)
				.clip(CircleShape)
				.background(p.accent)
				.padding(horizontal = 16.dp, vertical = 6.dp),
		)
		Spacer(Modifier.height(20.dp))
		Text(
			text = stringResource(R.string.wrapped_intro_subtitle),
			style = MaterialTheme.typography.titleLarge,
			color = p.soft,
			modifier = Modifier.revealed(late),
		)
		Spacer(Modifier.height(28.dp))
		FlowRow(
			modifier = Modifier.revealed(late),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			HintChip(stringResource(R.string.wrapped_intro_tap), p)
			HintChip(stringResource(R.string.wrapped_intro_hold), p)
		}
	}
}

@Composable
private fun HintChip(text: String, p: SlidePalette) {
	Text(
		text = text,
		style = MaterialTheme.typography.labelLarge,
		color = p.fg,
		modifier = Modifier
			.clip(CircleShape)
			.background(p.panel)
			.padding(horizontal = 14.dp, vertical = 8.dp),
	)
}

// ───────────────────────────── Time ─────────────────────────────

@Composable
internal fun TimeSlide(data: WrappedData) {
	val p = WrappedSlide.Time.palette()
	val reveal = rememberReveal()
	val chart = rememberReveal(delayMs = 250)
	val resources = LocalContext.current.resources
	val hours = TimeUnit.MILLISECONDS.toHours(data.totalDuration)
	val inHours = hours >= 1L
	val value = if (inHours) hours else TimeUnit.MILLISECONDS.toMinutes(data.totalDuration)
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(monthName(data.busiestMonth).uppercase(), p.fg.copy(alpha = 0.05f))
		},
	) {
		Text(
			text = stringResource(R.string.wrapped_time_lead, data.year),
			style = MaterialTheme.typography.titleLarge,
			color = p.soft,
			modifier = Modifier.revealed(reveal),
		)
		RollingNumber(
			value = value,
			color = p.accent,
			maxSize = 168.sp,
			delayMs = 150,
		)
		Text(
			text = pluralStringResource(
				if (inHours) R.plurals.wrapped_time_hours else R.plurals.wrapped_time_minutes,
				value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
			),
			style = MaterialTheme.typography.displaySmall.asHero(),
			color = p.fg,
			modifier = Modifier.revealed(reveal),
		)
		if (hours >= 24L) {
			Spacer(Modifier.height(14.dp))
			Text(
				text = stringResource(R.string.wrapped_time_days, (hours / 24).toInt(), (hours % 24).toInt()),
				style = MaterialTheme.typography.titleMedium,
				color = p.soft,
				modifier = Modifier.revealed(reveal),
			)
		}
		Spacer(Modifier.height(28.dp))
		MonthBars(data, p, chartDescription = stringResource(R.string.wrapped_time_chart))
		Spacer(Modifier.height(14.dp))
		Text(
			text = stringResource(
				R.string.wrapped_time_month,
				monthName(data.busiestMonth),
				formatDurationShort(resources, data.monthlyDuration[data.busiestMonth]),
			),
			style = MaterialTheme.typography.bodyLarge,
			color = p.soft,
			modifier = Modifier.revealed(chart),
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
			.clip(RoundedCornerShape(28.dp))
			.background(p.panel)
			.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp)
			.semantics { contentDescription = chartDescription },
	) {
		Text(
			text = chartDescription,
			style = MaterialTheme.typography.labelLarge,
			color = p.soft,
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
				val grow = rememberReveal(delayMs = 260 + month * 45)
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
					modifier = Modifier.weight(1f),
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
	val tiles = rememberReveal(delayMs = 200)
	val resources = LocalContext.current.resources
	val showPages = data.pages > 0
	val value = (if (showPages) data.pages else data.chapters).toLong()
	SlideFrame(
		palette = p,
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
			maxSize = 120.sp,
			delayMs = 150,
		)
		Text(
			text = pluralStringResource(
				if (showPages) R.plurals.wrapped_pages_unit else R.plurals.wrapped_chapters_unit,
				value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
			),
			style = MaterialTheme.typography.displaySmall.asHero(),
			color = p.fg,
			modifier = Modifier.revealed(reveal),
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
				modifier = Modifier.revealed(reveal),
			)
		}
		if (data.novelDuration in 1 until data.totalDuration) {
			Spacer(Modifier.height(16.dp))
			FormatSplit(data, p, Modifier.revealed(tiles))
		}
		Spacer(Modifier.height(28.dp))
		Column(
			modifier = Modifier.revealed(tiles),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				StatTile(
					value = formatCount(data.titlesRead.toLong()),
					label = stringResource(R.string.wrapped_tile_titles),
					background = p.accent,
					content = MaterialTheme.colorScheme.onTertiary,
					modifier = Modifier.weight(1f),
				)
				StatTile(
					value = formatCount(data.newTitles.toLong()),
					label = stringResource(R.string.wrapped_tile_new),
					background = p.panel,
					content = p.fg,
					modifier = Modifier.weight(1f),
				)
			}
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				StatTile(
					value = formatCount(data.activeDays.toLong()),
					label = stringResource(R.string.wrapped_tile_days),
					background = p.panel,
					content = p.fg,
					modifier = Modifier.weight(1f),
				)
				StatTile(
					value = formatDurationShort(resources, data.longestSession),
					label = stringResource(R.string.wrapped_tile_longest),
					background = p.panel,
					content = p.fg,
					modifier = Modifier.weight(1f),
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
		HeroNumber(text = value, color = content, maxSize = 40.sp, modifier = Modifier.fillMaxWidth())
		Spacer(Modifier.height(8.dp))
		Text(
			text = label,
			style = MaterialTheme.typography.labelLarge,
			color = content,
		)
	}
}

// ───────────────────────────── Titles ─────────────────────────────

/** How the reading time divides between comics and novels, only shown when there is a bit of both. */
@Composable
private fun FormatSplit(data: WrappedData, p: SlidePalette, modifier: Modifier = Modifier) {
	val novel = Math.round(data.novelDuration * 100f / data.totalDuration).coerceIn(1, 99)
	val comics = 100 - novel
	val label = stringResource(R.string.wrapped_format_split, comics, novel)
	Column(modifier.clearAndSetSemantics { contentDescription = label }) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.height(12.dp)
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
		Text(text = label, style = MaterialTheme.typography.labelLarge, color = p.soft)
	}
}

@Composable
internal fun TitlesSlide(report: WrappedReport, imageLoader: ImageLoader) {
	val data = report.data
	val p = WrappedSlide.Titles.palette()
	val reveal = rememberReveal()
	val resources = LocalContext.current.resources
	val top = data.topTitles
	val first = top.first()
	val firstName = report.manga[first.mangaId]?.title.orEmpty()
	SlideFrame(
		palette = p,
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
				modifier = Modifier.revealed(reveal),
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
						.revealed(delay, rise = 14.dp)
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
						modifier = Modifier.width(26.dp),
						maxLines = 1,
					)
					TitleCover(manga, imageLoader, p, delayMs = 120 + index * 90)
					Column(Modifier.weight(1f)) {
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

@Composable
private fun TitleCover(manga: Manga?, imageLoader: ImageLoader, p: SlidePalette, delayMs: Int) {
	val env = LocalStoryEnv.current
	val fly = rememberReveal(delayMs = delayMs + 60)
	// The cover arrives as a pill and settles into a rounded square
	var settled by remember { mutableStateOf(env.reduceMotion) }
	LaunchedEffect(Unit) {
		if (!env.reduceMotion) {
			delay(delayMs + 420L)
			settled = true
		}
	}
	val corner by animateIntAsState(
		targetValue = if (settled) 12 else 50,
		animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow),
		label = "coverCorner",
	)
	Box(
		modifier = Modifier
			.size(width = 48.dp, height = 68.dp)
			.graphicsLayer {
				val t = fly.value
				rotationZ = (1f - t) * -14f
				val grow = 0.6f + 0.4f * t
				scaleX = grow
				scaleY = grow
			}
			.clip(RoundedCornerShape(corner.coerceIn(0, 50)))
			.background(p.faint),
		contentAlignment = Alignment.Center,
	) {
		if (manga != null) {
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
				modifier = Modifier
					.fillMaxWidth()
					.fillMaxHeight()
					.coverBlur(manga),
			)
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
			BackdropWords(top.name.uppercase(), p.fg.copy(alpha = 0.06f))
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
			modifier = Modifier.revealed(reveal),
		)
		Spacer(Modifier.height(30.dp))
		Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
			genres.forEachIndexed { index, genre ->
				val fraction = (genre.share / top.share).coerceIn(0f, 1f)
				val row = rememberReveal(delayMs = 260 + index * 100)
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
			)
			Spacer(Modifier.height(10.dp))
			FlowRow(
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				verticalArrangement = Arrangement.spacedBy(8.dp),
			) {
				data.newGenres.forEach { name ->
					Text(
						text = name,
						style = MaterialTheme.typography.labelLarge,
						color = p.fg,
						modifier = Modifier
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
	val reveal = rememberReveal()
	val grid = rememberReveal(delayMs = 200)
	val description = stringResource(R.string.wrapped_rhythm_desc, data.year, data.activeDays, data.longestStreak)
	SlideFrame(
		palette = p,
		decor = {
			BackdropWords(weekdayFull(data.busiestDay).uppercase(), p.fg.copy(alpha = 0.05f))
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
			modifier = Modifier.revealed(reveal),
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
			modifier = Modifier
				.fillMaxWidth()
				.revealed(grid),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			SmallStat(data.longestStreak.toString(), stringResource(R.string.wrapped_stat_streak), p, Modifier.weight(1f))
			SmallStat(weekdayName(data.busiestDay), stringResource(R.string.wrapped_stat_busiest_day), p, Modifier.weight(1f))
			SmallStat(hourLabel(data.peakHour), stringResource(R.string.wrapped_stat_peak_hour), p, Modifier.weight(1f))
		}
	}
}

@Composable
private fun SmallStat(value: String, label: String, p: SlidePalette, modifier: Modifier = Modifier) {
	Column(
		modifier = modifier
			.clip(RoundedCornerShape(16.dp))
			.background(p.panel)
			.padding(horizontal = 12.dp, vertical = 14.dp),
	) {
		HeroNumber(text = value, color = p.accent, maxSize = 30.sp, modifier = Modifier.fillMaxWidth())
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
	val chart = rememberReveal(delayMs = 250)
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
			modifier = Modifier.revealed(reveal),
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
			.clip(RoundedCornerShape(28.dp))
			.background(p.panel)
			.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp)
			.semantics { contentDescription = description },
	) {
		Text(text = title, style = MaterialTheme.typography.labelLarge, color = p.fg)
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
				Text(text = hourLabel(hour), style = MaterialTheme.typography.labelSmall, color = p.fg, maxLines = 1)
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
	onShare: (android.graphics.Bitmap, Int) -> Unit,
	onSave: (android.graphics.Bitmap, Int) -> Unit,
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
		Row(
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
				onClick = { scope.launch { onShare(layer.toBitmap(), data.year) } },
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
					onClick = { scope.launch { onSave(layer.toBitmap(), data.year) } },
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
			}
		}
	}
}

private suspend fun androidx.compose.ui.graphics.layer.GraphicsLayer.toBitmap(): android.graphics.Bitmap =
	toImageBitmap().asAndroidBitmap()

/**
 * The picture that leaves the app, drawn as the whole screen: the year, the hours, the habits and
 * the top three with their covers. A cover the reader chose to blur is blurred here too, so the
 * picture never carries artwork they hid. What does not fit a short screen is left out, the
 * monthly bars first.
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
	val small = remember { polygonPath(MaterialShapes.Cookie12Sided) }
	Box(
		modifier = Modifier
			.fillMaxSize()
			.background(
				Brush.verticalGradient(
					listOf(cs.primary, lerp(cs.primary, cs.tertiary, 0.5f), lerp(cs.primary, cs.secondary, 0.4f)),
				),
			)
			.drawBehind {
				drawPoster(big, Offset(size.width * 0.42f, -size.height * 0.14f), size.width * 0.78f, fg.copy(alpha = 0.11f))
				drawPoster(small, Offset(-size.width * 0.28f, size.height * 0.67f), size.width * 0.70f, fg.copy(alpha = 0.08f))
				drawPoster(big, Offset(size.width * 0.64f, size.height * 0.81f), size.width * 0.33f, fg.copy(alpha = 0.10f))
			},
	) {
		BoxWithConstraints(
			modifier = Modifier
				.fillMaxSize()
				.padding(
					start = 28.dp + insets.calculateStartPadding(direction),
					end = 28.dp + insets.calculateEndPadding(direction),
					top = TOP_BAR_CLEARANCE + insets.calculateTopPadding(),
					bottom = POSTER_BUTTONS + insets.calculateBottomPadding(),
				),
		) {
			val room = maxHeight
			val roomy = room >= 620.dp
			val withMonths = room >= 580.dp
			Column(Modifier.fillMaxSize()) {
				Row(
					modifier = Modifier.fillMaxWidth(),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.SpaceBetween,
				) {
					Text(
						text = stringResource(R.string.app_name),
						style = MaterialTheme.typography.titleMedium.asDisplayTitle(),
						color = fg,
					)
					Text(
						text = stringResource(personaName(data.persona)),
						style = MaterialTheme.typography.labelLarge,
						color = fg,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier
							.padding(start = 12.dp)
							.clip(CircleShape)
							.background(fg.copy(alpha = 0.2f))
							.padding(horizontal = 14.dp, vertical = 7.dp),
					)
				}
				Spacer(Modifier.height(12.dp))
				Text(
					text = stringResource(R.string.wrapped_summary_title, data.year),
					style = MaterialTheme.typography.headlineLarge.asHero(),
					color = fg.copy(alpha = 0.9f),
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				HeroNumber(text = formatCount(time), color = fg, maxSize = 88.sp, modifier = Modifier.fillMaxWidth())
				Row(
					modifier = Modifier.fillMaxWidth(),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.SpaceBetween,
				) {
					Text(
						text = pluralStringResource(
							if (inHours) R.plurals.wrapped_time_hours else R.plurals.wrapped_time_minutes,
							time.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
						),
						style = MaterialTheme.typography.titleLarge,
						color = fg.copy(alpha = 0.85f),
					)
					data.topGenres.firstOrNull()?.let { genre ->
						Text(
							text = stringResource(R.string.wrapped_summary_genre, genre.name),
							style = MaterialTheme.typography.labelLarge,
							color = fg,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier
								.weight(1f, fill = false)
								.padding(start = 12.dp)
								.clip(CircleShape)
								.background(fg.copy(alpha = 0.2f))
								.padding(horizontal = 14.dp, vertical = 7.dp),
						)
					}
				}
				Spacer(Modifier.height(12.dp))
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					PosterStat(
						formatCount(data.chapters.toLong()),
						pluralStringResource(R.plurals.wrapped_chapters_unit, data.chapters),
						fg,
						Modifier.weight(1f),
					)
					PosterStat(data.longestStreak.toString(), stringResource(R.string.wrapped_summary_streak), fg, Modifier.weight(1f))
					PosterStat(formatCount(data.newTitles.toLong()), stringResource(R.string.wrapped_summary_new), fg, Modifier.weight(1f))
				}
				if (top.isNotEmpty()) {
					Spacer(Modifier.height(12.dp))
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.clip(RoundedCornerShape(24.dp))
							.background(cs.surface)
							.padding(horizontal = 16.dp, vertical = 12.dp),
					) {
						Text(
							text = stringResource(R.string.wrapped_summary_top),
							style = MaterialTheme.typography.labelMedium,
							color = cs.onSurfaceVariant,
							letterSpacing = 1.2.sp,
						)
						Spacer(Modifier.height(6.dp))
						top.forEachIndexed { index, manga ->
							// The most read cover is the biggest
							val tall = if (index == 0) (if (roomy) 68.dp else 56.dp) else (if (roomy) 54.dp else 44.dp)
							Row(
								modifier = Modifier.padding(vertical = 4.dp),
								verticalAlignment = Alignment.CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(12.dp),
							) {
								CoverImage(
									manga = manga,
									imageLoader = imageLoader,
									modifier = Modifier
										.size(width = tall * 0.7f, height = tall)
										.clip(RoundedCornerShape(8.dp))
										.background(cs.surfaceVariant),
								)
								Text(
									text = manga.title,
									style = if (index == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
									fontWeight = if (index == 0) FontWeight.ExtraBold else FontWeight.SemiBold,
									color = cs.onSurface,
									maxLines = 2,
									overflow = TextOverflow.Ellipsis,
								)
							}
						}
					}
				}
				if (withMonths) {
					Spacer(Modifier.weight(1f))
					PosterMonths(data, fg)
				}
			}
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
			.padding(horizontal = 12.dp, vertical = 12.dp),
	) {
		HeroNumber(text = value, color = fg, maxSize = 30.sp, modifier = Modifier.fillMaxWidth())
		Text(
			text = label,
			style = MaterialTheme.typography.labelMedium,
			color = fg.copy(alpha = 0.85f),
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

/** Twelve small bars, one per month, with the busiest one lit. */
@Composable
private fun PosterMonths(data: WrappedData, fg: Color) {
	val peak = data.monthlyDuration.max().coerceAtLeast(1L)
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.height(44.dp),
		horizontalArrangement = Arrangement.spacedBy(5.dp),
		verticalAlignment = Alignment.Bottom,
	) {
		data.monthlyDuration.forEachIndexed { month, duration ->
			val fraction = (duration.toFloat() / peak).coerceIn(0f, 1f)
			Box(
				modifier = Modifier
					.weight(1f)
					.height((44f * fraction).coerceAtLeast(4f).dp)
					.clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 3.dp, bottomEnd = 3.dp))
					.background(if (month == data.busiestMonth) fg else fg.copy(alpha = 0.4f)),
			)
		}
	}
}

// ───────────────────────────── Rewind ─────────────────────────────

/** The title read on the most different days. Worth a card only when it was a real habit. */
internal fun WrappedReport.hasRewind(): Boolean =
	data.rewindDays >= 3 && manga[data.rewindTitle] != null && collageCovers(this).size >= MIN_COVERS

@Composable
internal fun RewindSlide(report: WrappedReport, imageLoader: ImageLoader) {
	val data = report.data
	val p = WrappedSlide.Rewind.palette()
	val late = rememberReveal(delayMs = 320)
	val name = report.manga[data.rewindTitle]?.title.orEmpty()
	val covers = remember(report) { collageCovers(report) }
	SlideFrame(
		palette = p,
		decor = { CoverColumn(covers, imageLoader) },
	) {
		// The covers own the end side, so the words stay on the start side
		Column(Modifier.fillMaxWidth(0.58f)) {
			StaggeredText(
				text = stringResource(R.string.wrapped_rewind_title),
				color = p.fg,
				maxSize = 56.sp,
				delayMs = 120,
			)
			Spacer(Modifier.height(16.dp))
			Text(
				text = stringResource(R.string.wrapped_rewind_body, name, data.rewindDays),
				style = MaterialTheme.typography.titleMedium,
				color = p.soft,
				maxLines = 6,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.revealed(late),
			)
		}
	}
}

// ───────────────────────────── Reveal ─────────────────────────────

@Composable
internal fun RevealSlide(report: WrappedReport, imageLoader: ImageLoader) {
	val p = WrappedSlide.Reveal.palette()
	val covers = remember(report) { collageCovers(report) }
	SlideFrame(
		palette = p,
		decor = { CoverTiles(covers, imageLoader) },
	) {
		StaggeredText(
			text = stringResource(R.string.wrapped_reveal_title),
			color = p.fg,
			maxSize = 64.sp,
			delayMs = 200,
		)
	}
}

// ───────────────────────────── Hero ─────────────────────────────

@Composable
internal fun HeroSlide(report: WrappedReport, imageLoader: ImageLoader) {
	val env = LocalStoryEnv.current
	val exit = LocalStoryExit.current
	val p = WrappedSlide.Hero.palette()
	val resources = LocalContext.current.resources
	val top = report.data.topTitles.first()
	val manga = report.manga[top.mangaId]
	val name = manga?.title.orEmpty()
	val reveal = rememberReveal()
	val land = rememberReveal(delayMs = 140)
	val late = rememberReveal(delayMs = 760)
	// The cover lands as a circle and settles into a rounded portrait
	var squared by remember { mutableStateOf(env.reduceMotion) }
	LaunchedEffect(Unit) {
		if (!env.reduceMotion) {
			delay(620)
			squared = true
		}
	}
	val corner by animateIntAsState(
		targetValue = if (squared) 9 else 50,
		animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow),
		label = "heroCorner",
	)
	val aspect by animateFloatAsState(
		targetValue = if (squared) 0.72f else 1f,
		animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow),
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
		Box(
			modifier = Modifier
				.fillMaxWidth(0.6f)
				.aspectRatio(aspect)
				.graphicsLayer {
					val t = land.value
					val grow = 0.4f + 0.6f * t
					scaleX = grow
					scaleY = grow
					rotationZ = (1f - t) * -12f
					alpha = (t * 2f).coerceIn(0f, 1f) * (1f - (exit.value * 1.5f).coerceIn(0f, 1f))
				}
				.clip(RoundedCornerShape(corner.coerceIn(0, 50)))
				.background(p.faint),
		) {
			if (manga != null) CoverImage(manga, imageLoader, Modifier.fillMaxSize())
		}
		Spacer(Modifier.height(20.dp))
		if (name.split(' ').size <= 6) {
			StaggeredText(text = name, color = p.fg, maxSize = 44.sp, delayMs = 700)
		} else {
			Text(
				text = name,
				style = MaterialTheme.typography.headlineLarge.asHero(),
				color = p.fg,
				maxLines = 3,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.revealed(late),
			)
		}
		Spacer(Modifier.height(8.dp))
		Text(
			text = titleDetail(resources, top.duration, top.chapters, top.pages),
			style = MaterialTheme.typography.titleMedium,
			color = p.soft,
			modifier = Modifier.revealed(late),
		)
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
			BackdropWords(stringResource(R.string.wrapped_moments_title).uppercase(), p.fg.copy(alpha = 0.06f))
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
				val delay = rememberReveal(delayMs = 140 + index * 110)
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
					Text(text = label, style = MaterialTheme.typography.labelLarge, color = p.soft)
					Text(
						text = value,
						style = MaterialTheme.typography.headlineLarge.asHero(tabularNumbers = false),
						color = p.fg,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
					if (!detail.isNullOrEmpty()) {
						Text(
							text = detail,
							style = MaterialTheme.typography.bodyMedium,
							color = p.soft,
							maxLines = 2,
							overflow = TextOverflow.Ellipsis,
						)
					}
				}
			}
		}
	}
}

// ───────────────────────────── Formatting ─────────────────────────────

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
