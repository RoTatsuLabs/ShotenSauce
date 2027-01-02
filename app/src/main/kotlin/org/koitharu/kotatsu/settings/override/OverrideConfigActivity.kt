package org.koitharu.kotatsu.settings.override

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.text.parseAsHtml
import coil3.ImageLoader
import kotlinx.coroutines.flow.filterNotNull
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import org.koitharu.kotatsu.core.ui.list.fastscroll.ScrollbarBox
import org.koitharu.kotatsu.core.ui.dialog.showTextInputDialog
import org.koitharu.kotatsu.core.util.markdownToDescription
import org.koitharu.kotatsu.core.util.ext.end
import org.koitharu.kotatsu.core.ui.menu.MenuAction
import org.koitharu.kotatsu.core.ui.topbar.TopBarTextButton
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.tryLaunch
import org.koitharu.kotatsu.core.model.titleResId
import org.koitharu.kotatsu.details.data.ImportedAltNames
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.picker.ui.PageImagePickContract
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingInfo
import javax.inject.Inject

/**
 * Hosts [OverrideEditScreen]. The activity owns only the window: the top bar with its Save action,
 * the system pickers a cover can come from, and the typed text, which lives here so Save can read
 * it without the screen having to push every keystroke into the view model.
 */
@AndroidEntryPoint
class OverrideConfigActivity : CollapsingComposeActivity(), ActivityResultCallback<Uri?> {

	override val isListPage: Boolean
		get() = false

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel: OverrideConfigViewModel by viewModels()

	private val isImportSheetShown = mutableStateOf(false)
	private val titleText = mutableStateOf<String?>(null)
	private val descriptionText = mutableStateOf<String?>(null)
	private val errorText = mutableStateOf<String?>(null)
	private val genresText = mutableStateOf("")

	/** Imported names, one per line. Stored under the description, edited on their own. */
	private val altNamesText = mutableStateOf("")
	private val authorsText = mutableStateOf("")
	private val ratingText = mutableStateOf("")
	private val stateValue = mutableStateOf<MangaState?>(null)
	private val contentRatingValue = mutableStateOf<ContentRating?>(null)

