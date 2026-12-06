package org.koitharu.kotatsu.reader.ui

import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.mtl.ai.Provider
import org.koitharu.kotatsu.mtl.auto.TranslatedPages
import org.koitharu.kotatsu.mtl.auto.TranslationJobs
import org.koitharu.kotatsu.mtl.data.SettingsRepository
import java.io.File

/**
 * The reader's side of manga translation: the Translate button's menu, the
 * confirmation for long chapters, the progress bar, the glossary and the
 * line editor. The work itself runs in [TranslationJobs].
 */
class ReaderTranslation(
	private val activity: ReaderActivity,
	private val viewModel: ReaderViewModel,
	private val bar: () -> ReaderActionsView,
	private val isNovel: () -> Boolean,
) {

	private var message: String = ""
	private var running = false
	private val settings by lazy { SettingsRepository(activity.applicationContext) }

	fun observe() {
		activity.lifecycleScope.launch {
			TranslationJobs.status.collect { status ->
				if (status == null) return@collect
				if (status.finished) {
					running = false
					bar().setTranslateProgress(null)
					val failed = status.error != null || status.detail.contains("failed")
					Toast.makeText(
						activity,
						status.error?.let { activity.getString(R.string.translate_failed, it) }
							?: activity.getString(R.string.translate_done_detail, status.detail),
						if (failed) Toast.LENGTH_LONG else Toast.LENGTH_SHORT,
					).show()
					TranslationJobs.clearFinished()
					return@collect
				}
				running = true
				message = activity.getString(R.string.translate_progress, status.done, status.total, status.detail)
				bar().setTranslateProgress(status.progress)
			}
		}
		activity.lifecycleScope.launch {
			viewModel.readingState.mapNotNull { it?.chapterId }.distinctUntilChanged().collect {
				if (settings.autoTranslate && !isNovel()) translate(onlyCurrentPage = false, automatic = true)
			}
		}
	}

	fun showMenu(button: View) {
		activity.lifecycleScope.launch {
			val pageId = viewModel.currentPageId()
			val translated = pageId != null && TranslatedPages.has(activity, pageId)
			val editable = pageId != null && TranslatedPages.lines(activity, pageId).isNotEmpty()
			PopupMenu(activity, button).apply {
				// While a job runs the menu says how far it is and offers to stop it
				if (running) {
					menu.add(0, 0, 0, message).isEnabled = false
					menu.add(0, STOP, 0, R.string.translate_stop)
				}
				menu.add(0, TRANSLATE_PAGE, 1, R.string.translate_page)
				menu.add(0, TRANSLATE_CHAPTER, 2, R.string.translate_chapter)
				if (pageId != null && translated) {
					val showing = TranslatedPages.isShowingOriginal(pageId)
					menu.add(0, TOGGLE, 3, if (showing) R.string.translate_menu_translation else R.string.translate_menu_original)
				}
				if (editable) menu.add(0, EDIT, 4, R.string.translate_menu_edit)
				// Only the chat providers read a glossary; the on-device translator cannot
				if (Provider.from(settings.providerId).understandsInstructions || org.koitharu.kotatsu.mtl.ai.Providers.isCustom(settings.providerId)) {
					menu.add(0, GLOSSARY, 5, R.string.translate_menu_glossary)
				}
				setOnMenuItemClickListener {
					when (it.itemId) {
						STOP -> TranslationJobs.cancel()
						TRANSLATE_PAGE -> translate(onlyCurrentPage = true)
						TRANSLATE_CHAPTER -> translate(onlyCurrentPage = false)
						TOGGLE -> pageId?.let(TranslatedPages::toggleOriginal)
						EDIT -> pageId?.let(::editLines)
						GLOSSARY -> editGlossary()
					}
					true
				}
				show()
			}
		}
	}

	private fun translate(onlyCurrentPage: Boolean, automatic: Boolean = false) {
		if (TranslationJobs.isRunning) {
			if (!automatic) toast(R.string.translate_already_running)
			return
		}
		if (TranslationJobs.blocker(activity) != null) {
			if (!automatic) toast(R.string.translate_needs_key, long = true)
			return
		}
		val dir = File(activity.cacheDir, "mtl-chapter")
		activity.lifecycleScope.launch {
			if (!automatic) toast(R.string.translate_chapter_preparing)
			val prepared = runCatching {
				withContext(Dispatchers.IO) { viewModel.pagesForTranslation(activity, dir, onlyCurrentPage, automatic) }
			}.getOrNull()
			if (prepared == null) {
				if (!automatic) toast(R.string.translate_chapter_failed)
				return@launch
			}
			val (title, items) = prepared
			val begin = {
				TranslationJobs.start(activity.applicationContext, title, viewModel.mangaKey(), items)
			}
			if (items.size > CONFIRM_FROM && !automatic) {
				val provider = Provider.entries.firstOrNull { it.id == settings.providerId }?.label ?: settings.providerId
				MaterialAlertDialogBuilder(activity)
					.setTitle(R.string.translate_manga)
					.setMessage(activity.getString(R.string.translate_confirm, items.size, provider))
					.setPositiveButton(R.string.translate_manga) { _, _ -> begin() }
					.setNegativeButton(android.R.string.cancel, null)
					.show()
			} else {
				begin()
			}
		}
	}

	private fun editLines(pageId: Long) {
		val lines = TranslatedPages.lines(activity, pageId)
		if (lines.isEmpty()) {
			toast(R.string.translate_no_text)
			return
		}
		val pad = (16 * activity.resources.displayMetrics.density).toInt()
		val list = LinearLayout(activity).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(pad, pad / 2, pad, 0)
		}
		val fields = LinkedHashMap<String, EditText>()
		for (line in lines) {
			list.addView(TextView(activity).apply {
				text = line.source
				alpha = 0.7f
				setPadding(0, pad / 2, 0, 0)
			})
			val field = EditText(activity).apply { setText(line.translation) }
			fields[line.id] = field
			list.addView(field)
		}
		MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.translate_edit_title)
			.setView(ScrollView(activity).apply { addView(list) })
			.setPositiveButton(R.string.translate_edit_apply) { _, _ ->
				val edits = fields.mapValues { it.value.text.toString() }
				activity.lifecycleScope.launch {
					if (!TranslatedPages.applyEdits(activity, pageId, edits)) toast(R.string.translate_no_text)
				}
			}
			.setNegativeButton(android.R.string.cancel, null)
			.show()
	}

	private fun editGlossary() {
		val key = viewModel.mangaKey()
		val pad = (16 * activity.resources.displayMetrics.density).toInt()
		val field = EditText(activity).apply {
			setText(settings.glossary(key))
			hint = activity.getString(R.string.translate_glossary_hint)
			minLines = 5
			gravity = android.view.Gravity.TOP
		}
		MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.translate_menu_glossary)
			.setView(LinearLayout(activity).apply {
				setPadding(pad, pad / 2, pad, 0)
				addView(field, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
			})
			.setPositiveButton(android.R.string.ok) { _, _ -> settings.setGlossary(key, field.text.toString()) }
			.setNegativeButton(android.R.string.cancel, null)
			.show()
	}

	private fun toast(resId: Int, long: Boolean = false) {
		Toast.makeText(activity, resId, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
	}

	private companion object {
		const val TRANSLATE_PAGE = 1
		const val TRANSLATE_CHAPTER = 2
		const val TOGGLE = 3
		const val EDIT = 4
		const val GLOSSARY = 5
		const val STOP = 6
		/** Chapters with more pages than this ask before they use the provider's quota. */
		const val CONFIRM_FROM = 15
	}
}
