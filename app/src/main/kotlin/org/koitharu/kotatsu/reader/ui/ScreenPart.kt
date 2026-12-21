package org.koitharu.kotatsu.reader.ui

import android.graphics.Rect

/** The part of one page that is on the screen, in the page's own pixels. */
data class ScreenPart(val chapterId: Long, val pageId: Long, val crop: Rect)
