package org.koitharu.kotatsu.settings

import javax.inject.Inject
import org.koitharu.kotatsu.settings.protect.showProtectMethodDialog
import org.koitharu.kotatsu.parsers.util.names
import org.koitharu.kotatsu.core.prefs.ScreenshotsPolicy
import org.koitharu.kotatsu.core.prefs.AppProtectionTimeout
import androidx.core.content.ContextCompat
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.ListSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref

/** Everything that guards what others can see: the app lock, screenshots, recents, notifications and history. */
@AndroidEntryPoint
class PrivacySettingsFragment : BaseComposeSettingsFragment(R.string.privacy_security) {

	@Inject
	lateinit var settings: AppSettings

	private var pendingProtectState: Boolean? = null

	@Composable
	override fun Content() {
		PrivacyScreen(onProtectToggle = ::onProtectToggle)
	}

	override fun onDestroyView() {
		pendingProtectState = null
		super.onDestroyView()
	}

	private fun isAuthenticationSupported(): Boolean {
		val manager = context?.let { BiometricManager.from(it) } ?: return false
		return manager.canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BIOMETRIC_SUCCESS
	}

	/**
	 * Entry point for the "Require unlock" switch. Turning it off clears any PIN and disables the
	 * lock; turning it on opens the M3E method chooser (device auth vs. custom PIN).
	 */
	private fun onProtectToggle(enable: Boolean) {
		if (!enable) {
			settings.isAppProtectionEnabled = false
			settings.clearAppPassword()
			return
		}
		showProtectMethodDialog(
			activity = requireActivity(),
			deviceAuthSupported = isAuthenticationSupported(),
			onSelectDevice = { startProtectionAuthentication(true) },
			onPinConfirmed = { pin ->
				settings.setAppPassword(pin)
				settings.isAppProtectionEnabled = true
			},
		)
	}

	private fun startProtectionAuthentication(requestedState: Boolean): Boolean {
		if (!isAuthenticationSupported() || !isAdded) return false
		val executor = context?.let { ContextCompat.getMainExecutor(it) } ?: return false
		pendingProtectState = requestedState
		val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
			override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
				val state = pendingProtectState ?: return
				// Device/biometric mode — make sure no stale PIN keeps this in PIN mode.
				settings.clearAppPassword()
				settings.isAppProtectionEnabled = state
				pendingProtectState = null
			}

			override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
				// keep current state on failure — read-back triggers Compose re-render via
				// the SharedPreferences listener.
				pendingProtectState = null
			}
		})
		val promptInfo = BiometricPrompt.PromptInfo.Builder()
			.setTitle(getString(R.string.app_name))
			.setSubtitle(getString(R.string.require_unlock))
			.setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
			.setConfirmationRequired(false)
			.build()
		prompt.authenticate(promptInfo)
		return true
	}
}

@Composable
private fun PrivacyScreen(onProtectToggle: (Boolean) -> Unit) {
	val ctx = LocalContext.current

	val clearHistoryValues = remember { listOf("0", "7", "30", "90", "180") }
	val clearHistoryEntries = remember {
		listOf(ctx.getString(R.string.history_auto_clear_off)) +
			clearHistoryValues.drop(1).map { ctx.getString(R.string.history_auto_clear_days, it.toInt()) }
	}

	var hideRecents by rememberBooleanPref(AppSettings.KEY_HIDE_RECENTS_PREVIEW, false)
	var clearHistoryDays by rememberStringPref(AppSettings.KEY_HISTORY_AUTO_CLEAR_DAYS, "0")
	var hideNotificationTitles by rememberBooleanPref(AppSettings.KEY_HIDE_NOTIFICATION_TITLES, false)

	var protectApp by rememberBooleanPref(AppSettings.KEY_PROTECT_APP, false)
	var protectAppTimeout by rememberStringPref(
		AppSettings.KEY_PROTECT_APP_TIMEOUT,
		AppProtectionTimeout.INSTANT.name,
	)
	var screenshotsPolicy by rememberStringPref(
		AppSettings.KEY_SCREENSHOTS_POLICY,
		ScreenshotsPolicy.BLOCK_INCOGNITO.name,
	)

	SettingsScaffold {
		item {
			// PIN works without a device screen lock, so the option is always available; the method
			// chooser greys out the device-auth choice when biometric/credential auth is unsupported.
			val protectAppSummary = stringResource(R.string.require_unlock_summary)
			val protectTimeoutEntries = remember {
				AppProtectionTimeout.entries.map { ctx.getString(it.titleResId) }
			}
			val protectTimeoutValues = remember { AppProtectionTimeout.entries.names().toList() }
			val screenshotsPolicyEntries = remember {
				ctx.resources.getStringArray(R.array.screenshots_policy).toList()
			}
			val screenshotsPolicyValues = remember { ScreenshotsPolicy.entries.names().toList() }
			SettingsGroup(title = stringResource(R.string.privacy)) {
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.require_unlock),
						subtitle = protectAppSummary,
						checked = protectApp,
						onCheckedChange = { requested ->
							// The actual pref write happens in the fragment's callback after the
							// user picks a lock method (or confirms a PIN).
							onProtectToggle(requested)
						},
						icon = R.drawable.ic_lock,

						shape = pos.shape,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.require_unlock_after),
						entries = protectTimeoutEntries,
						entryValues = protectTimeoutValues,
						selectedValue = protectAppTimeout,
						onValueChange = { protectAppTimeout = it },
						icon = R.drawable.ic_timer,

						shape = pos.shape,
						enabled = protectApp,
					)
				}
				item { pos ->
					ListSettingsItem(
						title = stringResource(R.string.screenshots_policy),
						entries = screenshotsPolicyEntries,
						entryValues = screenshotsPolicyValues,
						selectedValue = screenshotsPolicy,
						onValueChange = { screenshotsPolicy = it },
						icon = R.drawable.ic_eye,
						
						shape = pos.shape,
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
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
