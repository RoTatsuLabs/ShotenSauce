package org.koitharu.kotatsu.scrobbling.discord.data

import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class ReadingSnapshot(
	val comicTitle: String,
	val comicUrl: String?,
	val chapterUrl: String?,
	val chapterTitle: String?,
	/** The chapter's own number, decimals included ("10.2"). */
	val currentChapter: String,
	/** How many main chapters there are, sub-chapters like 10.1 left out. */
	val totalChapters: Int,
	val sourceName: String,
	val author: String?,
	/** 1-based page of the chapter, or 0 when unknown. */
	val currentPage: Int,
	val totalPages: Int,
	/** 0..100, or -1 when unknown. */
	val progressPercent: Int,
	val coverUrl: String?,
)

/** One of the two buttons as configured in settings. A blank label or link means the default. */
data class DiscordButtonConfig(
	val enabled: Boolean,
	val label: String,
	val url: String,
)

data class DiscordPresenceOptions(
	val appName: String,
	val customActivityName: String,
	/** `Chapter %1$s of %2$s`; not configurable. */
	val stateFormat: String,
	val largeTextFormat: String,
	val smallText: String,
	val smallImageUrl: String?,
	/** Shown as the large image when the comic has no cover Discord can fetch. */
	val placeholderImageUrl: String? = null,
	val button1: DiscordButtonConfig,
	val button1DefaultLabel: String,
	val button1DefaultUrl: String,
	val button2: DiscordButtonConfig,
	val button2DefaultLabel: String,
	val button2DefaultUrl: String,
)

/** The start timestamp is left out here; the presence session adds it. */
object DiscordActivityFactory {

	/** Discord rejects activity text and button labels over these lengths. */
	private const val MAX_TEXT_LENGTH = 128
	private const val MAX_BUTTON_LABEL_LENGTH = 32
	private const val MAX_BUTTON_URL_LENGTH = 512
	private const val MAX_IMAGE_URL_LENGTH = 256

	fun placeholderValues(snapshot: ReadingSnapshot): Map<String, String?> = mapOf(
		DiscordPlaceholders.APP_URL to DiscordPlaceholders.APP_REPOSITORY,
		DiscordPlaceholders.COMIC_URL to snapshot.comicUrl,
		DiscordPlaceholders.CHAPTER_URL to snapshot.chapterUrl,
		DiscordPlaceholders.COMIC_TITLE to snapshot.comicTitle,
		DiscordPlaceholders.CURRENT_CHAPTER to snapshot.currentChapter,
		DiscordPlaceholders.TOTAL_CHAPTERS to snapshot.totalChapters.toString(),
		DiscordPlaceholders.CHAPTER_TITLE to snapshot.chapterTitle?.takeIf { it.isNotBlank() },
		DiscordPlaceholders.SOURCE_NAME to snapshot.sourceName,
		DiscordPlaceholders.AUTHOR to snapshot.author?.takeIf { it.isNotBlank() },
		DiscordPlaceholders.CURRENT_PAGE to snapshot.currentPage.takeIf { it > 0 }?.toString(),
		DiscordPlaceholders.TOTAL_PAGES to snapshot.totalPages.takeIf { it > 0 }?.toString(),
		DiscordPlaceholders.PROGRESS to snapshot.progressPercent.takeIf { it >= 0 }?.let { "$it%" },
	)

	fun create(snapshot: ReadingSnapshot, options: DiscordPresenceOptions): DiscordNativeActivity {
		val values = placeholderValues(snapshot)
		val buttons = listOfNotNull(
			resolveButton(options.button1, options.button1DefaultLabel, options.button1DefaultUrl, values),
			resolveButton(options.button2, options.button2DefaultLabel, options.button2DefaultUrl, values),
		)
		return DiscordNativeActivity(
			name = options.customActivityName.trim().ifEmpty { options.appName }.truncated(MAX_TEXT_LENGTH),
			details = sanitize(snapshot.comicTitle),
			state = String.format(
				Locale.ROOT,
				options.stateFormat,
				snapshot.currentChapter,
				snapshot.totalChapters.toString(),
			),
			largeImage = snapshot.coverUrl?.takeIf { isUsableUrl(it, MAX_IMAGE_URL_LENGTH) }
				?: options.placeholderImageUrl?.takeIf { isUsableUrl(it, MAX_IMAGE_URL_LENGTH) },
			largeText = sanitize(String.format(Locale.ROOT, options.largeTextFormat, snapshot.comicTitle)),
			smallImage = options.smallImageUrl?.takeIf { isUsableUrl(it, MAX_IMAGE_URL_LENGTH) },
			smallText = options.smallText,
			button1Label = buttons.getOrNull(0)?.first,
			button1Url = buttons.getOrNull(0)?.second,
			button2Label = buttons.getOrNull(1)?.first,
			button2Url = buttons.getOrNull(1)?.second,
		)
	}

	/**
	 * Returns null when the button is disabled or cannot be shown: the label is empty, the link is
	 * not a web address, or a placeholder in either has no value.
	 */
	fun resolveButton(
		config: DiscordButtonConfig,
		defaultLabel: String,
		defaultUrl: String,
		values: Map<String, String?>,
	): Pair<String, String>? {
		if (!config.enabled) return null
		val label = DiscordPlaceholders.resolve(
			config.label.ifBlank { defaultLabel },
			values,
			forUrl = false,
		)
		val url = DiscordPlaceholders.resolve(
			config.url.trim().ifBlank { defaultUrl },
			values,
			forUrl = true,
		)
		if (!label.isComplete || !url.isComplete) return null
		val text = label.text.trim().truncated(MAX_BUTTON_LABEL_LENGTH).trim()
		val link = url.text.trim()
		if (text.isEmpty() || !isUsableUrl(link, MAX_BUTTON_URL_LENGTH)) return null
		return text to link
	}

	/**
	 * Discord turns the whole status down over a link it cannot use, so anything that is too long,
	 * has a space in it or is not a real web address is left out instead.
	 */
	internal fun isUsableUrl(url: String, limit: Int): Boolean =
		url.length <= limit &&
			(url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) &&
			url.none(Char::isWhitespace) &&
			url.toHttpUrlOrNull() != null

	/** Cuts at [limit] without leaving half of an emoji at the end. */
	internal fun String.truncated(limit: Int): String {
		if (length <= limit) return this
		val end = if (this[limit - 1].isHighSurrogate()) limit - 1 else limit
		return substring(0, end)
	}

	/** Discord rejects blank, single-character and over-long text. */
	private fun sanitize(value: String): String? {
		val trimmed = value.trim()
		return when {
			trimmed.isEmpty() -> null
			trimmed.length < 2 -> "$trimmed "
			else -> trimmed.truncated(MAX_TEXT_LENGTH)
		}
	}
}
