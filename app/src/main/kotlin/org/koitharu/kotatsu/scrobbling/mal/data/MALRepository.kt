package org.koitharu.kotatsu.scrobbling.mal.data

import android.content.Context
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.parsers.util.json.getStringOrNull
import org.koitharu.kotatsu.parsers.util.json.toStringSet
import org.koitharu.kotatsu.parsers.util.json.mapJSONNotNull
import org.koitharu.kotatsu.parsers.util.parseJson
import org.koitharu.kotatsu.scrobbling.common.data.BaseScrobblerRepository
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblerStorage
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.scrobbling.common.data.deleteRemote
import org.koitharu.kotatsu.scrobbling.common.data.randomBase64Url
import org.koitharu.kotatsu.scrobbling.common.domain.isTitleMatch
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerManga
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaInfo
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerTitleType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaStatus
import org.koitharu.kotatsu.scrobbling.common.domain.model.cleanAltNames
import org.koitharu.kotatsu.scrobbling.common.domain.model.stringList
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerMangaType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerUser
import org.koitharu.kotatsu.scrobbling.common.domain.model.TrackerListEntry
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

private const val REDIRECT_URI = "kotatsu://mal-auth"
private const val BASE_WEB_URL = "https://myanimelist.net"
private const val BASE_API_URL = "https://api.myanimelist.net/v2"
private const val LIST_PAGE_SIZE = 100
private const val MANGA_PAGE_SIZE = 20
private val NOVEL_MEDIA_TYPES = setOf("novel", "light_novel")

