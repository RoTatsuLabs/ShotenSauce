package org.koitharu.kotatsu.settings.tracking

import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.MenuProvider
import androidx.core.view.updatePadding
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.runtime.collectAsState
import coil3.ImageLoader
import coil3.request.ImageRequest
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.google.android.material.appbar.AppBarLayout
import org.koitharu.kotatsu.alternatives.domain.AlternativesUseCase
import org.koitharu.kotatsu.core.ui.compose.InfoBlock
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.explore.ui.PagerSwitcherPill
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.scrobbling.bulk.COVER_HEIGHT
import org.koitharu.kotatsu.scrobbling.bulk.EntrySide
import org.koitharu.kotatsu.scrobbling.bulk.SetupRow
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import org.koitharu.kotatsu.scrobbling.importer.ImportType
import org.koitharu.kotatsu.scrobbling.importer.ImportItem
import org.koitharu.kotatsu.scrobbling.importer.ImportPhase
import org.koitharu.kotatsu.scrobbling.importer.ImportSession
import org.koitharu.kotatsu.scrobbling.importer.ImportState
import org.koitharu.kotatsu.scrobbling.importer.TrackerImporter
import org.koitharu.kotatsu.settings.compose.ChoiceDialog
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import org.koitharu.kotatsu.settings.compose.rememberStringSetPref
import org.koitharu.kotatsu.settings.sources.migration.SourceDivider
import org.koitharu.kotatsu.settings.sources.migration.SourceSectionHeader
import javax.inject.Inject

/**
 * Settings > Services > Import from trackers. Laid out like Link your library: pick trackers, statuses and where
 * to put them, scan, tick what looks right, add. Scanning again looks at everything that is not in favourites yet.
 */
@AndroidEntryPoint
class TrackerImportSettingsFragment : BaseComposeSettingsFragment(R.string.tracker_import) {

	@Inject
	lateinit var importer: TrackerImporter

	@Inject
	lateinit var favourites: FavouritesRepository

	@Inject
	lateinit var imageLoader: ImageLoader

	@Inject
	lateinit var alternativesUseCase: AlternativesUseCase

	private val isInfoVisible = MutableStateFlow(false)

	@Composable
	override fun Content() {
		ImportScreen(
			importer = importer,
			favourites = favourites,
			imageLoader = imageLoader,
			isInfoVisible = isInfoVisible,
			onSearch = { AppRouter.from(requireView())?.openSearchToPick(it.title, it.key) },
			onSearchManually = { item, query ->
				alternativesUseCase.search(query, isNovel = item.type == ImportType.NOVEL.name)
			},
			onPreview = { AppRouter.from(requireView())?.openDetails(it) },
		)
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		// Same as Link your library: keep the bottom button on screen while the appbar is expanded
		val appBar = (requireActivity() as AppBarOwner).appBar
		val offsetListener = AppBarLayout.OnOffsetChangedListener { bar, verticalOffset ->
			view.updatePadding(bottom = bar.totalScrollRange + verticalOffset)
			if (view.isInLayout) view.post { view.requestLayout() }
		}
		appBar.addOnOffsetChangedListener(offsetListener)
		viewLifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onDestroy(owner: LifecycleOwner) = appBar.removeOnOffsetChangedListener(offsetListener)
		})
		addMenuProvider(object : MenuProvider {
			override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
				menu.add(Menu.NONE, MENU_INFO, Menu.NONE, R.string.bulk_track_information).apply {
					setIcon(R.drawable.ic_info)
					setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
				}
			}

			override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
				if (menuItem.itemId != MENU_INFO) return false
				isInfoVisible.value = !isInfoVisible.value
				return true
			}
		})
	}

	private companion object {
		const val MENU_INFO = 0x494D50
	}
}

private fun statusTitle(status: ScrobblingStatus) = when (status) {
	ScrobblingStatus.PLANNED -> R.string.status_planned
	ScrobblingStatus.READING -> R.string.status_reading
	ScrobblingStatus.RE_READING -> R.string.status_re_reading
	ScrobblingStatus.COMPLETED -> R.string.status_completed
	ScrobblingStatus.ON_HOLD -> R.string.status_on_hold
	ScrobblingStatus.DROPPED -> R.string.status_dropped
}

