package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.koitharu.kotatsu.mtl.model.Languages
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The web endpoint of Google Translate, which answers without a key or an account.
 * It is not a published API, so Google may limit or change it at any time.
 * Like the on-device translator it takes no instructions and sees one bubble at a time.
 */
class GoogleTranslator : Translator {
	override val label: String = "Google Translate"

	override suspend fun translate(
		texts: List<String>,
		sourceLanguage: String,
		targetLanguage: String,
		instructions: String,
		page: Bitmap?,
		reasoning: String,
		onStream: (Int) -> Unit,
	): List<String> = withContext(Dispatchers.IO) {
		val source = if (sourceLanguage == Languages.AUTO) "auto" else code(sourceLanguage)
		val target = code(targetLanguage)
		texts.map { text ->
			ensureActive()
			// Vertical Japanese and Chinese run on without spaces; other text wraps with them
			val joiner = if (text.any { it in '\u3040'..'\u30FF' || it in '\u4E00'..'\u9FFF' }) "" else " "
			val line = text.lines().joinToString(joiner) { it.trim() }.trim()
			if (line.isEmpty()) "" else request(line, source, target)
		}
	}

	override suspend fun listModels(): List<String> = emptyList()

	override suspend fun test(): String {
		val out = translate(listOf("こんにちは"), "Japanese", "English", "")
		return "OK · ${out.firstOrNull().orEmpty()}"
	}

	/** Google's own spelling of the few tags that differ. */
	private fun code(language: String): String = when (val tag = Languages.tag(language)) {
		"zh-Hans" -> "zh-CN"
		"zh-Hant" -> "zh-TW"
		"fil" -> "tl"
		else -> tag
	}

	private fun request(text: String, source: String, target: String): String {
		val url = URL("$ENDPOINT&sl=$source&tl=$target")
		val connection = url.openConnection() as HttpURLConnection
		return try {
			connection.requestMethod = "POST"
			connection.doOutput = true
			connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
			connection.connectTimeout = 20_000
			connection.readTimeout = 20_000
			connection.outputStream.use {
				it.write("q=${URLEncoder.encode(text, "UTF-8")}".toByteArray(Charsets.UTF_8))
			}
			val code = connection.responseCode
			check(code in 200..299) { "$code Google Translate refused the request" }
			val body = connection.inputStream.bufferedReader().use { it.readText() }
			// The first element lists the sentences, each starting with its translation
			Json.parseToJsonElement(body).jsonArray[0].jsonArray
				.joinToString("") { it.jsonArray[0].jsonPrimitive.content }
				.trim()
		} finally {
			connection.disconnect()
		}
	}

	private companion object {
		const val ENDPOINT = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t"
	}
}
