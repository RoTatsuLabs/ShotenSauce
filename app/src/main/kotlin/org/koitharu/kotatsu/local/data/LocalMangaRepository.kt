package org.koitharu.kotatsu.local.data

import androidx.core.net.toFile
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toCollection
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.model.isBroken
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.AlphanumComparator
import org.koitharu.kotatsu.core.util.ext.deleteAwait
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.readText
import org.koitharu.kotatsu.core.util.ext.takeIfWriteable
import org.koitharu.kotatsu.core.util.ext.toFileNameSafe
import org.koitharu.kotatsu.core.util.ext.withChildren
import org.koitharu.kotatsu.core.zip.ZipOutput
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.local.data.input.LocalMangaParser
import org.koitharu.kotatsu.local.data.input.PdfPages
import org.koitharu.kotatsu.local.data.output.LocalMangaOutput
import org.koitharu.kotatsu.local.data.output.LocalMangaUtil
import org.koitharu.kotatsu.local.domain.MangaLock
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.InternalParsersApi
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaListFilterCapabilities
import org.koitharu.kotatsu.parsers.model.MangaListFilterOptions
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.util.levenshteinDistance
import org.koitharu.kotatsu.parsers.util.mapToSet
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.File
import java.util.EnumSet
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

private const val MAX_PARALLELISM = 4

