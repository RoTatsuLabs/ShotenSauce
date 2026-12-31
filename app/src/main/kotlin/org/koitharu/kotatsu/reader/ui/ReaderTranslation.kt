package org.koitharu.kotatsu.reader.ui

import android.graphics.Rect
import android.graphics.RectF
import android.view.ViewGroup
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
 * The reader's side of manga translation: the two Translate buttons (the whole chapter, or only
 * what is on the screen; a tap while a job runs stops it), the hold that swaps the page between
 * translation and original, the confirmation for long chapters and the progress ring. The work
 * itself runs in [TranslationJobs].
 */
class ReaderTranslation(
	private val activity: ReaderActivity,
	private val viewModel: ReaderViewModel,
	private val bar: () -> ReaderActionsState,
	private val isNovel: () -> Boolean,
	private val screenParts: () -> List<ScreenPart>,
	private val locate: (ScreenPart) -> RectF?,
) {


	/** Whether the job on the go was asked for from the on-screen button. */
	private var onScreen = false
	private var shimmer: TranslateShimmerView? = null
	private val chapters = HashMap<Long, Long>()
	private val settings by lazy { SettingsRepository(activity.applicationContext) }

	fun observe() {
		activity.lifecycleScope.launch {
			TranslatedPages.updates.collect { refreshState() }
		}
		activity.lifecycleScope.launch {
			viewModel.readingState.mapNotNull { state -> state?.let { it.chapterId to it.page } }.distinctUntilChanged().collect { refreshState() }
		}
		activity.lifecycleScope.launch {
			TranslationJobs.status.collect { status ->
				if (status == null) return@collect
				if (status.finished) {
					shimmer?.stop()
					bar().setTranslateProgress(null, onScreen)
					if (status.error == null) bar().flashTranslateDone(onScreen)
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
				bar().setTranslateProgress(status.progress, onScreen)
			}
		}
		activity.lifecycleScope.launch {
			viewModel.readingState.mapNotNull { it?.chapterId }.distinctUntilChanged().collect {
				if (settings.autoTranslate && !isNovel()) translate(automatic = true)
			}
		}
	}

	/**
	 * A tap on either Translate button. A page without a translation gets one; after that each tap
	 * swaps the page between its translation and its original, so nothing is translated twice.
	 */
	fun onTap(onScreen: Boolean) {
		if (stopIfRunning()) return
		activity.lifecycleScope.launch {
			val pageId = viewModel.currentPageId()
			if (pageId != null && TranslatedPages.has(activity, pageId)) {
				TranslatedPages.toggleOriginal(pageId)
			} else {
				start(onScreen)
			}
		}
	}

	/** A hold on either Translate button: the page is translated again, even if it has a translation. */
	fun translateAgain(onScreen: Boolean) {
		if (stopIfRunning()) return
		start(onScreen)
	}

	private fun start(onScreen: Boolean) = if (onScreen) translateScreen() else translateChapter()

	/** Tells the buttons what the page being read shows. */
	private suspend fun refreshState() {
		val pageId = viewModel.currentPageId()
		val state = when {
			pageId == null || !TranslatedPages.has(activity, pageId) -> ReaderActionsState.TranslateState.NONE
			TranslatedPages.isShowingOriginal(pageId) -> ReaderActionsState.TranslateState.ORIGINAL
			else -> ReaderActionsState.TranslateState.TRANSLATED
		}
		bar().showTranslateState(state)
	}

	/** Translates the whole chapter, from the page being read. */
	fun translateChapter() = translate()

	/**
	 * Translates what is on the screen and nothing else: scrolling on does not translate the next
	 * part, and a balloon the screen's edge goes through waits until it is asked for again.
	 */
	fun translateScreen() {
		if (stopIfRunning()) return
		if (TranslationJobs.blocker(activity) != null) {
			toast(R.string.translate_needs_key, long = true)
			return
		}
		val parts = screenParts().filter { it.crop.width() >= MIN_PART && it.crop.height() >= MIN_PART }
		if (parts.isEmpty()) {
			toast(R.string.translate_screen_nothing)
			return
		}
		val dir = File(activity.cacheDir, "mtl-chapter")
		activity.lifecycleScope.launch {
			val prepared = runCatching {
				withContext(Dispatchers.IO) { viewModel.screenForTranslation(activity, dir, parts) }
			}.getOrNull()
			if (prepared == null) {
				toast(R.string.translate_chapter_failed)
				return@launch
			}
			val (title, items) = prepared
			onScreen = true
			showShimmer()
			TranslationJobs.start(activity.applicationContext, title, items)
		}
	}

	/** A tap on a Translate button while a job runs stops it; says whether it did. */
	private fun stopIfRunning(): Boolean {
		if (!TranslationJobs.isRunning) return false
		TranslationJobs.cancel()
		return true
	}

	/** Where the balloons the job is working on are on the screen right now. */
	private fun bubbles(): List<RectF> {
		val working = TranslationJobs.working.value
		if (working.isEmpty()) return emptyList()
		for (part in screenParts()) chapters[part.pageId] = part.chapterId
		val rects = ArrayList<RectF>()
		for ((pageId, boxes) in working) {
			val chapterId = chapters[pageId] ?: continue
			for (spot in boxes) {
				val box = spot.box
				val crop = Rect(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt())
				locate(ScreenPart(chapterId, pageId, crop))?.let(rects::add)
			}
		}
		return rects
	}

	private fun showShimmer() {
		val view = shimmer ?: TranslateShimmerView(activity).also {
			activity.findViewById<ViewGroup>(android.R.id.content).addView(
				it,
				ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
			)
			shimmer = it
		}
		view.start(::bubbles)
	}

	private fun translate(automatic: Boolean = false) {
		if (automatic) {
			if (TranslationJobs.isRunning) return
		} else if (stopIfRunning()) {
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
				withContext(Dispatchers.IO) { viewModel.pagesForTranslation(activity, dir, onlyCurrentPage = false, onlyMissing = automatic) }
			}.getOrNull()
			if (prepared == null) {
				if (!automatic) toast(R.string.translate_chapter_failed)
				return@launch
			}
			val (title, items) = prepared
			val begin = {
				onScreen = false
				if (!automatic) showShimmer()
				TranslationJobs.start(activity.applicationContext, title, items)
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

	private fun toast(resId: Int, long: Boolean = false) {
		Toast.makeText(activity, resId, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
	}

	private companion object {
		/** A part of a page smaller than this is not worth sending to the models. */
		const val MIN_PART = 64
		/** Chapters with more pages than this ask before they use the provider's quota. */
		const val CONFIRM_FROM = 15
	}
}
