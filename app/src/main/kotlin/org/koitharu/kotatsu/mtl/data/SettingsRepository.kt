package org.koitharu.kotatsu.mtl.data

import android.content.Context
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.mtl.BuildConfig
import org.koitharu.kotatsu.mtl.ai.CustomEndpoint
import org.koitharu.kotatsu.mtl.ai.Provider
import org.koitharu.kotatsu.mtl.ai.Providers
import org.koitharu.kotatsu.mtl.ai.ThreadMode
import org.koitharu.kotatsu.mtl.ai.cleanCredential
import org.koitharu.kotatsu.mtl.domain.DEFAULT_UNION_COVERAGE
import org.koitharu.kotatsu.mtl.domain.MAX_UNION_COVERAGE
import org.koitharu.kotatsu.mtl.domain.MIN_UNION_COVERAGE
import org.koitharu.kotatsu.mtl.model.Fonts
import org.koitharu.kotatsu.mtl.model.Languages
import org.koitharu.kotatsu.mtl.model.ProjectSort
import org.koitharu.kotatsu.mtl.model.TextDefaults

/** The JSON list of user-made endpoints, and the counter behind their ids. */
private const val CUSTOM_ENDPOINTS = "custom_endpoints"
private const val CUSTOM_COUNTER = "custom_endpoint_counter"
private val endpointJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** The stable OpenCode Go session id, generated once per install. */
private const val OPENCODE_SESSION = "opencode_session"

/**
 * Preferences. The Gemini credential is seeded from keys.properties at build
 * time when one is supplied; otherwise Settings holds the only copy.
 *
 * Everything the app remembers between launches is read and written here, and
 * [SettingsMirror] keeps a copy of it at `Lemon MTL/settings.json` in phone
 * storage (minus the API keys) so an uninstall does not take it. Resetting the
 * app is still deleting one shared-preferences file; the copy returns on the
 * next launch.
 */
class SettingsRepository(context: Context) {

    private val prefs = context.getSharedPreferences("lemon_settings", Context.MODE_PRIVATE)
    private val mirror = SettingsMirror(context.applicationContext, prefs)

    init {
        migrateCustomEndpoint()
    }

    /** Fills in settings a previous install left in phone storage. */
    fun restoreFromPhoneStorage() = mirror.restoreMissing()

    /** Writes the current settings to phone storage immediately. */
    fun mirrorToPhoneStorage() = mirror.mirrorNow()

    /** Releases the mirror's listener and writer when the view model goes. */
    fun close() = mirror.close()

    var theme: String
        get() = prefs.getString("theme", "system") ?: "system"
        set(value) = prefs.edit().putString("theme", value).apply()

    /** Colour palette: rose, lemon, ocean, slate or forest. */
    var palette: String
        get() = prefs.getString("palette", "ocean") ?: "ocean"
        set(value) = prefs.edit().putString("palette", value).apply()

    /**
     * How the project list is ordered. A stored name that no longer matches an
     * entry falls back to newest first instead of failing to open the list.
     */
    var projectSortName: String
        get() = prefs.getString("project_sort", ProjectSort.NEWEST.name)
            ?: ProjectSort.NEWEST.name
        set(value) = prefs.edit().putString("project_sort", value).apply()

    fun projectSort(): ProjectSort =
        runCatching { ProjectSort.valueOf(projectSortName) }.getOrDefault(ProjectSort.NEWEST)

    /** The AI service selected for translation. */
    var providerId: String
        get() = prefs.getString("provider", "gemini") ?: "gemini"
        set(value) = prefs.edit().putString("provider", value).apply()

    /**
     * Per-provider credentials and choices. Gemini keeps the original prefs
     * names, so a key entered before other providers existed is still found;
     * every other provider gets its own `key_<id>` / `model_<id>` pair.
     */
    private fun keyName(provider: String) = if (provider == "gemini") "gemini_key" else "key_$provider"
    private fun modelName(provider: String) = if (provider == "gemini") "gemini_model" else "model_$provider"
    private fun modelsName(provider: String) = if (provider == "gemini") "gemini_models" else "models_$provider"
    private fun baseName(provider: String) = "base_$provider"
    private fun favoritesName(provider: String) = "fav_models_$provider"