@Composable
private fun ImportScreen(
	importer: TrackerImporter,
	favourites: FavouritesRepository,
	imageLoader: ImageLoader,
	isInfoVisible: MutableStateFlow<Boolean>,
	onSearch: (ImportItem) -> Unit,
	onSearchManually: (ImportItem, String) -> Flow<Manga>,
	onPreview: (Manga) -> Unit,
) {
	val session by importer.session.collectAsState()
	val info by isInfoVisible.collectAsState()
	val allStatuses = remember { ScrobblingStatus.entries }
	val trackers = remember { importer.trackers() }
	var pickedTrackers by rememberSaveable { mutableStateOf<List<Int>?>(null) }
	val selectedTrackers = pickedTrackers?.toSet() ?: trackers.mapTo(HashSet()) { it.id }
	var statuses by rememberStringSetPref(AppSettings.KEY_TRACKER_IMPORT_STATUSES, allStatuses.mapTo(HashSet()) { it.name })
	var mode by rememberStringPref(AppSettings.KEY_TRACKER_IMPORT_MODE, AppSettings.TRACKER_IMPORT_PER_STATUS)
	var category by rememberStringPref(AppSettings.KEY_TRACKER_IMPORT_CATEGORY, "0")
	val categories by produceState<List<FavouriteCategory>>(emptyList()) {
		favourites.observeCategories().collect { value = it }
	}
	LaunchedEffect(Unit) { importer.store.load() }
	val isSetup = session.phase == ImportPhase.IDLE
	val canScan = selectedTrackers.isNotEmpty() && statuses.isNotEmpty()
	Column(modifier = Modifier.fillMaxSize()) {
		AnimatedVisibility(visible = info) {
			InfoBlock(text = stringResource(R.string.tracker_import_info))
		}
		Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
			if (isSetup) {
				SetupPage(
					trackers = trackers,
					selectedTrackers = selectedTrackers,
					onToggleTracker = { id ->
						pickedTrackers = (if (id in selectedTrackers) selectedTrackers - id else selectedTrackers + id).toList()
					},
					allStatuses = allStatuses,
					statuses = statuses,
					onToggleStatus = { name ->
						val next = if (name in statuses) statuses - name else statuses + name
						statuses = next.toSet()
					},
					mode = mode,
					onMode = { mode = it },
					categories = categories,
					category = category,
					onCategory = { category = it },
				)
			} else {
				ResultsPage(session, imageLoader, importer, onSearch, onSearchManually, onPreview)
			}
		}
		BottomBar(
			session = session,
			enabled = !isSetup || canScan,
			onClick = {
				when {
					isSetup -> importer.scan(selectedTrackers, statuses)
					session.isBusy -> importer.cancel()
					session.checkedCount > 0 && session.phase == ImportPhase.READY -> importer.add()
					else -> importer.reset()
				}
			},
		)
	}
}

@Composable
private fun SetupPage(
	trackers: List<ScrobblerService>,
	selectedTrackers: Set<Int>,
	onToggleTracker: (Int) -> Unit,
	allStatuses: List<ScrobblingStatus>,
	statuses: Set<String>,
	onToggleStatus: (String) -> Unit,
	mode: String,
	onMode: (String) -> Unit,
	categories: List<FavouriteCategory>,
	category: String,
	onCategory: (String) -> Unit,
) {
	val context = LocalContext.current
	val modes = listOf(
		AppSettings.TRACKER_IMPORT_PER_STATUS to R.string.tracker_import_mode_status,
		AppSettings.TRACKER_IMPORT_EXISTING to R.string.tracker_import_mode_existing,
		AppSettings.TRACKER_IMPORT_PER_TYPE to R.string.tracker_import_mode_type,
	)
	LazyColumn(
		modifier = Modifier.fillMaxSize().nestedScroll(rememberNestedScrollInteropConnection()),
	) {
		item { SourceSectionHeader(title = stringResource(R.string.tracking)) }
		if (trackers.isEmpty()) {
			item {
				Text(
					text = stringResource(R.string.bulk_track_no_trackers),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
				)
			}
		}
		items(trackers, key = { "t${it.id}" }) { service ->
			SetupRow(
				title = stringResource(service.titleResId),
				subtitle = stringResource(R.string.tracker_import_signed_in),
				icon = service,
				onClick = { onToggleTracker(service.id) },
			) {
				Checkbox(checked = service.id in selectedTrackers, onCheckedChange = null)
			}
			SourceDivider()
		}
		item { SourceSectionHeader(title = stringResource(R.string.tracker_import_statuses), topPadding = 16.dp) }
		items(allStatuses, key = { "s${it.name}" }) { status ->
			SetupRow(
				title = context.getString(statusTitle(status)),
				subtitle = "",
				onClick = { onToggleStatus(status.name) },
			) {
				Checkbox(checked = status.name in statuses, onCheckedChange = null)
			}
			SourceDivider()
		}
		item { SourceSectionHeader(title = stringResource(R.string.tracker_import_put_in), topPadding = 16.dp) }
		items(modes, key = { "m${it.first}" }) { (value, label) ->
			SetupRow(
				title = context.getString(label),
				subtitle = "",
				onClick = { onMode(value) },
			) {
				RadioButton(selected = mode == value, onClick = null)
			}
			SourceDivider()
		}
		if (mode == AppSettings.TRACKER_IMPORT_EXISTING) {
			item { SourceSectionHeader(title = stringResource(R.string.tracker_import_category), topPadding = 16.dp) }
			items(categories, key = { "c${it.id}" }) { cat ->
				SetupRow(
					title = cat.title,
					subtitle = "",
					onClick = { onCategory(cat.id.toString()) },
				) {
					RadioButton(selected = category == cat.id.toString(), onClick = null)
				}
				SourceDivider()
			}
		}
		if (mode == AppSettings.TRACKER_IMPORT_PER_STATUS) {
			item { SourceSectionHeader(title = stringResource(R.string.tracker_import_state_header), topPadding = 16.dp) }
			items(ImportState.entries, key = { "st${it.name}" }) { state ->
				TargetCategoryRow(
					titleResId = state.titleResId,
					prefKey = AppSettings.KEY_TRACKER_IMPORT_STATE_CATEGORY + state.name,
					categories = categories,
				)
				SourceDivider()
			}
		}
		if (mode == AppSettings.TRACKER_IMPORT_PER_TYPE) {
			item { SourceSectionHeader(title = stringResource(R.string.tracker_import_type_header), topPadding = 16.dp) }
			items(ImportType.entries, key = { "ty${it.name}" }) { type ->
				TargetCategoryRow(
					titleResId = type.titleResId,
					prefKey = AppSettings.KEY_TRACKER_IMPORT_TYPE_CATEGORY + type.name,
					categories = categories,
				)
				SourceDivider()
			}
		}
		item { Spacer(Modifier.height(12.dp)) }
	}
}

