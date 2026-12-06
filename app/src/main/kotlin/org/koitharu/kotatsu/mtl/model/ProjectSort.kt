package org.koitharu.kotatsu.mtl.model

/**
 * How the project list is ordered. Newest first is what a fresh install shows,
 * because the last project is usually the one being worked on; the rest are a
 * deliberate choice and persist in `project_sort`. Last used is an option, not
 * the default: opening a project reorders the list under the user's finger.
 */
enum class ProjectSort(val label: String) {
    NEWEST("Newest first"),
    OLDEST("Oldest first"),
    LAST_USED("Last used first"),
    NAME_ASC("A \u2192 Z"),
    NAME_DESC("Z \u2192 A"),
    PAGES_DESC("Most pages"),
    PAGES_ASC("Fewest pages"),
    ;

    /** [projects] in this order; ties keep their incoming (newest) order. */
    fun sorted(projects: List<Project>): List<Project> = when (this) {
        // A scene written before the timestamp existed falls back to its
        // creation time, so an old project is not dumped at the bottom.
        LAST_USED -> projects.sortedByDescending {
            if (it.lastUsedAt > 0) it.lastUsedAt else it.createdAt
        }

        NEWEST -> projects.sortedByDescending { it.createdAt }
        OLDEST -> projects.sortedBy { it.createdAt }
        NAME_ASC -> projects.sortedBy { naturalKey(it.name) }
        NAME_DESC -> projects.sortedByDescending { naturalKey(it.name) }
        PAGES_DESC -> projects.sortedWith(
            compareByDescending<Project> { it.pages.size }.thenBy { naturalKey(it.name) },
        )
        PAGES_ASC -> projects.sortedWith(
            compareBy<Project> { it.pages.size }.thenBy { naturalKey(it.name) },
        )
    }

    /**
     * A case-insensitive key that orders embedded numbers by value: "Chapter 2"
     * comes before "Chapter 10", which a plain string compare gets backwards.
     * The same shape as `ImportRepository.naturalKey`, kept here because this
     * one is a pure model rule and has to be unit-testable on its own.
     */
    internal fun naturalKey(name: String): String {
        val out = StringBuilder()
        val digits = StringBuilder()
        fun flush() {
            if (digits.isEmpty()) return
            out.append(digits.toString().padStart(8, '0'))
            digits.setLength(0)
        }
        for (char in name.lowercase()) {
            if (char.isDigit()) {
                digits.append(char)
            } else {
                flush()
                out.append(char)
            }
        }
        flush()
        return out.toString()
    }
}
