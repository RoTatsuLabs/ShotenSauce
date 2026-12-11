package org.koitharu.kotatsu.mtl.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.mtl.BuildConfig
import org.koitharu.kotatsu.mtl.ai.MissedText
import org.koitharu.kotatsu.mtl.ai.Pipeline
import org.koitharu.kotatsu.mtl.ai.PipelineLog
import org.koitharu.kotatsu.mtl.ai.Provider
import org.koitharu.kotatsu.mtl.ai.Providers
import org.koitharu.kotatsu.mtl.ai.StageModels
import org.koitharu.kotatsu.mtl.data.ImportRepository
import org.koitharu.kotatsu.mtl.data.ProjectRepository
import org.koitharu.kotatsu.mtl.data.SettingsRepository
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.ModelLibrary
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.Stage
import org.koitharu.kotatsu.mtl.service.ProcessingService
import java.io.File

/**
 * Translates reader pages in the background, with no editor in the way.
 *
 * A job takes the pages in reading order and runs the whole pipeline (detect,
 * read, translate, clean) on one page at a time, draws the result and hands it
 * to [TranslatedPages]. The reader swaps each page in as soon as it is ready, so
 * the page being read comes first and the rest follow. One job runs at a time.
 *
 * What a page gets beyond the bare pipeline:
 * - the glossary of the manga and the previous page's lines go to the
 *   translator, so names and tone stay the same from page to page;
 * - big lettering outside the speech bubbles (sound effects) can be left as
 *   drawn instead of being wiped and replaced;
 * - very tall pages are cut into screens first and stitched back after;
 * - a page that fails is tried again once at the end, and does not stop the rest.
 */
object TranslationJobs {

    data class Status(
        val title: String,
        val done: Int,
        val total: Int,
        val detail: String,
        val finished: Boolean = false,
        val error: String? = null,
        /** How far the whole job is, from 0 to 1, counting the page being worked on. */
        val progress: Float = 0f,
    )

    /** A page to translate: the reader's page id and a local copy of its image. */
    class Item(val pageId: Long, val image: Uri)

    private class Outcome(val page: Page, val skipped: List<Box>, val ok: Boolean, val empty: Boolean = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status

    val isRunning: Boolean get() = job?.isActive == true

    /** Why a job cannot start now, or null when it can. */
    fun blocker(context: Context): String? {
        val settings = SettingsRepository(context.applicationContext)
        val provider = settings.providerId
        val needsKey = !Providers.isCustom(provider) && Provider.from(provider).needsKey
        return if (needsKey && settings.key(provider).isBlank()) "NO_KEY" else null
    }

    /** Forgets a finished job once the reader has told the user about it. */
    fun clearFinished() {
        _status.update { if (it?.finished == true) null else it }
    }

    fun cancel() {
        job?.cancel()
    }

    fun start(context: Context, title: String, mangaKey: String, items: List<Item>) {
        if (items.isEmpty() || isRunning) return
        val app = context.applicationContext
        _status.value = Status(title, 0, items.size, "Starting")
        ProcessingService.start(app, title, "Starting")
        job = scope.launch {
            var failure: String? = null
            var summary = ""
            try {
                summary = run(app, title, mangaKey, items)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                failure = "Stopped"
                throw cancelled
            } catch (error: Throwable) {
                failure = error.message ?: error.javaClass.simpleName
            } finally {
                ProcessingService.stop(app)
                _status.update { Status(title, it?.done ?: 0, items.size, failure ?: summary, true, failure, 1f) }
            }
        }
    }

    private suspend fun run(app: Context, title: String, mangaKey: String, items: List<Item>): String {
        val projects = ProjectRepository(app)
        val settings = SettingsRepository(app)
        PipelineLog.attach(File(projects.storageRoot(), "logs"))
        PipelineLog.line("translate job: '$title', ${items.size} page(s)")
        ModelLibrary.init(app, projects.modelsDir(), BuildConfig.MODEL_BASE_URL)
        downloadModels(app, title, settings)

        val work = File(app.cacheDir, "mtl-slices").apply {
            deleteRecursively()
            mkdirs()
        }
        // Each item becomes one or more project pages, in this order
        val files = ArrayList<Uri>()
        val groups = ArrayList<IntRange>()
        withContext(Dispatchers.IO) {
            items.forEachIndexed { index, item ->
                val parts = PageSlicer.split(File(requireNotNull(item.image.path)), work, "%04d".format(index))
                groups += files.size until files.size + parts.size
                parts.forEach { files += Uri.fromFile(it) }
            }
        }

        val imports = ImportRepository(app, projects)
        val pipeline = Pipeline(app, projects, settings)
        val project = withContext(Dispatchers.IO) { imports.import(projects.create(title), files).project }
        val projectId = project.id
        val pageIds = project.pages.map { it.id }
        try {
            check(pageIds.size == files.size) { "Some pages could not be opened" }
            val glossary = settings.glossary(mangaKey).trim()
            val recent = ArrayDeque<String>()
            var done = 0
            val failed = ArrayList<Int>()
            var withoutText = 0

            suspend fun attempt(index: Int): Boolean {
                val outcomes = ArrayList<Outcome>()
                val slices = groups[index]
                for ((slice, position) in slices.withIndex()) {
                    val outcome = translatePage(
                        app, projects, settings, pipeline, projectId, pageIds[position], glossary, recent,
                    ) { stage, fraction ->
                        val inPage = (slice + fraction.coerceIn(0f, 1f)) / slices.count()
                        val overall = (done + inPage) / items.size
                        _status.update { it?.copy(done = done, detail = stage, progress = maxOf(it.progress, overall)) }
                        ProcessingService.update(app, title, "${done + 1}/${items.size} · $stage", (overall * 100).toInt())
                    }
                    if (!outcome.ok) return false
                    if (outcome.empty) {
                        withoutText++
                        return true
                    }
                    outcomes += outcome
                }
                withContext(Dispatchers.IO) { keep(app, projects, projectId, items[index], outcomes) }
                return true
            }

            for (index in items.indices) {
                if (!job!!.isActive) break
                if (attempt(index)) done++ else failed += index
                _status.update { it?.copy(done = done, progress = maxOf(it.progress, done.toFloat() / items.size)) }
            }
            // One more go at the pages that failed, after the provider has had a rest
            val second = ArrayList<Int>()
            for (index in failed) {
                if (!job!!.isActive) break
                _status.update { it?.copy(detail = "Trying page ${index + 1} again") }
                if (attempt(index)) done++ else second += index
                _status.update { it?.copy(done = done, progress = maxOf(it.progress, done.toFloat() / items.size)) }
            }
            val parts = ArrayList<String>()
            parts += "${done - withoutText} translated"
            if (withoutText > 0) parts += "$withoutText without text"
            if (second.isNotEmpty()) parts += "${second.size} failed"
            PipelineLog.line("translate job done: ${parts.joinToString()}")
            return parts.joinToString()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                pipeline.close()
                runCatching { projects.directory(projectId).deleteRecursively() }
                runCatching { work.deleteRecursively() }
            }
        }
    }

