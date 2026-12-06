package org.koitharu.kotatsu.mtl.domain

/**
 * The positions a range field asks for, 1-based and inside `total`.
 *
 * `10-20` is ten through twenty, `3` is one position, and several go in with
 * commas, spaces or semicolons: `1-3, 7`. A range written backwards (`20-10`)
 * is the same range, and a number outside the list is pulled in rather than
 * ignored, because a typo at the end of a range should still select what the
 * user can see. Anything that is not a number or a pair is skipped, so one bad
 * token does not lose the rest of the field.
 */
fun parsePositions(input: String, total: Int): Set<Int> {
    if (total <= 0) return emptySet()
    val found = LinkedHashSet<Int>()
    for (raw in input.split(',', ';', ' ', '\t', '\n')) {
        val token = raw.trim()
        if (token.isEmpty()) continue
        val dash = token.indexOfFirst { it == '-' || it == '–' || it == '—' }
        if (dash > 0) {
            val first = token.substring(0, dash).trim().toIntOrNull() ?: continue
            val second = token.substring(dash + 1).trim().toIntOrNull() ?: continue
            val low = minOf(first, second).coerceIn(1, total)
            val high = maxOf(first, second).coerceIn(1, total)
            for (position in low..high) found += position
        } else {
            val only = token.toIntOrNull() ?: continue
            if (only in 1..total) found += only
        }
    }
    return found
}
