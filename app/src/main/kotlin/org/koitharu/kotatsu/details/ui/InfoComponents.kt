package org.koitharu.kotatsu.details.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.util.ext.calculateTimeAgo
import org.koitharu.kotatsu.details.data.MangaDetails
import org.koitharu.kotatsu.details.ui.model.HistoryInfo
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaTag
import java.time.Instant
import java.util.Locale

/**
 * Reading progress, the title type and the last update in one card. The type and the update are left
 * out when the source has nothing to say for them.
 */
@Composable
internal fun InfoBento(
	details: MangaDetails?,
	historyInfo: HistoryInfo,
	isLoading: Boolean,
	typeLabel: String?,
	accent: Color,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val lastChapterDate = details?.allChapters?.maxOfOrNull { it.uploadDate } ?: 0L
	val updated = remember(lastChapterDate, context) {
		if (lastChapterDate > 0L) {
			calculateTimeAgo(Instant.ofEpochMilli(lastChapterDate), showMonths = true)?.format(context)
		} else {
			null
		}
	}
	var showRecent by remember { mutableStateOf(false) }
	if (showRecent && details != null) {
		RecentChaptersDialog(details = details, onDismiss = { showRecent = false })
	}
	val schedule = remember(details) { details?.let { ReleaseSchedule.detect(it.allChapters.map { c -> c.uploadDate }) } }
	val scheduleText = when (schedule) {
		is ReleaseSchedule.Weekly -> stringResource(
			R.string.release_schedule_weekly,
			schedule.day.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault()),
		)
		is ReleaseSchedule.Every -> pluralStringResource(R.plurals.release_schedule_every, schedule.days, schedule.days)
		null -> null
	}
	ProgressBentoCard(
		historyInfo = historyInfo,
		isLoading = isLoading,
		accent = accent,
		typeLabel = typeLabel,
		updated = updated,
		schedule = scheduleText,
		onUpdatedClick = if (updated != null) ({ showRecent = true }) else null,
		modifier = modifier
			.fillMaxWidth()
			.padding(horizontal = SCREEN_PADDING, vertical = 4.dp),
	)
}

/** The newest chapters with the day each went up, for a glance at how often the title updates. */
@Composable
private fun RecentChaptersDialog(details: MangaDetails, onDismiss: () -> Unit) {
	val recent = remember(details) {
		details.allChapters.filter { it.uploadDate > 0L }.sortedByDescending { it.uploadDate }.take(RECENT_CHAPTERS)
	}
	val dateFormat = remember { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM) }
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(stringResource(R.string.recent_chapters)) },
		text = {
			Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
				recent.forEach { chapter ->
					val label = chapter.title?.takeIf { it.isNotBlank() }
						?: chapter.numberString()?.let { "#$it" }
						?: stringResource(R.string.unknown)
					Row(verticalAlignment = Alignment.CenterVertically) {
						Text(
							text = label,
							style = MaterialTheme.typography.bodyMedium,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier.weight(1f),
						)
						Spacer(Modifier.width(12.dp))
						Text(
							text = dateFormat.format(java.util.Date(chapter.uploadDate)),
							style = MaterialTheme.typography.labelMedium,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
				}
			}
		},
		confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
	)
}

private const val RECENT_CHAPTERS = 6

/** Every other name the title goes by, which the hero only has room to show one of. */
@Composable
internal fun AltTitlesCard(titles: Collection<String>) {
	val names = titles.filter { it.isNotBlank() }
	if (names.size < 2) return
	SectionCard {
		Text(
			text = stringResource(R.string.alternative_titles),
			style = MaterialTheme.typography.titleMedium,
			fontWeight = FontWeight.SemiBold,
			color = MaterialTheme.colorScheme.onSurface,
		)
		Spacer(Modifier.height(10.dp))
		names.forEach { name ->
			Text(
				text = name,
				style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.padding(vertical = 2.dp),
			)
		}
	}
}