    private suspend fun downloadModels(app: Context, title: String, settings: SettingsRepository) {
        val files = StageModels.activeFiles(
            settings.detectorModel,
            settings.ocrModel,
            settings.inpaintModel,
            settings.maskModel,
            settings.bubbleModel,
            settings.autoFitToBubble,
        )
        val missing = ModelLibrary.missing(files)
        if (missing.isEmpty()) return
        val ok = withContext(Dispatchers.IO) {
            ModelLibrary.ensureAll(app, missing, isCancelled = { job?.isActive == false }) { label, fraction ->
                val percent = (fraction * 100).toInt()
                _status.update { it?.copy(detail = "Downloading $label · $percent%") }
                ProcessingService.update(app, title, "Downloading $label", percent)
            }
        }
        check(ok) { "The models could not be downloaded. Check the connection and try again." }
    }

    /** Runs the pipeline on one page. Failure is reported in the outcome, not thrown. */
    private suspend fun translatePage(
        app: Context,
        projects: ProjectRepository,
        settings: SettingsRepository,
        pipeline: Pipeline,
        projectId: String,
        pageId: String,
        glossary: String,
        recent: ArrayDeque<String>,
        report: (String, Float) -> Unit,
    ): Outcome {
        // One bar for the page: reading takes the first part, translating and cleaning the rest
        suspend fun runStages(stages: Set<Stage>, from: Float, to: Float): Page {
            val current = projects.read(projectId) ?: error("The project folder is gone")
            val page = current.pages.first { it.id == pageId }
            pipeline.run(
                project = current,
                pages = listOf(page),
                stages = stages,
                onProgress = { progress ->
                    report(progress.stage.label, from + (to - from) * progress.fraction.coerceIn(0f, 1f))
                },
                isCancelled = { job?.isActive != true },
                onPageUpdated = { updated, stage, previous -> projects.savePage(projectId, updated, stage, previous) },
            )
            return projects.read(projectId)?.pages?.first { it.id == pageId } ?: page
        }

        var read = runStages(setOf(Stage.DETECTION, Stage.OCR), 0f, READ_SHARE)
        // A mark or single letter that was read off the artwork is not text to translate
        val stray = read.text.filter { it.source.isNotBlank() && !MissedText.isWords(it.source) }.map { it.id }.toSet()
        if (stray.isNotEmpty()) {
            val cleaned = read.copy(text = read.text.map { if (it.id in stray) it.copy(source = "", translation = "") else it })
            projects.savePage(projectId, cleaned, Stage.OCR, read)
            read = cleaned
        }
        val found = read.text.count { it.source.isNotBlank() }
        PipelineLog.line("translate job: ${read.label} has $found line(s) of text")
        // A box with nothing readable in it is artwork or a mark, so it stays as drawn instead of
        // being erased to a blank patch
        val unread = read.text.count { it.source.isBlank() }
        if (found > 0 && unread > 0) {
            PipelineLog.line("translate job: $unread box(es) with nothing to read are left as drawn")
            val cleaned = read.copy(text = read.text.filter { it.source.isNotBlank() })
            projects.savePage(projectId, cleaned, Stage.OCR, read)
            read = cleaned
        }
        // Nothing to translate: say so, and skip the slow cleaning of a page that stays as it is
        if (found == 0) return Outcome(read, emptyList(), ok = true, empty = true)
        val skipped = ArrayList<Box>()
        if (settings.skipSoundEffects) {
            val effects = soundEffects(read)
            // A page where everything looks like lettering is translated whole, not left alone
            if (effects.isNotEmpty() && effects.size < found) {
                val ids = effects.map { it.id }.toSet()
                skipped += effects.map { it.box }
                projects.savePage(
                    projectId,
                    read.copy(text = read.text.map { if (it.id in ids) it.copy(source = "", translation = "") else it }),
                    Stage.OCR,
                    read,
                )
            }
        }
        pipeline.extraInstructions = extraFor(glossary, recent)
        val finished = runStages(setOf(Stage.TRANSLATION, Stage.INPAINTING), READ_SHARE, 1f)
        val lines = finished.text.filter { it.source.isNotBlank() }
        // Text that came back with nothing translated means the provider failed
        val failed = lines.isNotEmpty() && lines.all { it.translation.isBlank() }
        PipelineLog.line("translate job: ${read.label} translated ${lines.count { it.translation.isNotBlank() }}/${lines.size}, ${skipped.size} left as drawn")
        if (!failed) {
            lines.takeIf { it.isNotEmpty() }?.let { page ->
                recent.addLast(page.joinToString("\n") { "${it.source} => ${it.translation}" })
                while (recent.size > 2) recent.removeFirst()
            }
        }
        return Outcome(finished, skipped, ok = !failed)
    }

