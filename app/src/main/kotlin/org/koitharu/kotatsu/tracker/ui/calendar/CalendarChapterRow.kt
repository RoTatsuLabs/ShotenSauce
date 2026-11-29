package org.koitharu.kotatsu.tracker.ui.calendar

import androidx.room.ColumnInfo

/** A chapter of a favourite with the manga it belongs to, as the release calendar lists it. */
data class CalendarChapterRow(
	@ColumnInfo(name = "chapter_id") val chapterId: Long,
	@ColumnInfo(name = "manga_id") val mangaId: Long,
	@ColumnInfo(name = "chapter_title") val chapterTitle: String,
	@ColumnInfo(name = "number") val number: Float,
	@ColumnInfo(name = "volume") val volume: Int,
	@ColumnInfo(name = "upload_date") val uploadDate: Long,
	@ColumnInfo(name = "manga_title") val mangaTitle: String,
	@ColumnInfo(name = "cover_url") val coverUrl: String,
	@ColumnInfo(name = "source") val source: String,
)
