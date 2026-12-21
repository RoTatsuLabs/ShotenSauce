package org.koitharu.kotatsu.mtl.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.mtl.data.SettingsRepository
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.Project
import org.koitharu.kotatsu.mtl.render.PageRenderer
import java.io.File

/**
 * The translated pictures of reader pages. The reader's page loader checks here
 * first, so a translated page replaces the original wherever it is shown.
 *
 * Everything lives in the app's own files folder, not the cache, so a
 * translation survives the system clearing caches. The folder is capped by a
 * size limit in the translation settings and trimmed oldest-read first.
 *
 * Per page `<id>`: `<id>.jpg` is the picture (written last, so its presence
 * means the page is complete), `<id>.json` the text boxes, `<id>.src` the
 * original and `<id>.clean` the page with the text wiped out. The last three
 * let a line be corrected later without translating the page again.
 */
object TranslatedPages {

    @Serializable
    internal class Stored(val page: Page, val skipped: List<Box> = emptyList())

    class Line(val id: String, val source: String, val translation: String)

    private val changed = MutableSharedFlow<Long>(extraBufferCapacity = 64)

    /** The id of a page whose picture just changed. */
    val updates: SharedFlow<Long> = changed

    private val originals = java.util.Collections.synchronizedSet(HashSet<Long>())
    private val json = Json { ignoreUnknownKeys = true }

    private fun dir(context: Context): File = File(context.filesDir, "translated").apply { mkdirs() }

    fun target(context: Context, pageId: Long) = File(dir(context), "$pageId.jpg")
    fun sourceFile(context: Context, pageId: Long) = File(dir(context), "$pageId.src")
    fun cleanFile(context: Context, pageId: Long) = File(dir(context), "$pageId.clean")
    private fun dataFile(context: Context, pageId: Long) = File(dir(context), "$pageId.json")

    fun has(context: Context, pageId: Long): Boolean =
        target(context, pageId).let { it.isFile && it.length() > 0 }

    /** The picture to show for a page, or null for the original. */
    fun uriOf(context: Context, pageId: Long): Uri? {
        if (pageId in originals) return null
        val file = target(context, pageId)
        if (!file.isFile || file.length() == 0L) return null
        // Reading counts as use, so the trim removes what has not been read for longest
        file.setLastModified(System.currentTimeMillis())
        return Uri.fromFile(file)
    }

    fun isShowingOriginal(pageId: Long): Boolean = pageId in originals

    /** Flips one page between its translation and the original. */
    fun toggleOriginal(pageId: Long) {
        if (!originals.remove(pageId)) originals.add(pageId)
        changed.tryEmit(pageId)
    }

    fun announce(pageId: Long) {
        changed.tryEmit(pageId)
    }

    /** The lines of a page that can be corrected, or empty when it has no saved text. */
    fun lines(context: Context, pageId: Long): List<Line> =
        readStored(context, pageId)?.page?.text
            ?.filter { it.source.isNotBlank() }
            ?.map { Line(it.id, it.source, it.translation) }
            .orEmpty()

    private fun readStored(context: Context, pageId: Long): Stored? = runCatching {
        json.decodeFromString(Stored.serializer(), dataFile(context, pageId).readText())
    }.getOrNull()

    /** Draws the translation of [page] over its cleaned picture. */
    internal fun draw(
        context: Context,
        page: Page,
        source: Bitmap?,
        cleanup: Bitmap?,
        skipped: List<Box>,
    ): Bitmap {
        val settings = SettingsRepository(context)
        val project = Project(id = page.id, name = page.label, createdAt = 0L, pages = listOf(page))
        val bitmap = PageRenderer.render(
            context = context,
            project = project,
            page = page,
            source = source,
            cleanup = cleanup,
            fontStack = settings.fonts(),
            defaults = settings.textDefaults(),
        ).bitmap
        // Lines left alone (sound effects) get their original pixels back: the
        // cleaning step wiped them with the rest of the text.
        if (source != null && skipped.isNotEmpty()) {
            val canvas = Canvas(bitmap)
            for (box in skipped) {
                val area = box.clampTo(source.width, source.height)
                val rect = Rect(area.left.toInt(), area.top.toInt(), area.right.toInt(), area.bottom.toInt())
                if (rect.width() > 0 && rect.height() > 0) canvas.drawBitmap(source, rect, rect, null)
            }
        }
        return bitmap
    }

    internal fun writeJpeg(bitmap: Bitmap, target: File) {
        val temp = File(target.parentFile, target.name + ".part")
        temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        check(temp.renameTo(target)) { "Could not save the translated page" }
    }

