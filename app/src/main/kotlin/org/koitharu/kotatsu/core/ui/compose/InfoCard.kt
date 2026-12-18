package org.koitharu.kotatsu.core.ui.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The card behind every screen's info button, so the help text looks the same everywhere. */
@Composable
fun InfoCard(
	modifier: Modifier = Modifier,
	content: @Composable ColumnScope.() -> Unit,
) {
	Surface(
		shape = MaterialTheme.shapes.extraLarge,
		color = MaterialTheme.colorScheme.surfaceContainer,
		modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
	) {
		Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp), content = content)
	}
}

@Composable
fun InfoCard(text: String, modifier: Modifier = Modifier) {
	InfoCard(modifier) {
		Text(
			text = text,
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
	}
}
