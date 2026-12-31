package org.koitharu.kotatsu.bookmarks.ui

import androidx.compose.ui.platform.LocalDensity
import android.os.Bundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.setFragmentResult
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.BookmarkColors
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet

/** Lets the user pick a colour label for the selected bookmarks. The choice is reported through a fragment result. */
@AndroidEntryPoint
class BookmarkColorSheet : BaseAdaptiveSheet() {

	private fun choose(color: Int?) {
		setFragmentResult(REQUEST_KEY, Bundle().apply { putInt(KEY_COLOR, color ?: NO_COLOR) })
		dismiss()
	}

	@Composable
	override fun Content() {
		val bottom = with(LocalDensity.current) { bottomInset.toDp() }
		Column(modifier = Modifier.padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 8.dp + bottom)) {
			Text(
				text = stringResource(R.string.bookmark_color),
				style = MaterialTheme.typography.titleLarge,
				color = MaterialTheme.colorScheme.onSurface,
				modifier = Modifier.padding(bottom = 16.dp),
			)
			Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Box(
					modifier = Modifier
						.size(44.dp)
						.clip(CircleShape)
						.border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline), CircleShape)
						.clickable(onClickLabel = stringResource(R.string.bookmark_color_none)) { choose(null) },
					contentAlignment = Alignment.Center,
				) {
					Text(text = "\u2715", color = MaterialTheme.colorScheme.onSurfaceVariant)
				}
				BookmarkColors.ALL.forEach { color ->
					Box(
						modifier = Modifier
							.size(44.dp)
							.clip(CircleShape)
							.background(Color(color))
							.clickable { choose(color) },
					)
				}
			}
			Text(
				text = stringResource(R.string.bookmark_color_summary),
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
			)
		}
	}

	companion object {

		const val REQUEST_KEY = "bookmark_color"
		const val KEY_COLOR = "color"

		/** Result value meaning "remove the colour". */
		const val NO_COLOR = 0
	}
}
