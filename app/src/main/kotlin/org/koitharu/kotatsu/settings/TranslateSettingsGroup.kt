package org.koitharu.kotatsu.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.mtl.auto.TranslatedPages
import org.koitharu.kotatsu.mtl.ai.Provider
import org.koitharu.kotatsu.mtl.ai.StageModels
import org.koitharu.kotatsu.mtl.ai.ThreadMode
import org.koitharu.kotatsu.mtl.ai.Threading
import org.koitharu.kotatsu.mtl.data.ImportedFonts
import org.koitharu.kotatsu.mtl.data.SettingsRepository
import org.koitharu.kotatsu.mtl.model.FontCatalog
import org.koitharu.kotatsu.mtl.model.Fonts
import org.koitharu.kotatsu.mtl.model.Languages
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.ListSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SliderSettingsItem
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.TextInputDialog
import kotlin.math.roundToInt

/**
 * The manga translation settings, drawn with the app's own rows on their own screen
 * (see [TranslateSettingsFragment]). The values live in the translation module's
 * repository, so the reader menu reads the same ones.
 */
@Composable
fun TranslateSettingsGroup() {
	val ctx = LocalContext.current
	val repo = remember { SettingsRepository(ctx) }
	var provider by remember { mutableStateOf(Provider.entries.firstOrNull { it.id == repo.providerId } ?: Provider.GEMINI) }
	// Key and model are per provider; this makes their rows read again after an edit.
	var revision by remember { mutableIntStateOf(0) }
	var source by remember { mutableStateOf(repo.sourceLanguage) }
	var target by remember { mutableStateOf(repo.targetLanguage) }
	var sendImage by remember { mutableStateOf(repo.sendPageImage) }
	var detector by remember { mutableStateOf(StageModels.detector(repo.detectorModel).id) }
	var ocr by remember { mutableStateOf(StageModels.ocr(repo.ocrModel).id) }
	var inpaint by remember { mutableStateOf(StageModels.inpaint(repo.inpaintModel).id) }
	var threads by remember { mutableStateOf(repo.threadModeName) }
	var combined by remember { mutableStateOf(repo.removeCombinedBoxes) }
	var coverage by remember { mutableIntStateOf((repo.combinedBoxCoverage * 100f).roundToInt()) }
	var autoFit by remember { mutableStateOf(repo.autoFitToBubble) }
	var skipSfx by remember { mutableStateOf(repo.skipSoundEffects) }
	var autoTranslate by remember { mutableStateOf(repo.autoTranslate) }
	var cacheLimit by remember { mutableStateOf(repo.translationCacheMb.toString()) }
	var cacheRevision by remember { mutableIntStateOf(0) }
	val cachePages = remember(cacheRevision) { TranslatedPages.pageCount(ctx) }
	val cacheSize = remember(cacheRevision) { android.text.format.Formatter.formatShortFileSize(ctx, TranslatedPages.sizeBytes(ctx)) }
	var dialog by remember { mutableStateOf<TranslateDialog?>(null) }

	var font by remember { mutableStateOf(repo.defaultFont) }
	var fonts by remember { mutableStateOf(repo.localFontList()) }
	val scope = rememberCoroutineScope()
	val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
		if (uri != null) {
			scope.launch {
				val added = withContext(Dispatchers.IO) { ImportedFonts.add(ctx, repo, uri) }
				if (added == null) {
					Toast.makeText(ctx, R.string.translate_font_invalid, Toast.LENGTH_LONG).show()
				} else {
					repo.defaultFont = added.id
					font = added.id
					fonts = repo.localFontList()
				}
			}
		}
	}

	val key = remember(provider, revision) { repo.key(provider.id) }
	val model = remember(provider, revision) { repo.model(provider.id) }
	val base = remember(provider, revision) { repo.base(provider.id) }
	val notSet = stringResource(R.string.translate_not_set)

	when (dialog) {
		TranslateDialog.KEY -> TextInputDialog(
			title = stringResource(R.string.translate_api_key),
			initialValue = key,
			hint = provider.keyHint.ifEmpty { null },
			isPassword = true,
			icon = R.drawable.ic_lock,
			onConfirm = {
				repo.setKey(provider.id, it.trim())
				revision++
			},
			onDismiss = { dialog = null },
		)

		TranslateDialog.MODEL -> TextInputDialog(
			title = stringResource(R.string.translate_model),
			initialValue = model,
			hint = provider.defaultModel.ifEmpty { null },
			icon = R.drawable.ic_sparkles,
			onConfirm = {
				repo.setModel(provider.id, it.trim())
				revision++
			},
			onDismiss = { dialog = null },
		)

		TranslateDialog.BASE -> TextInputDialog(
			title = stringResource(R.string.translate_base_url),
			initialValue = base,
			hint = "https://",
			icon = R.drawable.ic_link,
			onConfirm = {
				repo.setBase(provider.id, it.trim())
				revision++
			},
			onDismiss = { dialog = null },
		)

		null -> Unit
	}

	Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
		SettingsGroup(title = stringResource(R.string.translate_provider_group)) {
			item { pos ->
				ListSettingsItem(
					title = stringResource(R.string.translate_provider),
					entries = Provider.entries.map { it.label },
					entryValues = Provider.entries.map { it.id },
					selectedValue = provider.id,
					onValueChange = { id ->
						repo.providerId = id
						provider = Provider.entries.first { it.id == id }
					},
					icon = R.drawable.ic_services,
					shape = pos.shape,
				)
			}
			if (provider.needsKey) {
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.translate_api_key),
						subtitle = if (key.isBlank()) notSet else "••••••••" + key.takeLast(4),
						icon = R.drawable.ic_lock,
						shape = pos.shape,
						onClick = { dialog = TranslateDialog.KEY },
					)
				}
			}
			if (provider.needsModel) {
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.translate_model),
						subtitle = model.ifBlank { notSet },
						icon = R.drawable.ic_sparkles,
						shape = pos.shape,
						onClick = { dialog = TranslateDialog.MODEL },
					)
				}
			}
			if (provider == Provider.CUSTOM) {
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.translate_base_url),
						subtitle = base.ifBlank { notSet },
						icon = R.drawable.ic_link,
						shape = pos.shape,
						onClick = { dialog = TranslateDialog.BASE },
					)
				}
			}
			if (provider.kind == Provider.Kind.GEMINI) {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.translate_send_image),
						subtitle = stringResource(R.string.translate_send_image_summary),
						checked = sendImage,
						onCheckedChange = {
							repo.sendPageImage = it
							sendImage = it
						},
						icon = R.drawable.ic_images,
						shape = pos.shape,
					)
				}
			}
		}

		SettingsGroup(title = stringResource(R.string.translate_languages)) {
			item { pos ->
				ListSettingsItem(
					title = stringResource(R.string.translate_source_language),
					entries = Languages.SOURCES,
					entryValues = Languages.SOURCES,
					selectedValue = source,
					onValueChange = {
						repo.sourceLanguage = it
						source = it
					},
					icon = R.drawable.ic_language,
					shape = pos.shape,
				)
			}
			item { pos ->
				ListSettingsItem(
					title = stringResource(R.string.translate_target_language),
					entries = Languages.TARGETS,
					entryValues = Languages.TARGETS,
					selectedValue = target,
					onValueChange = {
						repo.targetLanguage = it
						target = it
					},
					icon = R.drawable.ic_language,
					shape = pos.shape,
				)
			}
		}

		SettingsGroup(title = stringResource(R.string.translate_reading)) {
			item { pos ->
				SwitchSettingsItem(
					title = stringResource(R.string.translate_auto),
					subtitle = stringResource(R.string.translate_auto_summary),
					checked = autoTranslate,
					onCheckedChange = {
						repo.autoTranslate = it
						autoTranslate = it
					},
					icon = R.drawable.ic_sparkles,
					shape = pos.shape,
				)
			}
			item { pos ->
				SwitchSettingsItem(
					title = stringResource(R.string.translate_skip_sfx),
					subtitle = stringResource(R.string.translate_skip_sfx_summary),
					checked = skipSfx,
					onCheckedChange = {
						repo.skipSoundEffects = it
						skipSfx = it
					},
					icon = R.drawable.ic_title,
					shape = pos.shape,
				)
			}
			item { pos ->
				SwitchSettingsItem(
					title = stringResource(R.string.translate_auto_fit),
					subtitle = stringResource(R.string.translate_auto_fit_summary),
					checked = autoFit,
					onCheckedChange = {
						repo.autoFitToBubble = it
						autoFit = it
					},
					icon = R.drawable.ic_title,
					shape = pos.shape,
				)
			}
			item { pos ->
				SwitchSettingsItem(
					title = stringResource(R.string.translate_combined_boxes),
					subtitle = stringResource(R.string.translate_combined_boxes_summary),
					checked = combined,
					onCheckedChange = {
						repo.removeCombinedBoxes = it
						combined = it
					},
					icon = R.drawable.ic_book_page,
					shape = pos.shape,
				)
			}
			item { pos ->
				SliderSettingsItem(
					title = stringResource(R.string.translate_combined_coverage),
					subtitle = stringResource(R.string.translate_combined_coverage_summary),
					value = coverage,
					valueFrom = 50,
					valueTo = 95,
					stepSize = 5,
					unitSuffix = "%",
					onValueChange = {
						repo.combinedBoxCoverage = it / 100f
						coverage = it
					},
					enabled = combined,
					shape = pos.shape,
				)
			}
		}

		SettingsGroup(title = stringResource(R.string.translate_lettering)) {
			item { pos ->
				ListSettingsItem(
					title = stringResource(R.string.translate_font),
					entries = listOf("Comic Neue", "Patrick Hand SC") + fonts.map { it.label },
					entryValues = listOf(Fonts.CCWILDWORDS_LOWER, Fonts.CCWILDWORDS) + fonts.map { it.id },
					selectedValue = font,
					onValueChange = {
						repo.defaultFont = it
						font = it
					},
					icon = R.drawable.ic_title,
					shape = pos.shape,
				)
			}
			item { pos ->
				ActionSettingsItem(
					title = stringResource(R.string.translate_font_import),
					subtitle = stringResource(R.string.translate_font_import_summary),
					icon = R.drawable.ic_storage,
					shape = pos.shape,
					onClick = { fontPicker.launch(arrayOf("*/*")) },
				)
			}
			if (FontCatalog.isLocal(font)) {
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.translate_font_remove),
						subtitle = fonts.firstOrNull { it.id == font }?.label.orEmpty(),
						icon = R.drawable.ic_delete,
						shape = pos.shape,
						onClick = {
							ImportedFonts.remove(ctx, repo, font)
							repo.defaultFont = Fonts.CCWILDWORDS_LOWER
							font = Fonts.CCWILDWORDS_LOWER
							fonts = repo.localFontList()
						},
					)
				}
			}
		}

		SettingsGroup(title = stringResource(R.string.translate_models)) {
			item { pos ->
				ListSettingsItem(
					title = stringResource(R.string.translate_detection),
					entries = StageModels.DETECTORS.map { it.name },
					entryValues = StageModels.DETECTORS.map { it.id },
					selectedValue = detector,
					onValueChange = {
						repo.detectorModel = it
						detector = it
					},
					icon = R.drawable.ic_book_page,
					shape = pos.shape,
				)
			}
			item { pos ->
				ListSettingsItem(
					title = stringResource(R.string.translate_ocr),
					entries = StageModels.OCRS.map { it.name },
					entryValues = StageModels.OCRS.map { it.id },
					selectedValue = ocr,
					onValueChange = {
						repo.ocrModel = it
						ocr = it
					},
					icon = R.drawable.ic_title,
					shape = pos.shape,
				)
			}
			item { pos ->
				ListSettingsItem(
					title = stringResource(R.string.translate_inpainting),
					entries = StageModels.INPAINTERS.map { it.name },
					entryValues = StageModels.INPAINTERS.map { it.id },
					selectedValue = inpaint,
					onValueChange = {
						repo.inpaintModel = it
						inpaint = it
					},
					icon = R.drawable.ic_appearance,
					shape = pos.shape,
				)
			}
			item { pos ->
				ListSettingsItem(
					title = stringResource(R.string.translate_threads),
					entries = ThreadMode.entries.map { Threading.label(it) },
					entryValues = ThreadMode.entries.map { it.name },
					selectedValue = threads,
					onValueChange = {
						repo.threadModeName = it
						threads = it
					},
					icon = R.drawable.ic_usage,
					shape = pos.shape,
				)
			}
		}

		SettingsGroup(title = stringResource(R.string.translate_saved)) {
			item { pos ->
				ListSettingsItem(
					title = stringResource(R.string.translate_cache_limit),
					entries = listOf("512 MB", "1 GB", "2 GB", "5 GB"),
					entryValues = listOf("512", "1024", "2048", "5120"),
					selectedValue = cacheLimit,
					onValueChange = { value ->
						repo.translationCacheMb = value.toInt()
						cacheLimit = value
						TranslatedPages.trim(ctx)
						cacheRevision++
					},
					icon = R.drawable.ic_storage,
					shape = pos.shape,
				)
			}
			item { pos ->
				ActionSettingsItem(
					title = stringResource(R.string.translate_cache_clear),
					subtitle = stringResource(R.string.translate_cache_summary, cachePages, cacheSize),
					icon = R.drawable.ic_delete,
					shape = pos.shape,
					onClick = {
						TranslatedPages.clear(ctx)
						cacheRevision++
					},
				)
			}
		}
	}
}

private enum class TranslateDialog { KEY, MODEL, BASE }
