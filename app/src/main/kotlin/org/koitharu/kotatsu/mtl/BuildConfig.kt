package org.koitharu.kotatsu.mtl

/**
 * The few build values the translation module reads. They come from the app's own
 * [org.koitharu.kotatsu.BuildConfig]; the key is empty, the user brings their own.
 */
internal object BuildConfig {
    const val VERSION_NAME: String = org.koitharu.kotatsu.BuildConfig.VERSION_NAME
    const val VERSION_CODE: Int = org.koitharu.kotatsu.BuildConfig.VERSION_CODE
    const val BUILD_TYPE: String = org.koitharu.kotatsu.BuildConfig.BUILD_TYPE
    const val GEMINI_API_KEY: String = ""
    const val GEMINI_MODEL: String = "gemini-3.5-flash-lite"
    /** Empty means the base address written into the model index. */
    const val MODEL_BASE_URL: String = ""
}
