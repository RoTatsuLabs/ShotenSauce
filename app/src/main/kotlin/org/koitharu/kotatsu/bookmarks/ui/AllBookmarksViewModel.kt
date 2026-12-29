package org.koitharu.kotatsu.bookmarks.ui

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.bookmarks.domain.BookmarksRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeGridScale
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.list.ui.model.toErrorState
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.reader.ui.PageSaveHelper
import javax.inject.Inject

/** A title on the Bookmarks page, with the [ids] of all its bookmarks. */
data class BookmarkSection(
	val manga: Manga,
	val ids: List<Long>,
) : ListModel {

	override fun areItemsTheSame(other: ListModel) = other is BookmarkSection && other.manga.id == manga.id
}

@HiltViewModel
class AllBookmarksViewModel @Inject constructor(
	private val repository: BookmarksRepository,
	settings: AppSettings,
) : BaseViewModel() {

	val onActionDone = MutableEventFlow<ReversibleAction>()

	/** Colour the list is narrowed to, or null to show every bookmark. */
	val colorFilter = MutableStateFlow<Int?>(null)

	val gridScale = settings.observeGridScale(viewModelScope + Dispatchers.Default)

	val content: StateFlow<List<ListModel>> = combine(repository.observeBookmarks(), colorFilter) { all, color ->
		val list = if (color == null) {
			all
		} else {
			all.mapValues { (_, bookmarks) -> bookmarks.filter { it.color == color } }
				.filterValues { it.isNotEmpty() }
		}
		when {
			list.isNotEmpty() -> mapList(list)
			all.isNotEmpty() -> listOf(
				EmptyState(
					icon = R.drawable.ic_empty_favourites,
					textPrimary = R.string.no_bookmarks_with_color,
					textSecondary = 0,
					actionStringRes = 0,
				),
			)

			else -> listOf(
				EmptyState(
					icon = R.drawable.ic_empty_favourites,
					textPrimary = R.string.no_bookmarks_yet,
					textSecondary = R.string.no_bookmarks_summary,
					actionStringRes = 0,
				),
			)
		}
	}
		.catch { e -> emit(listOf(e.toErrorState(canRetry = false))) }
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, listOf(LoadingState))

	fun setColorFilter(color: Int?) {
		colorFilter.value = color
	}

	fun setColor(ids: Set<Long>, color: Int?) {
		launchJob(Dispatchers.Default) {
			repository.setColor(ids, color)
		}
	}

	fun removeBookmarks(ids: Set<Long>) {
		launchJob(Dispatchers.Default) {
			val handle = repository.removeBookmarks(ids)
			onActionDone.call(ReversibleAction(R.string.bookmarks_removed, handle))
		}
	}

	fun savePages(pageSaveHelper: PageSaveHelper, ids: Set<Long>) {
		launchLoadingJob(Dispatchers.Default) {
			onActionDone.call(pageSaveHelper.saveBookmarks(content.value, ids) { it.manga })
		}
	}

	private fun mapList(data: Map<Manga, List<Bookmark>>): List<ListModel> {
		val result = ArrayList<ListModel>(data.values.sumOf { it.size + 1 })
		for ((manga, bookmarks) in data) {
			result.add(BookmarkSection(manga, bookmarks.map { it.pageId }))
			result.addAll(bookmarks)
		}
		return result
	}
}
