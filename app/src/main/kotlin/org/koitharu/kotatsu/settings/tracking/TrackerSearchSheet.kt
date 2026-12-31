package org.koitharu.kotatsu.settings.tracking

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import kotlinx.coroutines.flow.Flow
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.chaptersCount
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.favourites.ui.duplicates.MangaChoiceCard
import org.koitharu.kotatsu.parsers.model.Manga

/**
 * A search by hand for one tracker entry, like the alternatives screen: every enabled source of the same
 * kind answers, and each result shows how many chapters it has.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackerSearchSheet(
	title: String,
	imageLoader: ImageLoader,
	onSearch: (String) -> Flow<Manga>,
	onPreview: (Manga) -> Unit,
	onChoose: (Manga) -> Unit,
	onDismiss: () -> Unit,
) {
	var query by rememberSaveable { mutableStateOf(title) }
	var submitted by rememberSaveable { mutableStateOf(title) }
	var isSearching by remember { mutableStateOf(false) }
	val results = remember { mutableStateListOf<Manga>() }
	val keyboard = LocalSoftwareKeyboardController.current
	val submit = {
		if (query.isNotBlank()) {
			submitted = query.trim()
			keyboard?.hide()
		}
	}
	LaunchedEffect(submitted) {
		results.clear()
		isSearching = true
		onSearch(submitted).collect { found ->
			if (results.none { it.id == found.id }) results += found
		}
		isSearching = false
	}
	ModalBottomSheet(
		onDismissRequest = onDismiss,
		sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
	) {
		Column(modifier = Modifier.fillMaxHeight(0.9f)) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleLarge,
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.padding(horizontal = 24.dp),
			)
			Spacer(Modifier.height(12.dp))
			OutlinedTextField(
				value = query,
				onValueChange = { query = it },
				label = { Text(stringResource(R.string.migration_search_manually)) },
				singleLine = true,
				shape = RoundedCornerShape(18.dp),
				keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
				keyboardActions = KeyboardActions(onSearch = { submit() }),
				trailingIcon = {
					IconButton(onClick = submit) {
						Icon(
							painter = painterResource(R.drawable.ic_search),
							contentDescription = stringResource(R.string.search),
						)
					}
				},
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 16.dp),
			)
			if (isSearching) {
				LinearProgressIndicator(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 24.dp, vertical = 8.dp),
				)
			} else if (results.isEmpty()) {
				Text(
					text = stringResource(R.string.nothing_found),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
				)
			}
			Spacer(Modifier.height(12.dp))
			LazyColumn(
				contentPadding = PaddingValues(start = SheetContentPadding, end = SheetContentPadding, bottom = 24.dp),
				verticalArrangement = Arrangement.spacedBy(12.dp),
				modifier = Modifier.weight(1f),
			) {
				items(items = results, key = { it.id }) { found ->
					MangaChoiceCard(
						manga = found,
						imageLoader = imageLoader,
						chaptersCount = found.chaptersCount(),
						chaptersDiff = 0,
						progress = 0f,
						categories = emptyList(),
						enabled = true,
						showPreviewBadge = false,
						onClick = { onChoose(found) },
					) {
						FilledTonalButton(
							onClick = { onPreview(found) },
							shape = RoundedCornerShape(18.dp),
							contentPadding = PaddingValues(horizontal = 12.dp),
							modifier = Modifier.height(34.dp),
						) {
							Icon(
								painter = painterResource(R.drawable.ic_open_external),
								contentDescription = null,
								modifier = Modifier.size(16.dp),
							)
							Spacer(Modifier.width(6.dp))
							Text(
								text = stringResource(R.string.preview),
								style = MaterialTheme.typography.labelLarge,
								maxLines = 1,
							)
						}
					}
				}
			}
		}
	}
}
