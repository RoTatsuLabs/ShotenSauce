package org.koitharu.kotatsu.mtl.ai

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import org.koitharu.kotatsu.mtl.model.Languages
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Translation on the phone with Google ML Kit: no account and no key. A
 * language's model (about 30 MB) is downloaded the first time it is needed and
 * works offline after that. Translating between two languages that are not
 * English goes through English, which ML Kit does by itself.
 *
 * It takes no instructions, so a glossary and the previous page's lines do not
 * reach it, and it sees each speech bubble on its own. Expect plainer, more
 * literal sentences than a chat model gives.
 */
class MlKitTranslator : Translator {
	override val label: String = "On-device"

	override suspend fun translate(
		texts: List<String>,
		sourceLanguage: String,
		targetLanguage: String,
		instructions: String,
		page: Bitmap?,
		reasoning: String,
		onStream: (Int) -> Unit,
	): List<String> {
		if (texts.isEmpty()) return emptyList()
		val target = languageOf(targetLanguage)
			?: throw IllegalStateException("On-device translation does not support $targetLanguage.")
		val source = if (sourceLanguage == Languages.AUTO) {
			detect(texts)
		} else {
			languageOf(sourceLanguage)
				?: throw IllegalStateException("On-device translation does not support $sourceLanguage.")
		}
		if (source == target) return texts

		val translator = Translation.getClient(
			TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build(),
		)
		try {
			translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
			// Vertical Japanese and Chinese run on without spaces; other text wraps with them
			val joiner = if (source == TranslateLanguage.JAPANESE || source == TranslateLanguage.CHINESE) "" else " "
			return texts.map { text ->
				val line = text.lines().joinToString(joiner) { it.trim() }.trim()
				if (line.isEmpty()) "" else translator.translate(line).await()
			}
		} finally {
			translator.close()
		}
	}

	override suspend fun listModels(): List<String> = emptyList()

	override suspend fun test(): String =
		"Ready. A language's model downloads the first time it is used, then works offline."

	/**
	 * The language most of the page is written in, from its own text. Short lines
	 * often leave the identifier undecided; then the script gives the answer, and
	 * Latin letters count as English.
	 */
	private suspend fun detect(texts: List<String>): String {
		val joined = texts.joinToString(" ")
		val identifier = LanguageIdentification.getClient()
		val tag = try {
			identifier.identifyLanguage(joined).await()
		} finally {
			identifier.close()
		}
		TranslateLanguage.fromLanguageTag(tag.substringBefore('-'))?.let { return it }
		return when {
			joined.any { it in '\uAC00'..'\uD7AF' } -> TranslateLanguage.KOREAN
			joined.any { it in '\u3040'..'\u30FF' } -> TranslateLanguage.JAPANESE
			joined.any { it in '\u4E00'..'\u9FFF' } -> TranslateLanguage.CHINESE
			else -> TranslateLanguage.ENGLISH
		}
	}

	private fun languageOf(name: String): String? =
		TranslateLanguage.fromLanguageTag(Languages.tag(name).substringBefore('-'))

	private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
		addOnSuccessListener { continuation.resume(it) }
		addOnFailureListener { continuation.resumeWithException(it) }
		addOnCanceledListener { continuation.cancel() }
	}
}
