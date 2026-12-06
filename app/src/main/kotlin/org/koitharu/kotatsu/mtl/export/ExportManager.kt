package org.koitharu.kotatsu.mtl.export

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.mtl.data.HistoryCodec
import org.koitharu.kotatsu.mtl.data.HistoryStore
import org.koitharu.kotatsu.mtl.data.ProjectRepository
import org.koitharu.kotatsu.mtl.data.moveIntoPlace
import org.koitharu.kotatsu.mtl.domain.HistoryEntry
import org.koitharu.kotatsu.mtl.domain.HistorySnapshot
import org.koitharu.kotatsu.mtl.data.SettingsRepository
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.Project
import org.koitharu.kotatsu.mtl.render.PageRenderer
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes rendered pages and project archives.
 *
 * Everything lands under `Lemon MTL/Exports/`, one folder per format:
 *
 * ```
 * Exports/Images/<project>/001_01.png
 * Exports/Comic Archive/<project>.cbz
 * Exports/Koharu desktop/<project>.khr
 * Exports/Lemon MTL project/<project>.zip
 * Exports/OCR texts/<project>.csv
 * ```
 *
 * so an export always has the same predictable address, and the app's own tree
 * holds both what went in and what came out. A folder chosen in the sheet is a
 * persisted SAF tree and receives the same shape inside it. Re-exporting
 * replaces yesterday's file instead of leaving `name (1).png` behind.
 *
 * The writes are plain files: with all-files access they go straight into
 * `Lemon MTL/`, and without it into the private stand-in the project list uses,
 * so the two never disagree about where the storage root is.
 */
