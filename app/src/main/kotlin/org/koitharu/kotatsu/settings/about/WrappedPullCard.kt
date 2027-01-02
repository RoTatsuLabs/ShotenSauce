package org.koitharu.kotatsu.settings.about

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.settings.compose.asHero

/**
 * The card uncovered when the About page is pulled down. Decorative: the same screen is reachable
 * from a normal row on the page, so a screen reader skips this entirely.
 */
@Composable
internal fun WrappedPullCard(year: Int, progress: Float, modifier: Modifier = Modifier) {
	val cs = MaterialTheme.colorScheme
	val armed = progress >= 1f
	Row(
		modifier = modifier
			.fillMaxSize()
			.clip(RoundedCornerShape(28.dp))
			.background(cs.tertiaryContainer)
			.padding(horizontal = 22.dp)
			.clearAndSetSemantics { },
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(16.dp),
	) {
		Column(Modifier.weight(1f)) {
			Text(
				text = stringResource(R.string.wrapped_label, year),
				style = MaterialTheme.typography.labelLarge,
				color = cs.onTertiary,
				maxLines = 1,
				modifier = Modifier
					.clip(CircleShape)
					.background(cs.tertiary)
					.padding(horizontal = 12.dp, vertical = 4.dp),
			)
			Spacer(Modifier.height(8.dp))
			Text(
				text = stringResource(R.string.wrapped_pull_title),
				// The card has a fixed height: a larger title that wraps pushes the line below out of it
				style = MaterialTheme.typography.titleMedium.asHero(),
				color = cs.onTertiaryContainer,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
			)
			Spacer(Modifier.height(2.dp))
			Text(
				text = stringResource(if (armed) R.string.wrapped_pull_release else R.string.wrapped_pull_more),
				style = MaterialTheme.typography.labelLarge,
				color = cs.onTertiaryContainer.copy(alpha = 0.82f),
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
		Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
			val track = cs.onTertiaryContainer.copy(alpha = 0.18f)
			val fill = cs.tertiary
			Canvas(Modifier.fillMaxSize()) {
				val stroke = 6.dp.toPx()
				val inset = stroke / 2f
				val arc = Size(size.width - stroke, size.height - stroke)
				if (armed) {
					drawCircle(fill)
				} else {
					drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
					drawArc(fill, -90f, 360f * progress, false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Round))
				}
			}
			Icon(
				painter = painterResource(R.drawable.ic_auto_stories),
				contentDescription = null,
				tint = if (armed) cs.onTertiary else cs.onTertiaryContainer,
				modifier = Modifier.size(26.dp),
			)
		}
	}
}