@Singleton
@OptIn(InternalParsersApi::class)
class LocalMangaRepository @Inject constructor(
	private val storageManager: LocalStorageManager,
	private val localMangaIndex: LocalMangaIndex,
	@LocalStorageChanges private val localStorageChanges: MutableSharedFlow<LocalManga?>,
	private val settings: AppSettings,
	private val lock: MangaLock,
) : MangaRepository {

	override val source = LocalMangaSource

	override val filterCapabilities: MangaListFilterCapabilities
		get() = MangaListFilterCapabilities(
			isMultipleTagsSupported = true,
			isTagsExclusionSupported = true,
			isSearchSupported = true,
			isSearchWithFiltersSupported = true,
		)

	override val sortOrders: Set<SortOrder> = EnumSet.of(
		SortOrder.ALPHABETICAL,
		SortOrder.RATING,
		SortOrder.NEWEST,
		SortOrder.RELEVANCE,
	)

	override var defaultSortOrder: SortOrder
		get() = settings.localListOrder
		set(value) {
			settings.localListOrder = value
		}

	override suspend fun getFilterOptions() = MangaListFilterOptions(
		availableTags = localMangaIndex.getAvailableTags(
			skipNsfw = settings.isNsfwContentDisabled,
		).mapToSet { MangaTag(title = it, key = it, source = source) },
		availableContentRating = if (!settings.isNsfwContentDisabled) {
			EnumSet.of(ContentRating.SAFE, ContentRating.ADULT)
		} else {
			emptySet()
		},
	)

	override suspend fun getList(offset: Int, order: SortOrder?, filter: MangaListFilter?): List<Manga> {
		if (offset > 0) {
			return emptyList()
		}
		val list = getRawList()
		if (settings.isNsfwContentDisabled) {
			list.removeAll { settings.isHiddenByContentFilter(it.manga) }
		}
		if (filter != null) {
			val query = filter.query
			if (!query.isNullOrEmpty()) {
				list.retainAll { x -> x.isMatchesQuery(query) }
			}
			if (filter.tags.isNotEmpty()) {
				list.retainAll { x -> x.containsTags(filter.tags.mapToSet { it.title }) }
			}
			if (filter.tagsExclude.isNotEmpty()) {
				list.removeAll { x -> x.containsAnyTag(filter.tagsExclude.mapToSet { it.title }) }
			}
			filter.contentRating.singleOrNull()?.let { contentRating ->
				val isNsfw = contentRating == ContentRating.ADULT
				list.retainAll { it.manga.isNsfw() == isNsfw }
			}
			if (!query.isNullOrEmpty() && order == SortOrder.RELEVANCE) {
				list.sortBy { it.manga.title.levenshteinDistance(query) }
			}
		}
		when (order) {
			SortOrder.ALPHABETICAL -> list.sortWith(compareBy(AlphanumComparator()) { x -> x.manga.title })
			SortOrder.RATING -> list.sortByDescending { it.manga.rating }
			SortOrder.NEWEST,
			SortOrder.UPDATED -> list.sortWith(compareBy({ -it.createdAt }, { it.manga.id }))

			else -> Unit
		}
		return list.unwrap()
	}

	override suspend fun getDetails(manga: Manga): Manga = when {
		!manga.isLocal -> requireNotNull(findSavedManga(manga, withDetails = true)?.manga) {
			"Manga is not local or saved"
		}

		else -> LocalMangaParser(manga.url.toUri()).getManga(withDetails = true).manga
	}

	override suspend fun getPages(manga: Manga, chapter: MangaChapter): List<MangaPage> {
		return LocalMangaParser(chapter.url.toUri()).getPages(chapter)
	}

	suspend fun delete(manga: Manga): Boolean {
		val file = manga.url.toUri().toFile()
		if (file.isPdfFile) PdfPages.release()
		val result = file.deleteAwait()
		if (result) {
			localMangaIndex.delete(manga.id)
			localStorageChanges.emit(null)
		}
		return result
	}

	/**
	 * Moves the download of [oldManga] under [newManga], so that it shows up as downloaded there.
	 * [mapChapterIds] gets the downloaded title and returns old chapter id to new chapter id.
	 */
	suspend fun relink(oldManga: Manga, newManga: Manga, mapChapterIds: (Manga) -> Map<Long, Long>) {
		val file = findSavedMangaIndexed(oldManga)?.file ?: return
		val target = lock.withLock(oldManga) {
			runInterruptible(Dispatchers.IO) { rewriteIndex(file, newManga, mapChapterIds) }
		} ?: return
		localMangaIndex.delete(oldManga.id)
		val saved = LocalMangaParser(target).getManga(withDetails = false)
		localMangaIndex.put(saved)
		localStorageChanges.emit(saved)
	}

	/** @return where the download is now, or `null` when it has no index to rewrite. */
	private fun rewriteIndex(file: File, manga: Manga, mapChapterIds: (Manga) -> Map<Long, Long>): File? {
		val isDirectory = file.isDirectory
		val text = if (isDirectory) {
			File(file, LocalMangaOutput.ENTRY_NAME_INDEX).takeIf { it.isFile }?.readText()
		} else if (file.isZipArchive || file.isEpubFile) {
			ZipFile(file).use { zip -> zip.getEntry(LocalMangaOutput.ENTRY_NAME_INDEX)?.let { zip.readText(it) } }
		} else {
			null
		}
		val index = MangaIndex(text ?: return null)
		val saved = index.getMangaInfo() ?: return null
		index.relink(manga, mapChapterIds(saved))
		if (isDirectory) {
			File(file, LocalMangaOutput.ENTRY_NAME_INDEX).writeText(index.toString())
		} else {
			replaceArchiveIndex(file, index)
		}
		// Later downloads look for the folder by the title, so it takes the new one when that is free
		val extension = if (isDirectory) "" else "." + file.extension
		val renamed = File(file.parentFile, manga.title.toFileNameSafe() + extension)
		return if (!renamed.exists() && file.renameTo(renamed)) renamed else file
	}

	private fun replaceArchiveIndex(file: File, index: MangaIndex) {
		val temp = File(file.path + LocalMangaOutput.SUFFIX_TMP)
		try {
			ZipOutput(temp).use { output ->
				ZipFile(file).use { zip ->
					for (entry in zip.entries()) {
						when {
							entry.name == LocalMangaOutput.ENTRY_NAME_INDEX -> Unit
							entry.isDirectory -> output.addDirectory(entry.name)
							else -> output.copyEntryFrom(zip, entry)
						}
					}
				}
				output.put(LocalMangaOutput.ENTRY_NAME_INDEX, index.toString())
				output.finish()
			}
			check(temp.renameTo(file)) { "Cannot replace $file" }
		} finally {
			temp.delete()
		}
	}

	/** False when nothing could be deleted: some, but not all, chapters of a PDF split by its contents. */
	suspend fun deleteChapters(manga: Manga, ids: Set<Long>): Boolean = lock.withLock(manga) {
		val subject = if (manga.isLocal) manga else checkNotNull(findSavedManga(manga, withDetails = false)) {
			"Manga is not stored on local storage"
		}.manga
		// A lone PDF's chapters are parts of one file: it goes once all of them are deleted, never page by page
		val isPdf = subject.url.toUri().toFile().isPdfFile
		if (isPdf && getDetails(subject).chapters.orEmpty().any { it.id !in ids }) return@withLock false
		if (!isPdf) LocalMangaUtil(subject).deleteChapters(ids)
		val updated = if (isPdf) null else getDetails(subject).takeUnless { it.chapters.isNullOrEmpty() }
		if (updated == null) {
			// Like Mihon, a download with no chapters left is removed outright. The empty archive used
			// to stay on disk and in the index, so the "downloaded" badge never went away.
			delete(subject)
		} else {
			localStorageChanges.emit(LocalManga(updated))
		}
		true
	}

	suspend fun getRemoteManga(localManga: Manga): Manga? {
		return runCatchingCancellable {
			// A broken source has no repository to load from, so there is no remote counterpart to
			// offer - an imported folder would otherwise show up as a title from an "Unknown" source
			LocalMangaParser(localManga.url.toUri()).getMangaInfo()?.takeUnless { it.isLocal || it.isBroken }
		}.onFailure {
			it.printStackTraceDebug()
		}.getOrNull()
	}

	/**
	 * Index-only lookup of a downloaded copy. Unlike [findSavedManga] this never falls back to
	 * scanning storage, so it costs a single indexed query when nothing is downloaded and is cheap
	 * enough to run before showing anything.
	 */
	suspend fun findSavedMangaIndexed(remoteManga: Manga): LocalManga? = runCatchingCancellable {
		localMangaIndex.get(remoteManga.id, withDetails = true)
	}.onFailure {
		it.printStackTraceDebug()
	}.getOrNull()

	suspend fun findSavedManga(
		remoteManga: Manga,
		withDetails: Boolean = true,
		skipIndex: Boolean = false,
		allowFullScan: Boolean = true,
	): LocalManga? = runCatchingCancellable {
		// very fast path
		if (!skipIndex) {
			localMangaIndex.get(remoteManga.id, withDetails)?.let { cached ->
				if (LocalMangaParser(cached.file).hasChapters()) {
					return@runCatchingCancellable cached
				}
				localMangaIndex.delete(remoteManga.id)
			}
		}
		val dirs = storageManager.getReadableDirs()
		// fast path
		LocalMangaParser.find(dirs, remoteManga)?.takeIf { it.hasChapters() }?.let {
			return@runCatchingCancellable it.getManga(withDetails)
		}
		if (!allowFullScan) {
			return@runCatchingCancellable null
		}
		// slow path
		val files = getAllFiles(dirs).toList()
		val dispatcher = Dispatchers.IO.limitedParallelism(MAX_PARALLELISM)
		channelFlow {
			for (file in files) {
				launch(dispatcher) {
					val mangaInput = LocalMangaParser.getOrNull(file)
					runCatchingCancellable {
						val mangaInfo = mangaInput?.getMangaInfo(withChapters = false)
						if (mangaInfo != null && mangaInfo.id == remoteManga.id && mangaInput.hasChapters()) {
							send(mangaInput)
						}
					}.onFailure {
						it.printStackTraceDebug()
					}
				}
			}
		}.firstOrNull()?.getManga(withDetails)
	}.onSuccess { x: LocalManga? ->
		if (x != null) {
			localMangaIndex.put(x)
		}
	}.onFailure {
		it.printStackTraceDebug()
	}.getOrNull()

	override suspend fun getPageUrl(page: MangaPage) = page.url

	override suspend fun getRelated(seed: Manga): List<Manga> = emptyList()

	suspend fun getOutputDir(manga: Manga, fallback: File?): File? {
		val defaultDir = fallback?.takeIfWriteable() ?: storageManager.getDefaultWriteableDir()
		if (defaultDir != null && LocalMangaOutput.get(defaultDir, manga) != null) {
			return defaultDir
		}
		return storageManager.getWriteableDirs()
			.firstOrNull {
				LocalMangaOutput.get(it, manga) != null
			} ?: defaultDir
	}

	suspend fun cleanup(): Boolean {
		if (lock.isNotEmpty()) {
			return false
		}
		val dirs = storageManager.getWriteableDirs()
		runInterruptible(Dispatchers.IO) {
			val filter = TempFileFilter()
			dirs.forEach { dir ->
				dir.withChildren { children ->
					children.forEach { child ->
						if (filter.accept(child)) {
							child.deleteRecursively()
						}
					}
				}
			}
		}
		return true
	}

	fun getRawListAsFlow(): Flow<LocalManga> = channelFlow {
		val files = getAllFiles(storageManager.getReadableDirs())
		val dispatcher = Dispatchers.IO.limitedParallelism(MAX_PARALLELISM)
		for (file in files) {
			launch(dispatcher) {
				runCatchingCancellable {
					LocalMangaParser.getOrNull(file)
						?.takeIf { it.hasChapters() }
						?.getManga(withDetails = false)
				}.onFailure { e ->
					e.printStackTraceDebug()
				}.onSuccess { m ->
					if (m != null) send(m)
				}
			}
		}
	}

	private suspend fun getRawList(): ArrayList<LocalManga> = getRawListAsFlow().toCollection(ArrayList())

	private suspend fun getAllFiles(dirs: List<File>) = dirs
		.asSequence()
		.flatMap { dir ->
			dir.withChildren { children -> children.filterNot { it.isHidden || it.shouldSkip() }.toList() }
		}


	private fun Collection<LocalManga>.unwrap(): List<Manga> = map { it.manga }

	private fun File.shouldSkip(): Boolean = isDirectory && File(this, FILENAME_SKIP).exists()
}
