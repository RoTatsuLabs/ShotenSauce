package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.mtl.model.Languages
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/** What every translation backend has to provide. */
interface Translator {
    val label: String

    suspend fun translate(
        texts: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        instructions: String,
        page: Bitmap? = null,
        reasoning: String = Reasoning.OFF,
        /** Characters received so far, for a streaming answer; 0 calls for the rest. */
        onStream: (Int) -> Unit = {},
    ): List<String>

    /** Empty when the provider has no model list (DeepL). */
    suspend fun listModels(): List<String>

    /** A one-line answer for the Test button. */
    suspend fun test(): String
}

/** Builds the backend for the provider the user picked. */
object Translation {

    fun create(
        providerId: String,
        key: String,
        model: String,
        baseUrl: String,
        session: String = "",
        /** A local endpoint streams, has no total timeout, and is not retried. */
        local: Boolean = false,
    ): Translator {
        // A custom endpoint has no enum entry, so nothing may fall back to
        // `Provider.from(id)`: it would answer Gemini, with Gemini's URL and
        // default model. Its base URL and model are the user's, full stop.
        if (Providers.isCustom(providerId)) {
            return ChatTranslator(
                baseUrl = baseUrl,
                apiKey = key,
                model = model,
                session = session,
                local = local,
            )
        }
        val provider = Provider.from(providerId)
        return when (provider.kind) {
            Provider.Kind.GEMINI ->
                GeminiTranslator(key, model.ifBlank { provider.defaultModel })

            Provider.Kind.OPENAI ->
                ChatTranslator(
                    baseUrl = baseUrl.ifBlank { provider.baseUrl },
                    apiKey = key,
                    model = model.ifBlank { provider.defaultModel },
                    session = session,
                )

            Provider.Kind.DEEPL -> DeepLTranslator(key, baseUrl)

            Provider.Kind.GOOGLE -> GoogleTranslator()

            Provider.Kind.MLKIT -> MlKitTranslator()
        }
    }
}

/**
 * The prompt shared by every prompt-based provider. It mirrors koharu's
 * translator: one request per page, reading order preserved, and a JSON array
 * back so the segments cannot be merged or reordered.
 */
object TranslationPrompt {

    fun build(
        texts: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        instructions: String,
        withImage: Boolean = false,
    ): String = buildString {
        append("You are a professional manga translator.\n\n")
        append("Translation requirements:\n")
        if (sourceLanguage == Languages.AUTO) {
            append("- Translate every input segment from its own language, which you detect yourself ")
            append("(it can differ between segments), into natural ").append(targetLanguage).append(".\n")
        } else {
            append("- Translate every input segment from ").append(sourceLanguage)
            append(" into natural ").append(targetLanguage).append(".\n")
        }
        append("- Preserve meaning, character voice, emotional tone, relationship nuance, emphasis, and sound effects.\n")
        append("- Localize idioms and sound effects naturally while keeping wording concise enough for speech bubbles.\n")
        append("- Use surrounding segments only for disambiguation and continuity; never merge or split segments.\n")
        append("- Write every translated value only in ").append(targetLanguage)
        append("; do not include source text, notes, explanations, or alternatives.\n")
        append("- Never preserve or repeat original-language text; translate names, terms, and sound effects.\n\n")
        if (withImage) {
            append("An image of the page is attached. Use the artwork, speakers, and balloons to disambiguate the segments, ")
            append("but return a translation for every numbered segment only.\n\n")
        }
        if (instructions.isNotBlank()) {
            append("Additional instructions:\n").append(instructions.trim()).append("\n\n")
        }
        append("Output requirements:\n")
        append("- Each input segment has a numeric id.\n")
        append("- Return only a JSON array of strings, one translated string per segment, in the same order.\n")
        append("- Never merge, split, omit, duplicate, or add segments.\n\n")
        append("Segments:\n")
        texts.forEachIndexed { index, text ->
            append(index).append(": ").append(text.replace("\n", " ")).append('\n')
        }
    }
}

/** Reads the JSON array a provider sent back; falls back to one line per result. */
fun parseTranslations(content: String, expected: Int): List<String> {
    val start = content.indexOf('[')
    val end = content.lastIndexOf(']')
    if (start >= 0 && end > start) {
        val parsed = runCatching {
            LENIENT_JSON
                .parseToJsonElement(content.substring(start, end + 1))
                .jsonArray
                .map { cleanTranslation(it.jsonPrimitive.content) }
        }.getOrNull()
        if (parsed != null) return parsed
    }
    val lines = content.lines()
        .map { cleanTranslation(it.trim().removePrefix("- ").trim('"')) }
        .filter { it.isNotEmpty() }
    return if (expected > 0) lines.take(expected) else lines
}

/**
 * Drops the segment id a model echoed back before its translation, such as
 * `5: Everyone was worried.` -> `Everyone was worried.`
 *
 * The prompt numbers its segments (`0: ...`) and some models, Hunyuan-MT
 * finetunes among them, answer with that number still in the string. A time or
 * a score is left alone: the separator only counts when the next character is
 * not a digit (`5:30` stays).
 */
fun cleanTranslation(value: String): String =
    SEGMENT_PREFIX.replaceFirst(value, "")

private val SEGMENT_PREFIX = Regex("""^\s*\d{1,3}\s*[:：](?!\d)\s*""")

/** One parser for every provider answer; a Json instance per call is wasteful. */
private val LENIENT_JSON = Json { isLenient = true }
