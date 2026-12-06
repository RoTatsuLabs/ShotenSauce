package org.koitharu.kotatsu.mtl.domain

/**
 * "1 page", "2 pages" — the app never shows "2 page(s)".
 *
 * The default plural is the singular plus an "s"; pass one where English
 * disagrees ("text box" -> "text boxes").
 */
fun pluralize(count: Int, singular: String, plural: String = singular + "s"): String =
    "$count ${if (count == 1) singular else plural}"
