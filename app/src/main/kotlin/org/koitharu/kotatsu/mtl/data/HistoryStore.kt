package org.koitharu.kotatsu.mtl.data

import org.koitharu.kotatsu.mtl.ai.PipelineLog
import org.koitharu.kotatsu.mtl.domain.HistoryEntry
import org.koitharu.kotatsu.mtl.domain.HistorySnapshot
import org.koitharu.kotatsu.mtl.model.Project
import java.io.File

/**
 * Undo history kept inside the project folder, so undo and redo survive closing
 * Lemon MTL.
 *
 * `<project>/history/index.json` names the entry files in stack order, and
 * `s-<hash>.json.gz` holds one scene each ([HistoryCodec]). Nothing else lives
 * there, so a project with history is still a folder a person can copy by hand,
 * and a project without one has no folder at all.
 *
 * The stored snapshots point at cleanup overlays and masks that are no longer
 * any page's current state. [read] returns those names, so the sweep that runs
 * when a project opens does not delete a file the first undo needs.
 */
class HistoryStore(private val projects: ProjectRepository) {

    data class Stored(
        val snapshot: HistorySnapshot,
        /** Cleanup overlay names the stored snapshots point at. */
        val cleanup: Set<String> = emptySet(),
        /** Mask names the stored snapshots point at. */
        val masks: Set<String> = emptySet(),
    )

    /**
     * Writes the two stacks, newest last, and drops every entry file the index
     * no longer names. An empty snapshot deletes the folder: a project without
     * history should not keep an empty directory behind.
     */
    @Synchronized
    fun write(project: Project, snapshot: HistorySnapshot) {
        // A project already in Trash must not get a new history folder in
        // Projects; restore() clears the deleting flag before this can run.
        if (projects.isDeleting(project.id)) return
        if (snapshot.isEmpty) {
            clear(project)
            return
        }
        val dir = folder(project).apply { mkdirs() }
        val keep = HashSet<String>()

        fun names(entries: List<HistoryEntry>): List<String> = entries.map { entry ->
            val bytes = HistoryCodec.encode(entry)
            val name = HistoryCodec.name(bytes)
            val file = File(dir, name)
            // The name is the hash of the bytes, so a same-named file should
            // already hold them. A kill mid-write can leave the right name with
            // a short body; it is rewritten rather than trusted for ever.
            if (!file.isFile || file.length() != bytes.size.toLong()) {
                writeAtomically(file, bytes)
            }
            keep += name
            name
        }

        val undo = names(snapshot.undo)
        val redo = names(snapshot.redo)
        writeAtomically(File(dir, HistoryCodec.INDEX), HistoryCodec.encodeIndex(undo, redo))
        dir.listFiles()?.forEach { file ->
            if (file.isFile && isEntryName(file.name) && file.name !in keep) file.delete()
        }
    }

    /**
     * Reads the stacks back. Any entry that is missing, garbled or from another
     * version discards the whole history rather than leaving a gap in the undo
     * timeline - a stack that skips a state undoes something the user never did.
     */
    @Synchronized
    fun read(project: Project): Stored? {
        val dir = folder(project)
        val indexFile = File(dir, HistoryCodec.INDEX)
        if (!indexFile.isFile) return null
        if (indexFile.length() > MAX_INDEX_BYTES) {
            PipelineLog.line("history: ${project.name} index is too large; ignored")
            return null
        }
        val index = runCatching { HistoryCodec.decodeIndex(indexFile.readBytes()) }.getOrNull()
        if (index == null) {
            PipelineLog.line("history: ${project.name} has an unreadable index; ignored")
            return null
        }
        val cleanup = HashSet<String>()
        val masks = HashSet<String>()

        fun load(names: List<String>): List<HistoryEntry>? = names.map { name ->
            val file = File(dir, name)
            val entry = if (
                isEntryName(name) && file.isFile && file.length() <= MAX_ENTRY_BYTES
            ) {
                HistoryCodec.decode(file.readBytes())?.let { sanitize(it, project.id) }
            } else {
                null
            }
            if (entry == null) {
                PipelineLog.line("history: ${project.name} entry $name is missing; ignored")
                return null
            }
            entry.project.pages.forEach { page ->
                page.cleanupFile?.let { cleanup += it }
                page.maskFile?.let { masks += it }
            }
            entry
        }

        val undo = load(index.undo) ?: return null
        val redo = load(index.redo) ?: return null
        return Stored(HistorySnapshot(undo, redo), cleanup, masks)
    }

    /**
     * The cleanup and mask names [snapshot] points at.
     *
     * The open sweep keeps a file only when a page or a history entry names it.
     * A stack restored from this session's memory has no folder to read those
     * names from, so it asks here instead.
     */
    fun references(snapshot: HistorySnapshot): Stored {
        val cleanup = HashSet<String>()
        val masks = HashSet<String>()
        (snapshot.undo + snapshot.redo).forEach { entry ->
            entry.project.pages.forEach { page ->
                page.cleanupFile?.let { cleanup += it }
                page.maskFile?.let { masks += it }
            }
        }
        return Stored(snapshot, cleanup, masks)
    }

    /** Deletes what this store wrote, and the folder when it is empty. */
    fun clear(project: Project) = clear(project.id)

    /** The same, for a project that is no longer open (and has no object here). */
    @Synchronized
    fun clear(projectId: String) {
        // The folder lives in Trash now; leave it (and the history it carries)
        // for a restore, and do not create an empty folder in Projects.
        if (projects.isDeleting(projectId)) return
        val dir = folder(projectId)
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile && (isEntryName(file.name) || file.name == HistoryCodec.INDEX)) {
                file.delete()
            }
        }
        dir.delete()
    }

    private fun folder(project: Project) = folder(project.id)

    private fun folder(projectId: String) = File(projects.directory(projectId), FOLDER)

    private fun isEntryName(name: String): Boolean =
        name.startsWith("s-") && name.endsWith(".json.gz") && '/' !in name && '\\' !in name

    /**
     * A history entry is a whole project snapshot and comes from a file on
     * shared storage: it must name only files inside the project and must not
     * carry a page size the canvas would allocate gigabytes for. An entry from
     * another project id would make Undo adopt that project and save into its
     * folder, so it is rejected too.
     */
    private fun sanitize(entry: HistoryEntry, projectId: String): HistoryEntry? {
        val project = entry.project
        if (project.id != projectId) return null
        val unsafe = project.pages.any { page ->
            !SceneFiles.isSafe(page.imageFile) ||
                page.cleanupFile?.let { !SceneFiles.isSafe(it) } == true ||
                page.maskFile?.let { !SceneFiles.isSafe(it) } == true
        }
        if (unsafe) return null
        val pages = project.pages.map { page ->
            page.copy(
                width = SceneFiles.clampEdge(page.width),
                height = SceneFiles.clampEdge(page.height),
            )
        }
        return entry.copy(project = project.copy(pages = pages))
    }

    /** A kill mid-write cannot leave a truncated index: it is renamed into place. */
    private fun writeAtomically(file: File, bytes: ByteArray) {
        replaceFile(file, bytes)
    }

    companion object {
        /** The folder inside a project, and the entry prefix inside an archive. */
        const val FOLDER = "history"

        /** A hand-edited or corrupt history file bigger than this is not read. */
        private const val MAX_INDEX_BYTES = 1L * 1024 * 1024
        private const val MAX_ENTRY_BYTES = 32L * 1024 * 1024
    }
}
