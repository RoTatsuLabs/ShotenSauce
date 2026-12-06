package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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
 * One client for every OpenAI-compatible chat API (OpenAI, DeepSeek,
 * OpenRouter, Groq, Mistral, xAI, Together and any custom base URL).
 *
 * The page image is not sent: most of these providers need a vision model and
 * a different request shape, and the surrounding text already carries the
 * continuity the prompt asks for.
 *
 * A **local endpoint** (`local = true`, created from the provider window's
 * *Local endpoint* button) is meant for a model running on the phone or the
 * LAN. It streams the answer, waits as long as the model needs with only an
 * inactivity timeout, retries nothing, and its Stop can cancel the request.
 */
class ChatTranslator(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val session: String = "",
    private val local: Boolean = false,
) : Translator {

    override val label: String = "Chat"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val stream = local
    private val readTimeoutMs = if (local) LOCAL_READ_TIMEOUT_MS else READ_TIMEOUT_MS

    /** OpenCode Go routes by session and asks clients to name themselves. */
    private val openCode: Boolean
        get() = baseUrl.contains("opencode.ai", ignoreCase = true)

    private fun prepare(connection: HttpURLConnection) {
        connection.setRequestProperty("User-Agent", USER_AGENT)
        if (openCode && session.isNotBlank()) {
            connection.setRequestProperty("x-opencode-session", session)
        }
    }

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        instructions: String,
        @Suppress("UNUSED_PARAMETER") page: Bitmap?,
        reasoning: String,
        onStream: (Int) -> Unit,
    ): List<String> = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) return@withContext emptyList()
        val prompt = TranslationPrompt.build(texts, sourceLanguage, targetLanguage, instructions)
        val body = buildJsonObject {
            put("model", model.ifBlank { "gpt-4o-mini" })
            // Reasoning endpoints (o1/o3/o4, GPT-5, DeepSeek reasoner) reject
            // a temperature other than the default; sending 0.2 made every
            // translation fail with a 400.
            if (!isReasoningModel(model)) put("temperature", 0.2)
            // OpenRouter nests the effort under "reasoning"; the other
            // OpenAI-compatible services take the flat reasoning_effort.
            if (reasoning != Reasoning.OFF) {
                if (baseUrl.contains("openrouter.ai")) {
                    put(
                        "reasoning",
                        buildJsonObject { put("effort", Reasoning.effort(reasoning)) },
                    )
                } else {
                    put("reasoning_effort", Reasoning.effort(reasoning))
                }
            }
            if (stream) put("stream", true)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", "You translate manga dialogue. Reply with a JSON array of strings only.")
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", prompt)
                })
            })
        }
        val response = post("/chat/completions", body.toString(), onStream)
        parseTranslations(response, texts.size)
    }

    override suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val response = get("/models")
            json.parseToJsonElement(response).jsonObject["data"]!!.jsonArray
                .mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }
                .sorted()
        }.onFailure {
            // An empty list in the picker reads as "this provider has no
            // models"; the log keeps the real reason.
            PipelineLog.line("models: the list could not be read: ${it.message}")
        }.getOrDefault(emptyList())
    }

    override suspend fun test(): String {
        val out = translate(listOf("こんにちは"), "Japanese", "English", "")
        return "OK · ${out.firstOrNull().orEmpty()}"
    }

    private suspend fun get(path: String): String {
        val connection = URL(normalizeBase() + path).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        if (apiKey.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer $apiKey")
        prepare(connection)
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = readTimeoutMs
        return try {
            readBody(connection)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * One POST. A streaming answer is assembled from the SSE deltas and
     * reported through [onStream] every few characters; a server that ignores
     * `stream` and answers with JSON is read as before.
     *
     * The request is cancelled through the connection: the pipeline's Stop
     * cancels the coroutine, and the blocked read would otherwise wait for the
     * timeout (there is no total timeout for a local endpoint, so that wait
     * could be the rest of the model's answer).
     */
    private suspend fun post(
        path: String,
        body: String,
        onStream: (Int) -> Unit = {},
    ): String {
        val connection = URL(normalizeBase() + path).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        if (apiKey.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer $apiKey")
        prepare(connection)
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = readTimeoutMs
        // A Stop that arrives before the request does not need a socket.
        currentCoroutineContext().ensureActive()
        // The read below blocks its thread, so a cancelled job does not reach
        // its finally until the socket answers. A watcher child suspended on
        // awaitCancellation runs its finally the moment the job is cancelled,
        // which closes the connection; Stop then returns at once instead of
        // waiting out the timeout (a local endpoint has no total limit).
        val watcher = CoroutineScope(currentCoroutineContext()).launch(
            start = CoroutineStart.UNDISPATCHED,
        ) {
            try {
                awaitCancellation()
            } finally {
                connection.disconnect()
            }
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val text = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("$code ${text.take(300)}")
            }
            if (stream && connection.contentType?.contains("text/event-stream", ignoreCase = true) == true) {
                var received = 0
                var notified = 0
                val content = connection.inputStream
                    .bufferedReader(Charsets.UTF_8)
                    .useLines { lines ->
                        ChatStream.read(lines) { piece ->
                            received += piece.length
                            if (received - notified >= STREAM_PROGRESS_CHARS) {
                                notified = received
                                onStream(received)
                            }
                        }
                    }
                if (notified < received) onStream(received)
                if (content.isBlank()) {
                    throw IllegalStateException("The provider streamed no text.")
                }
                return content
            }
            return extractContent(
                connection.inputStream.bufferedReader().use { it.readText() },
            )
        } catch (error: Throwable) {
            // The disconnect used to cancel the read arrives as a socket
            // failure; the coroutine is already cancelled, and the pipeline
            // must see that, not a retryable network error.
            currentCoroutineContext().ensureActive()
            throw error
        } finally {
            watcher.cancel()
            connection.disconnect()
        }
    }

    /** The model's text, from the JSON envelope a non-streaming reply uses. */
    private fun extractContent(response: String): String =
        runCatching {
            json.parseToJsonElement(response).jsonObject["choices"]!!.jsonArray[0]
                .jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        }.getOrNull() ?: throw IllegalStateException("The provider returned an unexpected response.")

    private fun readBody(connection: HttpURLConnection): String {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) error("$code ${text.take(300)}")
        return text
    }

    private fun normalizeBase(): String = baseUrl.cleanCredential().trimEnd('/')

    private fun isReasoningModel(id: String): Boolean {
        // OpenRouter and friends prefix the id with the vendor: the model's own
        // name is what decides, or `openai/o3-mini` was sent a temperature it
        // rejects.
        val name = id.lowercase().substringAfterLast('/')
        return name.startsWith("o1") || name.startsWith("o3") || name.startsWith("o4") ||
            name.contains("gpt-5") || name.contains("gpt5") ||
            name.contains("reasoner") || name.contains("deepseek-r1")
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000

        /**
         * A page is one request, and a reasoning model can spend the better part
         * of a minute thinking before it writes the array — measured 26 s for
         * eleven lines on Hy4 flash Free, and 62 s for thirty lines on
         * deepseek-v4.1-flash. The old 20 s read cut that answer off mid-flight,
         * and 90 s failed a slower page; the read waits three minutes, which
         * one page's segments should never need.
         */
        const val READ_TIMEOUT_MS = 180_000

        /**
         * A local model has no total limit; this is the longest silence that
         * still counts as alive. With streaming the gap is a token, so ten
         * minutes only fires for a server that died or never started.
         */
        const val LOCAL_READ_TIMEOUT_MS = 600_000

        /** How many characters arrive between progress updates on the strip. */
        const val STREAM_PROGRESS_CHARS = 24

        val USER_AGENT = "LemonMTL/${org.koitharu.kotatsu.mtl.BuildConfig.VERSION_NAME}"
    }
}
