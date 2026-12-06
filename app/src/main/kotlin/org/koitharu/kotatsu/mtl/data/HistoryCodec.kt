package org.koitharu.kotatsu.mtl.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.mtl.domain.HistoryEntry
import org.koitharu.kotatsu.mtl.model.Project
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * The bytes of one stored history entry, and the index that orders them.
 *
 * An entry is the scene as gzipped JSON - about an eighth of the plain text on
 * a page of dialogue - and its file name is the SHA-256 of those bytes. So a
 * step that returns to a state already stored costs no new file, and pruning is
 * "delete whatever the index no longer names".
 *
 * Both the project folder and an exported project archive use these bytes, so
 * an exported history reads back exactly as it was written.
 */
object HistoryCodec {

    const val VERSION = 1

    /** The only non-entry file in a `history/` folder. */
    const val INDEX = "index.json"

    /** A scene bigger than this on disk is not one of ours; refuse to inflate it. */
    const val MAX_ENTRY_BYTES = 8 * 1024 * 1024

    private val json = Json { encodeDefaults = true }

    @Serializable
    private data class Stored(
        val version: Int = VERSION,
        val project: Project,
        val selected: List<String> = emptyList(),
    )

    /** The order of the stacks: file names, oldest first. */
    @Serializable
    data class Index(
        val version: Int = VERSION,
        val undo: List<String> = emptyList(),
        val redo: List<String> = emptyList(),
    )

    fun encode(entry: HistoryEntry): ByteArray {
        val text = json.encodeToString(
            Stored.serializer(),
            Stored(project = entry.project, selected = entry.selected),
        )
        return gzip(text.toByteArray(Charsets.UTF_8))
    }

    /** Null when the bytes are not one of ours, of another version, or too big. */
    fun decode(bytes: ByteArray): HistoryEntry? = runCatching {
        val text = gunzip(bytes) ?: return null
        val stored = json.decodeFromString(Stored.serializer(), text.toString(Charsets.UTF_8))
        if (stored.version != VERSION) return null
        HistoryEntry(stored.project, stored.selected)
    }.getOrNull()

    /** `s-<hash>.json.gz`: the same state always gets the same name. */
    fun name(encoded: ByteArray): String = "s-" + digest(encoded).take(16) + ".json.gz"

    fun encodeIndex(undo: List<String>, redo: List<String>): ByteArray =
        json.encodeToString(Index.serializer(), Index(undo = undo, redo = redo))
            .toByteArray(Charsets.UTF_8)

    fun decodeIndex(bytes: ByteArray): Index? = runCatching {
        val index = json.decodeFromString(Index.serializer(), bytes.toString(Charsets.UTF_8))
        if (index.version != VERSION) null else index
    }.getOrNull()

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte) }

    private fun gzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }

    /**
     * Inflates at most [MAX_ENTRY_BYTES]. A gzip bomb is a few kilobytes that
     * claims a gigabyte; the cap makes it a failed entry instead.
     */
    private fun gunzip(bytes: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > MAX_ENTRY_BYTES) return null
            }
        }
        return out.toByteArray()
    }
}