    fun key(provider: String): String =
        (prefs.getString(keyName(provider), if (provider == "gemini") BuildConfig.GEMINI_API_KEY else "") ?: "")
            .cleanCredential()

    fun setKey(provider: String, value: String) {
        prefs.edit().putString(keyName(provider), value.cleanCredential()).apply()
    }

    fun model(provider: String): String {
        val fallback = when {
            provider == "gemini" -> BuildConfig.GEMINI_MODEL
            // A custom endpoint has no default model: an empty box asks the
            // user for one rather than sending Gemini's.
            Providers.isCustom(provider) -> ""
            else -> Provider.from(provider).defaultModel
        }
        return prefs.getString(modelName(provider), fallback) ?: fallback
    }

    fun setModel(provider: String, value: String) {
        prefs.edit().putString(modelName(provider), value).apply()
    }

    fun models(provider: String): List<String> =
        (prefs.getString(modelsName(provider), "") ?: "")
            .split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun setModels(provider: String, value: List<String>) {
        prefs.edit().putString(modelsName(provider), value.joinToString("\n")).apply()
    }

    fun base(provider: String): String = prefs.getString(baseName(provider), "") ?: ""

    fun setBase(provider: String, value: String) {
        prefs.edit().putString(baseName(provider), value).apply()
    }

    /**
     * OpenCode Go wants a stable session id on every request
     * (`x-opencode-session`) so its gateway can route and cache the
     * conversation. One id per install, generated the first time it is asked
     * for and kept with the other preferences.
     */
    fun opencodeSession(): String {
        prefs.getString(OPENCODE_SESSION, null)?.let { return it }
        val id = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(OPENCODE_SESSION, id).apply()
        return id
    }

    fun favoriteModels(provider: String): Set<String> =
        (prefs.getString(favoritesName(provider), "") ?: "")
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun setFavoriteModels(provider: String, value: Set<String>) {
        prefs.edit().putString(favoritesName(provider), value.joinToString(",")).apply()
    }

    fun reasoning(provider: String): String = prefs.getString("reasoning_$provider", "off") ?: "off"

