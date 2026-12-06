package org.koitharu.kotatsu.mtl.domain

/**
 * What to call one text box in a list the user is about to delete.
 *
 * The translation is what the page shows, so it names the box; before a
 * translation exists the source does, and an empty box — a box the user drew and
 * has not filled yet — is "Text 3", by the position it has in the page.
 */
fun textBoxLabel(
    translation: String,
    source: String,
    index: Int,
    limit: Int = 28,
): String {
    val text = translation.trim().ifBlank { source.trim() }
    if (text.isEmpty()) return "Text ${index + 1}"
    val oneLine = text.replace('\n', ' ').replace('\r', ' ')
    return if (oneLine.length <= limit) oneLine else oneLine.take(limit - 1).trimEnd() + "…"
}
