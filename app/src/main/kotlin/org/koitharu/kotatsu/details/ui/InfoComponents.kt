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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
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
	ProgressBentoCard(
		historyInfo = historyInfo,
		isLoading = isLoading,
		accent = accent,
		typeLabel = typeLabel,
		updated = updated,
		modifier = modifier
			.fillMaxWidth()
			.padding(horizontal = SCREEN_PADDING, vertical = 4.dp),
	)
}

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
