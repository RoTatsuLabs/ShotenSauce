package org.koitharu.kotatsu.settings

import androidx.compose.runtime.Composable
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import android.os.Bundle
import android.view.View
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.koitharu.kotatsu.core.ui.compose.InfoBlock
import androidx.compose.ui.res.stringResource

/** Manga translation: provider, languages, reading behaviour, models and the saved pages. */
@AndroidEntryPoint
class TranslateSettingsFragment : BaseComposeSettingsFragment(R.string.translate_section) {

	@Composable
	override fun Content() {
		val info by isHelpVisible.collectAsState()
		SettingsScaffold {
			item {
				AnimatedVisibility(
					visible = info,
					// A list item is no Column, so without these it grows out of a corner
					enter = expandVertically() + fadeIn(),
					exit = shrinkVertically() + fadeOut(),
				) {
					InfoBlock(text = stringResource(R.string.translate_info))
				}
			}
			item { TranslateSettingsGroup() }
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		addInfoButton()
	}
}
