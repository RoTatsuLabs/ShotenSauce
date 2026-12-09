package org.koitharu.kotatsu.main.ui.protect

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.annotation.MainThread
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ScreenshotsPolicy
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.DefaultActivityLifecycleCallbacks
import javax.inject.Inject

class ScreenshotPolicyHelper @Inject constructor(
	private val settings: AppSettings,
	private val protectHelper: AppProtectHelper,
) : DefaultActivityLifecycleCallbacks {

	// What the policy alone wants per window, and the windows made secure only for the recents list
	private val secureByPolicy = java.util.WeakHashMap<Activity, Boolean>()
	private val secureForRecents = java.util.WeakHashMap<Activity, Boolean>()

	override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
		(activity as? ContentContainer)?.setupScreenshotPolicy(activity)
	}

	// Android 13+ can switch the recents thumbnail off by itself, which works where a window flag
	// added at pause time comes too late. It is set on resume as well, so it is in place long before.
	override fun onActivityResumed(activity: Activity) {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			activity.setRecentsScreenshotEnabled(!settings.isRecentsPreviewHidden)
			return
		}
		if (secureForRecents.remove(activity) == true && secureByPolicy[activity] != true) {
			activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
		}
	}

	// Before Android 13 the window is made secure as it pauses, which is when the thumbnail is taken
	override fun onActivityPaused(activity: Activity) {
		val hidden = settings.isRecentsPreviewHidden
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			activity.setRecentsScreenshotEnabled(!hidden)
			return
		}
		if (!hidden) return
		val flags = activity.window.attributes.flags
		if (flags and WindowManager.LayoutParams.FLAG_SECURE == 0) {
			activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
			secureForRecents[activity] = true
		}
	}

	private fun ContentContainer.setupScreenshotPolicy(activity: Activity) =
		lifecycleScope.launch(Dispatchers.Main.immediate) {
			val screenshotPolicyFlow = settings.observeAsFlow(AppSettings.KEY_SCREENSHOTS_POLICY) { screenshotsPolicy }
				.flatMapLatest { policy ->
					when (policy) {
						ScreenshotsPolicy.ALLOW -> flowOf(false)
						ScreenshotsPolicy.BLOCK_NSFW -> isNsfwContent().distinctUntilChanged()

						ScreenshotsPolicy.BLOCK_ALL -> flowOf(true)
						ScreenshotsPolicy.BLOCK_INCOGNITO -> settings.observeAsFlow(AppSettings.KEY_INCOGNITO_MODE) {
							isIncognitoModeEnabled
						}
					}
				}

			val protectAppFlow = settings.observeAsFlow(AppSettings.KEY_PROTECT_APP) { isAppProtectionEnabled }

			combine(
				screenshotPolicyFlow,
				protectAppFlow,
				protectHelper.isUnlockedFlow,
			) { screenshotSecure, protectEnabled, isUnlocked ->
				screenshotSecure || (protectEnabled && !isUnlocked)
			}.collect { isSecure ->
				secureByPolicy[activity] = isSecure
				if (isSecure) {
					activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
				} else {
					activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
				}
			}
		}

	interface ContentContainer : LifecycleOwner {

		@MainThread
		fun isNsfwContent(): Flow<Boolean>
	}
}
