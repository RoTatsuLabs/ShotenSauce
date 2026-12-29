package org.koitharu.kotatsu.settings.compose

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import org.koitharu.kotatsu.core.prefs.ProgressIndicatorMode
import kotlin.math.roundToInt

/**
 * Compose state bound to a SharedPreferences key — the same prefs file `AppSettings` reads
 * from (`PreferenceManager.getDefaultSharedPreferences`). Re-renders on external changes
 * (e.g. legacy preference fragments writing the same key).
 *
 * Use these inside a settings screen so toggles/dialogs feel instantly responsive while
 * staying source-of-truth-consistent with the rest of the app.
 */

@Composable
fun rememberBooleanPref(
	key: String,
	defaultValue: Boolean,
	prefs: SharedPreferences = rememberAppPrefs(),
): MutableState<Boolean> = rememberPrefValue(
	key = key,
	read = { it.booleanOrDefault(key, defaultValue) },
	write = { sp, value -> sp.edit { putBoolean(key, value) } },
	prefs = prefs,
)

@Composable
fun rememberIntPref(key: String, defaultValue: Int): MutableState<Int> = rememberPrefValue(
	key = key,
	read = { prefs -> prefs.intOrDefault(key, defaultValue) },
	write = { prefs, value -> prefs.edit { putInt(key, value) } },
)

/** A 0..1 float preference, shown and edited as a whole percentage. */
@Composable
fun rememberPercentPref(key: String, defaultValue: Float): MutableState<Int> = rememberPrefValue(
	key = key,
	read = { prefs -> (prefs.getFloat(key, defaultValue) * 100f).roundToInt() },
	write = { prefs, value -> prefs.edit { putFloat(key, value / 100f) } },
)

@Composable
fun rememberDetailsBackdropBlurPref(key: String, defaultValue: Int): MutableState<Int> = rememberPrefValue(
	key = key,
	read = { prefs ->
		val raw = prefs.getInt(key, defaultValue)
		when {
			raw <= 0 -> 0
			raw == 1 -> 1
			else -> 2
		}
	},
	write = { prefs, value -> prefs.edit { putInt(key, value) } },
)

@Composable
fun rememberStringPref(key: String, defaultValue: String): MutableState<String> =
	rememberPrefValue(
		key = key,
		read = { prefs -> prefs.stringOrDefault(key, defaultValue) },
		write = { prefs, value -> prefs.edit { putString(key, value) } },
	)

@Composable
fun rememberStringSetPref(
	key: String,
	defaultValue: Set<String>,
): MutableState<Set<String>> = rememberPrefValue(
	key = key,
	read = { prefs -> prefs.getStringSet(key, defaultValue) ?: defaultValue },
	write = { prefs, value -> prefs.edit { putStringSet(key, value) } },
)

@Composable
fun rememberReadingIndicatorPref(key: String): MutableState<String> =
	rememberPrefValue(
		key = key,
		read = { prefs ->
			val value = try {
				prefs.getString(key, null)
			} catch (e: ClassCastException) {
				null
			}
			if (value == null) {
				val legacyEnabled = try {
					prefs.getBoolean(key, true)
				} catch (e: ClassCastException) {
					true
				}
				if (legacyEnabled) ProgressIndicatorMode.PERCENT_READ.name else ProgressIndicatorMode.NONE.name
			} else {
				value
			}
		},
		write = { prefs, value -> prefs.edit { putString(key, value) } },
	)

@Composable
private fun rememberAppPrefs(): SharedPreferences {
	val context = LocalContext.current
	return remember(context) { PreferenceManager.getDefaultSharedPreferences(context) }
}

/*
 * A restored backup or an older build can leave a value of another type under a key, and the
 * typed getters then throw ClassCastException while a screen is composing, so opening the screen
 * crashes the app. These readers fall back to the stored value converted to the wanted type, or
 * to the default, and the next write replaces the odd value with a proper one.
 */

private fun SharedPreferences.booleanOrDefault(key: String, default: Boolean): Boolean = try {
	getBoolean(key, default)
} catch (e: ClassCastException) {
	when (val stored = all[key]) {
		is Number -> stored.toInt() != 0
		is String -> stored.equals("true", ignoreCase = true) || stored == "1"
		else -> default
	}
}

private fun SharedPreferences.intOrDefault(key: String, default: Int): Int = try {
	getInt(key, default)
} catch (e: ClassCastException) {
	when (val stored = all[key]) {
		is Number -> stored.toInt()
		is Boolean -> if (stored) 1 else 0
		is String -> stored.toIntOrNull() ?: default
		else -> default
	}
}

private fun SharedPreferences.stringOrDefault(key: String, default: String): String = try {
	getString(key, default) ?: default
} catch (e: ClassCastException) {
	all[key]?.toString() ?: default
}

/**
 * Generic underlying primitive used by the typed helpers above. Hooks an
 * OnSharedPreferenceChangeListener that updates the Compose state whenever the key
 * changes externally.
 */
@Composable
private fun <T> rememberPrefValue(
	key: String,
	read: (SharedPreferences) -> T,
	write: (SharedPreferences, T) -> Unit,
	prefs: SharedPreferences = rememberAppPrefs(),
): MutableState<T> {
	val state = remember(prefs, key) { mutableStateOf(read(prefs)) }

	DisposableEffect(prefs, key) {
		val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, changedKey ->
			if (changedKey == key) {
				state.value = read(sp)
			}
		}
		prefs.registerOnSharedPreferenceChangeListener(listener)
		onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
	}

	return remember(state, prefs) {
		object : MutableState<T> {
			override var value: T
				get() = state.value
				set(newValue) {
					if (state.value != newValue) {
						state.value = newValue
						write(prefs, newValue)
					}
				}

			override fun component1(): T = value
			override fun component2(): (T) -> Unit = { value = it }
		}
	}
}
