package org.koitharu.kotatsu.search.ui.multi

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowInsetsCompat
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ShareHelper
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.databinding.ActivitySearchBinding
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.scrobbling.importer.TrackerImporter
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import javax.inject.Inject

@AndroidEntryPoint
class SearchActivity : BaseActivity<ActivitySearchBinding>() {

	@Inject
	lateinit var coil: ImageLoader

	@Inject
	lateinit var importer: TrackerImporter

	private val viewModel by viewModels<SearchViewModel>()

	/** Set when the search was opened from the tracker import: a tap picks the title for that item. */
	private val importPickKey: String? by lazy { intent.getStringExtra(AppRouter.KEY_PICK_IMPORT) }

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContentView(ActivitySearchBinding.inflate(layoutInflater))

		viewBinding.composeView.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)

		val actions = object : SearchResultsActions {
			override fun onBackClick() {
				dispatchNavigateUp()
			}

			override fun onSearchKindChanged(kind: SearchKind) {
				viewModel.setSearchKind(kind)
			}

			override fun onNovelScopeChanged(isNovel: Boolean) {
				viewModel.setNovelScope(isNovel)
			}

			override fun onPinnedOnlyChanged(enabled: Boolean) {
				viewModel.setPinnedOnly(enabled)
			}

			override fun onLocalOnlyChanged(enabled: Boolean) {
				viewModel.setLocalOnly(enabled)
			}

			override fun onClearFilters() {
				viewModel.clearFilters()
			}

			override fun onRetry() {
				viewModel.retryActiveScope()
			}

			override fun onSourceMoreClick(section: SearchResultsListModel) {
				if (section.listFilter == null) {
					router.openSearch(section.source, viewModel.query, importPickKey)
				} else {
					router.openList(section.source, section.listFilter, section.sortOrder, importPickKey)
				}
			}

			override fun onMangaClick(item: MangaListModel) {
				val manga = item.toMangaWithOverride()
				if (!pickForImport(manga)) router.openDetails(manga)
			}

			// While picking for the import a long press looks at the title instead of selecting it
			override fun onMangaLongClick(item: MangaListModel): Boolean {
				if (importPickKey == null) return false
				router.openDetails(item.toMangaWithOverride())
				return true
			}

			override fun onReadClick(manga: Manga) {
				if (!pickForImport(manga)) router.openReader(manga)
			}

			override fun onShareSelected(ids: Set<Long>) {
				val items = viewModel.getItems(ids)
				if (items.isNotEmpty()) {
					ShareHelper(this@SearchActivity).shareMangaLinks(items)
				}
			}

			override fun onFavouriteSelected(ids: Set<Long>) {
				val items = viewModel.getItems(ids)
				if (items.isNotEmpty()) {
					router.showFavoriteDialog(items)
				}
			}

			override fun onSaveSelected(ids: Set<Long>) {
				val items = viewModel.getItems(ids)
				if (items.isNotEmpty()) {
					router.showDownloadDialog(items, viewBinding.composeView)
				}
			}
		}

		viewBinding.composeView.setContent {
			val kind by viewModel.kind.collectAsState()
			val isNovelScope by viewModel.novelScope.collectAsState()
			val pinnedOnly by viewModel.pinnedOnly.collectAsState()
			val localOnly by viewModel.localOnly.collectAsState()
			val gridScale by viewModel.gridScale.collectAsState()
			val isTitleTapToReadEnabled by viewModel.isTitleTapToReadEnabled.collectAsState()
			val mangaState by viewModel.mangaState.collectAsState()
			val novelState by viewModel.novelState.collectAsState()
			val rememberedActions = remember { actions }

			DropSauceTheme {
				SearchResultsScreen(
					query = viewModel.query,
					kind = kind,
					isNovelScope = isNovelScope,
					pinnedOnly = pinnedOnly,
					localOnly = localOnly,
					gridScale = gridScale,
					isTitleTapToReadEnabled = isTitleTapToReadEnabled,
					mangaState = mangaState,
					novelState = novelState,
					imageLoader = coil,
					actions = rememberedActions,
				)
			}
		}

		viewModel.onError.observeEvent(this, SnackbarErrorObserver(viewBinding.composeView, null))
		if (importPickKey != null && savedInstanceState == null) {
			importPickKey?.let(importer::forgetPick)
			Toast.makeText(this, R.string.tracker_import_pick_hint, Toast.LENGTH_LONG).show()
		}
	}

	/** @return `true` when this search is picking a title for the tracker import, so the tap is taken. */
	private fun pickForImport(manga: Manga): Boolean {
		val key = importPickKey ?: return false
		importer.pickInBackground(key, manga) { if (!isFinishing) finish() }
		return true
	}

	override fun onResume() {
		super.onResume()
		// Picked from a single source's list, opened on top of this search
		if (importPickKey != null && importer.lastPickedKey == importPickKey) finish()
	}

	// Let Compose consume systemBars & displayCutout insets directly.
	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat = insets
}
