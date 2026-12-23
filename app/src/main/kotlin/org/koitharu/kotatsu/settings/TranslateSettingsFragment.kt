package org.koitharu.kotatsu.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.koitharu.kotatsu.core.ui.compose.InfoBlock
import androidx.compose.ui.res.stringResource

/** Manga translation: provider, languages, reading behaviour, models and the saved pages. */
@AndroidEntryPoint
class TranslateSettingsFragment : BaseComposeSettingsFragment(R.string.translate_section) {

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				val info by isHelpVisible.collectAsState()
				SettingsScaffold {
					item {
						AnimatedVisibility(visible = info) {
							InfoBlock(text = stringResource(R.string.translate_info))
						}
					}
					item { TranslateSettingsGroup() }
				}
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		addInfoButton()
	}
}
