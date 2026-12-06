package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL

/**
 * DeepL's translation endpoint.
 *
 * DeepL takes no prompt, so the instructions and the page image are ignored:
 * the service translates the text it is given. Target codes are DeepL's own
 * (`EN`, `JA`, `ZH`, `PT-BR`, …), mapped from the language names the app uses.
 */
class DeepLTranslator(private val apiKey: String, baseUrl: String = "") : Translator {

    override val label: String = "DeepL"

    // A free key ends in ":fx" and only works on api-free; a Pro key only
    // works on api. Picking the host from the key saves a setting nobody
    // wants to think about.
    private val base = baseUrl.ifBlank {
        if (apiKey.trim().endsWith(":fx")) "https://api-free.deepl.com/v2" else "https://api.deepl.com/v2"
    }.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        @Suppress("UNUSED_PARAMETER") instructions: String,
        @Suppress("UNUSED_PARAMETER") page: Bitmap?,
        @Suppress("UNUSED_PARAMETER") reasoning: String,
        @Suppress("UNUSED_PARAMETER") onStream: (Int) -> Unit,
    ): List<String> = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) return@withContext emptyList()
        if (apiKey.isBlank()) throw IllegalStateException("No DeepL API key is configured.")
        val body = buildJsonObject {
            put("text", buildJsonArray { texts.forEach { add(JsonPrimitive(it)) } })
            put("target_lang", targetCode(targetLanguage))
            sourceCode(sourceLanguage)?.let { put("source_lang", it) }
        }
        val response = post("/translate", body.toString())
        val translations = runCatching {
            json.parseToJsonElement(response).jsonObject["translations"]!!.jsonArray
                .map { it.jsonObject["text"]!!.jsonPrimitive.content }
        }.getOrNull() ?: throw IllegalStateException("DeepL returned an unexpected response.")
        translations
    }

    override suspend fun listModels(): List<String> = emptyList()

    override suspend fun test(): String {
        val out = translate(listOf("こんにちは"), "Japanese", "English", "")
        return "OK · ${out.firstOrNull().orEmpty()}"
    }

    private fun post(path: String, body: String): String {
        val connection = URL(base + path).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Authorization", "DeepL-Auth-Key $apiKey")
        connection.connectTimeout = 20_000
        connection.readTimeout = 20_000
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("$code ${text.take(300)}")
            text
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        /** DeepL's codes for the language names this app offers. */
        val TARGETS = mapOf(
            "English" to "EN",
            "Japanese" to "JA",
            "Simplified Chinese" to "ZH",
            "Traditional Chinese" to "ZH-HANT",
            "Korean" to "KO",
            "French" to "FR",
            "German" to "DE",
            "Spanish" to "ES",
            "Portuguese (Brazil)" to "PT-BR",
            "Portuguese (Portugal)" to "PT-PT",
            "Italian" to "IT",
            "Russian" to "RU",
            "Ukrainian" to "UK",
            "Polish" to "PL",
            "Czech" to "CS",
            "Dutch" to "NL",
            "Turkish" to "TR",
            "Arabic" to "AR",
            "Hebrew" to "HE",
            "Hindi" to "HI",
            "Indonesian" to "ID",
            "Vietnamese" to "VI",
            "Thai" to "TH",
            "Malay" to "MS",
            "Bulgarian" to "BG",
            "Danish" to "DA",
            "Greek" to "EL",
            "Estonian" to "ET",
            "Finnish" to "FI",
            "Hungarian" to "HU",
            "Lithuanian" to "LT",
            "Latvian" to "LV",
            "Romanian" to "RO",
            "Slovak" to "SK",
            "Slovenian" to "SL",
            "Swedish" to "SV",
            "Norwegian" to "NB",
        )

        /**
         * DeepL's code, or a refusal.
         *
         * The old fallback took the first two letters of the name, so "Bengali"
         * was sent as BE (Belarusian) and "Filipino" as FI (Finnish): a chapter
         * came back in the wrong language. A provider that cannot do it should
         * say so.
         */
        fun targetCode(language: String): String = TARGETS[language]
            ?: throw IllegalStateException(
                "DeepL does not translate into $language. Pick another provider for it.",
            )

        fun sourceCode(language: String): String? =
            when (language) {
                "Japanese" -> "JA"
                "Korean" -> "KO"
                "Simplified Chinese" -> "ZH"
                "Traditional Chinese" -> "ZH"
                "English" -> "EN"
                "French" -> "FR"
                "German" -> "DE"
                "Spanish" -> "ES"
                "Italian" -> "IT"
                "Russian" -> "RU"
                else -> null
            }
    }
}
