package org.koitharu.kotatsu.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.DropSauceTheme
import org.koitharu.kotatsu.settings.compose.ListSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref

/** Privacy options that only ShotenSauce has. The ones inherited from upstream stay where they were. */
@AndroidEntryPoint
class PrivacySettingsFragment : BaseComposeSettingsFragment(R.string.privacy_security) {

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			DropSauceTheme {
				PrivacyScreen()
			}
		}
	}
}

@Composable
private fun PrivacyScreen() {
	val ctx = LocalContext.current

	val clearHistoryValues = remember { listOf("0", "7", "30", "90", "180") }
	val clearHistoryEntries = remember {
		listOf(ctx.getString(R.string.history_auto_clear_off)) +
			clearHistoryValues.drop(1).map { ctx.getString(R.string.history_auto_clear_days, it.toInt()) }
	}

	var hideRecents by rememberBooleanPref(AppSettings.KEY_HIDE_RECENTS_PREVIEW, false)
	var clearHistoryDays by rememberStringPref(AppSettings.KEY_HISTORY_AUTO_CLEAR_DAYS, "0")
	var hideNotificationTitles by rememberBooleanPref(AppSettings.KEY_HIDE_NOTIFICATION_TITLES, false)

	SettingsScaffold {
		item {
			SettingsGroup(title = stringResource(R.string.privacy_on_screen)) {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.hide_recents_preview),
						subtitle = stringResource(R.string.hide_recents_preview_summary),
						checked = hideRecents,
						onCheckedChange = { hideRecents = it },
						icon = R.drawable.ic_eye_off,
						shape = pos.shape,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.hide_notification_titles),
						subtitle = stringResource(R.string.hide_notification_titles_summary),
						checked = hideNotificationTitles,
						onCheckedChange = { hideNotificationTitles = it },
						icon = R.drawable.ic_eye_off,
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = stringResource(R.string.history)) {
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.history_auto_clear),
						entries = clearHistoryEntries,
						entryValues = clearHistoryValues,
						selectedValue = clearHistoryDays,
						onValueChange = { clearHistoryDays = it },
						icon = R.drawable.ic_history,
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
	}
}
