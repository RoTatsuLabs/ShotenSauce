package org.koitharu.kotatsu.tracker.ui.calendar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun ReleaseCalendarScreen(
	weekStart: LocalDate,
	selectedDay: LocalDate,
	week: Map<LocalDate, List<CalendarChapterRow>>?,
	imageLoader: ImageLoader,
	onShiftWeek: (Long) -> Unit,
	onSelectDay: (LocalDate) -> Unit,
	onOpenManga: (Long) -> Unit,
	bottomInset: androidx.compose.ui.unit.Dp,
) {
	val locale = LocalConfiguration.current.locales[0]
	val rangeFormat = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
	Column(Modifier.fillMaxSize()) {
		Row(
			modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			IconButton(onClick = { onShiftWeek(-1) }) {
				Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = null)
			}
			Text(
				text = rangeFormat.format(weekStart) + " – " + rangeFormat.format(weekStart.plusDays(6)),
				style = MaterialTheme.typography.titleSmall,
				textAlign = TextAlign.Center,
				modifier = Modifier.weight(1f),
			)
			IconButton(onClick = { onShiftWeek(1) }) {
				Icon(painterResource(R.drawable.ic_arrow_forward), contentDescription = null)
			}
		}
		Row(
			modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
			horizontalArrangement = Arrangement.spacedBy(6.dp),
		) {
			for (i in 0L until 7L) {
				val day = weekStart.plusDays(i)
				DayChip(
					day = day,
					count = week?.get(day)?.size ?: 0,
					selected = day == selectedDay,
					locale = locale,
					onClick = { onSelectDay(day) },
					modifier = Modifier.weight(1f),
				)
			}
		}
		Spacer(Modifier.height(8.dp))
		val items = week?.get(selectedDay).orEmpty()
		if (week != null && items.isEmpty()) {
			Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
				Text(
					text = stringResource(R.string.release_calendar_empty),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
			}
		} else {
			LazyColumn(
				modifier = Modifier.fillMaxSize(),
				contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 14.dp, end = 14.dp, bottom = bottomInset + 12.dp),
				verticalArrangement = Arrangement.spacedBy(8.dp),
			) {
				items(items, key = { it.chapterId }) { row ->
					ChapterCard(row, imageLoader, onClick = { onOpenManga(row.mangaId) })
				}
			}
		}
	}
}

@Composable
private fun DayChip(
	day: LocalDate,
	count: Int,
	selected: Boolean,
	locale: Locale,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val container = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
	val content = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
	Surface(
		shape = RoundedCornerShape(16.dp),
		color = container,
		contentColor = content,
		modifier = modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
	) {
		Column(
			horizontalAlignment = Alignment.CenterHorizontally,
			modifier = Modifier.padding(vertical = 8.dp),
		) {
			Text(day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale), style = MaterialTheme.typography.labelSmall, maxLines = 1)
			Text(day.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
			Text(
				text = if (count > 0) count.toString() else " ",
				style = MaterialTheme.typography.labelSmall,
				fontWeight = FontWeight.Bold,
			)
		}
	}
}

@Composable
private fun ChapterCard(row: CalendarChapterRow, imageLoader: ImageLoader, onClick: () -> Unit) {
	val context = LocalContext.current
	val source = remember(row.source) { MangaSource(row.source) }
	val time = remember(row.uploadDate) {
		DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
			.format(Instant.ofEpochMilli(row.uploadDate).atZone(ZoneId.systemDefault()))
	}
	val chapterLabel = row.chapterTitle.takeIf { it.isNotBlank() }
		?: if (row.number > 0f) "#" + row.number.toString().removeSuffix(".0") else stringResource(R.string.unknown)
	Surface(
		shape = RoundedCornerShape(20.dp),
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick),
	) {
		Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
			AsyncImage(
				model = ImageRequest.Builder(context).data(row.coverUrl).mangaSourceExtra(source).build(),
				imageLoader = imageLoader,
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = Modifier.width(48.dp).aspectRatio(13f / 18f).clip(RoundedCornerShape(10.dp)),
			)
			Spacer(Modifier.width(12.dp))
			Column(Modifier.weight(1f)) {
				Text(row.mangaTitle, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text(
					chapterLabel,
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				Spacer(Modifier.height(4.dp))
				Text(
					text = source.getTitle(context) + " · " + time,
					style = MaterialTheme.typography.labelMedium,
					color = MaterialTheme.colorScheme.primary,
					maxLines = 1,
				)
			}
		}
	}
}