@Singleton
class MALRepository @Inject constructor(
	@ApplicationContext context: Context,
	@ScrobblerType(ScrobblerService.MAL) okHttp: Lazy<OkHttpClient>,
	@ScrobblerType(ScrobblerService.MAL) storage: ScrobblerStorage,
	db: MangaDatabase,
	private val settings: AppSettings,
) : BaseScrobblerRepository(ScrobblerService.MAL, okHttp, storage, db) {

	private val clientId = context.getString(R.string.mal_clientId)
	private val codeVerifier: String by lazy { randomBase64Url(50) }

	override val oauthUrl: String
		get() = "$BASE_WEB_URL/v1/oauth2/authorize?" +
			"response_type=code" +
			"&client_id=$clientId" +
			"&redirect_uri=$REDIRECT_URI" +
			"&code_challenge=$codeVerifier" +
			"&code_challenge_method=plain"

	override suspend fun authorize(code: String?) {
		val body = FormBody.Builder()
		if (code != null) {
			body.add("client_id", clientId)
			body.add("grant_type", "authorization_code")
			body.add("code", code)
			body.add("redirect_uri", REDIRECT_URI)
			body.add("code_verifier", codeVerifier)
		} else {
			body.add("client_id", clientId)
			body.add("grant_type", "refresh_token")
			body.add("refresh_token", checkNotNull(storage.refreshToken))
		}
		val request = Request.Builder()
			.post(body.build())
			.url("${BASE_WEB_URL}/v1/oauth2/token")

		val response = okHttp.newCall(request.build()).await().parseJson()
		storage.accessToken = response.getString("access_token")
		storage.refreshToken = response.getString("refresh_token")
	}

	override suspend fun loadUser(): ScrobblerUser {
		val request = Request.Builder()
			.get()
			.url("${BASE_API_URL}/users/@me")
		val response = okHttp.newCall(request.build()).await().parseJson()
		return MALUser(response).also { storage.user = it }
	}

	override suspend fun deleteRate(entity: ScrobblingEntity) {
		okHttp.deleteRemote("$BASE_API_URL/manga/${entity.targetId}/my_list_status")
	}

	/**
	 * MAL's search has no media type parameter, so the type is filtered out of each page here. That
	 * makes a page yield fewer than [MANGA_PAGE_SIZE] items, which the caller's offset-based paging
	 * absorbs by re-requesting the overlap and de-duplicating.
	 */
	override suspend fun findManga(query: String, offset: Int, type: ScrobblerMangaType): List<ScrobblerManga> {
		val url = BASE_API_URL.toHttpUrl().newBuilder()
			.addPathSegment("manga")
			.addQueryParameter("offset", offset.toString())
			.addQueryParameter("limit", MANGA_PAGE_SIZE.toString())
			.addQueryParameter("nsfw", "true")
			.addQueryParameter("fields", "media_type,main_picture,alternative_titles,start_date,num_chapters")
			// WARNING! MAL API throws a 400 when the query is over 64 characters
			.addQueryParameter("q", query.take(64))
			.build()
		val request = Request.Builder().url(url).get().build()
		val response = okHttp.newCall(request).await().parseJson()
		check(response.has("data")) { "Invalid response: \"$response\"" }
		val data = response.getJSONArray("data")
		return data.mapJSONNotNull { jo ->
			val mediaType = jo.optJSONObject("node")?.getStringOrNull("media_type")
			// unknown media_type counts as a comic so nothing silently disappears from both tabs
			if ((mediaType in NOVEL_MEDIA_TYPES) != type.isNovel) return@mapJSONNotNull null
			jsonToManga(jo, query)
		}
	}

	override suspend fun getMangaInfo(id: Long): ScrobblerMangaInfo =
		ScrobblerMangaInfo(
			getManga(
				id,
				"synopsis,num_chapters,genres,alternative_titles,authors{first_name,last_name},status,start_date,mean,nsfw,media_type",
			),
		)

	override suspend fun createRate(mangaId: Long, scrobblerMangaId: Long): Boolean {
		// MAL has no create endpoint, only a blind PUT that would zero the score and force "reading",
		// so an entry already on the website has to be picked up before it gets written over.
		findExistingRate(scrobblerMangaId)?.let {
			saveRate(it, mangaId, scrobblerMangaId)
			return true
		}
		val body = FormBody.Builder()
			.add("status", "reading")
			.add("score", "0")
		val url = mangaUrl(scrobblerMangaId).addQueryParameter("fields", "synopsis")
		putListStatus(mangaId, scrobblerMangaId, body, url)
		return false
	}

	override suspend fun refreshRate(entity: ScrobblingEntity): ScrobblingEntity {
		val response = getManga(entity.targetId, "my_list_status")
		return saveRate(response.getJSONObject("my_list_status"), entity.mangaId, entity.targetId)
	}

	override suspend fun updateRate(rateId: Int, mangaId: Long, chapter: Int) {
		val body = FormBody.Builder()
			.add("num_chapters_read", chapter.toString())
		putListStatus(mangaId, rateId.toLong(), body)
	}

	override suspend fun updateRate(
		rateId: Int,
		mangaId: Long,
		rating: Float,
		status: String?,
		comment: String?,
		setStartDate: Boolean,
		setFinishDate: Boolean,
		chapter: Int?,
	) {
		val body = FormBody.Builder()
			.add("status", status.toString())
			.add("score", rating.toInt().toString())
			.add("comments", comment.orEmpty())
		if (chapter != null) {
			body.add("num_chapters_read", chapter.toString())
		}
		if (setStartDate) {
			body.add("start_date", LocalDate.now().toString())
		}
		if (setFinishDate) {
			body.add("finish_date", LocalDate.now().toString())
		}
		putListStatus(mangaId, rateId.toLong(), body)
	}

	/** `null` when the series is not on the user's list yet, in which case MAL omits `my_list_status`. */
	private suspend fun findExistingRate(scrobblerMangaId: Long): JSONObject? =
		getManga(scrobblerMangaId, "my_list_status").optJSONObject("my_list_status")

	private fun mangaUrl(id: Long): HttpUrl.Builder = BASE_API_URL.toHttpUrl().newBuilder()
		.addPathSegment("manga")
		.addPathSegment(id.toString())

	private suspend fun getManga(id: Long, fields: String): JSONObject {
		val url = mangaUrl(id).addQueryParameter("fields", fields).build()
		return okHttp.newCall(Request.Builder().url(url).get().build()).await().parseJson()
	}

	/** Writes [body] to the user's list on the website and stores the entry MAL answers with. */
	private suspend fun putListStatus(
		mangaId: Long,
		targetId: Long,
		body: FormBody.Builder,
		url: HttpUrl.Builder = mangaUrl(targetId),
	) {
		val request = Request.Builder()
			.url(url.addPathSegment("my_list_status").build())
			.put(body.build())
			.build()
		saveRate(okHttp.newCall(request).await().parseJson(), mangaId, targetId)
	}

	private suspend fun saveRate(
		json: JSONObject,
		mangaId: Long,
		scrobblerMangaId: Long,
	): ScrobblingEntity {
		val entity = ScrobblingEntity(
			scrobbler = ScrobblerService.MAL.id,
			id = scrobblerMangaId.toInt(),
			mangaId = mangaId,
			targetId = scrobblerMangaId,
			// MAL omits empty fields from my_list_status, so every field must be optional
			status = json.getStringOrNull("status").orEmpty(),
			chapter = json.optInt("num_chapters_read"),
			comment = json.getStringOrNull("comments"),
			rating = (json.optDouble("score", 0.0).toFloat() / 10f).coerceIn(0f, 1f),
		)
		db.getScrobblingDao().upsert(entity)
		return entity
	}

	override suspend fun loadList(): List<TrackerListEntry> {
		val result = ArrayList<TrackerListEntry>()
		var offset = 0
		while (true) {
			val url = BASE_API_URL.toHttpUrl().newBuilder()
				.addPathSegment("users")
				.addPathSegment("@me")
				.addPathSegment("mangalist")
				.addQueryParameter("offset", offset.toString())
				.addQueryParameter("limit", LIST_PAGE_SIZE.toString())
				.addQueryParameter("nsfw", "true")
				.addQueryParameter(
					"fields",
					"list_status,media_type,main_picture,alternative_titles,start_date,num_chapters",
				)
				.build()
			val response = okHttp.newCall(Request.Builder().url(url).get().build()).await().parseJson()
			check(response.has("data")) { "Invalid response: \"$response\"" }
			val data = response.getJSONArray("data")
			for (i in 0 until data.length()) {
				val item = data.getJSONObject(i)
				val status = item.optJSONObject("list_status")
				result.add(
					TrackerListEntry(
						manga = jsonToManga(item, ""),
						status = status?.getStringOrNull("status"),
						chapter = status?.optInt("num_chapters_read") ?: 0,
					),
				)
			}
			if (data.length() < LIST_PAGE_SIZE || !response.optJSONObject("paging").let { it != null && it.has("next") }) break
			offset += data.length()
		}
		return result
	}

	private fun jsonToManga(json: JSONObject, sourceTitle: String): ScrobblerManga {
		val node = json.getJSONObject("node")
		val title = node.getString("title")
		val alt = node.optJSONObject("alternative_titles")
		val primaryTitles = listOfNotNull(title, alt?.getStringOrNull("en"), alt?.getStringOrNull("ja"))
		val titles = primaryTitles + alt?.optJSONArray("synonyms")?.toStringSet().orEmpty()
		val chosenName = selectTitle(title, alt)
		return ScrobblerManga(
			id = node.getLong("id"),
			name = chosenName,
			altName = alt?.getStringOrNull("ja")?.takeIf { it != chosenName },
			cover = node.optJSONObject("main_picture")?.getStringOrNull("large"),
			url = "$BASE_WEB_URL/manga/${node.getLong("id")}",
			isBestMatch = isTitleMatch(sourceTitle, primaryTitles),
			kind = node.getStringOrNull("media_type"),
			year = node.getStringOrNull("start_date")?.take(4)?.toIntOrNull(),
			chapters = node.optInt("num_chapters").takeIf { it > 0 },
			primaryTitles = primaryTitles,
			titles = titles,
		)
	}

	private fun ScrobblerMangaInfo(json: JSONObject): ScrobblerMangaInfo {
		val title = json.getString("title")
		val alt = json.optJSONObject("alternative_titles")
		val name = selectTitle(title, alt)
		val authors = ArrayList<String>()
		val authorArray = json.optJSONArray("authors")
		if (authorArray != null) {
			for (i in 0 until authorArray.length()) {
				val node = authorArray.optJSONObject(i)?.optJSONObject("node") ?: continue
				val full = listOfNotNull(node.getStringOrNull("first_name"), node.getStringOrNull("last_name"))
					.joinToString(" ").trim()
				if (full.isNotEmpty()) {
					authors.add(full)
				}
			}
		}
		return ScrobblerMangaInfo(
			id = json.getLong("id"),
			name = name,
			cover = json.optJSONObject("main_picture")?.getStringOrNull("large").orEmpty(),
			url = "$BASE_WEB_URL/manga/${json.getLong("id")}",
			descriptionHtml = json.getStringOrNull("synopsis").orEmpty(),
			totalChapters = json.optInt("num_chapters"),
			genres = json.optJSONArray("genres").stringList("name"),
			altNames = cleanAltNames(
				name,
				listOfNotNull(alt?.getStringOrNull("en"), alt?.getStringOrNull("ja")),
				alt?.optJSONArray("synonyms").stringList(),
			),
			authors = authors.distinct(),
			status = when (json.optString("status")) {
				"finished" -> ScrobblerMangaStatus.FINISHED
				"currently_publishing" -> ScrobblerMangaStatus.ONGOING
				"not_yet_published" -> ScrobblerMangaStatus.UPCOMING
				"on_hiatus" -> ScrobblerMangaStatus.PAUSED
				"discontinued" -> ScrobblerMangaStatus.CANCELLED
				else -> null
			},
			year = json.optString("start_date").take(4).toIntOrNull() ?: 0,
			score = json.optDouble("mean", 0.0).toFloat(),
			isAdult = json.optString("nsfw") == "black",
			type = when (json.optString("media_type")) {
				"manga" -> ScrobblerTitleType.MANGA
				"manhwa" -> ScrobblerTitleType.MANHWA
				"manhua" -> ScrobblerTitleType.MANHUA
				"novel", "light_novel" -> ScrobblerTitleType.NOVEL
				"one_shot" -> ScrobblerTitleType.ONE_SHOT
				"doujinshi" -> ScrobblerTitleType.DOUJINSHI
				else -> null
			},
		)
	}

	private fun selectTitle(defaultTitle: String, alt: JSONObject?): String = settings.trackerTitleLanguage.select(
		english = alt?.getStringOrNull("en"),
		romaji = defaultTitle,
		native = alt?.getStringOrNull("ja"),
		default = defaultTitle,
		fallback = defaultTitle,
	)

	@Suppress("FunctionName")
	private fun MALUser(json: JSONObject) = ScrobblerUser(
		id = json.getLong("id"),
		nickname = json.getString("name"),
		avatar = json.getStringOrNull("picture"),
		service = ScrobblerService.MAL,
	)
}
