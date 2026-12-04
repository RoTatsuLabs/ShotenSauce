package org.koitharu.kotatsu.settings.sources.migration

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.alternatives.domain.MatchConfidence
import org.koitharu.kotatsu.alternatives.domain.MigrationOptions
import javax.inject.Inject
import javax.inject.Singleton

/** A saved migration setup: which sources to search, in what order, and the options. */
data class MigrationPreset(
	val name: String,
	val targets: List<String>,
	val options: MigrationOptions,
)

@Singleton
class MigrationPresetStore @Inject constructor(
	@ApplicationContext context: Context,
) {

	private val prefs = PreferenceManager.getDefaultSharedPreferences(context)

	fun getAll(): List<MigrationPreset> = runCatching {
		val array = JSONArray(prefs.getString(KEY, null) ?: return emptyList())
		List(array.length()) { i -> array.getJSONObject(i).toPreset() }
	}.getOrDefault(emptyList())

	/** Saves [preset], replacing one with the same name. */
	fun save(preset: MigrationPreset) {
		write(getAll().filterNot { it.name.equals(preset.name, ignoreCase = true) } + preset)
	}

	fun delete(name: String) {
		write(getAll().filterNot { it.name == name })
	}

	private fun write(presets: List<MigrationPreset>) {
		val array = JSONArray()
		for (preset in presets) {
			array.put(preset.toJson())
		}
		prefs.edit { putString(KEY, array.toString()) }
	}

	private fun MigrationPreset.toJson() = JSONObject()
		.put("name", name)
		.put("targets", JSONArray(targets))
		.put("copy", options.copy)
		.put("progress", options.progress)
		.put("preferences", options.preferences)
		.put("removeDownloads", options.removeDownloads)
		.put("deep", options.deepSearch)
		.put("query", options.extraQuery ?: "")
		.put("chapters", options.prioritizeChapters)
		.put("confidence", options.minConfidence.ordinal)

	private fun JSONObject.toPreset(): MigrationPreset {
		val array = getJSONArray("targets")
		val defaults = MigrationOptions()
		return MigrationPreset(
			name = getString("name"),
			targets = List(array.length()) { array.getString(it) },
			options = MigrationOptions(
				copy = optBoolean("copy", defaults.copy),
				progress = optBoolean("progress", defaults.progress),
				preferences = optBoolean("preferences", defaults.preferences),
				removeDownloads = optBoolean("removeDownloads", defaults.removeDownloads),
				deepSearch = optBoolean("deep", defaults.deepSearch),
				extraQuery = optString("query").takeIf { it.isNotBlank() },
				prioritizeChapters = optBoolean("chapters", defaults.prioritizeChapters),
				minConfidence = MatchConfidence.entries.getOrElse(optInt("confidence", 0)) { MatchConfidence.LOW },
			),
		)
	}

	private companion object {
		const val KEY = "migration_presets"
	}
}