@Composable
private fun ResultsPage(
	session: ImportSession,
	imageLoader: ImageLoader,
	importer: TrackerImporter,
	onSearch: (ImportItem) -> Unit,
	onSearchManually: (ImportItem, String) -> Flow<Manga>,
	onPreview: (Manga) -> Unit,
) {
	val context = LocalContext.current
	val matched = session.items.filter { it.checked && it.chosen != null }
	val needsYou = session.items.filterNot { it.checked && it.chosen != null }
	val pagerState = rememberPagerState { 2 }
	var selected by remember { mutableStateOf<ImportItem?>(null) }
	val scope = rememberCoroutineScope()
	var searching by remember { mutableStateOf<ImportItem?>(null) }
	searching?.let { item ->
		TrackerSearchSheet(
			title = item.title,
			imageLoader = imageLoader,
			onSearch = { query -> onSearchManually(item, query) },
			onPreview = onPreview,
			onChoose = { manga ->
				// Loads the chapters first and says so, also when the title has none
				importer.pickInBackground(item.key, manga) {}
				searching = null
			},
			onDismiss = { searching = null },
		)
	}
	selected?.let { item ->
		val entries = item.candidates.map { "${it.title} · ${it.source}" } +
			context.getString(R.string.tracker_import_search_manual) +
			context.getString(R.string.tracker_import_search) +
			context.getString(R.string.tracker_import_skip)
		ChoiceDialog(
			title = item.title,
			entries = entries,
			selectedIndex = item.chosen ?: -1,
			onSelect = { index ->
				when {
					index < item.candidates.size -> importer.pick(item.key, index)
					index == item.candidates.size -> searching = item
					index == item.candidates.size + 1 -> onSearch(item)
					else -> scope.launch { importer.skip(item.key) }
				}
			},
			onDismiss = { selected = null },
		)
	}
	Column(modifier = Modifier.fillMaxSize()) {
		Column {
			Column(modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 12.dp)) {
				Text(
					text = stringResource(R.string.tracker_import),
					style = MaterialTheme.typography.titleMedium,
					color = MaterialTheme.colorScheme.onSurface,
				)
				Text(
					text = when (session.phase) {
						ImportPhase.SCANNING -> stringResource(R.string.bulk_track_scanning_progress, session.done, session.total)
						ImportPhase.ADDING -> stringResource(R.string.tracker_import_adding_progress, session.done, session.total)
						ImportPhase.DONE -> pluralStringResource(R.plurals.tracker_import_added, session.added, session.added)
						else -> stringResource(R.string.bulk_track_ready)
					},
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				if (session.isBusy) {
					Spacer(Modifier.height(10.dp))
					LinearProgressIndicator(
						progress = { if (session.total == 0) 0f else session.done.toFloat() / session.total },
						modifier = Modifier.fillMaxWidth(),
					)
				}
			}
			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
		}
		Box(
			modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
			contentAlignment = Alignment.Center,
		) {
			PagerSwitcherPill(
				titles = listOf(
					stringResource(R.string.bulk_track_tab_needs_you),
					stringResource(R.string.bulk_track_tab_matched),
				),
				counts = listOf(needsYou.size, matched.size),
				pagerState = pagerState,
			)
		}
		HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().weight(1f)) { page ->
			val items = if (page == 0) needsYou else matched
			if (items.isEmpty()) {
				Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
					Text(
						text = stringResource(
							if (page == 0) R.string.bulk_track_nothing_needs_you else R.string.bulk_track_nothing_matched,
						),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
			} else {
				LazyColumn(
					modifier = Modifier.fillMaxSize().nestedScroll(rememberNestedScrollInteropConnection()),
				) {
					items(items, key = { it.key }) { item ->
						ResultRow(
							item = item,
							imageLoader = imageLoader,
							isLocked = session.isBusy,
							onClick = { selected = item },
							onToggle = { importer.toggle(item.key) },
						)
						HorizontalDivider(
							modifier = Modifier.padding(horizontal = 16.dp),
							color = MaterialTheme.colorScheme.outlineVariant,
						)
					}
					item { Spacer(Modifier.height(12.dp)) }
				}
			}
		}
	}
}