    /** Big lettering outside every speech bubble: sound effects, not dialogue or captions. */
    private fun soundEffects(page: Page): List<org.koitharu.kotatsu.mtl.model.TextLayer> {
        val bubbles = page.regions.filter { it.kind == RegionKind.BUBBLE }
        if (bubbles.isEmpty()) return emptyList()
        return page.text.filter { layer ->
            layer.source.isNotBlank() &&
                minOf(layer.box.width, layer.box.height) > page.width * SFX_MIN_SIDE &&
                bubbles.none { it.box.contains(layer.box.centerX, layer.box.centerY) }
        }
    }

    private fun extraFor(glossary: String, recent: ArrayDeque<String>): String = buildString {
        if (glossary.isNotBlank()) {
            append("\n\nGlossary. Always translate these terms exactly as written here:\n")
            append(glossary)
        }
        if (recent.isNotEmpty()) {
            append("\n\nContext. These are lines from the previous page, with the translation already used. ")
            append("Do not output them again. Use them only to keep names, pronouns and tone consistent:\n")
            append(recent.joinToString("\n"))
        }
    }

    /** Draws the finished page(s) and keeps the result; a cut page is stitched back into one picture. */
    private fun keep(
        app: Context,
        projects: ProjectRepository,
        projectId: String,
        item: Item,
        outcomes: List<Outcome>,
    ) {
        if (outcomes.size == 1) {
            val outcome = outcomes.first()
            val source = projects.pageBitmap(projectId, outcome.page)
            val cleanup = projects.cleanupBitmap(projectId, outcome.page)
            val picture = TranslatedPages.draw(app, outcome.page, source, cleanup, outcome.skipped)
            try {
                TranslatedPages.save(
                    app,
                    item.pageId,
                    outcome.page,
                    outcome.skipped,
                    projects.pageFile(projectId, outcome.page),
                    projects.cleanupFile(projectId, outcome.page),
                    picture,
                )
            } finally {
                picture.recycle()
            }
            return
        }
        val pieces = outcomes.map { outcome ->
            TranslatedPages.draw(
                app,
                outcome.page,
                projects.pageBitmap(projectId, outcome.page),
                projects.cleanupBitmap(projectId, outcome.page),
                outcome.skipped,
            )
        }
        val width = pieces.maxOf { it.width }
        val height = pieces.sumOf { it.height }
        // A very long strip in 32-bit colour can be more than the phone will give
        val config = if (width.toLong() * height * 4 > MAX_STITCH_BYTES) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        val whole = Bitmap.createBitmap(width, height, config)
        try {
            val canvas = Canvas(whole)
            var top = 0f
            for (piece in pieces) {
                canvas.drawBitmap(piece, 0f, top, null)
                top += piece.height
            }
            TranslatedPages.savePictureOnly(app, item.pageId, whole)
        } finally {
            whole.recycle()
            pieces.forEach { it.recycle() }
        }
    }

    private const val SFX_MIN_SIDE = 0.14f

    /** Share of a page's progress taken by finding and reading its text. */
    private const val READ_SHARE = 0.35f
    private const val MAX_STITCH_BYTES = 160L * 1024L * 1024L
}
