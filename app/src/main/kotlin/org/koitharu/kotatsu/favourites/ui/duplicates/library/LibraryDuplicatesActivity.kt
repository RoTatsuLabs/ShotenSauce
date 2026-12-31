package org.koitharu.kotatsu.favourites.ui.duplicates.library

import org.koitharu.kotatsu.core.ui.compose.CollapsingComposeActivity
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import coil3.ImageLoader
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.observeEvent
import javax.inject.Inject

/** Every title that sits in the favourites more than once, with a one-tap way to keep a single copy. */
@AndroidEntryPoint
class LibraryDuplicatesActivity : CollapsingComposeActivity() {

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel: LibraryDuplicatesViewModel by viewModels()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setTitle(R.string.library_duplicates)
		setPageContent { bottomInset ->
			val groups by viewModel.groups.collectAsState()
			LibraryDuplicatesScreen(
				groups = groups,
				imageLoader = coil,
				bottomInset = bottomInset,
				onOpen = { router.openDetails(it) },
				onKeep = viewModel::keep,
			)
		}
		viewModel.onActionDone.observeEvent(this, ReversibleActionObserver(composeView))
	}
}
