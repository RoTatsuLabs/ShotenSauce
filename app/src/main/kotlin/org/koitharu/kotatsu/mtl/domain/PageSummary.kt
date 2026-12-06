package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.Page

/**
 * The line under a page in the rail: how many text layers it has, how far the
 * translation got, and whether a cleanup overlay exists.
 *
 * A page with no text layers is not "partially translated" just because the
 * count is zero; only a layer with actual translation text counts. The cleanup
 * mention is about the overlay being present, not whether it is currently
 * visible on the canvas.
 */
fun pageLayerSummary(page: Page): String {
    val translated = page.text.count { it.translation.isNotBlank() }
    return buildString {
        append(pluralize(page.text.size, "text layer", "text layers"))
        when {
            page.text.isNotEmpty() && translated == page.text.size ->
                append(" · Translated")

            translated > 0 -> append(" · Partially translated")
        }
        if (page.cleanupFile != null) append(" · Cleanup layer")
    }
}
