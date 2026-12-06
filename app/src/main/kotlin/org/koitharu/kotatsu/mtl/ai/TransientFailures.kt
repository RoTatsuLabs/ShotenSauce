package org.koitharu.kotatsu.mtl.ai

/**
 * Whether a failed provider call is worth another attempt.
 *
 * The network is the reason almost every chunk that dies dies: a connection
 * closed mid-answer, a read that timed out, a phone that changed network. A
 * 429 or a 5xx is the provider asking for a moment, and answers the same way.
 * Everything else - a 400, a 401, a 404 - fails identically three times, so it
 * goes straight to the report instead of costing another minute.
 */
internal fun isTransientTranslationFailure(error: Throwable): Boolean {
    if (error is java.io.IOException) return true
    // The status sits at the start of some messages and after "error" in others
    // ("Gemini API error 503: ..."), so the first 4xx/5xx number in the head wins.
    val code = STATUS_CODE.find(error.message.orEmpty().take(80))?.value?.toIntOrNull()
        ?: return false
    return code == 408 || code == 429 || code in 500..599
}

private val STATUS_CODE = Regex("\\b[45]\\d\\d\\b")
