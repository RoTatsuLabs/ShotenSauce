package org.koitharu.kotatsu.reader.domain

import android.util.LongSparseArray
import androidx.annotation.CheckResult
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import org.koitharu.kotatsu.core.model.isNovelSource
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.favourites.domain.FavouriteTitleIndex
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.core.parser.CachingMangaRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.details.data.MangaDetails
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import javax.inject.Inject

private const val PAGES_TRIM_THRESHOLD = 120

@ViewModelScoped
class ChaptersLoader @Inject constructor(
	private val mangaRepositoryFactory: MangaRepository.Factory,
	private val settings: AppSettings,
	private val favouriteTitles: FavouriteTitleIndex,
	private val dataRepository: MangaDataRepository,
) {

	private val chapters = LongSparseArray<MangaChapter>()
	private val chapterPages = ChapterPages()
	private val mutex = Mutex()

	@Volatile
	private var manga: Manga? = null

	val size: Int
		get() = chapters.size()

	suspend fun init(manga: MangaDetails) = mutex.withLock {
		this.manga = manga.sourceManga
		chapters.clear()
		manga.allChapters.forEach {
			chapters.put(it.id, it)
		}
	}

	suspend fun loadPrevNextChapter(manga: MangaDetails, currentId: Long, isNext: Boolean): Boolean {
		val newChapter = findAdjacentChapter(manga, currentId, isNext) ?: return false
		if (hasPages(newChapter.id)) {
			return false
		}
		val newPages = loadChapter(newChapter.id)
		if (newPages.isEmpty()) {
			return false
		}
		return mutex.withLock {
			synchronized(chapterPages) {
				if (newChapter.id in chapterPages) {
					return@withLock false
				}
				// Keep at least PAGES_TRIM_THRESHOLD pages on the opposite side before dropping old
				// chapters, so a short chapter between two long ones doesn't evict the neighbour just
				// loaded and ping-pong forever between them.
				chapterPages.trim(fromStart = isNext, minRemainingPages = PAGES_TRIM_THRESHOLD)
				if (isNext) {
					chapterPages.addLast(newChapter.id, newPages)
				} else {
					chapterPages.addFirst(newChapter.id, newPages)
				}
			}
		}
	}

	/** Online pages of the chapter after [currentId] for preloading, without adding it to the reader. */
	suspend fun loadNextChapterPages(manga: MangaDetails, currentId: Long): List<ReaderPage>? {
		val nextId = findAdjacentChapter(manga, currentId, isNext = true)?.id ?: return null
		val chapter = mutex.withLock { chapters[nextId] } ?: return null
		if (chapter.source.isNovelSource) return null
		val repo = mangaRepositoryFactory.create(chapter.source) as? CachingMangaRepository ?: return null
		return repo.getPages(checkNotNull(this.manga), chapter).mapIndexed { index, page ->
			ReaderPage(page, index, nextId)
		}
	}

	@CheckResult
	suspend fun loadSingleChapter(chapterId: Long): Boolean {
		val pages = loadChapter(chapterId)
		return mutex.withLock {
			chapterPages.clear()
			chapterPages.addLast(chapterId, pages)
			pages.isNotEmpty()
		}
	}

	/** Chapters whose download was just deleted are read from the source again. */
	suspend fun onDownloadsDeleted(ids: Set<Long>) = mutex.withLock {
		manga?.chapters?.forEach {
			if (it.id in ids) {
				chapters.put(it.id, it)
			}
		}
	}

	fun peekChapter(chapterId: Long): MangaChapter? = chapters[chapterId]

	// All reads below go through synchronized(chapterPages) — the same monitor ChapterPages' own
	// @Synchronized mutators lock on — so a concurrent add/remove can't be observed mid-mutation
	// (e.g. a ConcurrentModificationException from toList()/first()/last() reading the deque while
	// another coroutine is still shifting indices).
	fun hasPages(chapterId: Long): Boolean = synchronized(chapterPages) {
		chapterId in chapterPages
	}

	fun getPages(chapterId: Long): List<MangaPage> = synchronized(chapterPages) {
		chapterPages.subList(chapterId).map { it.toMangaPage() }
	}

	fun getPagesCount(chapterId: Long): Int = synchronized(chapterPages) {
		chapterPages.size(chapterId)
	}

	fun last() = synchronized(chapterPages) { chapterPages.last() }

	fun first() = synchronized(chapterPages) { chapterPages.first() }

	fun snapshot() = synchronized(chapterPages) { chapterPages.toList() }

	private fun findAdjacentChapter(manga: MangaDetails, currentId: Long, isNext: Boolean): MangaChapter? {
		val chapters = manga.allChapters
		val predicate: (MangaChapter) -> Boolean = { it.id == currentId }
		val index = if (isNext) chapters.indexOfFirst(predicate) else chapters.indexOfLast(predicate)
		if (index == -1) return null
		return chapters.getOrNull(if (isNext) index + 1 else index - 1)
	}

	private suspend fun loadChapter(chapterId: Long): List<ReaderPage> {
		// init() refills the list while the details refresh, which preloading no longer waits for
		val chapter = checkNotNull(mutex.withLock { chapters[chapterId] }) { "Requested chapter not found" }
		val repo = mangaRepositoryFactory.create(chapter.source)
		val current = checkNotNull(manga)
		val pages = try {
			repo.getPages(current, chapter)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			loadFromOtherSource(current, chapter) ?: throw e
		}
		return pages.mapIndexed { index, page ->
			ReaderPage(page, index, chapterId)
		}
	}

	/**
	 * The pages of the same chapter number from another favourite with the same title, for when the
	 * source of the chapter is down or has dropped it. Null when nothing else has it.
	 */
	private suspend fun loadFromOtherSource(manga: Manga, chapter: MangaChapter): List<MangaPage>? {
		if (!settings.isSourceFallback || chapter.source.isNovelSource || chapter.number <= 0f) return null
		val others = favouriteTitles.load().findAll(manga.id, manga.title, manga.altTitles)
		for (entry in others) {
			val other = runCatchingCancellable {
				val stored = dataRepository.findMangaById(entry.mangaId, withChapters = true) ?: return@runCatchingCancellable null
				if (stored.source.isNovelSource) return@runCatchingCancellable null
				val repo = mangaRepositoryFactory.create(stored.source)
				val full = if (stored.chapters.isNullOrEmpty()) repo.getDetails(stored) else stored
				val match = full.chapters?.firstOrNull { it.number == chapter.number && it.volume == chapter.volume }
					?: full.chapters?.firstOrNull { it.number == chapter.number }
					?: return@runCatchingCancellable null
				repo.getPages(full, match)
			}.getOrNull()
			if (!other.isNullOrEmpty()) return other
		}
		return null
	}
}