	private val pickCoverFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument(), this)
	private val pickPageLauncher = registerForActivityResult(PageImagePickContract(), this)

	// The photo picker grants temporary read access (no persistable permission), which lasts long
	// enough for the cover to be copied into app storage when the override is saved.
	private val pickCoverGalleryLauncher = registerForActivityResult(
		ActivityResultContracts.PickVisualMedia(),
	) { uri ->
		if (uri != null) {
			viewModel.updateCover(uri.toString())
		}
	}

	override fun createBar() = createTopBar(navigationIcon = R.drawable.ic_close)

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setTitle(R.string.edit)
		bar.addActions(this) { listOf(importButton()) }
		bar.endContent = {
			TopBarTextButton(
				stringResource(R.string.save),
				modifier = Modifier.padding(start = 10.dp),
				icon = R.drawable.ic_check,
				onClick = ::save,
			)
		}
		setPageContent { bottomInset ->
			val data by viewModel.data.collectAsState()
			val isLoading by viewModel.isLoading.collectAsState()
			data?.let { (manga, override) ->
				val scrollState = rememberScrollState()
				ScrollbarBox(
					state = scrollState,
					bottomPadding = bottomInset + 24.dp,
					topTitle = manga.title,
				) { sections ->
					OverrideEditScreen(
						sections = sections,
						manga = manga,
						coverUrl = override.coverUrl,
						title = titleText.value.orEmpty(),
						description = descriptionText.value.orEmpty(),
						originalDescription = remember(manga) {
							manga.description?.parseAsHtml()?.toString()?.trim()
						},
						altNames = altNamesText.value,
						genres = genresText.value,
						authors = authorsText.value,
						ratingText = ratingText.value,
						state = stateValue.value,
						contentRating = contentRatingValue.value,
						isLoading = isLoading,
						error = errorText.value,
						bottomInset = bottomInset,
						scrollState = scrollState,
						imageLoader = coil,
						onTitleChange = { titleText.value = it },
						onDescriptionChange = { descriptionText.value = it },
						onAltNamesChange = { altNamesText.value = it },
						onGenresChange = { genresText.value = it },
						onAuthorsChange = { authorsText.value = it },
						onRatingChange = { ratingText.value = it },
						onStateChange = { stateValue.value = it },
						onContentRatingChange = { contentRatingValue.value = it },
						onCoverPick = ::onCoverPick,
						onCoverReset = { viewModel.updateCover(null) },
					)
				}
				val trackers by viewModel.trackers.collectAsState()
				if (isImportSheetShown.value) {
					TrackerImportSheet(
						manga = manga,
						trackers = trackers,
						current = importCurrent(manga),
						imageLoader = coil,
						onImport = { tracker, modes, coverUrl ->
							applyImport(tracker, modes, coverUrl)
							isImportSheetShown.value = false
						},
						onDismiss = { isImportSheetShown.value = false },
					)
				}
			}
		}
		// Seed the fields from the stored override once; a later re-emission must never overwrite
		// what is being typed.
		viewModel.data.filterNotNull().observe(this) { (manga, override) ->
			if (titleText.value == null) {
				titleText.value = override.title.orEmpty()
				val typed = ImportedAltNames.split(override.description)
				val own = typed.description?.toString().orEmpty()
				// A copy of the source's own text, stored only to carry the names, is not something typed.
				val isSourceText = typed.names.isNotEmpty() && own == sourceDescription(manga)
				descriptionText.value = if (isSourceText) "" else own
				altNamesText.value = typed.names.joinToString("\n")
				genresText.value = override.tags?.joinToString(", ").orEmpty()
				authorsText.value = override.authors?.joinToString(", ").orEmpty()
				ratingText.value = override.rating?.let { "%.1f".format(it * 10f) }.orEmpty()
				stateValue.value = override.state
				contentRatingValue.value = override.contentRating
			}
		}
		viewModel.onSaved.observeEvent(this) {
			setResult(RESULT_OK)
			finish()
		}
		viewModel.onError.observeEvent(this) { errorText.value = it.getDisplayMessage(resources) }
		viewModel.trackers.observe(this) { bar.invalidate() }
	}

	private fun importButton() = MenuAction(
		title = getString(R.string.import_from_tracker),
		icon = R.drawable.ic_fetch_details,
		inBar = MenuAction.InBar.ALWAYS,
		// Greyed out while there is nothing to import from, but still tappable, so a tap can say
		// why instead of doing nothing.
		isDimmed = viewModel.trackers.value.isEmpty(),
	) {
		if (viewModel.trackers.value.isEmpty()) {
			Snackbar.make(composeView, R.string.import_from_tracker_empty, Snackbar.LENGTH_SHORT).show()
		} else {
			isImportSheetShown.value = true
		}
	}

	/** What the editor shows now, so the import sheet can tell what would change. */
	private fun importCurrent(manga: Manga): ImportCurrent {
		val stored = viewModel.data.value?.second
		val sourceDescription = sourceDescription(manga)
		val rating = ratingText.value.toFloatOrNull()
			?: manga.rating.takeIf { it >= 0f }?.times(10f)
		val values = buildMap {
			put(ImportField.TITLE, titleText.value.orEmpty().ifBlank { manga.title })
			put(ImportField.DESCRIPTION, descriptionText.value.orEmpty().ifBlank { sourceDescription })
			put(ImportField.GENRES, genresText.value.ifBlank { manga.tags.joinToString(", ") { it.title } })
			put(ImportField.AUTHORS, authorsText.value.ifBlank { manga.authors.joinToString(", ") })
			(stateValue.value ?: manga.state)?.let { put(ImportField.STATUS, getString(it.titleResId)) }
			(contentRatingValue.value ?: manga.contentRating)?.let { put(ImportField.CONTENT_RATING, getString(it.titleResId)) }
			rating?.let { put(ImportField.RATING, "%.1f / 10".format(it)) }
		}
		return ImportCurrent(cover = stored?.coverUrl ?: manga.coverUrl, values = values)
	}

	/** Fills the editor with the tracker's values; saving them stays the user's call. */
	private fun applyImport(tracker: ScrobblingInfo, modes: Map<ImportField, ImportMode>, coverUrl: String?) {
		val manga = viewModel.data.value?.first
		fun mode(field: ImportField) = modes[field]
		mode(ImportField.COVER)?.let { viewModel.updateCover(coverUrl ?: tracker.coverUrl) }
		mode(ImportField.TITLE)?.let { titleText.value = tracker.title }

		var description = descriptionText.value.orEmpty()
		val baseDescription = description.ifBlank { manga?.let(::sourceDescription).orEmpty() }
		val imported = tracker.description?.toString().orEmpty().markdownToDescription()
		mode(ImportField.DESCRIPTION)?.let {
			val result = when (it) {
				ImportMode.REPLACE -> imported
				ImportMode.APPEND -> if (baseDescription.isBlank()) imported else baseDescription + "\n\n" + imported
				ImportMode.FILL -> if (baseDescription.isBlank()) imported else description
			}
			if (result.isNotBlank() && result != description) {
				description = result
				descriptionText.value = description
			}
		}
		if (mode(ImportField.ALT_NAMES) != null) {
			val current = parseNames(altNamesText.value)
			val known = current + manga?.altTitles.orEmpty() + listOfNotNull(manga?.title, titleText.value)
			val added = ImportedAltNames.added(tracker.altNames, known)
			if (added.isNotEmpty()) altNamesText.value = (current + added).joinToString("\n")
		}

		mode(ImportField.GENRES)?.let {
			genresText.value = mergeList(
				current = genresText.value,
				source = manga?.tags?.map { tag -> tag.title }.orEmpty(),
				imported = tracker.genres.map(::tidyGenre),
				mode = it,
			)
		}
		mode(ImportField.AUTHORS)?.let {
			authorsText.value = mergeList(
				current = authorsText.value,
				source = manga?.authors?.toList().orEmpty(),
				imported = tracker.authors,
				mode = it,
			)
		}
		mode(ImportField.STATUS)?.let {
			val value = tracker.asMangaState()
			if (value != null && (it == ImportMode.REPLACE || (stateValue.value == null && manga?.state == null))) {
				stateValue.value = value
			}
		}
		mode(ImportField.CONTENT_RATING)?.let {
			if (tracker.isAdult && (it == ImportMode.REPLACE || (contentRatingValue.value == null && manga?.contentRating == null))) {
				contentRatingValue.value = ContentRating.ADULT
			}
		}
		mode(ImportField.RATING)?.let {
			val empty = ratingText.value.isBlank() && (manga?.rating ?: -1f) < 0f
			if (tracker.score > 0f && (it == ImportMode.REPLACE || empty)) {
				ratingText.value = "%.1f".format(tracker.score)
			}
		}
	}

	private fun sourceDescription(manga: Manga): String =
		manga.description?.parseAsHtml()?.toString()?.trim().orEmpty()

	/** One name per line, as names often hold commas of their own. */
	private fun parseNames(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }

	/** The typed description with the imported names under it, which is how both are stored. */
	private fun storedDescription(): String? {
		val typed = descriptionText.value?.trim()
		val names = parseNames(altNamesText.value)
		if (names.isEmpty()) return typed
		// The names alone would take the source's description with them everywhere but the details page.
		val text = typed.orEmpty().ifBlank { viewModel.data.value?.first?.let(::sourceDescription).orEmpty() }
		return ImportedAltNames.join(text, names, getString(R.string.alt_names_heading))
	}

	/** Some trackers send genres in lower case ("slice_of_life"); a name that is all lower case gets capital letters. */
	private fun tidyGenre(genre: String): String {
		val name = genre.trim().replace('_', ' ')
		if (name != name.lowercase()) return name
		val small = setOf("of", "the", "and", "in", "a")
		return name.split(' ').mapIndexed { i, word ->
			if (i > 0 && word in small) word else word.replaceFirstChar { it.uppercase() }
		}.joinToString(" ")
	}

	private fun parseList(text: String): List<String> =
		text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

	private fun mergeList(current: String, source: List<String>, imported: List<String>, mode: ImportMode): String {
		val own = parseList(current).ifEmpty { source }
		val result = when (mode) {
			ImportMode.REPLACE -> imported
			ImportMode.APPEND -> own + imported
			ImportMode.FILL -> own.ifEmpty { imported }
		}
		return result.distinctBy { it.lowercase() }.joinToString(", ")
	}

	private fun save() {
		errorText.value = null
		viewModel.save(
			title = titleText.value?.trim(),
			description = storedDescription(),
			tags = parseList(genresText.value).takeIf { it.isNotEmpty() }?.toSet(),
			authors = parseList(authorsText.value).takeIf { it.isNotEmpty() }?.toSet(),
			state = stateValue.value,
			contentRating = contentRatingValue.value,
			rating = ratingText.value.trim().replace(',', '.').toFloatOrNull()?.coerceIn(0f, 10f)?.div(10f),
		)
	}

	override fun onActivityResult(result: Uri?) {
		if (result != null) {
			if (result.host?.startsWith(packageName) != true) {
				contentResolver.takePersistableUriPermission(result, Intent.FLAG_GRANT_READ_URI_PERMISSION)
			}
			viewModel.updateCover(result.toString())
		}
	}

	private fun onCoverPick(source: CoverSource) {
		when (source) {
			CoverSource.GALLERY -> if (
				!pickCoverGalleryLauncher.tryLaunch(
					PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
				)
			) {
				showNotSupported()
			}

			CoverSource.FILE -> if (!pickCoverFileLauncher.tryLaunch(arrayOf("image/*"))) {
				showNotSupported()
			}

			CoverSource.PAGE -> pickPageLauncher.launch(viewModel.data.value?.first)

			CoverSource.URL -> showCoverUrlDialog()
		}
	}

	private fun showNotSupported() {
		Snackbar.make(composeView, R.string.operation_not_supported, Snackbar.LENGTH_SHORT).show()
	}

	private fun showCoverUrlDialog() {
		showTextInputDialog(
			context = this,
			icon = R.drawable.ic_images,
			title = getString(R.string.pick_cover_url),
			initialValue = viewModel.data.value?.second?.coverUrl?.takeIf { it.isHttpUrl() }.orEmpty(),
			hint = getString(R.string.url),
			keyboardType = KeyboardType.Uri,
			isValid = { true },
		) { text ->
			val url = text.trim()
			if (url.isHttpUrl()) {
				viewModel.updateCover(url)
			} else {
				Snackbar.make(composeView, R.string.invalid_url, Snackbar.LENGTH_SHORT).show()
			}
		}
	}
}
