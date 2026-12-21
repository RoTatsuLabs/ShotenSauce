package org.koitharu.kotatsu.reader.ui.pager

import android.graphics.RectF
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import org.koitharu.kotatsu.reader.ui.ScreenPart

/** What of the pages in this list is on the screen. */
internal fun RecyclerView.screenParts(): List<ScreenPart> = children
	.mapNotNull { (getChildViewHolder(it) as? BasePageHolder<*>)?.screenPart() }
	.toList()

/** Where [part] is on the screen now, in screen coordinates. */
internal fun RecyclerView.locate(part: ScreenPart): RectF? = children
	.firstNotNullOfOrNull { (getChildViewHolder(it) as? BasePageHolder<*>)?.locate(part) }
