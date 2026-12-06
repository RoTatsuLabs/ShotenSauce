package org.koitharu.kotatsu.mtl.export

import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.Project

/**
 * Bubble text as a UTF-8 CSV that can survive a trip through a chatbot.
 *
 * Columns: `key,page,index,source,translation`. The `key` is
 * `<pageId>/<layerId>` and is what makes the round trip safe: rows may be
 * reordered or the `page`/`index` labels edited, and the translation still
 * lands on the layer it belongs to. Two fallbacks exist for files a chatbot
 * rebuilt: `page` + `index` (1-based, in layer order) and a unique `source`
 * match. Blank translations never overwrite anything.
 *
 * The translation guidance is written above the header as quoted `#` rows, so
 * one file carries both the sheet and the rules it was translated under. Those
 * rows are single cells, never a `source`/`translation` header, so the reader
 * below skips them and a re-import still lands on the right layers.
 */
object TranslationCsv {

    const val HEADER = "key,page,index,source,translation"

    /** The start of the app's own one-line prompt, not the user's guidance. */
    private const val GENERATED_PROMPT = "Lemon MTL translation sheet:"

    data class Row(
        val key: String,
        val page: String,
        val index: Int,
        val source: String,
        val translation: String,
    )

    data class ApplyResult(
        val project: Project,
        val applied: Int,
        val skipped: Int,
        /** The guidance rows the sheet carried, if any; see [instructionsOf]. */
        val instructions: String? = null,
    )

    fun write(
        project: Project,
        pages: List<Page>,
        instructions: String = project.instructions,
    ): String {
        val out = StringBuilder()
        // The one-line prompt makes the sheet self-describing; the user's own
        // guidance follows it verbatim, one quoted row per line.
        out.append(
            quote(
                "# Lemon MTL translation sheet: fill `translation` from `source` " +
                    "(${project.sourceLanguage} -> ${project.targetLanguage}). " +
                    "Keep `key` unchanged; leave a row blank when you cannot read it. " +
                    "Then give the user the file back, named `${project.name} translated.csv`.",
            ),
        ).append("\r\n")
        for (line in instructions.lines()) {
            val trimmed = line.trimEnd()
            if (trimmed.isBlank()) continue
            out.append(quote("# $trimmed")).append("\r\n")
        }
        out.append(HEADER).append("\r\n")
        for (page in pages) {
            page.text.forEachIndexed { index, layer ->
                out.append(quote("${page.id}/${layer.id}")).append(',')
                    .append(quote(page.label)).append(',')
                    .append(index + 1).append(',')
                    .append(quote(layer.source)).append(',')
                    .append(quote(layer.translation)).append("\r\n")
            }
        }
        return out.toString()
    }

    fun apply(project: Project, rows: List<Row>): ApplyResult {
        val byKey = HashMap<String, Pair<String, String>>()
        val byLabelIndex = HashMap<String, Pair<String, String>>()
        val bySource = HashMap<String, MutableList<Pair<String, String>>>()
        for (page in project.pages) {
            page.text.forEachIndexed { index, layer ->
                val target = page.id to layer.id
                byKey["${page.id}/${layer.id}"] = target
                byLabelIndex[labelKey(page.label, index)] = target
                val source = layer.source.trim()
                if (source.isNotEmpty()) bySource.getOrPut(source) { mutableListOf() } += target
            }
        }

        val translations = HashMap<Pair<String, String>, String>()
        var skipped = 0
        for (row in rows) {
            if (row.translation.isBlank()) {
                skipped++
                continue
            }
            val target = byKey[row.key]
                ?: byLabelIndex[labelKey(row.page, row.index - 1)]
                ?: bySource[row.source.trim()]?.singleOrNull()
            if (target == null) {
                skipped++
                continue
            }
            translations[target] = row.translation
        }
        if (translations.isEmpty()) return ApplyResult(project, 0, skipped)

        val pages = project.pages.map { page ->
            page.copy(
                text = page.text.map { layer ->
                    translations[page.id to layer.id]?.let { layer.copy(translation = it) } ?: layer
                },
            )
        }
        return ApplyResult(project.copy(pages = pages), translations.size, skipped)
    }

    private fun labelKey(label: String, index: Int): String = "${label.trim().lowercase()}\u0000$index"

    /**
     * The project a returned sheet belongs to, from its file name. The sheet
     * asks the chatbot for `<project> translated.csv`; the older
     * `<project>_translated.csv` and a plain `<project>.csv` name the same
     * project. A file named for nothing else is its own name.
     */
    fun projectNameOf(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
            .substringBeforeLast('.').trim()
        val suffix = listOf("_translated", " translated")
            .firstOrNull { base.endsWith(it, ignoreCase = true) }
        val withoutSuffix = if (suffix != null) {
            base.dropLast(suffix.length).trim()
        } else {
            base
        }
        return withoutSuffix.ifBlank { base }
    }

