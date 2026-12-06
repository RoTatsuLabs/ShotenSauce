package org.koitharu.kotatsu.mtl.export

/** The smallest and largest prefix width Settings → Pipeline offers. */
const val MIN_EXPORT_DIGITS = 0
const val MAX_EXPORT_DIGITS = 4

/** The prefix width on a fresh install. */
const val DEFAULT_EXPORT_DIGITS = 3

/**
 * The file name one rendered page gets inside an export: `001_Chapter 1.jpg`,
 * or `001.jpg` when Settings → Pipeline drops the original name. The number is
 * the page's place in the export, so a selection or a moved page renumbers in
 * the order the file is written; [digits] sets how wide the number is padded.
 *
 * At zero digits there is no page number at all, and the file is named after
 * the page: `Chapter 1.jpg`. That is the one case where [keepOriginalName] has
 * nothing to remove, so the name is used whether or not it is on.
 */
fun exportImageName(
    index: Int,
    label: String,
    extension: String,
    keepOriginalName: Boolean,
    digits: Int = DEFAULT_EXPORT_DIGITS,
): String {
    val name = safeExportLabel(label)
    val width = digits.coerceIn(MIN_EXPORT_DIGITS, MAX_EXPORT_DIGITS)
    if (width == 0) return "$name.$extension"
    val number = (index + 1).toString().padStart(width, '0')
    return if (keepOriginalName) {
        "${number}_$name.$extension"
    } else {
        "$number.$extension"
    }
}

/**
 * [name] with `_2`, `_3` … added when an earlier page already used it, so two
 * pages with the same name cannot overwrite each other or make a ZIP entry
 * collide. Only page names can repeat; a numbered export is already unique.
 */
fun uniqueExportName(name: String, used: MutableSet<String>): String {
    if (used.add(name)) return name
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val extension = if (dot > 0) name.substring(dot) else ""
    var number = 2
    while (true) {
        val candidate = "${base}_$number$extension"
        if (used.add(candidate)) return candidate
        number++
    }
}

/**
 * A page name with the characters Windows and Android refuse replaced, and a
 * blank one named `page`. A trailing dot is dropped: a file system reads it as
 * part of the extension.
 */
fun safeExportLabel(label: String): String {
    val trimmed = label.trim().trimEnd('.')
    val cleaned = trimmed.map { if (it in "<>:\"/\\|?*") '_' else it }.joinToString("")
    return cleaned.ifBlank { "page" }
}