    /** The user's custom endpoints, in creation order. */
    fun customEndpoints(): List<CustomEndpoint> {
        val raw = prefs.getString(CUSTOM_ENDPOINTS, null) ?: return emptyList()
        return runCatching {
            endpointJson.decodeFromString(ListSerializer(CustomEndpoint.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    fun setCustomEndpoints(list: List<CustomEndpoint>) {
        prefs.edit()
            .putString(CUSTOM_ENDPOINTS, endpointJson.encodeToString(ListSerializer(CustomEndpoint.serializer()), list))
            .apply()
    }

    /**
     * The next custom endpoint id, never reused: `custom-1`, `custom-2`, ...
     * Deleting the second must not name the next one "2" as well, so a stored
     * counter moves forward and the list is never asked for a free number.
     */
    fun newCustomEndpointId(): String {
        // A list restored without its counter (or edited by hand) may already
        // hold the number the counter would hand out next.
        val known = Providers.highestCustomIndex(customEndpoints().map { it.id })
        val next = maxOf(prefs.getInt(CUSTOM_COUNTER, 0), known) + 1
        prefs.edit().putInt(CUSTOM_COUNTER, next).apply()
        return Providers.CUSTOM_PREFIX + next
    }

    /** Everything stored under a provider id, dropped with a deleted endpoint. */
    fun forgetProvider(id: String) {
        prefs.edit()
            .remove(keyName(id))
            .remove(modelName(id))
            .remove(modelsName(id))
            .remove(baseName(id))
            .remove(favoritesName(id))
            .remove("reasoning_$id")
            .apply()
    }

    /** Starred providers, custom ones included; the picker lists them first. */
    var favoriteProviders: String
        get() = prefs.getString("fav_providers", "") ?: ""
        set(value) = prefs.edit().putString("fav_providers", value).apply()

    /**
     * 1.68 replaced the single "Custom endpoint" with a list of them. An
     * install that had one keeps it: its base URL, key, model, list, favourites
     * and reasoning move to `custom-1`, and the selection follows. The old
     * `custom` fields stay where they are - the preset id still resolves, so a
     * build that has not migrated yet cannot lose the setup.
     */
    private fun migrateCustomEndpoint() {
        if (prefs.contains(CUSTOM_ENDPOINTS)) return
        val legacy = prefs.contains("base_custom") || prefs.contains("key_custom") ||
            prefs.contains("model_custom")
        if (!legacy) {
            prefs.edit().putString(CUSTOM_ENDPOINTS, "[]").apply()
            return
        }
        val id = newCustomEndpointId()
        setBase(id, base("custom"))
        setKey(id, key("custom"))
        setModel(id, model("custom"))
        setModels(id, models("custom"))
        setFavoriteModels(id, favoriteModels("custom"))
        setReasoning(id, reasoning("custom"))
        setCustomEndpoints(
            listOf(CustomEndpoint(id, "Custom endpoint ${id.substringAfterLast('-')}")),
        )
        if (providerId == "custom") providerId = id
    }

    fun setReasoning(provider: String, value: String) {
        prefs.edit().putString("reasoning_$provider", value).apply()
    }

    /** Completion chime: a system sound URI (or `default`) and 0..1 volume. */
    var notificationSound: String
        get() = prefs.getString("notification_sound", "default") ?: "default"
        set(value) = prefs.edit().putString("notification_sound", value).apply()

    var notificationVolume: Float
        get() = prefs.getFloat("notification_volume", 0.8f)
        set(value) = prefs.edit().putFloat("notification_volume", value).apply()

    var sourceLanguage: String
        get() = prefs.getString("source_language", Languages.AUTO) ?: Languages.AUTO
        set(value) = prefs.edit().putString("source_language", value).apply()

    var targetLanguage: String
        get() = prefs.getString("target_language", "English") ?: "English"
        set(value) = prefs.edit().putString("target_language", value).apply()

    var instructions: String
        get() = prefs.getString("instructions", "") ?: ""
        set(value) = prefs.edit().putString("instructions", value).apply()

    /**
     * Which instructions profile is active. The text itself lives in
     * `Lemon MTL/Instructions/<profile>.txt`; this is only the pointer, so an
     * uninstall keeps the profiles and the next install resumes the same one.
     */
    var instructionProfile: String
        get() = prefs.getString("instruction_profile", "Default") ?: "Default"
        set(value) = prefs.edit().putString("instruction_profile", value).apply()

    var sendPageImage: Boolean
        get() = prefs.getBoolean("send_page_image", false)
        set(value) = prefs.edit().putBoolean("send_page_image", value).apply()

    /** The release the user told the app to stop offering; empty by default. */
    var ignoredUpdate: String
        get() = prefs.getString("ignored_update", "") ?: ""
        set(value) = prefs.edit().putString("ignored_update", value).apply()

    /** Draw an untranslated box's source text on the canvas and in exports. */
    var showSourceIfEmpty: Boolean
        get() = prefs.getBoolean("show_source_if_empty", false)
        set(value) = prefs.edit().putBoolean("show_source_if_empty", value).apply()

    /**
     * Recently used custom colours, per role ("fill" or "stroke"), newest
     * first. The two fixed defaults (black, white) are not stored here.
     */
    fun recentColors(role: String): List<Long> =
        (prefs.getString("recent_colors_$role", "") ?: "")
            .split(',').mapNotNull { it.trim().toLongOrNull() }

    fun setRecentColors(role: String, colors: List<Long>) {
        prefs.edit().putString("recent_colors_$role", colors.joinToString(",")).apply()
    }

    var textThreshold: Float
        get() = prefs.getFloat("threshold_text", 0.25f)
        set(value) = prefs.edit().putFloat("threshold_text", value).apply()

    /**
     * The selected detection and OCR models, by their [org.koitharu.kotatsu.mtl.ai.StageModels]
     * id. An empty value means "the default", so a build can change which model
     * that is without an install pinning the old one.
     */
    var detectorModel: String
        get() = prefs.getString("detector_model", "") ?: ""
        set(value) = prefs.edit().putString("detector_model", value).apply()

    var ocrModel: String
        get() = prefs.getString("ocr_model", "") ?: ""
        set(value) = prefs.edit().putString("ocr_model", value).apply()

    var inpaintModel: String
        get() = prefs.getString("inpaint_model", "") ?: ""
        set(value) = prefs.edit().putString("inpaint_model", value).apply()

    /**
     * The number the last image import used, or 0 before the first one.
     *
     * A batch of images becomes one project named `untitled N`, and N only
     * moves forward: a counter is the only way to keep the names progressing
     * after the project is renamed, deleted, or the picker is used twice.
     */
    var untitledCounter: Int
        get() = prefs.getInt("untitled_counter", 0)
        set(value) = prefs.edit().putInt("untitled_counter", value).apply()

    /** The next `untitled N`, never a number already used. */
    fun nextUntitled(highestExisting: Int = 0): Int = synchronized(this) {
        val next = maxOf(getIntNow(), highestExisting) + 1
        prefs.edit().putInt("untitled_counter", next).apply()
        next
    }

    private fun getIntNow(): Int = prefs.getInt("untitled_counter", 0)

    /** Who draws the mask: "" (the detector's own) or a layout model id. */
    var maskModel: String
        get() = prefs.getString("mask_model", "") ?: ""
        set(value) = prefs.edit().putString("mask_model", value).apply()

    /** Extra mask growth in page pixels; 0 keeps the lettering-tight mask. */
    var maskDilation: Int
        get() = prefs.getInt("mask_dilation", 0).coerceIn(0, 12)
        set(value) = prefs.edit().putInt("mask_dilation", value.coerceIn(0, 12)).apply()

    /** The run sheet's "one run" checkbox; checked until a fill consumes it. */
    var maskDilationOneRun: Boolean
        get() = prefs.getBoolean("mask_dilation_one_run", true)
        set(value) = prefs.edit().putBoolean("mask_dilation_one_run", value).apply()

    /** The armed one-run dilation; -1 is none, 0 is a real off. */
    var maskDilationPending: Int
        get() = prefs.getInt("mask_dilation_pending", -1).coerceIn(-1, 12)
        set(value) = prefs.edit().putInt("mask_dilation_pending", value.coerceIn(-1, 12)).apply()

    /** Which balloon model runs after detection; "" is "From the detector". */
    var bubbleModel: String
        get() = prefs.getString("bubble_model", "") ?: ""
        set(value) = prefs.edit().putString("bubble_model", value).apply()

    /** The most disk the translated pages may take, in megabytes. */
    var translationCacheMb: Int
        get() = prefs.getInt("translation_cache_mb", 1024).coerceIn(128, 20480)
        set(value) = prefs.edit().putInt("translation_cache_mb", value).apply()

    /** Leave big lettering outside speech bubbles (sound effects) as drawn. */
    var skipSoundEffects: Boolean
        get() = prefs.getBoolean("skip_sound_effects", false)
        set(value) = prefs.edit().putBoolean("skip_sound_effects", value).apply()

    /** Translate a chapter by itself when the reader opens it. */
    var autoTranslate: Boolean
        get() = prefs.getBoolean("auto_translate", false)
        set(value) = prefs.edit().putBoolean("auto_translate", value).apply()

    /** Names and terms to keep fixed for one manga, as lines of `source = translation`. */
    fun glossary(mangaKey: String): String = prefs.getString("glossary_$mangaKey", "") ?: ""

    fun setGlossary(mangaKey: String, value: String) {
        prefs.edit().putString("glossary_$mangaKey", value.trim()).apply()
    }

    /** One-time auto-fit of translated text to the balloon it sits in. */
    var autoFitToBubble: Boolean
        get() = prefs.getBoolean("auto_fit_to_bubble", true)
        set(value) = prefs.edit().putBoolean("auto_fit_to_bubble", value).apply()

    /** The text box's size as a percentage of the balloon, 50..150. */
    var bubbleFitPercent: Float
        get() = prefs.getFloat("bubble_fit_percent", 90f)
        set(value) = prefs.edit().putFloat("bubble_fit_percent", value).apply()

    var bubbleThreshold: Float
        get() = prefs.getFloat("threshold_bubble", 0.5f)
        set(value) = prefs.edit().putFloat("threshold_bubble", value).apply()

    var panelThreshold: Float
        get() = prefs.getFloat("threshold_panel", 0.4f)
        set(value) = prefs.edit().putFloat("threshold_panel", value).apply()

    /**
     * Stored by enum name. The default is OFF - one core - so a fresh install is
     * the coolest and quietest it can be; the About tab tells the user to raise
     * it when a run takes too long.
     */
    var threadModeName: String
        get() = prefs.getString("thread_mode", ThreadMode.OFF.name) ?: ThreadMode.OFF.name
        set(value) = prefs.edit().putString("thread_mode", value).apply()

    fun threadMode(): ThreadMode =
        runCatching { ThreadMode.valueOf(threadModeName) }.getOrDefault(ThreadMode.OFF)

    /**
     * Keep the undo stack in the project folder, so undo and redo survive
     * closing the app. Off by default: it is the project's disk that grows.
     */
    var persistHistory: Boolean
        get() = prefs.getBoolean("persist_history", false)
        set(value) = prefs.edit().putBoolean("persist_history", value).apply()

    /** Hold the display awake while a run or export is working; off by default. */
    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", false)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    /** The project archive's "include undo history", so the sheet reopens as it was left. */
    var exportHistory: Boolean
        get() = prefs.getBoolean("export_history", false)
        set(value) = prefs.edit().putBoolean("export_history", value).apply()

    var fontStack: String
        get() = prefs.getString("font_stack", Fonts.STACK.joinToString(",")) ?: Fonts.STACK.joinToString(",")
        set(value) = prefs.edit().putString("font_stack", value).apply()

    var brushSize: Float
        get() = prefs.getFloat("brush_size", 48f)
        set(value) = prefs.edit().putFloat("brush_size", value).apply()

    var brushColor: Long
        get() = prefs.getLong("brush_color", 0xFFFFFFFFL)
        set(value) = prefs.edit().putLong("brush_color", value).apply()

    /** Persisted SAF tree for exports; blank means `Lemon MTL/Exports/`. */
    var exportTreeUri: String
        get() = prefs.getString("export_tree_uri", "") ?: ""
        set(value) = prefs.edit().putString("export_tree_uri", value).apply()

    /**
     * How the export sheet reopens: the format, the pixels and the quality of
     * the last export, so a chapter of JPEGs does not start at PNG again.
     */
    var exportFormat: String
        get() = prefs.getString("export_format", org.koitharu.kotatsu.mtl.export.ExportFormat.IMAGES.name)
            ?: org.koitharu.kotatsu.mtl.export.ExportFormat.IMAGES.name
        set(value) = prefs.edit().putString("export_format", value).apply()

    var exportImageFormat: String
        get() = prefs.getString("export_image_format", org.koitharu.kotatsu.mtl.export.ExportImageFormat.PNG.name)
            ?: org.koitharu.kotatsu.mtl.export.ExportImageFormat.PNG.name
        set(value) = prefs.edit().putString("export_image_format", value).apply()

    var exportQuality: Int
        get() = prefs.getInt("export_quality", 90)
        set(value) = prefs.edit().putInt("export_quality", value).apply()

    /** Write a Comic archive as .zip instead of .cbz; same bytes, different name. */
    var exportArchiveAsZip: Boolean
        get() = prefs.getBoolean("export_archive_as_zip", false)
        set(value) = prefs.edit().putBoolean("export_archive_as_zip", value).apply()

    /** Drop the original page name from an exported image, keeping the number. */
    var removeOriginalName: Boolean
        get() = prefs.getBoolean("remove_original_name", false)
        set(value) = prefs.edit().putBoolean("remove_original_name", value).apply()

    /** Digits in the page number of an export: 0-4, three by default; 0 drops it. */
    var exportNameDigits: Int
        get() = prefs.getInt("export_name_digits", org.koitharu.kotatsu.mtl.export.DEFAULT_EXPORT_DIGITS)
            .coerceIn(org.koitharu.kotatsu.mtl.export.MIN_EXPORT_DIGITS, org.koitharu.kotatsu.mtl.export.MAX_EXPORT_DIGITS)
        set(value) = prefs.edit()
            .putInt(
                "export_name_digits",
                value.coerceIn(org.koitharu.kotatsu.mtl.export.MIN_EXPORT_DIGITS, org.koitharu.kotatsu.mtl.export.MAX_EXPORT_DIGITS),
            )
            .apply()

    var forceTextStyle: Boolean
        get() = prefs.getBoolean("force_text_style", true)
        set(value) = prefs.edit().putBoolean("force_text_style", value).apply()

    /** The face new text starts in; the library's default until changed. */
    var defaultFont: String
        get() = prefs.getString("default_font", Fonts.CCWILDWORDS_LOWER) ?: Fonts.CCWILDWORDS_LOWER
        set(value) = prefs.edit().putString("default_font", value).apply()

    var defaultTextColor: Long
        get() = prefs.getLong("default_text_color", 0xFF000000L)
        set(value) = prefs.edit().putLong("default_text_color", value).apply()

    var defaultBorderColor: Long
        get() = prefs.getLong("default_border_color", 0xFFFFFFFFL)
        set(value) = prefs.edit().putLong("default_border_color", value).apply()

    var defaultBorderWidth: Float
        get() = prefs.getFloat("default_border_width", 4f)
        set(value) = prefs.edit().putFloat("default_border_width", value).apply()

    /** 0 means Auto: the engine's built-in 9 px floor. The default is 20. */
    var minFontSize: Float
        get() = prefs.getFloat("min_font_size", 20f)
        set(value) = prefs.edit().putFloat("min_font_size", value).apply()

    /** Outline every textbox on the canvas, without selecting it first. */
    var showTextBorders: Boolean
        get() = prefs.getBoolean("show_text_borders", false)
        set(value) = prefs.edit().putBoolean("show_text_borders", value).apply()

    /** Drop a detected box that is the union of two smaller ones. */
    var removeCombinedBoxes: Boolean
        get() = prefs.getBoolean("remove_combined_boxes", true)
        set(value) = prefs.edit().putBoolean("remove_combined_boxes", value).apply()

    /** How much of a combined box the smaller boxes must fill before it is dropped. */
    var combinedBoxCoverage: Float
        get() = prefs.getFloat("combined_box_coverage", DEFAULT_UNION_COVERAGE)
            .coerceIn(MIN_UNION_COVERAGE, MAX_UNION_COVERAGE)
        set(value) = prefs.edit()
            .putFloat("combined_box_coverage", value.coerceIn(MIN_UNION_COVERAGE, MAX_UNION_COVERAGE))
            .apply()

    /** Opacity of the cleanup overlay on the canvas; 0.8 by default. */
    var cleanupOpacity: Float
        get() = prefs.getFloat("cleanup_opacity", 0.8f)
        set(value) = prefs.edit().putFloat("cleanup_opacity", value).apply()

    /** Fill solid balloons and flat boxes from their background before LaMa. */

    /** Font ids the user starred; stored comma separated. */
    var favoriteFonts: String
        get() = prefs.getString("favorite_fonts", "") ?: ""
        set(value) = prefs.edit().putString("favorite_fonts", value).apply()

    fun favoriteFontList(): Set<String> =
        favoriteFonts.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** Imported fonts as `id|label|file` lines. */
    var localFonts: String
        get() = prefs.getString("local_fonts", "") ?: ""
        set(value) = prefs.edit().putString("local_fonts", value).apply()

    fun localFontList(): List<org.koitharu.kotatsu.mtl.model.LocalFont> =
        localFonts.split('\n').mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size != 3 || parts[0].isBlank() || parts[2].isBlank()) {
                null
            } else {
                org.koitharu.kotatsu.mtl.model.LocalFont(parts[0], parts[1], parts[2])
            }
        }

    /**
     * The fallback chain for characters the layer's own face lacks: the
     * favourites (that is what the star in the library is for), then the
     * built-in tail, then the system face. Never the whole library — every entry
     * is a face to try per glyph.
     */
    fun fonts(): List<String> {
        val favourites = favoriteFontList().toList()
        val stack = fontStack.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return (favourites + stack).distinct().filter { it != org.koitharu.kotatsu.mtl.model.Fonts.SYSTEM } +
            org.koitharu.kotatsu.mtl.model.Fonts.SYSTEM
    }

    /** The forced style, as the renderer and exporter read it. */
    fun textDefaults(): TextDefaults = TextDefaults(
        enabled = forceTextStyle,
        font = defaultFont,
        color = defaultTextColor,
        borderColor = defaultBorderColor,
        borderWidth = defaultBorderWidth,
        minFontSize = minFontSize,
    )
}