    /**
     * The guidance an exported sheet carries, as plain text, so the same file
     * can be read back as an instructions file.
     *
     * Only a quoted `#` row is guidance. The table rows have five cells and the
     * header is `key,page,…`, so neither can become guidance even when a
     * chatbot rewrites or reorders the file. The generated one-line prompt
     * (`# Lemon MTL translation sheet: …`) is the app's, not the user's, and is
     * skipped. Returns null when the sheet carries no guidance at all.
     */
    fun instructionsOf(text: String): String? {
        val lines = ArrayList<String>()
        for (record in parseRecords(text.removePrefix("\uFEFF"))) {
            // Stop at the table header: only the guidance block above it is the
            // file's instructions. Whole-cell comparison, so an instruction line
            // that merely mentions "source" does not end the block.
            val cells = record.map { it.trim().lowercase() }
            if (cells.contains("source") || cells.contains("translation")) break
            // One cell only: every table row has more, so it is never a candidate.
            if (record.size != 1) continue
            val cell = record[0].trim()
            if (!cell.startsWith("#")) continue
            val body = cell.removePrefix("#").trimStart()
            if (body.startsWith(GENERATED_PROMPT)) continue
            if (body.isBlank()) continue
            lines += body
        }
        return lines.joinToString("\n").ifBlank { null }
    }

    // ---- CSV ----------------------------------------------------------------

    private val DEFAULT_COLUMNS = listOf("key", "page", "index", "source", "translation")

    fun parse(text: String): List<Row> {
        val records = parseRecords(text.removePrefix("\uFEFF"))
        if (records.isEmpty()) return emptyList()

        // The header may sit below the instruction rows the writer puts first.
        // A row counts as the header only when a whole cell is `source` or
        // `translation`, so an instruction line that merely mentions them does
        // not qualify.
        val headerAt = records.indexOfFirst { record ->
            val cells = record.map { it.trim().lowercase() }
            cells.contains("translation") || cells.contains("source")
        }
        val hasHeader = headerAt >= 0
        val columns = if (hasHeader) {
            records[headerAt].map { it.trim().lowercase() }
        } else {
            DEFAULT_COLUMNS
        }
        val data = if (hasHeader) records.drop(headerAt + 1) else records

        fun column(vararg names: String): Int =
            names.firstNotNullOfOrNull { name -> columns.indexOf(name).takeIf { it >= 0 } } ?: -1

        val keyAt = column("key", "id")
        val pageAt = column("page", "page_label", "chapter", "page_name")
        val indexAt = column("index", "bubble", "bubble_index", "line", "order")
        val sourceAt = column("source", "source_text", "original", "japanese")
        val translationAt = column("translation", "translated", "target", "english")
        if (translationAt < 0) return emptyList()

        val rows = ArrayList<Row>(data.size)
        for (cells in data) {
            if (cells.all { it.isBlank() }) continue
            fun cell(at: Int): String = if (at in cells.indices) cells[at] else ""
            rows += Row(
                key = cell(keyAt),
                page = cell(pageAt),
                index = digits(cell(indexAt)),
                source = cell(sourceAt),
                translation = cell(translationAt),
            )
        }
        return rows
    }

    private fun digits(value: String): Int {
        val number = value.filter { it.isDigit() }
        return number.toIntOrNull() ?: 0
    }

    /** Minimal RFC 4180 reader: quotes, doubled quotes, embedded commas and newlines. */
    private fun parseRecords(text: String): List<List<String>> {
        val records = ArrayList<List<String>>()
        var record = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false

        fun endField() {
            record.add(field.toString())
            field.setLength(0)
        }

        fun endRecord() {
            endField()
            records.add(record)
            record = ArrayList()
        }

        var i = 0
        while (i < text.length) {
            val char = text[i]
            when {
                quoted -> when {
                    char == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                        field.append('"')
                        i++
                    }
                    char == '"' -> quoted = false
                    else -> field.append(char)
                }
                // A quote opens a quoted field only at its start. A stray quote
                // in unquoted text (a chatbot's own notes) is a literal, not
                // the start of a field that swallows the rest of the file.
                char == '"' && field.isEmpty() -> quoted = true
                char == '"' -> field.append(char)
                char == ',' -> endField()
                char == '\n' -> endRecord()
                char == '\r' -> Unit
                else -> field.append(char)
            }
            i++
        }
        if (field.isNotEmpty() || record.isNotEmpty()) endRecord()
        return records
    }

    private fun quote(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
}
