package org.koitharu.kotatsu.mtl.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads an OpenAI-compatible `text/event-stream` and returns the concatenated
 * `delta.content` the model writes.
 *
 * One `data:` line holds one JSON event (a long one may be split across
 * several); a blank line ends the event and `data: [DONE]` ends the stream. A
 * chunk with no choices (a usage event) is skipped, and an `error` object is
 * thrown with the server's message. The result is the same text a
 * non-streaming reply puts under `choices[0].message.content`, so the caller
 * parses the JSON array exactly as before.
 */
object ChatStream {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun read(lines: Sequence<String>, onDelta: (String) -> Unit = {}): String {
        val content = StringBuilder()
        val event = StringBuilder()
        var done = false

        fun dispatch(): Boolean {
            if (event.isEmpty()) return false
            val text = event.toString().trim()
            event.setLength(0)
            if (text.isEmpty()) return false
            if (text == "[DONE]") return true
            val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                ?: return false
            (root["error"] as? JsonObject)?.let { error ->
                val message = (error["message"] as? JsonPrimitive)?.content
                    ?: (error["code"] as? JsonPrimitive)?.content
                    ?: "The provider reported an error."
                throw IllegalStateException(message.take(300))
            }
            val choices = root["choices"] as? JsonArray ?: return false
            val choice = choices.firstOrNull() as? JsonObject ?: return false
            val piece = ((choice["delta"] as? JsonObject)?.get("content") as? JsonPrimitive)?.content
                ?: ((choice["message"] as? JsonObject)?.get("content") as? JsonPrimitive)?.content
            if (!piece.isNullOrEmpty()) {
                content.append(piece)
                onDelta(piece)
            }
            return false
        }

        for (line in lines) {
            if (line.isEmpty()) {
                if (dispatch()) {
                    done = true
                    break
                }
            } else if (line.startsWith("data:")) {
                // A split event's data lines are joined by a newline, which is
                // whitespace between JSON tokens and harmless for the usual
                // single-line event.
                event.append(line.substring(5).trimStart()).append('\n')
            }
        }
        if (!done) dispatch()
        return content.toString()
    }
}
