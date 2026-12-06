package org.koitharu.kotatsu.mtl.ai

/**
 * The reasoning effort a translation request asks for.
 *
 * Providers do not publish their allowed levels through an API endpoint, so
 * these are fixed presets. Off is the default and sends no reasoning setting
 * at all, which keeps the request identical to earlier releases; each level is
 * mapped to whatever the selected provider understands.
 */
object Reasoning {

    const val OFF = "off"
    const val LOW = "low"
    const val MEDIUM = "medium"
    const val HIGH = "high"
    const val MAX = "max"

    val LEVELS = listOf(OFF, LOW, MEDIUM, HIGH, MAX)

    fun label(level: String): String = when (level) {
        OFF -> "Off"
        LOW -> "Low"
        MEDIUM -> "Medium"
        HIGH -> "High"
        MAX -> "Max"
        else -> level
    }

    /** OpenAI-style effort names; Max is the top one the API accepts. */
    fun effort(level: String): String = if (level == MAX) HIGH else level

    /** Gemini 2.5 thinkingBudget, in tokens. */
    fun geminiBudget(level: String): Int = when (level) {
        LOW -> 1_024
        MEDIUM -> 8_192
        HIGH -> 16_384
        MAX -> 24_576
        else -> 0
    }

    /** Gemini 3 uses a named level rather than a token budget. */
    fun geminiLevel(level: String): String = if (level == MAX) HIGH else level
}
