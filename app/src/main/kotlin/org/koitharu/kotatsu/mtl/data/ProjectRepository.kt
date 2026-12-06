package org.koitharu.kotatsu.mtl.data

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.provider.MediaStore
import android.util.LruCache
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.ai.PipelineLog
import org.koitharu.kotatsu.mtl.domain.StageMerge
import org.koitharu.kotatsu.mtl.model.Project
import org.koitharu.kotatsu.mtl.model.Stage
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.newId
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Projects live in phone storage under `Lemon MTL/Projects/<Project Name>/`:
 *   project.json            the editable scene
 *   pages/<file>            imported artwork
 *   cleanup/<pageId>-<t>.png inpainting overlay
 *   masks/<pageId>-<t>.png  the fill's text mask
 *
 * That folder is plain files, is visible to a file manager, and survives
 * uninstalling the app. Writing there needs "All files access" on Android 11+;
 * until it is granted (or on an older phone without the storage permission) the
 * app falls back to the private folder it used before and migrates everything
 * the first time access is available.
 *
 * The folder is named after the project, so renaming a project renames its
 * folder; a clash gets " (2)".
 */
class ProjectRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    /** project id -> folder, so renames and saves do not rescan the tree. */
    private val folders = ConcurrentHashMap<String, File>()

    /**
     * Projects whose folder is being (or has been) moved to Trash or Archived.
     * A run that was cancelled a moment ago may still deliver a page save; that
     * save must not resolve a fresh folder and recreate the project after the
     * move. [restore] and [restoreArchived] remove the id again.
     */
    private val deleting = ConcurrentHashMap.newKeySet<String>()

    /** True while a project's folder is moving out of Projects, or after it has. */
    fun isDeleting(projectId: String): Boolean = projectId in deleting

    @Volatile
    private var migrated = false

    @Volatile
    private var straysMoved = false

    @Volatile
    private var noMediaEnsured = false

    private val imageCache = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun hasPublicAccess(): Boolean = PhoneStorage.hasAccess(context)

    fun storageDescription(): String =
        if (hasPublicAccess()) "Phone storage / Lemon MTL" else "App-private storage (temporary)"

    /**
     * The folder the app owns: `Lemon MTL/` in phone storage, or the app's own
     * files directory until access is granted. Projects go in `Projects/` under
     * it, exports in `Exports/`, fonts in `Fonts/` — one list of what is what.
     */
    fun storageRoot(): File =
        if (hasPublicAccess()) PhoneStorage.root(context).apply { mkdirs() } else context.filesDir

    /**
     * The translation guidance ("optional guidance") as plain files the user can
     * edit: one per profile in `Lemon MTL/Instructions/<profile>.txt` beside the
     * project folders, or the private copy until file access is granted. One
     * folder for the app, not one per project.
     */
    fun instructionsDir(): File = File(storageRoot(), INSTRUCTIONS_DIR).apply { mkdirs() }

    /** Where an earlier build kept its single guidance file. */
    private fun legacyInstructionsFile(): File = File(storageRoot(), "Instructions.txt")

    /**
     * Brings earlier guidance into the profile folder: the one file an earlier
     * build kept at `Lemon MTL/Instructions.txt` becomes `Default.txt` (a
     * rename, not a copy), and profiles created in the private folder before
     * file access was granted are copied out. Idempotent, so it runs at launch
     * and on every resume.
     */
    fun migrateInstructions() {
        val legacy = legacyInstructionsFile()
        if (legacy.isFile) {
            val target = instructionFile(DEFAULT_INSTRUCTION_PROFILE)
            if (!target.exists()) {
                if (runCatching { legacy.renameTo(target) }.getOrDefault(false)) {
                    PipelineLog.line("storage: moved Instructions.txt into Instructions/")
                } else {
                    // A rename can fail across a mount; the text still has to survive.
                    runCatching { target.writeText(legacy.readText().removePrefix("\uFEFF"), Charsets.UTF_8) }
                }
            }
        }
        // Profiles made before the grant live in the private folder; copy them
        // out now that they can sit beside the projects. Never overwrite one
        // already in public storage.
        if (hasPublicAccess()) {
            val privateDir = File(context.filesDir, INSTRUCTIONS_DIR)
            val publicDir = instructionsDir()
            privateDir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val target = File(publicDir, file.name)
                if (!target.exists()) runCatching { file.copyTo(target, overwrite = false) }
            }
        }
    }

    /** The profiles on disk, by file name, sorted for a stable list. */
    fun instructionProfiles(): List<String> =
        instructionsDir().listFiles()
            ?.filter { it.isFile && it.extension.equals("txt", ignoreCase = true) }
            ?.map { it.nameWithoutExtension }
            ?.sortedBy { it.lowercase() }
            ?: emptyList()

    fun readInstructions(profile: String): String? {
        val file = instructionFile(profile)
        if (!file.isFile) return null
        return runCatching { file.readText().removePrefix("\uFEFF") }.getOrNull()
    }

    fun writeInstructions(profile: String, text: String) {
        runCatching { instructionFile(profile).writeText(text, Charsets.UTF_8) }
    }

    /**
     * Renames a profile's file. Returns the name it ended up with (a profile
     * name is a file name, so it is cleaned like one), or null when there is
     * nothing to rename or the name is taken.
     */
    fun renameInstructionProfile(from: String, to: String): String? {
        val source = instructionFile(from)
        if (!source.isFile) return null
        val target = instructionFile(to)
        if (target.absolutePath == source.absolutePath) return source.nameWithoutExtension
        if (target.exists()) return null
        return if (runCatching { source.renameTo(target) }.getOrDefault(false)) {
            target.nameWithoutExtension
        } else {
            null
        }
    }

    fun deleteInstructionProfile(profile: String) {
        runCatching { instructionFile(profile).delete() }
    }

    /** A profile's file; the name is cleaned so it cannot leave the folder. */
    private fun instructionFile(profile: String): File {
        val name = profile.trim()
            .map { if (it in "<>:\"/\\|?*" || it.isISOControl()) '_' else it }
            .joinToString("")
            .trim()
            .trimEnd('.')
            .ifBlank { DEFAULT_INSTRUCTION_PROFILE }
            .take(60)
        return File(instructionsDir(), "$name.txt")
    }

    private fun root(): File {
        if (!hasPublicAccess()) return File(context.filesDir, "projects").apply { mkdirs() }
        val public = PhoneStorage.root(context).apply { mkdirs() }
        ensureNoMedia(public)
        // Projects live in their own folder now, beside Exports and Fonts, so
        // the app's root stays a short list of what it owns.
        val projects = File(public, PROJECTS).apply { mkdirs() }
        adoptStrays(public, projects)
        migrateLegacy(projects)
        return projects
    }

    /**
     * Moves project folders an earlier build left in `Lemon MTL/` itself into
     * `Lemon MTL/Projects/`, once per process. Only a folder holding a
     * `project.json` is a project; `Exports`, `Fonts` and the app's own files
     * stay where they are.
     */
    private fun adoptStrays(public: File, projects: File) {
        if (straysMoved) return
        straysMoved = true
        public.listFiles()?.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            if (dir.name == PROJECTS || dir.name == TRASH || dir.name == ARCHIVED ||
                dir.name == "Exports" || dir.name == "Fonts"
            ) {
                return@forEach
            }
            if (!File(dir, "project.json").isFile) return@forEach
            val target = uniqueFolder(projects, dir.name)
            runCatching {
                if (dir.renameTo(target)) {
                    PipelineLog.line("storage: moved ${dir.name} into Projects")
                }
            }
        }
    }

    /**
     * Keeps the project tree out of the gallery.
     *
     * `.nomedia` makes the media scanner skip the whole folder, pages and
     * cleanup overlays included. Rows an earlier scan already added are removed
     * from MediaStore here (the file itself is untouched), and the scanner is
     * pointed at the marker so the folder is revisited.
     */
    private fun ensureNoMedia(publicRoot: File) {
        if (noMediaEnsured) return
        noMediaEnsured = true
        val marker = File(publicRoot, ".nomedia")
        runCatching { if (!marker.exists()) marker.createNewFile() }
        runCatching { purgeIndexed(publicRoot) }
        runCatching {
            MediaScannerConnection.scanFile(context, arrayOf(marker.absolutePath), null, null)
        }
    }

    /** Drops MediaStore rows for images inside [root]; the files stay. */
    private fun purgeIndexed(root: File) {
        val prefix = root.absolutePath + File.separator
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATA)
        context.contentResolver.query(collection, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndex(MediaStore.Images.Media._ID)
            val pathColumn = cursor.getColumnIndex(MediaStore.Images.Media.DATA)
            if (idColumn < 0 || pathColumn < 0) return
            while (cursor.moveToNext()) {
                val path = cursor.getString(pathColumn) ?: continue
                if (!path.startsWith(prefix)) continue
                runCatching {
                    context.contentResolver.delete(
                        ContentUris.withAppendedId(collection, cursor.getLong(idColumn)),
                        null,
                        null,
                    )
                }
            }
        }
    }

    /** Copies older private projects into the public folder, once per process. */
    private fun migrateLegacy(target: File) {
        if (migrated) return
        synchronized(this) {
            if (migrated) return
            // Read what is already in the public root *before* copying: checking
            // only the in-memory map made every app start copy the same legacy
            // project again, under " (2)", " (3)", … with the same id.
            scanInto(target)
            val legacy = File(context.filesDir, "projects")
            // A trash folder made before the storage grant lives in the private
            // tree, where the public bin cannot see it. Move it across so a
            // deleted project can still be restored.
            val privateTrash = File(context.filesDir, TRASH)
            if (privateTrash.isDirectory) {
                privateTrash.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                    val destination = File(trashRoot(), dir.name)
                    if (destination.exists()) return@forEach
                    val moved = runCatching { dir.renameTo(destination) }.getOrDefault(false) ||
                        runCatching {
                            dir.copyRecursively(destination, overwrite = false) &&
                                dir.deleteRecursively()
                        }.getOrDefault(false)
                    if (moved) PipelineLog.line("storage: moved ${dir.name} into the recycle bin")
                }
            }
            // Archived folders made before the grant need the same move; a
            // finished project must not vanish when the public tree takes over.
            val privateArchived = File(context.filesDir, ARCHIVED)
            if (privateArchived.isDirectory) {
                privateArchived.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                    val destination = File(archivedRoot(), dir.name)
                    if (destination.exists()) return@forEach
                    val moved = runCatching { dir.renameTo(destination) }.getOrDefault(false) ||
                        runCatching {
                            dir.copyRecursively(destination, overwrite = false) &&
                                dir.deleteRecursively()
                        }.getOrDefault(false)
                    if (moved) PipelineLog.line("storage: moved ${dir.name} into the archive")
                }
            }
            // A copied backup must not resurrect a project the user deleted or
            // archived after the grant: the Projects folder is gone, but the
            // private copy would come back as a new row on every start.
            val hiddenIds = (trashRoot().listFiles()?.toList().orEmpty() +
                archivedRoot().listFiles()?.toList().orEmpty())
                .filter { it.isDirectory }
                .mapNotNull { dir ->
                    File(dir, "project.json").takeIf { it.isFile }?.let { decodeScene(it)?.id }
                }
                .toHashSet()
            val targetPath = target.absolutePath + File.separator
            if (legacy.isDirectory) {
                legacy.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                    val source = File(dir, "project.json").takeIf { it.isFile } ?: return@forEach
                    val project = decodeScene(source) ?: return@forEach
                    if (project.id in hiddenIds) return@forEach
                    // "Already migrated" means the id resolves to a folder
                    // inside the public root. A project that was created or
                    // opened before the grant is still mapped to its private
                    // folder in `folders`, and treating that as done is why it
                    // disappeared from the list once access was granted.
                    val existing = folders[project.id]
                    val alreadyPublic = existing != null && existing.isDirectory &&
                        existing.absolutePath.startsWith(targetPath)
                    if (alreadyPublic) return@forEach
                    val destination = uniqueFolder(target, safeName(project.name))
                    // Copy rather than move: the private tree stays as a backup.
                    val copied = runCatching { dir.copyRecursively(destination, overwrite = false) }
                        .getOrDefault(false)
                    if (copied) {
                        folders[project.id] = destination
                        PipelineLog.line("storage: copied ${project.name} into phone storage")
                    }
                }
            }
            // A mapping that still points into the private tree now resolves to
            // a project the public list cannot see; drop it so `directory`
            // rebuilds the path under the public root.
            val legacyPath = legacy.absolutePath + File.separator
            folders.keys.removeIf { key ->
                folders[key]?.absolutePath?.startsWith(legacyPath) == true
            }
            migrated = true
        }
    }

    fun directory(projectId: String): File {
        folders[projectId]?.let { if (it.isDirectory) return it }
        // A project in Trash or Archived must not be given a fresh folder in
        // Projects by a late read or save; restore() puts it back.
        if (projectId in deleting) return File(root(), projectId)
        scan()
        folders[projectId]?.let { return it }
        return File(root(), projectId).apply { mkdirs() }
    }

    private fun scan() = scanInto(root())

    private fun scanInto(dir: File) {
        dir.listFiles()?.filter { it.isDirectory }?.forEach { folder ->
            val file = File(folder, "project.json")
            if (!file.isFile) return@forEach
            val project = decodeScene(file) ?: return@forEach
            // Two folders can share an id after a hand copy; keep the first
            // live mapping, which is the row `list()` shows first, so a delete
            // or save acts on the same folder the user sees. A mapping whose
            // folder no longer exists is stale and must be replaced.
            val existing = folders[project.id]
            if (existing == null || !existing.isDirectory) folders[project.id] = folder
        }
    }

    fun list(): List<Project> = root().listFiles()
        ?.filter { it.isDirectory }
        ?.mapNotNull { dir -> read(dir) }
        // Two folders can share an id only if an older build duplicated them;
        // showing both would break list keys, so keep one.
        ?.distinctBy { it.id }
        ?.sortedByDescending { it.createdAt }
        ?: emptyList()

    fun read(dir: File): Project? {
        val file = File(dir, "project.json")
        if (!file.isFile) return null
        val project = decodeScene(file) ?: return null
        val unsafe = project.pages.any { page ->
            !SceneFiles.isSafe(page.imageFile) ||
                page.cleanupFile?.let { !SceneFiles.isSafe(it) } == true ||
                page.maskFile?.let { !SceneFiles.isSafe(it) } == true
        }
        if (unsafe) {
            PipelineLog.line("project ${dir.name}: file name outside the project, skipped")
            return null
        }
        // A page is drawn into a bitmap of its stated size, so a corrupt scene
        // claiming 60,000 px would allocate gigabytes on open. Keep the sheet it
        // says it is, but never past what a scan can be.
        val clamped = project.copy(
            pages = project.pages.map { page ->
                val width = SceneFiles.clampEdge(page.width)
                val height = SceneFiles.clampEdge(page.height)
                if (width == page.width && height == page.height) page else page.copy(width = width, height = height)
            },
        )
        return clamped
    }

    fun read(projectId: String): Project? = read(directory(projectId))

    /**
     * Records that [projectId] was opened, without touching anything else.
     *
     * The project is re-read under the repository lock and only its timestamp
     * is replaced, so this cannot write a stale list snapshot over a page a run
     * is saving at the same moment. A project that is gone, or whose stored
     * stamp is already newer, is left alone.
     */
    fun touch(projectId: String, at: Long = System.currentTimeMillis()) = synchronized(this) {
        if (projectId in deleting) return@synchronized
        val folder = folders[projectId] ?: return@synchronized
        val stored = read(folder) ?: return@synchronized
        if (stored.lastUsedAt >= at) return@synchronized
        save(stored.copy(lastUsedAt = at))
    }

    /**
     * Sets the project-list "translated" mark.
     *
     * Re-reads the scene under the lock like [touch], so marking a project on
     * the list cannot write a stale snapshot over a page a run is saving. The
     * mark is manual: it stays until the user clears it.
     */
    fun setTranslated(projectId: String, translated: Boolean): Boolean = synchronized(this) {
        if (projectId in deleting) return@synchronized false
        val folder = folders[projectId] ?: return@synchronized false
        val stored = read(folder) ?: return@synchronized false
        if (stored.translated == translated) return@synchronized true
        save(stored.copy(translated = translated))
        true
    }

    /**
     * Saves one page into the project as it stands on disk.
     *
     * A run works on its own copy of the project; writing that whole copy back
     * after every page would overwrite anything the user typed in another page
     * while the run was going. Only the page the stage produced is written.
     */
    /**
     * Writes what one stage changed into the page as it stands on disk.
     *
     * Returns the page that was written, or null when the project or the page
     * could not be read, so a caller marking the page finished can tell the
     * difference between saved and lost.
     *
     * [previous] is the page as the run saw it before the stage. A field the
     * user changed in the meantime is kept: the run must not overwrite an edit
     * typed while the stage was working, which is why a translation typed
     * during the provider call survives the answer.
     */
    fun savePage(projectId: String, incoming: Page, stage: Stage, previous: Page?): Page? = synchronized(this) {
        if (projectId in deleting) return@synchronized null
        val stored = read(projectId)
        val current = stored?.pages?.firstOrNull { it.id == incoming.id }
        if (stored == null || current == null) {
            PipelineLog.line("savePage: ${incoming.label} not saved, the project could not be read")
            return@synchronized null
        }
        val merged = mergeStage(current, incoming, previous, stage)
        save(
            stored.copy(
                // A run on a project that is not on screen is still using it,
                // and must move it to the top of a "last used" list.
                lastUsedAt = System.currentTimeMillis(),
                pages = stored.pages.map { if (it.id == incoming.id) merged else it },
            ),
        )
        merged
    }

    /** What [stage] is allowed to change; everything else stays as the user left it. */
    private fun mergeStage(current: Page, incoming: Page, previous: Page?, stage: Stage): Page =
        when (stage) {
            // Detection rebuilds the page's analysis, so its page is the page.
            Stage.DETECTION -> incoming

            // Masking owns the page mask, and nothing else.
            Stage.MASKING -> current.copy(maskFile = incoming.maskFile)

            // OCR owns source and translation; the user's box, typography and
            // a translation typed while it ran stay.
            Stage.OCR -> current.copy(
                text = StageMerge.text(current.text, incoming.text, previous?.text, source = true),
                status = incoming.status,
            )

            // Translation owns the words only.
            Stage.TRANSLATION -> current.copy(
                text = StageMerge.text(current.text, incoming.text, previous?.text, source = false),
                status = incoming.status,
            )

            // Inpainting owns the overlay, and settles a frame the translation
            // cut to its text after the fill, without touching the words.
            Stage.INPAINTING -> current.copy(
                text = StageMerge.layout(current.text, incoming.text, previous?.text),
                cleanupFile = incoming.cleanupFile,
                status = incoming.status,
            )
        }

    fun create(name: String): Project {
        // The folder name is the project's name, so a clash gets " (2)" in both
        // places; two projects with the same display name were otherwise
        // indistinguishable in the list.
        val dir = uniqueFolder(root(), safeName(name.ifBlank { "Untitled" }))
        val now = System.currentTimeMillis()
        val project = Project(
            id = newId("p"),
            name = dir.name,
            createdAt = now,
            lastUsedAt = now,
        )
        folders[project.id] = dir
        save(project)
        return project
    }

    /** An empty folder for a project imported from an archive. */
    fun newFolder(name: String): File = uniqueFolder(root(), safeName(name))

    /**
     * Removes a folder an import created and then could not fill. It never
     * became a project, so it is deleted rather than moved to the recycle bin,
     * where `trash()` (which needs a readable scene) could never show it.
     */
    fun discard(dir: File) {
        folders.entries.removeIf { it.value.absolutePath == dir.absolutePath }
        runCatching { dir.deleteRecursively() }
    }

    fun register(project: Project, dir: File) {
        folders[project.id] = dir
    }

    fun save(project: Project) {
        // A close racing a delete must not create the folder again; delete()
        // adds the id before touching the folder and keeps it until restore().
        if (project.id in deleting) return
        synchronized(this) {
            if (project.id in deleting) return
            val dir = ensureFolderName(project)
            // The folder is the project's name: a clash becomes " (2)" there,
            // and the scene must say the same or exports and rows disagree.
            val stored = if (project.name == dir.name) project else project.copy(name = dir.name)
            val file = File(dir, "project.json")
            replaceFile(file, json.encodeToString(Project.serializer(), stored).toByteArray())
        }
    }

    /** Renames the folder when the project name changed; the folder *is* the name. */
    private fun ensureFolderName(project: Project): File {
        val dir = directory(project.id)
        val desired = safeName(project.name)
        if (dir.name == desired) return dir
        val target = uniqueFolder(root(), desired, dir)
        if (runCatching { dir.renameTo(target) }.getOrDefault(false)) {
            folders[project.id] = target
            return target
        }
        return dir
    }

    /**
     * A project moved out of Projects, with the name it had and when it went.
     * [folder] is the folder inside [trashRoot]. 
     */
    data class Trashed(
        val folder: File,
        val name: String,
        val deletedAt: Long,
        val pages: Int,
        val translated: Boolean = false,
    )

    /** Where deleted projects wait, beside Projects in the app's tree. */
    fun trashRoot(): File = File(storageRoot(), TRASH).apply { mkdirs() }

    /**
     * Removes a project from the list by moving its folder into `Trash/`, so
     * a wrong delete is recoverable. Nothing is copied when both live on the
     * same storage, which they do; the copy is only a fallback.
     */
    fun delete(project: Project) {
        if (project.id in deleting) return
        // Resolve the real folder before the deleting mark: directory() uses
        // that mark to refuse creating a folder for a project already in Trash.
        val dir = directory(project.id)
        if (!deleting.add(project.id)) return
        try {
            synchronized(this) {
                val stamp = SimpleDateFormat("yyMMdd-HHmmss", Locale.US).format(Date())
                var target = File(trashRoot(), "${dir.name} $stamp")
                var index = 2
                while (target.exists()) {
                    target = File(trashRoot(), "${dir.name} $stamp ($index)")
                    index++
                }
                if (!runCatching { dir.renameTo(target) }.getOrDefault(false)) {
                    if (!runCatching { dir.copyRecursively(target, overwrite = true) }.getOrDefault(false)) {
                        error("Could not move ${project.name} to the recycle bin")
                    }
                    if (!dir.deleteRecursively()) error("Could not clear ${project.name} after moving it")
                }
                folders.remove(project.id)
                imageCache.evictAll()
            }
        } catch (error: Throwable) {
            // The move failed; the original folder may still be usable, so a
            // later save/delete may try again.
            deleting.remove(project.id)
            throw error
        }
    }

    /** The projects waiting in Trash, newest first. */
    fun trash(): List<Trashed> = trashRoot().listFiles()
        ?.filter { it.isDirectory }
        ?.mapNotNull { dir ->
            val project = read(dir) ?: return@mapNotNull null
            Trashed(dir, project.name, deletedAtOf(dir), project.pages.size, project.translated)
        }
        ?.sortedByDescending { it.deletedAt }
        ?: emptyList()

    private fun deletedAtOf(dir: File): Long {
        // The folder is named `<name> <yyMMdd-HHmmss>`, optionally followed by
        // " (2)" for a duplicate name in the same second; a rename keeps the
        // old mtime, so the stamp in the name is the deletion time.
        val stamp = Regex("""(\d{6}-\d{6})(?: \(\d+\))?$""")
            .find(dir.name)?.groupValues?.getOrNull(1)
        if (stamp != null) {
            return runCatching {
                SimpleDateFormat("yyMMdd-HHmmss", Locale.US).parse(stamp)?.time
            }.getOrNull() ?: dir.lastModified()
        }
        return dir.lastModified()
    }

    /** Puts a trashed folder back under Projects, unique-named like a create. */
    fun restore(trashed: Trashed): Boolean {
        if (!trashed.folder.isDirectory) return false
        // A folder whose scene cannot be read is not a project to put back;
        // moving it would leave an unsavable project and block its id.
        val restored = read(trashed.folder) ?: return false
        val desired = safeName(trashed.name)
        var target = File(root(), desired)
        var index = 2
        while (target.exists()) {
            target = File(root(), "$desired ($index)")
            index++
        }
        val moved = runCatching { trashed.folder.renameTo(target) }.getOrDefault(false)
        if (!moved) {
            if (!runCatching { trashed.folder.copyRecursively(target, overwrite = true) }
                    .getOrDefault(false)
            ) {
                return false
            }
            trashed.folder.deleteRecursively()
        }
        imageCache.evictAll()
        deleting.remove(restored.id)
        folders[restored.id] = target
        // Restoring is using it: put it back at the top of a last-used list.
        touch(restored.id)
        return true
    }

    /** Deletes one trashed folder for good. */
    fun forget(trashed: Trashed): Boolean = trashed.folder.deleteRecursively()

    /** Empties Trash for good. Returns how many folders could not be removed. */
    fun emptyTrash(): Int =
        trashRoot().listFiles()?.count { it.isDirectory && !it.deleteRecursively() } ?: 0

    /**
     * A finished project moved out of Projects, with its name and when it went.
     * [folder] is the folder inside `Archived/`; [translated] is the project's
     * own mark, so the dialog can show it the way the list does.
     */
    data class Archived(
        val folder: File,
        val name: String,
        val archivedAt: Long,
        val pages: Int,
        val translated: Boolean = false,
    )

    /** Where finished projects wait, beside Projects in the app's tree. */
    fun archivedRoot(): File = File(storageRoot(), ARCHIVED).apply { mkdirs() }

    /**
     * Moves a project into `Archived/` so it leaves the list without being
     * deleted. The `deleting` mark keeps a page in flight from recreating the
     * folder after the move, exactly as the trash does.
     */
    fun archive(project: Project) {
        if (project.id in deleting) return
        val dir = directory(project.id)
        if (!deleting.add(project.id)) return
        try {
            synchronized(this) {
                val stamp = SimpleDateFormat("yyMMdd-HHmmss", Locale.US).format(Date())
                var target = File(archivedRoot(), "${dir.name} $stamp")
                var index = 2
                while (target.exists()) {
                    target = File(archivedRoot(), "${dir.name} $stamp ($index)")
                    index++
                }
                if (!runCatching { dir.renameTo(target) }.getOrDefault(false)) {
                    if (!runCatching { dir.copyRecursively(target, overwrite = true) }
                            .getOrDefault(false)
                    ) {
                        error("Could not move ${project.name} to the archive")
                    }
                    if (!dir.deleteRecursively()) error("Could not clear ${project.name} after archiving it")
                }
                folders.remove(project.id)
                imageCache.evictAll()
            }
        } catch (error: Throwable) {
            // The move failed; the original folder may still be usable.
            deleting.remove(project.id)
            throw error
        }
    }

    /** The finished projects waiting in Archived, newest first. */
    fun archived(): List<Archived> = archivedRoot().listFiles()
        ?.filter { it.isDirectory }
        ?.mapNotNull { dir ->
            val project = read(dir) ?: return@mapNotNull null
            Archived(dir, project.name, deletedAtOf(dir), project.pages.size, project.translated)
        }
        ?.sortedByDescending { it.archivedAt }
        ?: emptyList()

    /** Puts an archived folder back under Projects, unique-named like a create. */
    fun restoreArchived(entry: Archived): Boolean {
        if (!entry.folder.isDirectory) return false
        val restored = read(entry.folder) ?: return false
        val desired = safeName(entry.name)
        var target = File(root(), desired)
        var index = 2
        while (target.exists()) {
            target = File(root(), "$desired ($index)")
            index++
        }
        val moved = runCatching { entry.folder.renameTo(target) }.getOrDefault(false)
        if (!moved) {
            if (!runCatching { entry.folder.copyRecursively(target, overwrite = true) }
                    .getOrDefault(false)
            ) {
                return false
            }
            entry.folder.deleteRecursively()
        }
        imageCache.evictAll()
        deleting.remove(restored.id)
        folders[restored.id] = target
        // Restoring is using it: put it back at the top of a last-used list.
        touch(restored.id)
        return true
    }

    /** Deletes one archived folder for good. */
    fun forgetArchived(entry: Archived): Boolean = entry.folder.deleteRecursively()

    fun pageFile(projectId: String, page: Page): File = File(directory(projectId), "pages/${page.imageFile}")

    /**
     * Imported fonts live beside the project folders in phone storage, so they
     * survive an uninstall; before file access is granted they live in the
     * app's private folder and are copied out by [LemonViewModel.migrateLocalFonts].
     */
    fun fontsDir(): File =
        if (hasPublicAccess()) {
            File(PhoneStorage.root(context), "Fonts").apply { mkdirs() }
        } else {
            File(context.filesDir, "fonts").apply { mkdirs() }
        }

    /**
     * Models the app downloads (detection and OCR) live beside the projects too,
     * so a reinstall does not fetch 708 MB again; before the storage grant they
     * are private and are fetched again once it is given.
     */
    fun modelsDir(): File =
        if (hasPublicAccess()) {
            File(PhoneStorage.root(context), "Models").apply { mkdirs() }
        } else {
            File(context.filesDir, "models").apply { mkdirs() }
        }

    /**
     * The imported-font list lives beside the files, so a reinstall can rebuild
     * it: preferences are app data and are wiped by an uninstall, while
     * `Lemon MTL/Fonts` is not. Each line is `id|label|file name`.
     */
    fun writeFontManifest(fonts: List<org.koitharu.kotatsu.mtl.model.LocalFont>) {
        if (!hasPublicAccess()) return
        runCatching {
            File(fontsDir(), FONT_MANIFEST).writeText(
                fonts.joinToString("\n") { "${it.id}|${it.label}|${File(it.file).name}" },
            )
        }
    }

    /** Fonts recorded by a previous install whose files still exist. */
    fun readFontManifest(): List<org.koitharu.kotatsu.mtl.model.LocalFont> {
        if (!hasPublicAccess()) return emptyList()
        val file = File(fontsDir(), FONT_MANIFEST)
        if (!file.isFile) return emptyList()
        return runCatching {
            file.readLines().mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size < 3) return@mapNotNull null
                // A bare name only: the manifest sits on shared storage, and
                // "../../DCIM/x" would register a file the app may later
                // delete when the font is removed.
                if (!SceneFiles.isSafe(parts[2])) return@mapNotNull null
                val font = File(fontsDir(), parts[2])
                if (!font.isFile) return@mapNotNull null
                org.koitharu.kotatsu.mtl.model.LocalFont(parts[0], parts[1], font.absolutePath)
            }
        }.getOrDefault(emptyList())
    }

    fun cleanupFile(projectId: String, page: Page): File? =
        page.cleanupFile?.let { File(directory(projectId), "cleanup/$it") }

    fun maskFile(projectId: String, page: Page): File? =
        page.maskFile?.let { File(directory(projectId), "masks/$it") }

    /**
     * Deletes cleanup overlays and masks no page refers to any more.
     *
     * Replaced overlays stay on disk so undo can point back at them; once the
     * project is closed (history cleared) those files are only taking space.
     * Called when a project is opened, before any editing.
     *
     * [keepCleanup] and [keepMask] are the names a stored undo history still
     * points at: with persistence on, those overlays are *not* orphans, and
     * deleting one would make the first undo after reopening paint over the
     * page with a missing file.
     */
    fun sweep(
        project: Project,
        keepCleanup: Set<String> = emptySet(),
        keepMask: Set<String> = emptySet(),
    ) {
        val dir = directory(project.id)
        val cleanups = HashSet(keepCleanup)
        val masks = HashSet(keepMask)
        for (page in project.pages) {
            page.cleanupFile?.let { cleanups += it }
            page.maskFile?.let { masks += it }
        }
        File(dir, "cleanup").listFiles()?.forEach { file ->
            if (file.isFile && file.name !in cleanups) file.delete()
        }
        File(dir, "masks").listFiles()?.forEach { file ->
            if (file.isFile && file.name !in masks) file.delete()
        }
    }

    /**
     * The folder a page file is written into. A deleted project must not get a
     * fresh folder here: [directory] deliberately returns a path without
     * creating it for an id in Trash, and mkdirs() undid that, leaving an
     * orphan folder beside the project list.
     */
    private fun writeDir(projectId: String, child: String): File {
        check(projectId !in deleting) { "This project was deleted." }
        return File(directory(projectId), child).apply { mkdirs() }
    }

    fun newPageFile(projectId: String, pageId: String, extension: String): File {
        val dir = writeDir(projectId, "pages")
        return File(dir, "$pageId.$extension")
    }

    /**
     * A fresh name every time an overlay is written.
     *
     * The name is part of the page state and of the bitmap cache key, so a
     * brush stroke that kept the old name would leave the canvas showing the
     * previous overlay until the page was reopened. Overlays are not deleted
     * as they are replaced: undo points at them. [sweep] removes the ones no
     * page refers to any more, when the project is opened.
     */
    fun newCleanupFile(projectId: String, pageId: String): File {
        val dir = writeDir(projectId, "cleanup")
        return File(dir, "$pageId-${System.currentTimeMillis()}.png")
    }

    fun newMaskFile(projectId: String, pageId: String): File {
        val dir = writeDir(projectId, "masks")
        // A fresh name per write, like a cleanup overlay: undo points at the
        // previous mask file, and overwriting the name would turn "undo the
        // mask" into "keep the new one". The canvas also watches the name, so
        // a re-masked page redraws its mask layer at once.
        return File(dir, "$pageId-${System.currentTimeMillis()}.png")
    }

    fun pageBitmap(projectId: String, page: Page): Bitmap? {
        val file = pageFile(projectId, page)
        if (!file.isFile) return null
        // The file's stamp belongs in the key: a restore or an outside tool can
        // replace a page image under the same name, and the cache would serve
        // the old one for the rest of the process.
        val key = "page:${projectId}:${page.id}:${page.imageFile}:" +
            "${file.length()}:${file.lastModified()}"
        imageCache.get(key)?.let { return it }
        val bitmap = decode(file, maxOf(page.width, page.height)) ?: return null
        imageCache.put(key, bitmap)
        return bitmap
    }

    /**
     * The detection mask, decoded at no more than the page's own size.
     *
     * It is written at half scale by the app, so the bound only matters when a
     * file was replaced outside it; it keeps a hostile mask from allocating
     * more than the page itself would.
     */
    fun maskBitmap(projectId: String, page: Page): Bitmap? {
        val file = maskFile(projectId, page) ?: return null
        if (!file.isFile) return null
        return decode(file, maxOf(page.width, page.height))
    }

    fun cleanupBitmap(projectId: String, page: Page): Bitmap? {
        val file = cleanupFile(projectId, page) ?: return null
        if (!file.isFile) return null
        // lastModified as well as length: an overwrite that keeps the same byte
        // count would otherwise be served from the cache forever.
        val key = "cleanup:${projectId}:${page.id}:${file.length()}:${file.lastModified()}"
        imageCache.get(key)?.let { return it }
        val bitmap = decode(file, maxOf(page.width, page.height)) ?: return null
        imageCache.put(key, bitmap)
        return bitmap
    }

    fun invalidate(page: Page) {
        imageCache.snapshot().keys
            .filter { it.contains(":${page.id}:") }
            .forEach { imageCache.remove(it) }
    }

    fun clearCache() = imageCache.evictAll()

    /**
     * Reads a bitmap without trusting the file's declared size.
     *
     * A JPEG can claim 20,000 px in a few hundred kilobytes, and decoding it
     * at native size allocates gigabytes before anything is drawn. The decode
     * is sampled down to [maxEdge] (never past the page a scene allows) and
     * scaled the rest of the way, so a broken or hostile file costs one page's
     * memory at worst.
     */
    private fun decode(file: File, maxEdge: Int = SceneFiles.MAX_PAGE_EDGE): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val target = maxEdge.coerceIn(1, SceneFiles.MAX_PAGE_EDGE)
        val options = BitmapFactory.Options().apply {
            inSampleSize = SceneFiles.sampleSize(bounds.outWidth, bounds.outHeight, target)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options)
            ?: return@runCatching null
        val scaled = if (maxOf(decoded.width, decoded.height) > target) {
            val scale = target.toFloat() / maxOf(decoded.width, decoded.height)
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true,
            ).also { if (it !== decoded) decoded.recycle() }
        } else {
            decoded
        }
        if (scaled.config == Bitmap.Config.ARGB_8888) scaled
        else scaled.copy(Bitmap.Config.ARGB_8888, false).also { scaled.recycle() }
    }.getOrNull()

    private fun safeName(name: String): String {
        val cleaned = name.trim()
            .map { if (it in "<>:\"/\\|?*" || it.isISOControl()) '_' else it }
            .joinToString("")
            .trim()
            .trimEnd('.')
        return cleaned.ifBlank { "Project" }.take(60)
    }

    /**
     * Reads one scene, with a byte cap: a corrupt or hand-edited
     * `project.json` of gigabytes must not be read into the heap on startup.
     * The page edges are clamped separately.
     */
    private fun decodeScene(file: File): Project? {
        if (file.length() > MAX_SCENE_BYTES) {
            PipelineLog.line("project ${file.parentFile?.name}: project.json is too large, skipped")
            return null
        }
        return runCatching {
            json.decodeFromString(Project.serializer(), file.readText().removePrefix("\uFEFF"))
        }.getOrNull()
    }

    private fun uniqueFolder(root: File, name: String, except: File? = null): File {
        var candidate = File(root, name)
        var index = 2
        while (candidate.exists() && candidate.absolutePath != except?.absolutePath) {
            candidate = File(root, "$name ($index)")
            index++
        }
        candidate.mkdirs()
        return candidate
    }

    companion object {
        private const val FONT_MANIFEST = "fonts.txt"
        private const val PROJECTS = "Projects"
        private const val TRASH = "Trash"
        private const val ARCHIVED = "Archived"
        private const val INSTRUCTIONS_DIR = "Instructions"

        /** A scene bigger than this is corrupt or hostile; do not read it. */
        private const val MAX_SCENE_BYTES = 32L * 1024 * 1024

        /** The profile a fresh install starts in, and the one the old file became. */
        const val DEFAULT_INSTRUCTION_PROFILE = "Default"
    }
}
