package org.koitharu.kotatsu.core.prefs

import android.content.Context
import androidx.preference.PreferenceManager
import org.koitharu.kotatsu.R

/**
 * Notifications that would name a comic or novel can show the app's name instead, so the lock screen
 * and the shade give nothing away. Read straight from the preferences: notification builders run in
 * workers and services where injecting the settings would be the only reason to touch them.
 */
object NotificationPrivacy {

	fun isHidden(context: Context): Boolean = PreferenceManager.getDefaultSharedPreferences(context)
		.getBoolean(AppSettings.KEY_HIDE_NOTIFICATION_TITLES, false)

	/** [title] as given, or the app's name when titles are hidden. */
	fun title(context: Context, title: String): String =
		if (isHidden(context)) context.getString(R.string.app_name) else title
}
