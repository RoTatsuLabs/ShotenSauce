package org.koitharu.kotatsu.wrapped.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.TreeSet
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turns a user's reading sessions into the numbers behind Wrapped. It is plain Kotlin on purpose:
 * no database, no Android, so every rule below can be checked on a desk with made-up sessions.
 */
object WrappedCalculator {

	private const val TOP_TITLES = 5
	private const val TOP_GENRES = 5
	private const val NEW_GENRES = 3
	private const val COLLAGE = 10

	private val NIGHT_HOURS = setOf(22, 23, 0, 1, 2)
	private val EARLY_HOURS = setOf(4, 5, 6, 7, 8)

	private val MINUTE = TimeUnit.MINUTES.toMillis(1)

	/**
	 * @param allSessions every session ever recorded, not only [year]: "new titles" and "new genres"
	 * only make sense against what came before.
	 * @param tagsOf tag names of a title; an unknown title simply has none.
	 */
	fun calculate(
		year: Int,
		allSessions: List<WrappedSession>,
		tagsOf: (Long) -> Collection<String>,
		zone: ZoneId,
		today: LocalDate,
		isNovel: (Long) -> Boolean = { false },
	): WrappedData {
		val yearStart = LocalDate.of(year, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
		val yearEnd = LocalDate.of(year + 1, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
		val sessions = allSessions.filter { it.startedAt in yearStart until yearEnd && it.duration > 0L }

		var total = 0L
		var chapters = 0
		var pages = 0
		var novelDuration = 0L
		var novelChapters = 0
		var longestSession = 0L
		var longestSessionTitle = 0L
		var firstAt = Long.MAX_VALUE
		var firstTitle = 0L
		val monthly = LongArray(12)
		val hourly = LongArray(24)
		val weekday = LongArray(7)
		val perDay = HashMap<LocalDate, Long>()
		val perTitle = LinkedHashMap<Long, LongArray>() // duration, chapters, pages
		val daysPerTitle = HashMap<Long, HashSet<LocalDate>>()
		val chaptersPerTitleDay = HashMap<Pair<Long, LocalDate>, Int>()
		for (s in sessions) {
			total += s.duration
			chapters += s.chapters
			// A novel has no pages to turn, so its page count would only inflate the comic number
			if (isNovel(s.mangaId)) {
				novelDuration += s.duration
				novelChapters += s.chapters
			} else {
				pages += s.pages
			}
			if (s.duration > longestSession) {
				longestSession = s.duration
				longestSessionTitle = s.mangaId
			}
			if (s.startedAt < firstAt) {
				firstAt = s.startedAt
				firstTitle = s.mangaId
			}
			val local = Instant.ofEpochMilli(s.startedAt).atZone(zone)
			val day = local.toLocalDate()
			monthly[day.monthValue - 1] += s.duration
			weekday[day.dayOfWeek.value - 1] += s.duration
			perDay[day] = (perDay[day] ?: 0L) + s.duration
			val t = perTitle.getOrPut(s.mangaId) { LongArray(3) }
			t[0] += s.duration
			t[1] += s.chapters.toLong()
			t[2] += s.pages.toLong()
			daysPerTitle.getOrPut(s.mangaId) { HashSet() } += day
			val key = s.mangaId to day
			chaptersPerTitleDay[key] = (chaptersPerTitleDay[key] ?: 0) + s.chapters
			spreadOverHours(s, zone, hourly)
		}

		val novelTitles = perTitle.keys.count(isNovel)
		val novelShare = if (total > 0L) novelDuration.toFloat() / total else 0f

		val firstEver = HashMap<Long, Long>()
		for (s in allSessions) {
			val known = firstEver[s.mangaId]
			if (known == null || s.startedAt < known) firstEver[s.mangaId] = s.startedAt
		}
		val newTitles = perTitle.keys.count { (firstEver[it] ?: Long.MAX_VALUE) >= yearStart }

		val topTitles = perTitle.entries
			.sortedWith(compareByDescending<Map.Entry<Long, LongArray>> { it.value[0] }.thenBy { it.key })
			.take(TOP_TITLES)
			.map { WrappedTitle(it.key, it.value[0], it.value[1].toInt(), it.value[2].toInt()) }

		val collage = perTitle.entries
			.sortedWith(compareByDescending<Map.Entry<Long, LongArray>> { it.value[0] }.thenBy { it.key })
			.take(COLLAGE)
			.map { it.key }

		// The title that kept pulling the reader back: most different days, then most time
		val rewind = perTitle.keys.maxWithOrNull(
			compareBy<Long> { daysPerTitle[it]?.size ?: 0 }
				.thenBy { perTitle[it]?.get(0) ?: 0L }
				.thenByDescending { it },
		)

		val best = perDay.entries.maxWithOrNull(compareBy<Map.Entry<LocalDate, Long>> { it.value }.thenByDescending { it.key })
		val binge = chaptersPerTitleDay.entries.maxWithOrNull(
			compareBy<Map.Entry<Pair<Long, LocalDate>, Int>> { it.value }.thenByDescending { it.key.first },
		)

		val genres = genreShares(perTitle, tagsOf)
		val before = HashSet<String>()
		for (id in allSessions.asSequence().filter { it.startedAt < yearStart }.map { it.mangaId }.distinct()) {
			tagsOf(id).forEach { before += it.trim().lowercase() }
		}
		val newGenres = genres
			.filter { it.name.lowercase() !in before }
			.take(NEW_GENRES)
			.map { it.name }

		val daysInYear = LocalDate.of(year, 12, 31).dayOfYear
		val daysElapsed = if (year == today.year) today.dayOfYear else daysInYear
		val dayLevels = (1..12).map { month ->
			val length = LocalDate.of(year, month, 1).lengthOfMonth()
			(1..length).map { d -> levelOf(perDay[LocalDate.of(year, month, d)] ?: 0L) }
		}

		val activeDays = perDay.size
		val longestStreak = longestRun(perDay.keys)
		val night = share(hourly, NIGHT_HOURS, total)
		val early = share(hourly, EARLY_HOURS, total)
		val weekend = if (total > 0L) {
			(weekday[DayOfWeek.SATURDAY.value - 1] + weekday[DayOfWeek.SUNDAY.value - 1]).toFloat() / total
		} else {
			0f
		}
		val averageSession = if (sessions.isNotEmpty()) total / sessions.size else 0L
		val (persona, personaValue) = pickPersona(
			night = night,
			early = early,
			weekend = weekend,
			averageSession = averageSession,
			longestStreak = longestStreak,
			activeDays = activeDays,
			daysElapsed = daysElapsed,
			newTitles = newTitles,
			titlesRead = perTitle.size,
			novelShare = novelShare,
		)

		return WrappedData(
			year = year,
			totalDuration = total,
			chapters = chapters,
			pages = pages,
			sessionCount = sessions.size,
			titlesRead = perTitle.size,
			newTitles = newTitles,
			activeDays = activeDays,
			daysElapsed = daysElapsed,
			longestStreak = longestStreak,
			longestSession = longestSession,
			monthlyDuration = monthly.toList(),
			busiestMonth = indexOfMax(monthly),
			topTitles = topTitles,
			topGenres = genres.take(TOP_GENRES),
			newGenres = newGenres,
			dayLevels = dayLevels,
			busiestDay = DayOfWeek.of(indexOfMax(weekday) + 1),
			peakHour = indexOfMax(hourly),
			hourlyDuration = hourly.toList(),
			persona = persona,
			personaValue = personaValue,
			novelDuration = novelDuration,
			novelChapters = novelChapters,
			novelTitles = novelTitles,
			collage = collage,
			rewindTitle = rewind ?: 0L,
			rewindDays = rewind?.let { daysPerTitle[it]?.size } ?: 0,
			firstAt = if (sessions.isEmpty()) 0L else firstAt,
			firstTitle = if (sessions.isEmpty()) 0L else firstTitle,
			longestSessionTitle = longestSessionTitle,
			bestDay = best?.key?.toEpochDay() ?: 0L,
			bestDayDuration = best?.value ?: 0L,
			bingeTitle = binge?.takeIf { it.value > 0 }?.key?.first ?: 0L,
			bingeChapters = binge?.value ?: 0,
		)
	}

	/**
	 * First match wins, so the order is the order of how unusual each habit is. The second value is
	 * the one number the persona text quotes back to the reader.
	 */
	fun pickPersona(
		night: Float,
		early: Float,
		weekend: Float,
		averageSession: Long,
		longestStreak: Int,
		activeDays: Int,
		daysElapsed: Int,
		newTitles: Int,
		titlesRead: Int,
		novelShare: Float = 0f,
	): Pair<WrappedPersona, Int> = when {
		novelShare >= 0.50f -> WrappedPersona.BOOKWORM to percent(novelShare)
		night >= 0.40f -> WrappedPersona.NIGHT_OWL to percent(night)
		early >= 0.35f -> WrappedPersona.EARLY_BIRD to percent(early)
		averageSession >= 40 * MINUTE -> WrappedPersona.MARATHONER to (averageSession / MINUTE).toInt()
		longestStreak >= 21 || (daysElapsed > 0 && activeDays * 100 / daysElapsed >= 60) ->
			WrappedPersona.DEVOTEE to longestStreak

		weekend >= 0.55f -> WrappedPersona.WEEKEND to percent(weekend)
		newTitles >= 30 && titlesRead > 0 && newTitles * 100 / titlesRead >= 50 -> WrappedPersona.EXPLORER to newTitles
		else -> WrappedPersona.STEADY to activeDays
	}

	/** Reading time per tag. A title with three tags gives each a third, so shares add up to one. */
	private fun genreShares(
		perTitle: Map<Long, LongArray>,
		tagsOf: (Long) -> Collection<String>,
	): List<WrappedGenre> {
		val names = HashMap<String, String>()
		val time = HashMap<String, Double>()
		var tagged = 0.0
		for ((id, v) in perTitle) {
			val tags = tagsOf(id).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
			if (tags.isEmpty()) continue
			val part = v[0].toDouble() / tags.size
			tagged += v[0]
			for (tag in tags) {
				val key = tag.lowercase()
				names.putIfAbsent(key, tag)
				time[key] = (time[key] ?: 0.0) + part
			}
		}
		if (tagged <= 0.0) return emptyList()
		return time.entries
			.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
			.map { WrappedGenre(names.getValue(it.key), it.value.roundToInt().toLong(), (it.value / tagged).toFloat()) }
	}

	/** A session that runs past the top of the hour counts towards both hours it touched. */
	internal fun spreadOverHours(s: WrappedSession, zone: ZoneId, hours: LongArray) {
		var cursor = s.startedAt
		val end = s.startedAt + s.duration
		var guard = 0
		while (cursor < end && guard++ < 72) {
			val local = Instant.ofEpochMilli(cursor).atZone(zone)
			val nextHour = local.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli()
			val chunk = min(end, nextHour) - cursor
			if (chunk <= 0L) break
			hours[local.hour] += chunk
			cursor += chunk
		}
	}

	/** Length of the longest run of consecutive calendar days. */
	internal fun longestRun(days: Collection<LocalDate>): Int {
		var longest = 0
		var run = 0
		var previous: LocalDate? = null
		for (day in TreeSet(days)) {
			run = if (previous != null && previous.plusDays(1) == day) run + 1 else 1
			if (run > longest) longest = run
			previous = day
		}
		return longest
	}

	/** `0` nothing, then four steps for a quick look, a sitting, a long one and a binge. */
	internal fun levelOf(duration: Long): Int = when {
		duration <= 0L -> 0
		duration < 15 * MINUTE -> 1
		duration < 45 * MINUTE -> 2
		duration < 90 * MINUTE -> 3
		else -> 4
	}

	private fun share(hourly: LongArray, hours: Set<Int>, total: Long): Float {
		if (total <= 0L) return 0f
		return hours.sumOf { hourly[it] }.toFloat() / total
	}

	private fun percent(share: Float) = (share * 100f).roundToInt()

	/** First index of the largest value, so a tie goes to the earlier month, day or hour. */
	private fun indexOfMax(values: LongArray): Int {
		var best = 0
		for (i in values.indices) if (values[i] > values[best]) best = i
		return best
	}
}
