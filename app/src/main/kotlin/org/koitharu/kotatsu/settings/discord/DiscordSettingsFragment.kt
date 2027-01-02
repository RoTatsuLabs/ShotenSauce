package org.koitharu.kotatsu.settings.discord

import android.os.Bundle
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.compose.InfoBlock
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordAppClient
import org.koitharu.kotatsu.scrobbling.discord.data.DiscordPlaceholders
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.EditTextSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import javax.inject.Inject

@AndroidEntryPoint
class DiscordSettingsFragment : BaseComposeSettingsFragment(R.string.discord) {

	@Inject
	lateinit var discordAppClient: DiscordAppClient

	/** What an install or update of the Discord app would fix. */
	private val storeProblemFlow = MutableStateFlow<Int?>(null)

	@Composable
	override fun Content() {
		val storeProblem by storeProblemFlow.collectAsState()
		val isFailing by discordAppClient.isFailing.collectAsState()
		val isInfoVisible by isHelpVisible.collectAsState()
		DiscordScreen(
			appProblem = storeProblem ?: R.string.discord_app_unavailable.takeIf { isFailing },
			onOpenStore = { router.openExternalBrowser(getString(R.string.url_discord_store)); Unit }
				.takeIf { storeProblem != null },
			isInfoVisible = isInfoVisible,
		)
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		addInfoButton()
	}

	override fun onResume() {
		super.onResume()
		storeProblemFlow.value = when {
			discordAppClient.isAvailable -> null
			discordAppClient.isInstalled -> R.string.discord_app_outdated
			else -> R.string.discord_app_missing
		}
	}
}

@Composable
private fun DiscordScreen(
	@StringRes appProblem: Int?,
	onOpenStore: (() -> Unit)?,
	isInfoVisible: Boolean,
) {
	var rpcEnabled by rememberBooleanPref(AppSettings.KEY_DISCORD_RPC, false)
	var skipNsfw by rememberBooleanPref(AppSettings.KEY_DISCORD_RPC_SKIP_NSFW, false)
	var showTimestamp by rememberBooleanPref(AppSettings.KEY_DISCORD_RPC_SHOW_TIMESTAMP, true)
	var activityName by rememberStringPref(AppSettings.KEY_DISCORD_RPC_ACTIVITY_NAME, "")
	var button1 by rememberBooleanPref(AppSettings.KEY_DISCORD_RPC_BUTTON1_ENABLED, true)
	var button1Label by rememberStringPref(AppSettings.KEY_DISCORD_RPC_BUTTON1_LABEL, "")
	var button1Url by rememberStringPref(AppSettings.KEY_DISCORD_RPC_BUTTON1_URL, "")
	var button2 by rememberBooleanPref(AppSettings.KEY_DISCORD_RPC_BUTTON2_ENABLED, false)
	var button2Label by rememberStringPref(AppSettings.KEY_DISCORD_RPC_BUTTON2_LABEL, "")
	var button2Url by rememberStringPref(AppSettings.KEY_DISCORD_RPC_BUTTON2_URL, "")
	val button1LabelHint = stringResource(R.string.discord_rpc_button)
	val button2LabelHint = stringResource(R.string.read_on_s, "{${DiscordPlaceholders.SOURCE_NAME}}")
	val colors = MaterialTheme.colorScheme
	val dotColor by animateColorAsState(
		targetValue = when {
			!rpcEnabled -> colors.outlineVariant
			appProblem != null -> colors.error
			else -> Color(0xFF34C759)
		},
		animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
		label = "discordStatusDot",
	)
	SettingsScaffold {
		item {
			AnimatedVisibility(
				visible = isInfoVisible,
				// A list item is no Column, so without these it grows out of a corner
				enter = expandVertically() + fadeIn(),
				exit = shrinkVertically() + fadeOut(),
			) {
				PlaceholderInfo()
			}
		}
		item {
			SettingsGroup {
				item {
					SwitchSettingsItem(
						title = stringResource(R.string.discord_rpc),
						subtitle = stringResource(R.string.discord_rpc_summary),
						checked = rpcEnabled,
						onCheckedChange = { rpcEnabled = it },
						icon = R.drawable.ic_discord,
						main = true,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup {
				item { pos ->
					SettingsItem(
						title = stringResource(R.string.discord_connection),
						subtitle = stringResource(
							if (rpcEnabled) appProblem ?: R.string.discord_app_active else R.string.disabled,
						),
						icon = R.drawable.ic_cable,
						shape = pos.shape,
						enabled = rpcEnabled,
						onClick = onOpenStore,
						trailing = {
							Box(
								modifier = Modifier
									.padding(end = 6.dp)
									.size(18.dp)
									.clip(CircleShape)
									.background(dotColor.copy(alpha = if (rpcEnabled) 0.22f else 0f)),
								contentAlignment = Alignment.Center,
							) {
								Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
							}
						},
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.disable_nsfw),
						subtitle = stringResource(R.string.rpc_skip_nsfw_summary),
						checked = skipNsfw,
						onCheckedChange = { skipNsfw = it },
						icon = R.drawable.ic_nsfw,
						shape = pos.shape,
						enabled = rpcEnabled,
					)
				}
			}
		}
		item {
			SettingsGroup(title = stringResource(R.string.discord_section_presence)) {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.discord_show_timestamp),
						subtitle = stringResource(R.string.discord_show_timestamp_summary),
						checked = showTimestamp,
						onCheckedChange = { showTimestamp = it },
						icon = R.drawable.ic_timer,
						shape = pos.shape,
						enabled = rpcEnabled,
					)
				}
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.discord_activity_name),
						value = activityName,
						hint = stringResource(R.string.discord_activity_name_hint),
						onValueChange = { activityName = it.trim() },
						icon = R.drawable.ic_title,
						shape = pos.shape,
						enabled = rpcEnabled,
					)
				}
			}
		}
		item {
			SettingsGroup(title = stringResource(R.string.discord_section_buttons)) {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.discord_button_n, 1),
						subtitle = stringResource(R.string.discord_button_summary),
						checked = button1,
						onCheckedChange = { button1 = it },
						icon = R.drawable.ic_open_external,
						shape = pos.shape,
						enabled = rpcEnabled,
					)
				}
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.discord_button_label, 1),
						value = button1Label,
						hint = button1LabelHint,
						onValueChange = { button1Label = it.trim() },
						icon = R.drawable.ic_label,
						shape = pos.shape,
						enabled = rpcEnabled && button1,
					)
				}
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.discord_button_url, 1),
						value = button1Url,
						hint = "{${DiscordPlaceholders.APP_URL}}",
						onValueChange = { button1Url = it.trim() },
						icon = R.drawable.ic_web,
						shape = pos.shape,
						enabled = rpcEnabled && button1,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.discord_button_n, 2),
						subtitle = stringResource(R.string.discord_button_summary),
						checked = button2,
						onCheckedChange = { button2 = it },
						icon = R.drawable.ic_open_external,
						shape = pos.shape,
						enabled = rpcEnabled,
					)
				}
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.discord_button_label, 2),
						value = button2Label,
						hint = button2LabelHint,
						onValueChange = { button2Label = it.trim() },
						icon = R.drawable.ic_label,
						shape = pos.shape,
						enabled = rpcEnabled && button2,
					)
				}
				item { pos ->
					EditTextSettingsItem(
						title = stringResource(R.string.discord_button_url, 2),
						value = button2Url,
						hint = "{${DiscordPlaceholders.COMIC_URL}}",
						onValueChange = { button2Url = it.trim() },
						icon = R.drawable.ic_web,
						shape = pos.shape,
						enabled = rpcEnabled && button2,
					)
				}
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
	}
}

