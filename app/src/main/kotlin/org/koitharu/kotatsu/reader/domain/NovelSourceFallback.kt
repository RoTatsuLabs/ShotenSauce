package org.koitharu.kotatsu.reader.domain

import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.favourites.domain.FavouriteTitleIndex
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

/**
 * The novel counterpart of the comic source fallback: the text of the same chapter number from another
 * novel favourite with the same title, for when the chapter's own source is down or dropped it.
 */
class NovelSourceFallback @Inject constructor(
	private val settings: AppSettings,
	private val favouriteTitles: FavouriteTitleIndex,
	private val dataRepository: MangaDataRepository,
	private val mangaRepositoryFactory: MangaRepository.Factory,
) {

	suspend fun loadHtml(manga: Manga, chapter: MangaChapter): String? {
		if (!settings.isSourceFallback || chapter.number <= 0f) return null
		val others = favouriteTitles.load().findAll(manga.id, manga.title, manga.altTitles)
		for (entry in others) {
			val html = runCatchingCancellable {
				val stored = dataRepository.findMangaById(entry.mangaId, withChapters = true)
					?: return@runCatchingCancellable null
				if (!stored.source.isNovelSource) return@runCatchingCancellable null
				val repo = mangaRepositoryFactory.create(stored.source)
				val full = if (stored.chapters.isNullOrEmpty()) repo.getDetails(stored) else stored
				val match = full.chapters?.firstOrNull { it.number == chapter.number && it.volume == chapter.volume }
					?: full.chapters?.firstOrNull { it.number == chapter.number }
					?: return@runCatchingCancellable null
				repo.getChapterHtml(match)
			}.getOrNull()
			if (!html.isNullOrBlank()) return html
		}
		return null
	}
}
