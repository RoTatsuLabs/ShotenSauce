package org.koitharu.kotatsu.core.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R

/** Empty state with the app's mascot above the message, shared by the Compose screens. */
@Composable
fun MascotEmptyState(
	text: String,
	modifier: Modifier = Modifier,
	@DrawableRes mascot: Int = R.drawable.ic_empty_common,
) {
	Column(
		modifier = modifier
			.fillMaxWidth()
			.padding(horizontal = 32.dp, vertical = 24.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		Image(
			painter = painterResource(mascot),
			contentDescription = null,
			modifier = Modifier.size(160.dp),
		)
		Spacer(Modifier.height(16.dp))
		Text(
			text = text,
			style = MaterialTheme.typography.titleMedium,
			color = MaterialTheme.colorScheme.onSurface,
			textAlign = TextAlign.Center,
		)
	}
}