private val placeholderInfo = listOf(
	DiscordPlaceholders.COMIC_URL to R.string.discord_ph_comic_url,
	DiscordPlaceholders.CHAPTER_URL to R.string.discord_ph_chapter_url,
	DiscordPlaceholders.COMIC_TITLE to R.string.discord_ph_comic_title,
	DiscordPlaceholders.CURRENT_CHAPTER to R.string.discord_ph_current_chapter,
	DiscordPlaceholders.TOTAL_CHAPTERS to R.string.discord_ph_total_chapters,
	DiscordPlaceholders.CHAPTER_TITLE to R.string.discord_ph_chapter_title,
	DiscordPlaceholders.SOURCE_NAME to R.string.discord_ph_source_name,
	DiscordPlaceholders.AUTHOR to R.string.discord_ph_author,
	DiscordPlaceholders.CURRENT_PAGE to R.string.discord_ph_current_page,
	DiscordPlaceholders.TOTAL_PAGES to R.string.discord_ph_total_pages,
	DiscordPlaceholders.PROGRESS to R.string.discord_ph_progress,
	DiscordPlaceholders.APP_URL to R.string.discord_ph_app_url,
)

@Composable
private fun PlaceholderInfo() {
	InfoBlock {
		Text(
			text = stringResource(R.string.discord_placeholders_info),
			style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Spacer(Modifier.height(12.dp))
		placeholderInfo.forEach { (key, description) ->
			Row(modifier = Modifier.padding(vertical = 4.dp)) {
				Text(
					text = "{$key}",
					style = MaterialTheme.typography.bodyMedium,
					fontFamily = FontFamily.Monospace,
					fontWeight = FontWeight.Medium,
					color = MaterialTheme.colorScheme.primary,
					softWrap = false,
					modifier = Modifier.widthIn(min = 156.dp),
				)
				Text(
					text = stringResource(description),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurface,
					modifier = Modifier.weight(1f),
				)
			}
		}
	}
}