    /** Keeps a finished page: its text, the original and the cleaned picture, then the picture. */
    internal fun save(
        context: Context,
        pageId: Long,
        page: Page,
        skipped: List<Box>,
        originalFile: File,
        cleanupFile: File?,
        picture: Bitmap,
    ) {
        runCatching {
            originalFile.copyTo(sourceFile(context, pageId), overwrite = true)
            if (cleanupFile != null && cleanupFile.isFile) {
                cleanupFile.copyTo(cleanFile(context, pageId), overwrite = true)
            } else {
                cleanFile(context, pageId).delete()
            }
            dataFile(context, pageId).writeText(json.encodeToString(Stored.serializer(), Stored(page, skipped)))
        }
        writeJpeg(picture, target(context, pageId))
        originals.remove(pageId)
        trim(context)
        announce(pageId)
    }

    /** Saves a picture with nothing to correct later, such as a stitched tall page. */
    internal fun savePictureOnly(context: Context, pageId: Long, picture: Bitmap) {
        File(dir(context), "$pageId.json").delete()
        sourceFile(context, pageId).delete()
        cleanFile(context, pageId).delete()
        writeJpeg(picture, target(context, pageId))
        originals.remove(pageId)
        trim(context)
        announce(pageId)
    }

    /**
     * Runs [block] while [pageId] reads as its original, so a loader asked for the page gives the
     * untranslated picture without the translation being deleted.
     */
    suspend fun <T> readingOriginal(pageId: Long, block: suspend () -> T): T {
        val added = originals.add(pageId)
        try {
            return block()
        } finally {
            if (added) originals.remove(pageId)
        }
    }

    /**
     * Saves a page that was translated only where the reader asked: the picture with the new
     * lines on it, and the original so the next part can be read from untouched pixels. The text
     * of such a page is not kept, so its lines cannot be corrected later.
     */
    internal fun savePatched(context: Context, pageId: Long, picture: Bitmap, originalFile: File) {
        runCatching {
            val keep = sourceFile(context, pageId)
            if (!keep.isFile) originalFile.copyTo(keep, overwrite = true)
        }
        dataFile(context, pageId).delete()
        cleanFile(context, pageId).delete()
        writeJpeg(picture, target(context, pageId))
        originals.remove(pageId)
        trim(context)
        announce(pageId)
    }

    /** Applies corrected translations, keyed by line id, and draws the page again. */
    suspend fun applyEdits(context: Context, pageId: Long, edits: Map<String, String>): Boolean =
        withContext(Dispatchers.IO) {
            val stored = readStored(context, pageId) ?: return@withContext false
            val source = BitmapFactory.decodeFile(sourceFile(context, pageId).absolutePath)
            val cleanup = cleanFile(context, pageId).takeIf { it.isFile }
                ?.let { BitmapFactory.decodeFile(it.absolutePath) }
            val page = stored.page.copy(
                text = stored.page.text.map { layer ->
                    edits[layer.id]?.let { layer.copy(translation = it) } ?: layer
                },
            )
            val picture = draw(context, page, source, cleanup, stored.skipped)
            try {
                writeJpeg(picture, target(context, pageId))
                dataFile(context, pageId).writeText(
                    json.encodeToString(Stored.serializer(), Stored(page, stored.skipped)),
                )
            } finally {
                picture.recycle()
                source?.recycle()
                cleanup?.recycle()
            }
            originals.remove(pageId)
            announce(pageId)
            true
        }

    fun sizeBytes(context: Context): Long = dir(context).listFiles().orEmpty().sumOf { it.length() }

    fun pageCount(context: Context): Int =
        dir(context).listFiles().orEmpty().count { it.name.endsWith(".jpg") }

    fun clear(context: Context) {
        dir(context).listFiles().orEmpty().forEach { it.delete() }
    }

    /** Removes the pages read longest ago until the folder fits the limit in the translation settings. */
    fun trim(context: Context) {
        val limit = SettingsRepository(context).translationCacheMb.toLong() * 1024L * 1024L
        val files = dir(context).listFiles().orEmpty()
        var total = files.sumOf { it.length() }
        if (total <= limit) return
        val byPage = files.groupBy { it.name.substringBefore('.') }
        val oldestFirst = byPage.entries.sortedBy { (_, parts) -> parts.maxOf { it.lastModified() } }
        for ((_, parts) in oldestFirst) {
            if (total <= limit) break
            total -= parts.sumOf { it.length() }
            parts.forEach { it.delete() }
        }
    }
}
