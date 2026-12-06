package org.koitharu.kotatsu.mtl.model

/** The stages, in the order the run sheet lists them. */
enum class Stage(val label: String, val description: String) {
    DETECTION("Detection", "Locate text on the page and apply masking for the inpainter."),
    MASKING(
        "Masking",
        "Detection always builds a mask; this stage rebuilds it with the selected masking model.",
    ),
    OCR("OCR", "Read the text inside each region."),
    INPAINTING("Inpainting", "Rebuild the artwork behind removed text."),
    TRANSLATION("Translation", "Convert source text to the target language."),
}

enum class Scope(val label: String, val description: String) {
    PAGE("Current page", "Process only the page in the canvas."),
    SELECTED_TEXT("Selected text box", "Process only the text boxes selected in Properties."),
    SELECTED_PAGES("Selected pages", "Process the pages ticked in the rail."),
    PROJECT("Entire project", "Process every page in this project."),
}

enum class ActivityState { RUNNING, QUEUED, PAUSED, DONE, FAILED, STOPPED }

data class ActivityEntry(
    val id: String,
    val title: String,
    val detail: String = "",
    val state: ActivityState = ActivityState.RUNNING,
    val progress: Float = 0f,
    val startedAt: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L,
    /** A run: the strip offers Pause next to Stop. Downloads are not pausable. */
    val pausable: Boolean = false,
    /** The strip offers Stop. A font download has no handle to cancel. */
    val stoppable: Boolean = true,
)

/** Languages offered in Settings and the Output row, mirroring koharu's list. */
object Languages {
    val TARGETS = listOf(
        "English", "Simplified Chinese", "Traditional Chinese", "Japanese", "Korean",
        "French", "German", "Spanish", "Portuguese (Brazil)", "Portuguese (Portugal)",
        "Italian", "Russian", "Ukrainian", "Polish", "Czech", "Dutch", "Turkish",
        "Arabic", "Hebrew", "Persian", "Hindi", "Bengali", "Tamil", "Telugu",
        "Marathi", "Gujarati", "Urdu", "Thai", "Vietnamese", "Indonesian",
        "Malay", "Filipino", "Burmese", "Khmer", "Mongolian", "Kazakh", "Tibetan",
        "Belarusian", "Bulgarian", "Hungarian", "Cantonese", "Uyghur",
    )

    /** The source language is not fixed: the translator works out each segment's language. */
    const val AUTO = "Auto-detect"

    val SOURCES = listOf(
        AUTO, "Japanese", "Korean", "Simplified Chinese", "Traditional Chinese",
        "English", "French", "German", "Spanish", "Portuguese", "Italian",
        "Russian", "Thai", "Vietnamese", "Indonesian",
    )

    /**
     * The BCP 47 tag a koharu text layer records for each name. koharu reads
     * the tag on import to pick a script for its font style, so a wrong one
     * shows the wrong face; anything unlisted is written as `en`.
     */
    private val TAGS = mapOf(
        "English" to "en", "Simplified Chinese" to "zh-Hans",
        "Traditional Chinese" to "zh-Hant", "Cantonese" to "yue", "Japanese" to "ja",
        "Korean" to "ko", "French" to "fr", "German" to "de", "Spanish" to "es",
        "Portuguese" to "pt", "Portuguese (Brazil)" to "pt-BR",
        "Portuguese (Portugal)" to "pt-PT", "Italian" to "it", "Russian" to "ru",
        "Ukrainian" to "uk", "Polish" to "pl", "Czech" to "cs", "Dutch" to "nl",
        "Turkish" to "tr", "Arabic" to "ar", "Hebrew" to "he", "Persian" to "fa",
        "Hindi" to "hi", "Bengali" to "bn", "Tamil" to "ta", "Telugu" to "te",
        "Marathi" to "mr", "Gujarati" to "gu", "Urdu" to "ur", "Thai" to "th",
        "Vietnamese" to "vi", "Indonesian" to "id", "Malay" to "ms",
        "Filipino" to "fil", "Burmese" to "my", "Khmer" to "km", "Mongolian" to "mn",
        "Kazakh" to "kk", "Tibetan" to "bo", "Belarusian" to "be",
        "Bulgarian" to "bg", "Hungarian" to "hu", "Uyghur" to "ug",
    )

    fun tag(name: String): String = TAGS[name] ?: "en"

    /** The name a tag stands for, or null for `und` and anything unknown. */
    fun nameOf(tag: String): String? =
        TAGS.entries.firstOrNull { it.value.equals(tag, ignoreCase = true) }?.key
}