class ExportManager(
    private val context: Context,
    private val projects: ProjectRepository,
    private val settings: SettingsRepository,
) {

    suspend fun export(
        project: Project,
        pages: List<Page>,
        format: ExportFormat,
        imageFormat: ExportImageFormat = ExportImageFormat.PNG,
        quality: Int = 90,
        history: HistorySnapshot = HistorySnapshot(),
        onProgress: (Float) -> Unit = {},
    ): ExportSummary = withContext(Dispatchers.IO) {
        require(pages.isNotEmpty()) { "There is nothing to export." }
        val q = quality.coerceIn(1, 100)
        val written = ArrayList<String>()
        val usedNames = HashSet<String>()
        when (format) {
            ExportFormat.IMAGES -> pages.forEachIndexed { index, page ->
                onProgress(index.toFloat() / pages.size)
                val bitmap = render(project, page)
                val name = uniqueExportName(imageName(index, page, imageFormat.extension), usedNames)
                writeBitmap(bitmap, format, project.name, name, imageFormat, q)
                bitmap.recycle()
                written += name
            }

            ExportFormat.CBZ -> {
                val asZip = settings.exportArchiveAsZip
                val name = "${safeName(project.name)}.${if (asZip) "zip" else "cbz"}"
                writeStream(format, name, if (asZip) ZIP_MIME else CBZ_MIME) { output ->
                    writeCbz(project, pages, output, imageFormat, q, onProgress)
                }
                written += name
            }

            ExportFormat.KOHARU -> {
                val name = "${safeName(project.name)}.khr"
                writeStream(format, name, KOHARU_MIME) { output ->
                    KoharuProjectWriter.write(context, projects, settings, project, pages, output)
                }
                written += name
            }

            ExportFormat.CSV -> {
                val name = "${safeName(project.name)}.csv"
                writeStream(format, name, "text/csv") { output ->
                    // A BOM keeps spreadsheets from guessing a legacy encoding;
                    // the importer strips it.
                    output.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    output.write(TranslationCsv.write(project, pages, settings.instructions).toByteArray(Charsets.UTF_8))
                }
                written += name
            }

            ExportFormat.ZIP -> {
                val name = "${safeName(project.name)}.zip"
                writeStream(format, name, ZIP_MIME) { output ->
                    // Only the pages this archive carries: a snapshot of a page
                    // left out would import with no artwork under it.
                    writeProjectArchive(
                        project,
                        pages,
                        output,
                        history.within(pages.mapTo(HashSet()) { it.id }),
                    )
                }
                written += name
            }
        }
        onProgress(1f)
        ExportSummary(
            count = pages.size,
            destination = ExportLocation.describe(settings.exportTreeUri, format, project.name),
            files = written,
        )
    }

    // ---- rendering ---------------------------------------------------------

    private fun render(project: Project, page: Page): Bitmap {
        val source = projects.pageBitmap(project.id, page)
        val cleanup = projects.cleanupBitmap(project.id, page)
        return PageRenderer.render(
            context = context,
            project = project,
            page = page,
            source = source,
            cleanup = cleanup,
            fontStack = settings.fonts(),
            // One source of truth: the same defaults the canvas uses, so an
            // export cannot disagree with the preview.
            defaults = settings.textDefaults(),
        ).bitmap
    }

    private fun writeCbz(
        project: Project,
        pages: List<Page>,
        output: OutputStream,
        imageFormat: ExportImageFormat,
        quality: Int,
        onProgress: (Float) -> Unit,
    ) {
        ZipOutputStream(output.buffered()).use { zip ->
            val used = HashSet<String>()
            for ((index, page) in pages.withIndex()) {
                onProgress(index.toFloat() / pages.size)
                val bitmap = render(project, page)
                zip.putNextEntry(
                    ZipEntry(uniqueExportName(imageName(index, page, imageFormat.extension), used)),
                )
                bitmap.compress(compressFormat(imageFormat), quality, zip)
                zip.closeEntry()
                bitmap.recycle()
            }
        }
    }

    /**
     * A restore archive, not a reading copy: the scene JSON plus every file the
     * scene points at. Only the pages being exported are included, so the scope
     * in the sheet means the same thing for all three formats.
     */
    /**
     * The project as one file. [history] is written in when the sheets asked
     * for it: the entry files a `history/` folder would hold, plus the cleanup
     * overlays and masks those older snapshots point at - they are no longer
     * any page's current state, and without them the first undo after an
     * import would paint over a page with a missing file.
     */
    private fun writeProjectArchive(
        project: Project,
        pages: List<Page>,
        output: OutputStream,
        history: HistorySnapshot,
    ) {
        val json = Json { prettyPrint = true; encodeDefaults = true }
        val archive = project.copy(pages = pages)
        val written = HashSet<String>()
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("project.json"))
            zip.write(json.encodeToString(Project.serializer(), archive).toByteArray())
            zip.closeEntry()
            written += "project.json"

            for (page in pages) {
                val source = projects.pageFile(project.id, page)
                // A project deleted or changed during a list export used to
                // skip the page and still report success, leaving an archive
                // that was quietly incomplete.
                if (!source.isFile) {
                    throw IllegalStateException(
                        "Page “${page.label}” is missing; the project changed during the export.",
                    )
                }
                zipEntry(zip, "pages/${source.name}", source, written)
                projects.cleanupFile(project.id, page)?.takeIf { it.isFile }
                    ?.let { zipEntry(zip, "cleanup/${it.name}", it, written) }
                projects.maskFile(project.id, page)?.takeIf { it.isFile }
                    ?.let { zipEntry(zip, "masks/${it.name}", it, written) }
            }

            if (!history.isEmpty) writeHistory(zip, project, history, written)
        }
    }

    private fun writeHistory(
        zip: ZipOutputStream,
        project: Project,
        history: HistorySnapshot,
        written: MutableSet<String>,
    ) {
        val undo = history.undo.map { putHistoryEntry(zip, it, written) }
        val redo = history.redo.map { putHistoryEntry(zip, it, written) }
        zip.putNextEntry(ZipEntry(historyIndexName()))
        zip.write(HistoryCodec.encodeIndex(undo, redo))
        zip.closeEntry()

        val dir = projects.directory(project.id)
        for (entry in history.undo + history.redo) {
            for (page in entry.project.pages) {
                page.cleanupFile?.let { name ->
                    val file = File(dir, "cleanup/$name")
                    if (file.isFile) zipEntry(zip, "cleanup/$name", file, written)
                }
                page.maskFile?.let { name ->
                    val file = File(dir, "masks/$name")
                    if (file.isFile) zipEntry(zip, "masks/$name", file, written)
                }
            }
        }
    }

    /** The stack index inside the archive, in the shape an imported folder reads. */
    private fun historyIndexName(): String = "$HISTORY_FOLDER/${HistoryCodec.INDEX}"

    private fun putHistoryEntry(
        zip: ZipOutputStream,
        entry: HistoryEntry,
        written: MutableSet<String>,
    ): String {
        val bytes = HistoryCodec.encode(entry)
        val name = HistoryCodec.name(bytes)
        val path = "$HISTORY_FOLDER/$name"
        if (written.add(path)) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(bytes)
            zip.closeEntry()
        }
        return name
    }

    private fun zipEntry(
        zip: ZipOutputStream,
        name: String,
        file: File,
        written: MutableSet<String>,
    ) {
        if (!written.add(name)) return
        zip.putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    // ---- destinations ------------------------------------------------------

    /**
     * `<storage>/Exports/<format>/`. Images get a folder per project inside it;
     * every other format is one file named after the project.
     */
    private fun formatFolder(format: ExportFormat): File =
        File(File(projects.storageRoot(), EXPORTS), format.folder).apply { mkdirs() }

    private fun imageFolder(format: ExportFormat, projectName: String): File =
        File(formatFolder(format), safeName(projectName)).apply { mkdirs() }

    private fun writeBitmap(
        bitmap: Bitmap,
        format: ExportFormat,
        projectName: String,
        name: String,
        imageFormat: ExportImageFormat,
        quality: Int,
    ) {
        val compress = compressFormat(imageFormat)
        if (settings.exportTreeUri.isNotBlank()) {
            val folder = treeFolder(listOf(format.folder, safeName(projectName)))
            folder.findFile(name)?.delete()
            val document = folder.createFile(imageFormat.mime, name)
                ?: throw IllegalStateException("Could not create $name.")
            context.contentResolver.openOutputStream(document.uri)?.use {
                check(bitmap.compress(compress, quality, it)) { "Could not encode $name." }
            } ?: throw IllegalStateException("Could not write $name.")
            return
        }
        File(imageFolder(format, projectName), name).let { target ->
            writeFileAtomically(target) { output ->
                // A false here used to leave a 0-byte file and report success.
                check(bitmap.compress(compress, quality, output)) { "Could not encode $name." }
            }
        }
    }

    private fun writeStream(
        format: ExportFormat,
        name: String,
        mime: String,
        body: (OutputStream) -> Unit,
    ) {
        if (settings.exportTreeUri.isNotBlank()) {
            val folder = treeFolder(listOf(format.folder))
            folder.findFile(name)?.delete()
            val document = folder.createFile(mime, name)
                ?: throw IllegalStateException("Could not create $name.")
            context.contentResolver.openOutputStream(document.uri)?.use(body)
                ?: throw IllegalStateException("Could not write $name.")
            return
        }
        File(formatFolder(format), name).let { target ->
            writeFileAtomically(target, body)
        }
    }

    /**
     * Writes through a `.part` beside the destination and renames it when the
     * body succeeds. A failure mid-archive then leaves no truncated file under
     * the real name, which a user could mistake for a good export.
     */
    private fun writeFileAtomically(target: File, body: (OutputStream) -> Unit) {
        val temp = File(target.parentFile, target.name + ".part")
        try {
            temp.outputStream().use(body)
            moveIntoPlace(temp, target)
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    /** Walks (creating what is missing) from the chosen tree to `path`. */
    private fun treeFolder(path: List<String>): DocumentFile {
        var folder = DocumentFile.fromTreeUri(context, Uri.parse(settings.exportTreeUri))
            ?: throw IllegalStateException(
                "The export folder is no longer available. Pick it again, or reset it to the default.",
            )
        // A saved tree can outlive its permission (a reinstall revokes the
        // persistable grant); failing with the real reason beats "could not
        // create the folder".
        if (!folder.canRead() || !folder.canWrite()) {
            throw IllegalStateException(
                "The chosen export folder can no longer be used. Pick it again, or reset it to the default.",
            )
        }
        for (name in path) {
            folder = folder.findFile(name)?.takeIf { it.isDirectory }
                ?: folder.createDirectory(name)
                ?: throw IllegalStateException("Could not create the $name folder.")
        }
        return folder
    }

    private fun imageName(index: Int, page: Page, extension: String): String =
        exportImageName(
            index = index,
            label = page.label,
            extension = extension,
            keepOriginalName = !settings.removeOriginalName,
            digits = settings.exportNameDigits,
        )

    private fun compressFormat(format: ExportImageFormat): Bitmap.CompressFormat = when (format) {
        ExportImageFormat.PNG -> Bitmap.CompressFormat.PNG
        ExportImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
        // WEBP_LOSSY arrived in API 30; the deprecated WEBP still writes a real
        // WebP container on 26-29.
        ExportImageFormat.WEBP ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
    }

    private fun safeName(name: String): String =
        name.map { if (it in "<>:\"/\\|?*") '_' else it }.joinToString("").ifBlank { "Lemon MTL" }

    private companion object {
        const val EXPORTS = "Exports"

        /** The folder a project folder keeps its undo history in. */
        const val HISTORY_FOLDER = HistoryStore.FOLDER
        const val CBZ_MIME = "application/vnd.comicbook+zip"
        const val ZIP_MIME = "application/zip"
        const val KOHARU_MIME = "application/octet-stream"
    }
}