@Composable
private fun ResultRow(
	item: ImportItem,
	imageLoader: ImageLoader,
	isLocked: Boolean,
	onClick: () -> Unit,
	onToggle: () -> Unit,
) {
	val context = LocalContext.current
	val choice = item.chosen?.let { item.candidates.getOrNull(it) }
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(enabled = !isLocked, onClick = onClick)
			.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
	) {
		EntrySide(
			cover = item.cover,
			title = item.title,
			imageLoader = imageLoader,
			modifier = Modifier.weight(1f),
		)
		Icon(
			painter = painterResource(if (choice == null) R.drawable.ic_link_off else R.drawable.ic_link),
			contentDescription = null,
			tint = if (item.checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
			modifier = Modifier
				.padding(top = (COVER_HEIGHT - 18.dp) / 2, start = 4.dp, end = 4.dp)
				.size(18.dp),
		)
		EntrySide(
			cover = remember(choice) {
				choice?.let {
					ImageRequest.Builder(context)
						.data(it.cover)
						.mangaSourceExtra(MangaSource(it.source))
						.build()
				}
			},
			title = choice?.title,
			imageLoader = imageLoader,
			isTracker = true,
			status = when {
				choice != null -> choice.source
				else -> stringResource(R.string.tracker_import_not_found)
			},
			statusColor = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.weight(1f),
		)
		Box(
			modifier = Modifier.align(Alignment.CenterVertically).size(48.dp),
			contentAlignment = Alignment.Center,
		) {
			if (choice != null) {
				Checkbox(checked = item.checked, onCheckedChange = { onToggle() }, enabled = !isLocked)
			}
		}
	}
}

@Composable
private fun BottomBar(session: ImportSession, enabled: Boolean, onClick: () -> Unit) {
	val isStop = session.isBusy
	val label = when {
		session.phase == ImportPhase.IDLE -> stringResource(R.string.tracker_import_scan)
		isStop -> stringResource(android.R.string.cancel)
		session.phase == ImportPhase.READY && session.checkedCount > 0 ->
			pluralStringResource(R.plurals.tracker_import_add, session.checkedCount, session.checkedCount)

		else -> stringResource(R.string.tracker_import_scan_again)
	}
	Surface(
		tonalElevation = 3.dp,
		shadowElevation = 6.dp,
		color = MaterialTheme.colorScheme.surfaceContainer,
	) {
		Column(modifier = Modifier.navigationBarsPadding()) {
			HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
			Button(
				onClick = onClick,
				enabled = enabled,
				colors = if (isStop) {
					ButtonDefaults.buttonColors(
						containerColor = MaterialTheme.colorScheme.error,
						contentColor = MaterialTheme.colorScheme.onError,
					)
				} else {
					ButtonDefaults.buttonColors()
				},
				modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(52.dp),
			) {
				Text(label)
			}
		}
	}
}

/** A type or release status and the category its titles go to: an existing one, or a new one named after it. */
@Composable
private fun TargetCategoryRow(titleResId: Int, prefKey: String, categories: List<FavouriteCategory>) {
	val context = LocalContext.current
	var chosen by rememberStringPref(prefKey, "0")
	var picking by rememberSaveable { mutableStateOf(false) }
	val name = stringResource(titleResId)
	val selected = categories.firstOrNull { it.id.toString() == chosen }
	SetupRow(
		title = name,
		subtitle = selected?.title ?: stringResource(R.string.tracker_import_type_new, name),
		onClick = { picking = true },
	) {}
	if (picking) {
		val entries = listOf(context.getString(R.string.tracker_import_type_new, name)) + categories.map { it.title }
		ChoiceDialog(
			title = name,
			entries = entries,
			selectedIndex = categories.indexOfFirst { it.id.toString() == chosen }.let { if (it < 0) 0 else it + 1 },
			onSelect = { index -> chosen = if (index == 0) "0" else categories[index - 1].id.toString() },
			onDismiss = { picking = false },
		)
	}
}
