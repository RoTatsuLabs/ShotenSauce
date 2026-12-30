package org.koitharu.kotatsu.scrobbling.discord.ui

import android.content.Context
import android.os.SystemClock
import androidx.annotation.AnyThread
import dagger.hilt.android.ViewModelLifecycle
import dagger.hilt.android.lifecycle.RetainedLifecycle
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.LocalizedAppContext
import org.koitharu.kotatsu.core.model.displayNumber
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.model.mainChapterCount
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.core.util.ext.lifecycleScope
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import org.koitharu.kotatsu.details.data.MangaDetails
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.ui.pager.ReaderUiState
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordAppClient
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordPlaceholders
import javax.inject.Inject
import kotlin.math.roundToInt

private const val ACTIVITY_TYPE_WATCHING = 3
private const val TEXT_MIN_LENGTH = 2
private const val TEXT_LIMIT = 128
private const val BUTTON_LABEL_LIMIT = 32
private const val BUTTON_URL_LIMIT = 512
private const val URL_LIMIT = 256 // Discord turns the whole status down over these, so longer links are left out
private const val DEBOUNCE_TIMEOUT = 16_000L // 16 sec

@ViewModelScoped
class DiscordRpc @Inject constructor(
	@LocalizedAppContext private val context: Context,
	private val settings: AppSettings,
	private val appClient: DiscordAppClient,
	private val mangaRepositoryFactory: MangaRepository.Factory,
	lifecycle: ViewModelLifecycle,
) : RetainedLifecycle.OnClearedListener {

	private val coroutineScope = lifecycle.lifecycleScope + Dispatchers.Default
	private val appName = context.getString(R.string.app_name)
	private val appIcon = context.getString(R.string.app_icon_url)
	private val placeholderImage = context.getString(R.string.discord_placeholder_url)
	private val githubUrl = context.getString(R.string.url_github)
	private val startTime by lazy { System.currentTimeMillis() }

	@Volatile
	private var lastUpdate = 0L
	private var updateJob: Job? = null
	private var shownActivity: String? = null

	init {
		lifecycle.addOnClearedListener(this)
	}

	override fun onCleared() {
		clearRpc()
	}

	fun clearRpc(): Unit = synchronized(this) {
		if (shownActivity == null) {
			return@synchronized
		}
		shownActivity = null
		lastUpdate = 0L
		updateJob?.cancel()
		updateJob = processLifecycleScope.launch(Dispatchers.Default) { appClient.clear(this@DiscordRpc) }
	}

	@AnyThread
	fun updateRpc(details: MangaDetails, state: ReaderUiState, coverUrl: String?) {
		val manga = details.toManga()
		if (!settings.isDiscordRpcEnabled || (settings.isDiscordRpcSkipNsfw && manga.isNsfw())) {
			// also tears down a status left from before the setting was turned off mid-session
			clearRpc()
			return
		}
		val largeText = context.getString(R.string.reading_s, manga.title).truncateDiscordText()
		val appLabel = context.getString(R.string.discord_rpc_description)
		val mangaUrl = manga.publicUrl.takeIf { it.isValidDiscordUrl(URL_LIMIT) }
		// a null value leaves the field out
		val activity = JSONObject()
			.put("type", ACTIVITY_TYPE_WATCHING)
			.put("name", settings.discordActivityName.ifEmpty { appName }.truncateDiscordText())
			.put("details", discordDetailsText(manga.title, largeText))
			.put("details_url", mangaUrl)
			.put("state", context.getString(R.string.chapter_d_of_d, state.chapterNumber, state.chaptersTotal).truncateDiscordText())
			.put("timestamps", JSONObject().put("start", startTime).takeIf { settings.isDiscordRpcShowTimestamp })
			.put(
				"assets",
				JSONObject()
					// Discord fetches covers server-side, so a local file:// cover falls back to the placeholder
					.put("large_image", coverUrl?.takeIf { it.isValidDiscordUrl(URL_LIMIT) } ?: placeholderImage)
					.put("large_text", largeText)
					.put("large_url", mangaUrl)
					.put("small_image", appIcon)
					.put("small_text", appLabel)
					.put("small_url", githubUrl),
			)
		val buttons = listOf(
			ButtonConfig(
				settings.isDiscordButton1Enabled,
				settings.discordButton1Label.ifBlank { context.getString(R.string.discord_rpc_button) },
				settings.discordButton1Url.ifBlank { "{${DiscordPlaceholders.APP_URL}}" },
			),
			ButtonConfig(
				settings.isDiscordButton2Enabled,
				settings.discordButton2Label.ifBlank {
					context.getString(R.string.read_on_s, "{${DiscordPlaceholders.SOURCE_NAME}}")
				},
				settings.discordButton2Url.ifBlank { "{${DiscordPlaceholders.COMIC_URL}}" },
			),
		).filter { it.isEnabled }
		val values = placeholderValues(details, state)
		synchronized(this) {
			// the buttons are filled in later, as finding a chapter link takes a request
			val newActivity = listOf(activity.toString(), state.chapter.id, buttons, values).toString()
			if (newActivity == shownActivity && updateJob?.isActive == true) {
				return // only another page of the same chapter
			}
			shownActivity = newActivity
			updateJob?.cancel()
			updateJob = coroutineScope.launch {
				putButtons(activity, buttons, values, details, state)
				while (true) {
					delay(lastUpdate + DEBOUNCE_TIMEOUT - SystemClock.elapsedRealtime())
					val connection = runCatchingCancellable { appClient.setActivity(this@DiscordRpc, activity) }
						.onFailure { it.printStackTraceDebug() }
						.getOrNull() ?: break
					lastUpdate = SystemClock.elapsedRealtime()
					connection.join() // then show it again, e.g. after Discord was updated
				}
			}
		}
	}

	private fun placeholderValues(details: MangaDetails, state: ReaderUiState): Map<String, String?> {
		val manga = details.toManga()
		val chapters = details.chapters[state.chapter.branch].orEmpty()
		val isEpubScroll = state.isEpub && !state.isEpubPaged
		val page = if (isEpubScroll) state.currentPage / 10 else state.currentPage + 1
		val pages = if (isEpubScroll) 100 else state.totalPages
		return mapOf(
			DiscordPlaceholders.APP_URL to DiscordPlaceholders.APP_REPOSITORY,
			DiscordPlaceholders.COMIC_URL to manga.publicUrl.takeIf { it.isHttpUrl() },
			DiscordPlaceholders.COMIC_TITLE to manga.title,
			DiscordPlaceholders.CURRENT_CHAPTER to state.chapter.displayNumber(chapters),
			DiscordPlaceholders.TOTAL_CHAPTERS to chapters.mainChapterCount().toString(),
			DiscordPlaceholders.CHAPTER_TITLE to state.chapter.title?.takeIf { it.isNotBlank() },
			DiscordPlaceholders.SOURCE_NAME to manga.source.getTitle(context),
			DiscordPlaceholders.AUTHOR to manga.authors.firstOrNull()?.takeIf { it.isNotBlank() },
			DiscordPlaceholders.CURRENT_PAGE to page.takeIf { it > 0 }?.toString(),
			DiscordPlaceholders.TOTAL_PAGES to pages.takeIf { it > 0 }?.toString(),
			DiscordPlaceholders.PROGRESS to state.percent.takeIf { it in 0f..1f }?.let { "${(it * 100).roundToInt()}%" },
		)
	}

	/** A button whose placeholder has no value, or whose link Discord can't use, is left out. */
	private suspend fun putButtons(
		activity: JSONObject,
		buttons: List<ButtonConfig>,
		values: Map<String, String?>,
		details: MangaDetails,
		state: ReaderUiState,
	) {
		val needsChapterUrl = buttons.any {
			DiscordPlaceholders.uses(it.url, DiscordPlaceholders.CHAPTER_URL) ||
				DiscordPlaceholders.uses(it.label, DiscordPlaceholders.CHAPTER_URL)
		}
		val allValues = if (needsChapterUrl) {
			values + (DiscordPlaceholders.CHAPTER_URL to findChapterUrl(details, state.chapter))
		} else {
			values
		}
		val array = JSONArray()
		for (button in buttons) {
			val label = DiscordPlaceholders.resolve(button.label, allValues, forUrl = false)
			val url = DiscordPlaceholders.resolve(button.url.trim(), allValues, forUrl = true)
			val text = label.text.trim().truncateDiscordText(BUTTON_LABEL_LIMIT)
			val link = url.text.trim()
			if (label.isComplete && url.isComplete && text.isNotEmpty() && link.isValidDiscordUrl(BUTTON_URL_LIMIT)) {
				array.put(JSONObject().put("label", text).put("url", link))
			}
		}
		// only other people see them
		activity.put("buttons", array.takeIf { it.length() > 0 })
	}

	/**
	 * Downloaded chapters replace their online counterparts in the merged list and carry a file
	 * path, so the chapter is looked up in the source's own manga to get its web address.
	 */
	private suspend fun findChapterUrl(details: MangaDetails, chapter: MangaChapter): String? {
		val manga = details.sourceManga.takeUnless { it.isLocal } ?: return null
		val sourceChapter = manga.findChapterById(chapter.id) ?: return null
		val url = runCatchingCancellable {
			mangaRepositoryFactory.create(manga.source).getChapterUrl(manga, sourceChapter)
		}.getOrNull()
		return url?.takeIf { it.isHttpUrl() } ?: sourceChapter.url.takeIf { it.isHttpUrl() }
	}

	private data class ButtonConfig(val isEnabled: Boolean, val label: String, val url: String)
}

internal fun String.truncateDiscordText(limit: Int = TEXT_LIMIT): String {
	if (length <= limit) return this
	val end = if (this[limit - 1].isHighSurrogate()) limit - 1 else limit
	return substring(0, end)
}

internal fun discordDetailsText(title: String, fallback: String): String =
	title.trim().truncateDiscordText().takeIf { it.length >= TEXT_MIN_LENGTH } ?: fallback

internal fun String.isValidDiscordUrl(limit: Int): Boolean =
	length <= limit && !any(Char::isWhitespace) && toHttpUrlOrNull() != null
