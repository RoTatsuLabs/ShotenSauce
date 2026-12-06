package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gemini translation. The prompt mirrors koharu's translator: one request per
 * page, reading order preserved, the page image attached when vision is on.
 */
class GeminiTranslator(
    private val apiKey: String,
    private val model: String,
) : Translator {
    override val label: String = "Gemini"

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        instructions: String,
        page: Bitmap?,
        reasoning: String,
        @Suppress("UNUSED_PARAMETER") onStream: (Int) -> Unit,
    ): List<String> = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) return@withContext emptyList()
        if (apiKey.isBlank()) throw IllegalStateException("No Gemini API key is configured.")
        val pageImage = page?.let { downscale(it, MAX_IMAGE_EDGE) }

        // The same prompt every prompt-based provider gets; a second copy here
        // had already drifted from the shared one.
        val prompt = TranslationPrompt.build(
            texts = texts,
            sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
            instructions = instructions,
            withImage = pageImage != null,
        )

        val parts = buildJsonArray {
            add(buildJsonObject { put("text", prompt) })
            if (pageImage != null) {
                add(
                    buildJsonObject {
                        put(
                            "inline_data",
                            buildJsonObject {
                                put("mime_type", "image/jpeg")
                                put("data", Base64.encodeToString(jpegBytes(pageImage), Base64.NO_WRAP))
                            },
                        )
                    },
                )
            }
        }

        val body = buildJsonObject {
            put("contents", buildJsonArray { add(buildJsonObject { put("parts", parts) }) })
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", JsonPrimitive(0.2))
                    // Gemini 2.5 takes a token budget; Gemini 3 takes a named
                    // level. Off sends nothing, leaving the model default.
                    if (reasoning != Reasoning.OFF) {
                        put(
                            "thinkingConfig",
                            buildJsonObject {
                                if (model.contains("gemini-3")) {
                                    // 3 Pro only takes low/high; anything
                                    // above low is sent as high.
                                    val level = if (model.contains("pro") && reasoning != Reasoning.LOW) {
                                        Reasoning.HIGH
                                    } else {
                                        Reasoning.geminiLevel(reasoning)
                                    }
                                    put("thinkingLevel", JsonPrimitive(level))
                                } else {
                                    put("thinkingBudget", JsonPrimitive(Reasoning.geminiBudget(reasoning)))
                                }
                            },
                        )
                    }
                    put("responseMimeType", JsonPrimitive("application/json"))
                    put(
                        "responseSchema",
                        buildJsonObject {
                            put("type", JsonPrimitive("ARRAY"))
                            put("items", buildJsonObject { put("type", JsonPrimitive("STRING")) })
                        },
                    )
                },
            )
        }.toString()

        val response = post("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey", body)
        val root = json.parseToJsonElement(response) as JsonObject
        val candidates = root["candidates"] as? JsonArray
            ?: throw IllegalStateException("Gemini returned no candidates.")
        val first = candidates.firstOrNull() as? JsonObject
            ?: throw IllegalStateException("Gemini returned an empty response.")
        val content = first["content"] as? JsonObject
            ?: throw IllegalStateException("Gemini returned no content.")
        val responseParts = content["parts"] as? JsonArray
            ?: throw IllegalStateException("Gemini returned no parts.")
        val raw = ((responseParts.firstOrNull() as? JsonObject)?.get("text") as? JsonPrimitive)?.content
            ?: throw IllegalStateException("Gemini returned no text.")

        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val array = json.parseToJsonElement(cleaned) as? JsonArray
            ?: throw IllegalStateException("Gemini did not return a JSON array.")
        // Return exactly what the model said, minus a segment number it may
        // have echoed. Substituting the source for a missing line made a short
        // or blank answer look like a translation and bypassed the run's count
        // check; the caller decides.
        array.map { cleanTranslation((it as? JsonPrimitive)?.content?.trim().orEmpty()) }
    }

    override suspend fun test(): String = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw IllegalStateException("No Gemini API key is configured.")
        val body = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("parts", buildJsonArray { add(buildJsonObject { put("text", "Reply with the single word OK.") }) })
                        },
                    )
                },
            )
        }.toString()
        val response = post("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey", body)
        val root = json.parseToJsonElement(response) as? JsonObject ?: return@withContext response.take(200)
        val text = ((root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject)
            ?.let { it["content"] as? JsonObject }
            ?.let { it["parts"] as? JsonArray }
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.let { it["text"] as? JsonPrimitive }
            ?.content
        text ?: response.take(200)
    }

    private fun post(url: String, body: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.connectTimeout = 20_000
        connection.readTimeout = 120_000
        try {
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = connection.responseCode
            if (code in 200..299) {
                return connection.inputStream.bufferedReader().use { it.readText() }
            }
            val error = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            throw IllegalStateException("Gemini API error $code: ${error.take(400)}")
        } finally {
            connection.disconnect()
        }
    }

    private fun downscale(bitmap: Bitmap, edge: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= edge) return bitmap
        val scale = edge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun jpegBytes(bitmap: Bitmap): ByteArray {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, stream)
        return stream.toByteArray()
    }

    override suspend fun listModels(): List<String> = GeminiTranslator.listModels(apiKey)

    companion object {
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        private const val MAX_IMAGE_EDGE = 1280

        /** Models this key may call, for the Settings picker. */
        suspend fun listModels(apiKey: String): List<String> = withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) return@withContext emptyList()
            val url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000&key=$apiKey"
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            try {
                val code = connection.responseCode
                val body = if (code in 200..299) {
                    connection.inputStream.bufferedReader().use { it.readText() }
                } else {
                    val error = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    throw IllegalStateException("Gemini API error $code: ${error.take(300)}")
                }
                val root = TOLERANT_JSON.parseToJsonElement(body) as? JsonObject
                    ?: return@withContext emptyList()
                val models = root["models"] as? JsonArray ?: return@withContext emptyList()
                models.mapNotNull { entry ->
                    val model = entry as? JsonObject ?: return@mapNotNull null
                    val methods = model["supportedGenerationMethods"] as? JsonArray
                    val canGenerate = methods?.any { (it as? JsonPrimitive)?.content == "generateContent" } ?: true
                    if (!canGenerate) return@mapNotNull null
                    (model["name"] as? JsonPrimitive)?.content?.removePrefix("models/")
                }.filter { it.startsWith("gemini-") }.sorted()
            } finally {
                connection.disconnect()
            }
        }
    }
}
