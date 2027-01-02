package org.koitharu.kotatsu.mtl.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.mtl.data.ProjectRepository
import org.koitharu.kotatsu.mtl.data.SettingsRepository
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.PageStatus
import org.koitharu.kotatsu.mtl.domain.pluralize
import org.koitharu.kotatsu.mtl.model.Project
import org.koitharu.kotatsu.mtl.model.Region
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.Stage
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.WritingMode
import org.koitharu.kotatsu.mtl.model.withDefaults
import org.koitharu.kotatsu.mtl.render.TextFit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Runs the five stages over the selected pages: detection, masking, OCR,
 * translation, and inpainting last when both it and translation are selected.
 *
 * Order and skip rules follow the desktop pipeline: detection feeds OCR and
 * inpainting, translation needs OCR text, a page that already has text regions
 * is not re-detected, and a page that already has a cleanup layer is not
 * re-inpainted.
 */
class Pipeline(
    private val context: Context,
    private val projects: ProjectRepository,
    private val settings: SettingsRepository,
) {

    /**
     * One progress report. [fraction] is already the run's overall share, not
     * a per-stage one: the pipeline weights the stages and the pages, so the
     * strip never has to guess and never jumps backwards between stages.
     */
    data class Progress(
        val stage: Stage,
        val message: String,
        val fraction: Float,
    )

    /** Added to the translator's instructions: the lines of the previous page. */
    @Volatile
    var extraInstructions: String = ""

    private var detector: PageDetector? = null
    /** The detector's model id and thresholds the cached instance was built with. */
    private var detectorKey: String? = null
    /** The dedicated bubble model, when auto-fit to bubble asks for one. */
    private var bubbleDetector: BubbleDetector? = null
    private var bubbleKey: String? = null
    /** The per-box text masker, when that is the masking choice. */
    private var textMasker: TextMaskModel? = null
    private var textMaskerKey: String? = null
    private var ocr: PageOcr? = null
    /** The OCR model id the cached reader was built with. */
    private var ocrKey: String? = null
    private var inpaint: InpaintEngine? = null
    /** Thread count the cached interpreters were opened with; -1 until set. */
    private var engineThreads = -1


    /**
     * Threading is read when a run starts. A changed count closes the cached
     * interpreters so they reopen with the new setting; nothing is closed while
     * the pipeline is using it.
     */
    private fun applyThreading() {
        val threads = Threading.threadsFor(settings.threadMode())
        if (threads == engineThreads) return
        PipelineLog.line("threading: ${settings.threadMode()} -> $threads thread(s)")
        detector?.close()
        bubbleDetector?.close()
        textMasker?.close()
        ocr?.close()
        inpaint?.close()
        detector = null
        detectorKey = null
        bubbleDetector = null
        bubbleKey = null
        textMasker = null
        textMaskerKey = null
        ocr = null
        ocrKey = null
        inpaint = null
        inpaintKey = null
        engineThreads = threads
    }

    /**
     * The detection model and thresholds are read from Settings each run; a
     * changed slider or a different model rebuilds the detector instead of
     * silently keeping the old one.
     */
    private fun detector(): PageDetector {
        val choice = StageModels.detector(settings.detectorModel)
        val key = "${choice.id}/${settings.textThreshold}/" +
            "${settings.bubbleThreshold}/${settings.panelThreshold}/${settings.removeCombinedBoxes}/${settings.combinedBoxCoverage}"
        val current = detector
        if (current != null && detectorKey == key) return current
        current?.close()
        val created: PageDetector = when (choice.kind) {
            ModelKind.ANIMETEXT -> AnimeTextDetector(
                file = choice.files.first(),
                scoreThreshold = choice.scoreThreshold,
                dropCombinedBoxes = settings.removeCombinedBoxes,
                threads = engineThreads,
                combinedBoxCoverage = settings.combinedBoxCoverage,
            )
            else -> ComicTextDetector(
                file = choice.files.first(),
                scoreThreshold = choice.scoreThreshold,
                dropCombinedBoxes = settings.removeCombinedBoxes,
                threads = engineThreads,
                combinedBoxCoverage = settings.combinedBoxCoverage,
            )
        }
        PipelineLog.line("detector: ${choice.name}")
        detector = created
        detectorKey = key
        return created
    }

    /**
     * The dedicated balloon model, or null for "From the detector".
     *
     * Like the text masker it is not a [PageDetector]: it answers only bubbles,
     * and only the auto-fit pass asks for it. It is cached for the same reason
     * as every other graph, and closed when the threading changes.
     */
    private fun bubbleDetector(): BubbleDetector? {
        val choice = StageModels.bubble(settings.bubbleModel)
        if (choice.kind == ModelKind.NONE) return null
        val key = "${choice.id}/${engineThreads}"
        val current = bubbleDetector
        if (current != null && bubbleKey == key) return current
        current?.close()
        val created: BubbleDetector = when (choice.kind) {
            ModelKind.BUBBLE_RTDETR -> ComicTextBubbleDetector(
                file = choice.files.first(),
                scoreThreshold = choice.scoreThreshold,
                threads = engineThreads,
            )

            ModelKind.BUBBLE_YOLO11 -> SpeechBubbleYoloDetector(
                file = choice.files.first(),
                scoreThreshold = choice.scoreThreshold,
                threads = engineThreads,
            )

            else -> return null
        }
        PipelineLog.line("bubble detection: ${choice.name}")
        bubbleDetector = created
        bubbleKey = key
        return created
    }

    /**
     * The per-box text masker, when that is the masking choice.
     *
     * It answers a mask for each text box rather than for the page, so it is not
     * a [PageDetector] and gets its own cache: the model file is opened once per
     * process and closed when the threading changes.
     */
    private fun textMasker(): TextMaskModel? {
        val choice = StageModels.masker(settings.maskModel)
        if (choice.kind != ModelKind.TEXT_MASK) return null
        val key = "${choice.id}/${engineThreads}"
        val current = textMasker
        if (current != null && textMaskerKey == key) return current
        current?.close()
        val created = TextMaskModel(choice.files.first(), engineThreads)
        PipelineLog.line("masking model: ${choice.name}")
        textMasker = created
        textMaskerKey = key
        return created
    }

    /**
     * The mask model's answer, plus the detector's own ink for any box it missed.
     *
     * A union of both would be wrong in the other direction: the ink of every
     * box would come back and drag the frames and arrows with it. Only a box the
     * model read as empty falls back to ink.
     */
    private fun maskFromSegmentation(
        source: Bitmap,
        texts: List<TextLayer>,
        segmented: Bitmap?,
    ): Bitmap? {
        if (segmented == null) return null
        val width = segmented.width
        val height = segmented.height
        val pixels = IntArray(width * height)
        segmented.getPixels(pixels, 0, width, 0, 0, width, height)
        // The page at mask scale, to tell which cells of a box are its ink: a
        // box the model did not see can still catch a stray cell or two of its
        // coarse plane, and "some cell is masked" would then leave the
        // lettering out in the cold.
        val pagePixels = IntArray(source.width * source.height)
        source.getPixels(pagePixels, 0, source.width, 0, 0, source.width, source.height)
        val pageWidth = source.width
        val uncovered = ArrayList<TextLayer>()
        for (layer in texts) {
            val box = layer.box
            val left = (box.left * TextMask.SCALE).toInt().coerceIn(0, width - 1)
            val top = (box.top * TextMask.SCALE).toInt().coerceIn(0, height - 1)
            val right = (box.right * TextMask.SCALE).toInt().coerceIn(left + 1, width)
            val bottom = (box.bottom * TextMask.SCALE).toInt().coerceIn(top + 1, height)
            var ink = 0
            var maskedInk = 0
            for (y in top until bottom) {
                val sourceY = (y / TextMask.SCALE).toInt().coerceIn(0, source.height - 1)
                val row = y * width
                for (x in left until right) {
                    val sourceX = (x / TextMask.SCALE).toInt().coerceIn(0, pageWidth - 1)
                    val color = pagePixels[sourceY * pageWidth + sourceX]
                    val luma = (android.graphics.Color.red(color) * 54 +
                        android.graphics.Color.green(color) * 183 +
                        android.graphics.Color.blue(color) * 19) shr 8
                    if (luma >= 100) continue
                    ink++
                    if (android.graphics.Color.red(pixels[row + x]) >= 127) maskedInk++
                }
            }
            // A box with almost no ink has nothing to mask; one whose ink the
            // model covered less than half of is a box it did not read.
            if (ink > 20 && maskedInk * 2 < ink) uncovered += layer
        }
        if (uncovered.isEmpty()) return segmented
        val fallback = TextMask.build(
            source.width,
            source.height,
            planes = emptyList(),
            source = source,
            inkBoxes = uncovered.map { it.box to it.angle },
        ) ?: return segmented
        if (fallback.width != width || fallback.height != height) {
            fallback.recycle()
            return segmented
        }
        val extra = IntArray(width * height)
        fallback.getPixels(extra, 0, width, 0, 0, width, height)
        fallback.recycle()
        var added = 0
        for (index in pixels.indices) {
            if (android.graphics.Color.red(extra[index]) >= 127 &&
                android.graphics.Color.red(pixels[index]) < 127
            ) {
                pixels[index] = -1
                added++
            }
        }
        PipelineLog.line(
            "mask: ${uncovered.size} of ${texts.size} box(es) fell back to ink, " +
                "$added cell(s) added",
        )
        val union = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        union.setPixels(pixels, 0, width, 0, 0, width, height)
        return union
    }

    /** The OCR model is read the same way: a different reader is a new instance. */
    private fun ocr(): PageOcr {
        val choice = StageModels.ocr(settings.ocrModel)
        val current = ocr
        if (current != null && ocrKey == choice.id) return current
        current?.close()
        val created: PageOcr = when (choice.kind) {
            ModelKind.HAYAI -> OcrEngine(context, engineThreads)

            ModelKind.PADDLE -> PaddleOcr(
                detFile = choice.files.first { it.endsWith("_det.onnx") },
                recFile = choice.files.first { it.endsWith("_rec.onnx") },
                dictFile = choice.files.first { it.endsWith(".json") },
                name = choice.name,
                threads = engineThreads,
            )

            ModelKind.CHARSPOT -> CharSpotOcr(
                modelFile = choice.files.first { it.endsWith(".onnx") },
                vocabFile = choice.files.first { it.endsWith(".json") },
                vocabPad = choice.vocabPad,
                budgetCells = choice.budgetCells,
                name = choice.name,
                threads = engineThreads,
            )

            else -> error("No reader is built for ${choice.kind}")
        }
        PipelineLog.line("ocr: ${choice.name}")
        ocr = created
        ocrKey = choice.id
        return created
    }

    /** The inpainting model and flat-fill setting the cached engine was built with. */
    private var inpaintKey: String? = null

    /**
     * Reading the model choice per run, like the other stages: a different
     * inpainter is a different engine, and the flat fills in front of it do not
     * change.
     */
    private fun inpaint(): InpaintEngine {
        val choice = StageModels.inpaint(settings.inpaintModel)
        val key = choice.id
        val current = inpaint
        if (current != null && inpaintKey == key) return current
        current?.close()
        val created = InpaintEngine(context, engineThreads, choice)
        PipelineLog.line("inpainting: ${choice.name}")
        inpaint = created
        inpaintKey = key
        return created
    }

    suspend fun run(
        project: Project,
        pages: List<Page>,
        stages: Set<Stage>,
        /**
         * What is still to run on one page. A resumed run has finished some
         * stages on some pages; the plan must not repeat detection or OCR on a
         * page whose boxes and text are already saved.
         */
        stagesForPage: (Page) -> Set<Stage> = { stages },
        textIds: Set<String>? = null,
        /** The fill-time mask growth for this run; the settings value otherwise. */
        maskDilation: Int = settings.maskDilation,
        onProgress: (Progress) -> Unit = {},
        isCancelled: () -> Boolean = { false },
        /**
         * A stage's page, ready to commit. [previous] is the page as the run
         * saw it before that stage, so a caller can tell an edit made while
         * the stage ran from the stage's own change.
         */
        onPageUpdated: (page: Page, stage: Stage, previous: Page?) -> Unit = { _, _, _ -> },
        /**
         * Called where the run may stop safely — before each page and before the
         * translation pass. Suspends while the run is paused; the native
         * engines are never held across it.
         */
        onPausePoint: suspend () -> Unit = {},
    ): Project = withContext(Threading.cpu) {
        applyThreading()
        var current = project
        val ordered = pages.sortedBy { page -> project.pages.indexOfFirst { it.id == page.id } }
        // A page is one unit of the strip; each selected stage gets an equal
        // share of it, and the translation pass keeps the tail so the bar does
        // not climb to 100 % at the end of detection and drop to 0 for OCR. A
        // translation-only run owns the whole bar.
        val pageStages = Stage.values().filter { it in stages && it != Stage.TRANSLATION }
        val translating = Stage.TRANSLATION in stages
        val tail = when {
            !translating -> 0f
            pageStages.isEmpty() -> 1f
            else -> 0.12f
        }
        // Inpainting is the long one, so when a run has both it, and translation
        // it goes last: the chapter's words are saved before the slow half
        // starts, and a run stopped in the middle keeps its translations. The
        // stage rows keep their numbers; only the order of the work changes.
        val inpaintLast = Stage.INPAINTING in stages && translating
        fun report(index: Int, stage: Stage, message: String, fraction: Float) {
            val clamped = fraction.coerceIn(0f, 1f)
            val overall = when {
                inpaintLast -> {
                    // Fixed shares: detect, mask, read, translate, fill.
                    val (from, to) = when (stage) {
                        Stage.DETECTION -> 0f to 0.22f
                        Stage.MASKING -> 0.22f to 0.30f
                        Stage.OCR -> 0.30f to 0.42f
                        Stage.TRANSLATION -> 0.42f to 0.55f
                        else -> 0.55f to 1f
                    }
                    from + (to - from) * if (stage == Stage.TRANSLATION) {
                        // One batched request covers every page; the fraction is
                        // already the pass's own share, not a page index.
                        clamped
                    } else {
                        (index + clamped) / ordered.size.coerceAtLeast(1)
                    }
                }

                stage == Stage.TRANSLATION -> (1f - tail) + tail * clamped

                else -> {
                    val slot = pageStages.indexOf(stage)
                    val within = if (slot < 0) clamped else (slot + clamped) / pageStages.size
                    (1f - tail) * ((index + within) / ordered.size.coerceAtLeast(1))
                }
            }
            onProgress(Progress(stage, message, overall.coerceIn(0f, 1f)))
        }

        suspend fun inpaintOne(index: Int, working: Page): Page =
            if (textIds != null) {
                // Per-textbox: only the boxes this run targets are filled,
                // and the result is composited onto the existing overlay.
                // With masking selected, the mask the stage just patched is
                // the hole; otherwise the box's own lettering is.
                inpaintLayers(
                    projectId = project.id,
                    page = working,
                    ids = textIds,
                    // Whichever stage produced the stored mask this run, the
                    // fill reads it: a resumed page has masking finished.
                    fromMask = Stage.MASKING in stages,
                    maskDilation = maskDilation,
                ) { message, fraction ->
                    report(index, Stage.INPAINTING, message, fraction)
                }
            } else {
                // Always a fresh overlay: compositing onto the old one kept
                // the previous (possibly wrong) fills and made a re-run a no-op.
                report(index, Stage.INPAINTING, "Inpainting ${working.label}", 0f)
                inpaintPage(project.id, working, maskDilation) { fraction ->
                    report(index, Stage.INPAINTING, "Inpainting ${working.label}", fraction)
                }
            }

        suspend fun detectOn(index: Int, page: Page) {
            var working = current.pages.firstOrNull { it.id == page.id } ?: return
            if (Stage.DETECTION !in stagesForPage(working) || isCancelled()) return
            report(index, Stage.DETECTION, "Detecting ${working.label}", 0f)
            // Detect first, then commit. The previous boxes, cleanup and
            // mask stay until the new analysis exists, so a failed
            // detection cannot leave the page empty on disk.
            val before = working
            working = detect(project.id, working, isCancelled) { fraction, message ->
                report(index, Stage.DETECTION, message, fraction)
            }
            if (isCancelled()) return
            current = replace(current, working)
            onPageUpdated(working, Stage.DETECTION, before)
        }

        suspend fun maskOn(index: Int, page: Page) {
            var working = current.pages.firstOrNull { it.id == page.id } ?: return
            if (Stage.MASKING !in stagesForPage(working) || isCancelled()) return
            report(index, Stage.MASKING, "Masking ${working.label}", 0f)
            val before = working
            working = if (textIds != null) {
                maskBoxes(project.id, working, textIds, isCancelled) { fraction, message ->
                    report(index, Stage.MASKING, message, fraction)
                }
            } else {
                mask(project.id, working, isCancelled) { fraction, message ->
                    report(index, Stage.MASKING, message, fraction)
                }
            }
            if (isCancelled()) return
            current = replace(current, working)
            // A "From the detector" run keeps the mask detection wrote;
            // committing it still marks the stage finished for a resume.
            onPageUpdated(working, Stage.MASKING, before)
        }

        suspend fun readOn(index: Int, page: Page) {
            var working = current.pages.firstOrNull { it.id == page.id } ?: return
            if (Stage.OCR !in stagesForPage(working) || isCancelled()) return
            val targets = working.text.filter { it.visible && (textIds == null || it.id in textIds) }
            if (targets.isEmpty()) return
            // Read, then commit. recognize() blanks each targeted box's old
            // translation only when it has the new source, so a failed read
            // leaves the previous text in place instead of erasing it on disk.
            val before = working
            working = recognize(project.id, working, textIds) { fraction, message ->
                report(index, Stage.OCR, message, fraction)
            }
            if (isCancelled()) return
            current = replace(current, working)
            onPageUpdated(working, Stage.OCR, before)
        }

        suspend fun fillOn(index: Int, page: Page) {
            val working = current.pages.firstOrNull { it.id == page.id } ?: return
            if (Stage.INPAINTING !in stagesForPage(working) || isCancelled()) return
            val before = working
            val filled = inpaintOne(index, working)
            // The engine stops between tiles; a result that arrived after Stop
            // must not be committed as finished.
            if (isCancelled()) return
            current = replace(current, filled)
            onPageUpdated(filled, Stage.INPAINTING, before)
        }

        if (inpaintLast) {
            // Phase order, matching the fixed shares below: every page's boxes,
            // then every mask, then every read. A whole page at a time made
            // detection of page 2 report inside 0-22 % after page 1's OCR had
            // already reported 30-42 %, so the bar went backwards.
            for (stage in listOf(Stage.DETECTION, Stage.MASKING, Stage.OCR)) {
                for ((index, page) in ordered.withIndex()) {
                    if (isCancelled()) break
                    onPausePoint()
                    when (stage) {
                        Stage.DETECTION -> detectOn(index, page)
                        Stage.MASKING -> maskOn(index, page)
                        else -> readOn(index, page)
                    }
                }
            }
        } else {
            for ((index, page) in ordered.withIndex()) {
                if (isCancelled()) break
                onPausePoint()
                detectOn(index, page)
                maskOn(index, page)
                readOn(index, page)
                fillOn(index, page)
            }
        }

        // Translation waits until every page has its OCR text, then goes out one
        // page per request: a provider counts requests, so a chapter costs one
        // per page now - the price of an answer that fits the read timeout and
        // an output ceiling, and of a failure that costs one page.
        var translatedPages: Set<String> = emptySet()
        if (Stage.TRANSLATION in stages && !isCancelled()) {
            onPausePoint()
            val targets = ordered.mapNotNull { page -> current.pages.firstOrNull { it.id == page.id } }
                .filter { page ->
                    Stage.TRANSLATION in stagesForPage(page) &&
                        page.text.any { it.source.isNotBlank() && (textIds == null || it.id in textIds) }
                }
            if (targets.isNotEmpty()) {
                val label = if (targets.size == 1) {
                    "Translating ${targets.first().label}"
                } else {
                    "Translating ${targets.size} pages"
                }
                report(0, Stage.TRANSLATION, label, 0f)
                // The pages as they were before the answer arrived, per page: a
                // translation typed while the request was in flight is the
                // user's, and the commit must leave it alone.
                val beforeTranslation = current.pages.associateBy { it.id }
                val batch = translatePages(
                    project.id,
                    current,
                    targets,
                    textIds,
                    // Inpainting reads the boxes for its mask, so a combined
                    // run crops after the fill instead (below). A page whose
                    // fill is already done or not selected crops now.
                    tight = { page -> Stage.INPAINTING !in stagesForPage(page) },
                ) { message, fraction ->
                    report(0, Stage.TRANSLATION, message, fraction)
                }
                current = batch.project
                translatedPages = batch.translated
                for (page in targets) {
                    // Only a page whose translation really arrived is committed
                    // for the stage; the rest stay unfinished for a resume.
                    if (page.id !in batch.translated) continue
                    current.pages.firstOrNull { it.id == page.id }?.let {
                        onPageUpdated(it, Stage.TRANSLATION, beforeTranslation[it.id])
                    }
                }
                // The finished pages are already on disk: failing here keeps the
                // work and names the request that stopped the batch.
                batch.failure?.let { throw IllegalStateException(it) }
            }
        }

        // The slow half, after the words are safe: a page at a time, each on
        // the mask its own detection wrote.
        if (inpaintLast && !isCancelled()) {
            for ((index, page) in ordered.withIndex()) {
                if (isCancelled()) break
                onPausePoint()
                val working = current.pages.firstOrNull { it.id == page.id } ?: continue
                if (Stage.INPAINTING !in stagesForPage(working)) continue
                val filled = inpaintOne(index, working)
                // The fill needed the frame the translation was fitted into;
                // now that it is done, a translated box can take its own size.
                // A page translated in an earlier run is translated too, even
                // though it is not in this run's translatedPages.
                val settled = if (
                    page.id in translatedPages || working.text.any { it.translation.isNotBlank() }
                ) {
                    TextFit.tighten(
                        context,
                        filled,
                        textIds ?: filled.text.mapTo(HashSet()) { it.id },
                        settings.fonts(),
                        settings.textDefaults(),
                    )
                } else {
                    filled
                }
                current = replace(current, settled)
                onPageUpdated(settled, Stage.INPAINTING, working)
            }
        }
        current
    }

    private fun replace(project: Project, page: Page): Project =
        project.copy(pages = project.pages.map { if (it.id == page.id) page else it })

    private fun detect(
        projectId: String,
        page: Page,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Page {
        if (isCancelled()) throw kotlinx.coroutines.CancellationException("Detection stopped")
        val source = projects.pageBitmap(projectId, page) ?: return page
        // Detection places the boxes; the mask is its own stage, so a page
        // can be masked again without finding them a second time.
        val result = detector().detect(source, isCancelled, onProgress = { phase, done, total ->
            val over = total.coerceAtLeast(1)
            when (phase) {
                // Opening the interpreters is the first tenth of the stage; the
                // pass count is what the rest of the bar measures.
                DetectPhase.LOADING ->
                    onProgress(0.1f * done / over, "Loading model ($done/$total)")

                DetectPhase.PASSES ->
                    onProgress(
                        0.1f + 0.9f * done / over,
                        "Detecting ${page.label} ($done/$total)",
                    )
            }
        })
        var regions = result.regions
        var texts = result.texts
        // The balloon model is attached to detection, not a stage of its own:
        // it runs once here, after the boxes exist, and only when the auto-fit
        // pass will use the answer. A model failure must not lose the boxes the
        // text detector just found, so it falls back to the detector's own
        // bubbles and lets detection finish.
        if (settings.autoFitToBubble) {
            onProgress(1f, "Detecting bubbles")
            val bubbles = try {
                bubbleDetector()?.detect(source, isCancelled) { done, total ->
                    onProgress(1f, "Detecting bubbles ($done/$total)")
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                PipelineLog.line("bubble detection failed: ${error.message}")
                null
            }
            if (!bubbles.isNullOrEmpty()) {
                regions = regions.filterNot { it.kind == RegionKind.BUBBLE } + bubbles
                texts = linkBubbles(texts, regions)
            }
        }
        // Text the detector walked past, found by the reader's own line finder
        val detectedCount = texts.size
        val missed = try {
            val reader = ocr()
            var lines = reader.findLines(source)
            // Light lettering on a dark balloon is what the line finder most often walks past, so
            // look again where the detector found a balloon without text, or found nothing at all
            val emptyBubbles = regions.filter { it.kind == RegionKind.BUBBLE }.map { it.box }
                .filter { bubble -> texts.none { bubble.contains(it.box.centerX, it.box.centerY) } }
            val lightLines = when {
                texts.isEmpty() -> reader.findLinesInverted(source, null)
                emptyBubbles.isNotEmpty() -> reader.findLinesInverted(source, emptyBubbles)
                else -> emptyList()
            }
            if (lightLines.isNotEmpty()) {
                PipelineLog.line(
                    "second look for light text: ${lightLines.size} line(s) " +
                        "(${emptyBubbles.size} balloon(s) without text, ${lines.size} line(s) found before)",
                )
                lines = lines + lightLines
            }
            MissedText.findBlocks(source, lines, texts.map { it.box })
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            PipelineLog.line("missed text search failed: ${error.message}")
            emptyList()
        }
        val recovered = missed.map { MissedText.layer(source, it.box) }
        // What each recovered box was built from, kept for the mask when the ink test gives up
        val recoveredLines = missed.indices.associate { recovered[it].id to missed[it].lines }
        if (recovered.isNotEmpty()) {
            PipelineLog.line("recovered ${recovered.size} text block(s) the detector missed")
            texts = linkBubbles(texts + recovered, regions)
        }
        PipelineLog.line(
            "text boxes on ${page.label}: $detectedCount from the detector, " +
                "${recovered.size} recovered, ${texts.size} in total",
        )
        // Balloons the model boxed (or missed) get the outline of the paper they are drawn on, so
        // lettering fitted to a round balloon stays inside its rim
        if (settings.autoFitToBubble && texts.isNotEmpty()) {
            try {
                val traced = PaperBubbles.refine(source, texts, regions, isCancelled)
                if (traced !== regions) {
                    regions = traced
                    texts = linkBubbles(texts, regions)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                PipelineLog.line("bubble outline failed: ${error.message}")
            }
        }
        val maskName = saveMask(projectId, page.id, result.mask)
        // Sampled ink can be grey or half-tone; the app defaults replace it for
        // new text unless the user turned them off. The global minimum is not
        // applied here: the text is still blank, so it is applied once OCR or
        // translation fills it (see applyMinimumOnce).
        val defaults = settings.textDefaults()
        val linked = texts.map { it.copy(typography = it.typography.withDefaults(defaults)) }
        val detected = page.copy(
            regions = regions,
            text = linked,
            maskFile = maskName,
            // The new analysis invalidates the old overlay. The file stays on
            // disk because undo may point at it; ProjectRepository.sweep()
            // removes what no page refers to any more.
            cleanupFile = null,
            status = PageStatus.DETECTED,
        )
        // The detector's mask has no ink for the recovered boxes; their own lettering is the mask
        return if (recovered.isEmpty()) {
            detected
        } else {
            maskBoxes(projectId, detected, recovered.map { it.id }.toSet(), isCancelled, lines = recoveredLines)
        }
    }

    /**
     * Links every text box to the smallest balloon that contains its centre.
     *
     * The dedicated bubble model replaces the detector's bubbles, so the old
     * `bubbleId` may point at a region that no longer exists. A box outside
     * every balloon gets null and frames itself, exactly as it did before.
     */
    private fun linkBubbles(texts: List<TextLayer>, regions: List<Region>): List<TextLayer> {
        val bubbles = regions.filter { it.kind == RegionKind.BUBBLE }
        if (bubbles.isEmpty()) return texts
        return texts.map { layer ->
            val containing = bubbles.filter { it.box.contains(layer.box.centerX, layer.box.centerY) }
            val bubble = containing.minByOrNull { it.box.width * it.box.height }
            layer.copy(bubbleId = bubble?.id)
        }
    }

    /** One mask bitmap as the page's mask file; the bitmap is recycled. */
    private fun saveMask(projectId: String, pageId: String, mask: Bitmap?): String? =
        mask?.let { bitmap ->
            val file = projects.newMaskFile(projectId, pageId)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            file.name
        }

    /**
     * The page's mask, built from the boxes already on it.
     *
     * The masker choice decides how: the comic text mask reads each box, and
     * a box it reads as empty falls back to its ink; "From the detector"
     * keeps the mask detection wrote, because those instance planes are not
     * stored anywhere else. A page with no mask and no detector choice falls
     * back to the ink of its boxes rather than masking whole rectangles.
     */
    private fun mask(
        projectId: String,
        page: Page,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Page {
        if (isCancelled()) throw kotlinx.coroutines.CancellationException("Masking stopped")
        val source = projects.pageBitmap(projectId, page) ?: return page
        val choice = StageModels.masker(settings.maskModel)
        val mask = if (choice.kind == ModelKind.TEXT_MASK) {
            val model = textMasker() ?: return page
            val segmented = model.mask(source, page.text, isCancelled) { done, total ->
                onProgress(
                    done / total.coerceAtLeast(1).toFloat(),
                    "Masking ${page.label} ($done/$total)",
                )
            } ?: return page
            val combined = maskFromSegmentation(source, page.text, segmented)
            if (combined !== segmented) segmented.recycle()
            combined
        } else {
            // The detector's mask is already on the page. Rebuilding it would
            // mean running detection again, which is a different stage.
            if (page.maskFile != null) return page
            TextMask.build(
                page.width,
                page.height,
                planes = emptyList(),
                source = source,
                inkBoxes = page.text.map { it.box to it.angle },
            )
        }
        if (isCancelled()) {
            // The model stops mid-page, so [mask] may hold only the boxes it
            // reached. Saving that would mark masking finished with a partial
            // page; throw instead, so a resume builds the whole mask.
            mask?.recycle()
            throw kotlinx.coroutines.CancellationException("Masking stopped")
        }
        if (mask == null) {
            PipelineLog.line("mask: nothing to mask on ${page.label}")
            return page
        }
        val name = saveMask(projectId, page.id, mask) ?: return page
        return page.copy(maskFile = name)
    }

    /**
     * Re-masks just the given boxes, inside the page's stored mask.
     *
     * A whole-page masking pass would rewrite every box's mask to fix one
     * broken box, so the masker's answer is stamped into the selected boxes'
     * area only and every other cell keeps what it had. A page that has no
     * mask yet is built whole, exactly as the page-wide stage would, so its
     * other boxes are not left with none.
     */
    private fun maskBoxes(
        projectId: String,
        page: Page,
        ids: Set<String>,
        isCancelled: () -> Boolean = { false },
        lines: Map<String, List<Box>> = emptyMap(),
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Page {
        if (isCancelled()) throw kotlinx.coroutines.CancellationException("Masking stopped")
        val targets = page.text.filter { it.id in ids }
        if (targets.isEmpty()) return page
        val stored = if (page.maskFile == null) null else projects.maskBitmap(projectId, page)
        // Nothing to patch: build the whole page, the way the stage does.
        if (stored == null) return mask(projectId, page, isCancelled, onProgress)
        val source = projects.pageBitmap(projectId, page) ?: run {
            stored.recycle()
            return page
        }
        val choice = StageModels.masker(settings.maskModel)
        val boxMask = if (choice.kind == ModelKind.TEXT_MASK) {
            val model = textMasker() ?: run {
                stored.recycle()
                return page
            }
            val segmented = model.mask(source, targets, isCancelled) { done, total ->
                onProgress(
                    done / total.coerceAtLeast(1).toFloat(),
                    "Masking ${pluralize(targets.size, "text box", "text boxes")} ($done/$total)",
                )
            } ?: run {
                stored.recycle()
                return page
            }
            val combined = maskFromSegmentation(source, targets, segmented)
            if (combined !== segmented) segmented.recycle()
            combined
        } else {
            // "From the detector" keeps detection's instance planes, and only
            // the boxes detection made have one. A hand-drawn box has none, so
            // its own lettering is the mask that always exists.
            TextMask.ink(
                source,
                targets.map { it.box },
                targets.map { it.angle },
                targets.map { lines[it.id].orEmpty() },
            )
        }
        if (isCancelled()) {
            boxMask?.recycle()
            stored.recycle()
            throw kotlinx.coroutines.CancellationException("Masking stopped")
        }
        if (boxMask == null) {
            stored.recycle()
            PipelineLog.line("mask: no lettering in ${targets.size} text box(es) on ${page.label}")
            return page
        }
        if (boxMask.width != stored.width || boxMask.height != stored.height) {
            boxMask.recycle()
            stored.recycle()
            return page
        }
        val width = stored.width
        val height = stored.height
        val pixels = IntArray(width * height)
        stored.getPixels(pixels, 0, width, 0, 0, width, height)
        val fresh = IntArray(width * height)
        boxMask.getPixels(fresh, 0, width, 0, 0, width, height)
        // Only the cells a target box owns are replaced: the new mask inside
        // its rectangle, and nothing outside it, so a neighbouring balloon
        // keeps the mask it had.
        for (layer in targets) {
            val left = (layer.box.left * TextMask.SCALE).roundToInt().coerceIn(0, width - 1)
            val top = (layer.box.top * TextMask.SCALE).roundToInt().coerceIn(0, height - 1)
            val right = (layer.box.right * TextMask.SCALE).roundToInt().coerceIn(left + 1, width)
            val bottom = (layer.box.bottom * TextMask.SCALE).roundToInt().coerceIn(top + 1, height)
            for (y in top until bottom) {
                val row = y * width
                for (x in left until right) pixels[row + x] = fresh[row + x]
            }
        }
        boxMask.recycle()
        stored.recycle()
        val patched = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        patched.setPixels(pixels, 0, width, 0, 0, width, height)
        val name = saveMask(projectId, page.id, patched) ?: return page
        return page.copy(maskFile = name)
    }

    private suspend fun recognize(
        projectId: String,
        page: Page,
        ids: Set<String>? = null,
        onProgress: (Float, String) -> Unit,
    ): Page {
        val source = projects.pageBitmap(projectId, page) ?: return page
        // The same filter the OCR stage counts with: a hidden box is not read,
        // so its source and translation are left alone.
        val targets = page.text.filter { it.visible && (ids == null || it.id in ids) }
        onProgress(0f, "Reading ${page.label} (${targets.size} boxes)")
        val texts = HashMap<String, String>(targets.size)
        val straight = targets.filter { abs(it.angle) < 0.5f }
        val angled = targets.filter { abs(it.angle) >= 0.5f }
        val total = targets.size.coerceAtLeast(1)
        // Straight boxes first, then one turned batch per angle. The share is
        // scaled across every group, so the OCR stage never restarts at 0 when
        // the rotated batch begins.
        var base = 0
        fun report(fraction: Float, groupSize: Int) {
            val overall = (base + fraction.coerceIn(0f, 1f) * groupSize) / total
            onProgress(overall.coerceIn(0f, 1f), "Reading ${page.label} (${targets.size} boxes)")
        }
        try {
            if (straight.isNotEmpty()) {
                val read = ocr().recognizePage(source, straight.map { it.box }) { fraction ->
                    report(fraction, straight.size)
                }
                for ((index, layer) in straight.withIndex()) {
                    val read = read.getOrNull(index)
                    if (read != null && !read.failed) texts[layer.id] = read.text
                }
                base += straight.size
            }
            // A turned box is read from a copy of the page turned upright, so
            // the recogniser sees straight lines instead of a diagonal.
            for ((angle, group) in angled.groupBy { it.angle }) {
                val rotated = rotatePage(source, -angle)
                val boxes = group.map { rotateBox(it.box, -angle, source.width, source.height) }
                val read = try {
                    ocr().recognizePage(rotated, boxes) { fraction ->
                        report(fraction, group.size)
                    }
                } finally {
                    rotated.recycle()
                }
                for ((index, layer) in group.withIndex()) {
                    val read = read.getOrNull(index)
                    if (read != null && !read.failed) texts[layer.id] = read.text
                }
                base += group.size
            }
        } catch (error: Exception) {
            PipelineLog.line("ocr failed: ${error.message}")
            // The caller commits only a page this returns, so letting the
            // failure through keeps the page's previous source text.
            throw error
        }
        if (texts.isEmpty() && targets.isNotEmpty()) {
            // Every crop failed: committing would mark OCR finished with the
            // page blank. Fail instead, so the resume reads it again.
            throw IllegalStateException(
                "OCR read nothing on ${page.label} (${targets.size} boxes failed).",
            )
        }
        val updated = HashMap<String, TextLayer>(targets.size)
        for (layer in targets) {
            val text = texts[layer.id].orEmpty()
            val direction = when {
                layer.direction != WritingMode.AUTO -> layer.direction
                layer.box.height >= layer.box.width * 1.15f -> WritingMode.VERTICAL
                else -> WritingMode.HORIZONTAL
            }
            // A new source makes the old translation wrong, and only the
            // boxes this run targets are touched, so a single-box re-read
            // leaves the rest of the page alone.
            updated[layer.id] = layer.copy(source = text, translation = "", direction = direction)
        }
        onProgress(1f, "Read ${page.label} (${targets.size} boxes)")
        val result = page.copy(
            text = page.text.map { updated[it.id] ?: it },
            status = PageStatus.READ,
        )
        // The text now exists, so the global minimum can be applied once to a
        // box that would otherwise be too small, and an exact size from a
        // previous edit can be fitted to its real box.
        val withMinimum = TextFit.applyMinimumOnce(
            context,
            result,
            settings.minFontSize,
            settings.fonts(),
            settings.textDefaults(),
            updated.keys,
        )
        return TextFit.ensureExactBoxes(
            context,
            withMinimum,
            settings.fonts(),
            settings.textDefaults(),
            updated.keys,
        )
    }

    /** A copy of the page turned about its centre; same size, corners clipped. */
    private fun rotatePage(source: Bitmap, degrees: Float): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.translate(source.width / 2f, source.height / 2f)
        canvas.rotate(degrees)
        canvas.translate(-source.width / 2f, -source.height / 2f)
        canvas.drawBitmap(source, 0f, 0f, Paint())
        return out
    }

    /** A box's corners turned about the page centre, as their bounding box. */
    private fun rotateBox(box: Box, degrees: Float, width: Int, height: Int): Box {
        val cx = width / 2f
        val cy = height / 2f
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for ((x, y) in listOf(
            box.left to box.top,
            box.right to box.top,
            box.right to box.bottom,
            box.left to box.bottom,
        )) {
            val point = org.koitharu.kotatsu.mtl.domain.Rotation.point(x, y, cx, cy, degrees)
            if (point.x < left) left = point.x
            if (point.x > right) right = point.x
            if (point.y < top) top = point.y
            if (point.y > bottom) bottom = point.y
        }
        return Box(
            left.coerceIn(0f, width.toFloat()),
            top.coerceIn(0f, height.toFloat()),
            right.coerceIn(0f, width.toFloat()),
            bottom.coerceIn(0f, height.toFloat()),
        )
    }

    /**
     * Translates every targeted segment in [pages], **one page per request**,
     * and writes the answers back in the same order.
     *
     * The queue is built page by page in project order and consumed the same
     * way, so a provider that returns a reordered or short array cannot move a
     * translation onto another box. A page is the largest unit a request may
     * carry: a chapter batched into one request was measured never to come back
     * inside the read timeout, and a single answer for a whole project also
     * risks the provider's output ceiling. Handing a whole project to a chatbot
     * in one go is the .csv export's job, not this client's.
     */
    /**
     * What a translation batch produced, and what stopped it.
     *
     * [translated] is the pages whose answer really arrived; a request that died
     * leaves its page out, so the caller can save the rest and let a resume pick
     * the others up. [failure] is what the run has to report, or null when every
     * page landed.
     */
    private data class TranslationResult(
        val project: Project,
        val translated: Set<String> = emptySet(),
        val failure: String? = null,
    )

    private suspend fun translatePages(
        projectId: String,
        project: Project,
        pages: List<Page>,
        ids: Set<String>? = null,
        /** Crop each translated box to its text; false while a fill still needs the roomy frame. */
        tight: (Page) -> Boolean = { true },
        onProgress: (String, Float) -> Unit = { _, _ -> },
    ): TranslationResult {
        val provider = settings.providerId
        val providerName = Providers.labelOf(provider, settings.customEndpoints())
        val local = settings.customEndpoints().firstOrNull { it.id == provider }?.local == true
        val translator = Translation.create(
            provider,
            settings.key(provider),
            settings.model(provider),
            settings.base(provider),
            session = settings.opencodeSession(),
            local = local,
        )
        val ordered = pages.sortedBy { candidate ->
            project.pages.indexOfFirst { page -> page.id == candidate.id }
        }

        // One request per page, in project order: its boxes are read and
        // written together, so the answer's order is the page's own.
        val batches = ArrayList<Pair<Page, List<Triple<String, String, String>>>>()
        for (page in ordered) {
            val segments = page.text
                .filter { it.source.isNotBlank() && (ids == null || it.id in ids) }
                .map { Triple(page.id, it.id, it.source) }
            if (segments.isNotEmpty()) batches += page to segments
        }
        if (batches.isEmpty()) return TranslationResult(project)
        val targets = batches.sumOf { it.second.size }
        PipelineLog.line(
            "translate: $targets segment(s) from ${batches.size} page(s) " +
                "in ${batches.size} request(s), one page each",
        )

        // Only the Gemini client takes an image, and every request is one page
        // now, so each page carries its own instead of one standing in for a
        // batch.
        val withImage = Providers.kindOf(provider) == Provider.Kind.GEMINI &&
            settings.sendPageImage
        var updated = project
        var applied = 0
        val translated = HashSet<String>()
        var failure: String? = null
        for ((index, batch) in batches.withIndex()) {
            val (page, chunk) = batch
            val share = 0.05f + 0.75f * index / batches.size
            onProgress("Sending to $providerName (${index + 1}/${batches.size})", share)
            onProgress("Translating ${page.label} (${index + 1}/${batches.size})", share + 0.01f)
            val pageImage = if (withImage) projects.pageBitmap(projectId, page) else null
            // A page dying to a dropped connection must cost that page, not the
            // chapter: the 1.72 log ends with 'Software caused connection abort'
            // seven minutes in, with ten requests already paid for.
            var attempt = 0
            var answer: List<String>? = null
            var lastError: Throwable? = null
            while (answer == null) {
                attempt++
                try {
                    answer = translator.translate(
                        texts = chunk.map { it.third },
                        sourceLanguage = settings.sourceLanguage,
                        targetLanguage = settings.targetLanguage,
                        instructions = settings.instructions + extraInstructions,
                        page = pageImage,
                        reasoning = settings.reasoning(provider),
                        onStream = { chars ->
                            // A local model writes the array token by token: the
                            // strip counts what has arrived instead of sitting
                            // still for minutes. The fraction sits inside this
                            // page's share, so the bar never jumps backwards
                            // when the answer is applied.
                            onProgress(
                                "Receiving from $providerName (${index + 1}/${batches.size}) · $chars chars",
                                share + 0.75f / batches.size * 0.5f,
                            )
                        },
                    )
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    lastError = error
                    // A local endpoint is not retried: a timeout means the
                    // server is slow or gone, and waiting another ten minutes
                    // on the same page is not a fix.
                    val attempts = if (local) 1 else TRANSLATE_ATTEMPTS
                    if (!isTransientTranslationFailure(error) || attempt >= attempts) break
                    PipelineLog.line(
                        "translate: ${page.label} failed " +
                            "(${error.message?.take(160)}); retrying",
                    )
                    onProgress(
                        "Retrying $providerName (${index + 1}/${batches.size})",
                        share,
                    )
                    delay(TRANSLATE_RETRY_MS * attempt)
                }
            }
            val translations = answer
            if (translations == null) {
                val reason = lastError?.message?.take(200) ?: "no answer"
                failure = "Translation stopped at ${page.label} ($reason). The " +
                    "${translated.size} page(s) translated so far are saved; resume " +
                    "from the run bar to finish the rest."
                PipelineLog.line("translate: ${page.label} gave up: $reason")
                break
            }
            // One answer per segment, or nothing: a short array used to put the
            // source text into the translation, which looked translated but was
            // not; an extra one would shift every following line.
            if (translations.size != chunk.size) {
                failure = "The translator returned ${translations.size} segment(s) for " +
                    "${chunk.size} on ${page.label}; that page was not applied, and " +
                    "the ${translated.size} page(s) before it are saved."
                PipelineLog.line("translate: ${page.label} answered ${translations.size}/${chunk.size}")
                break
            }
            for ((slot, target) in chunk.withIndex()) {
                val (pageId, layerId, _) = target
                updated = applyTranslation(updated, pageId, layerId, translations[slot])
                translated += pageId
                applied++
            }
            onProgress(
                "Applied $applied/$targets",
                0.05f + 0.75f * (index + 1) / batches.size,
            )
        }
        // Mark every page that received a translation, and only those: a page
        // whose request failed stays unfinished so the resume picks it up.
        updated = updated.copy(
            pages = updated.pages.map { page ->
                if (page.id in translated) {
                    val withMinimum = TextFit.applyMinimumOnce(
                        context,
                        page,
                        settings.minFontSize,
                        settings.fonts(),
                        settings.textDefaults(),
                        ids,
                    )
                    val fitted = TextFit.ensureExactBoxes(
                        context,
                        withMinimum,
                        settings.fonts(),
                        settings.textDefaults(),
                        ids,
                    )
                    // Auto-fit to bubble is a text-size pass, so it waits for
                    // the translation: fitting the frame to the source text and
                    // then replacing that text would size the wrong thing. It
                    // is one-time per box, like the minimum; the explicit
                    // Settings action applies the current percentage again.
                    val settled = if (settings.autoFitToBubble) {
                        TextFit.applyBubbleFit(
                            context,
                            fitted,
                            settings.bubbleFitPercent,
                            settings.minFontSize,
                            settings.fonts(),
                            settings.textDefaults(),
                            ids,
                        )
                    } else {
                        fitted
                    }
                    // The translation is what the page will show, so the box now
                    // takes its size: a roomy detection frame or a balloon
                    // becomes the text's own box, as it does when a box is
                    // deselected in the editor. The crop pins the drawn size,
                    // so the text does not move or re-wrap. A fill that follows
                    // still needs the original frame for its mask, so it is
                    // cropped after the fill instead.
                    if (!tight(page)) {
                        settled.copy(status = PageStatus.TRANSLATED)
                    } else {
                        val cropped = TextFit.tighten(
                            context,
                            settled,
                            ids ?: settled.text.mapTo(HashSet()) { it.id },
                            settings.fonts(),
                            settings.textDefaults(),
                        )
                        cropped.copy(status = PageStatus.TRANSLATED)
                    }
                } else {
                    page
                }
            },
        )
        onProgress(
            if (failure == null) "Applied to ${batches.size} page(s)" else "Applied $applied of $targets",
            1f,
        )
        return TranslationResult(updated, translated, failure)
    }


    /** One layer's translation, over the project as it stands now. */
    private fun applyTranslation(project: Project, pageId: String, layerId: String, text: String): Project =
        project.copy(
            pages = project.pages.map { page ->
                if (page.id != pageId) {
                    page
                } else {
                    page.copy(
                        text = page.text.map { layer ->
                            if (layer.id == layerId) layer.copy(translation = text) else layer
                        },
                    )
                }
            },
        )

    /**
     * Fills just the given textboxes and lays the result over the existing
     * cleanup overlay. A full-page inpaint replaces the overlay outright; this
     * one must only touch the boxes it was given.
     *
     * A plain fill takes the ink inside the boxes: a textbox has no instance
     * mask of its own, and masking the whole box (as this used to) erased the
     * artwork around the lettering — a white rectangle. With masking in the
     * run, the page mask the masking stage just patched is the hole instead,
     * trimmed to these boxes so a neighbouring balloon is not filled.
     */
    private suspend fun inpaintLayers(
        projectId: String,
        page: Page,
        ids: Set<String>,
        /** True after a masking pass: the stored mask is the hole. */
        fromMask: Boolean = false,
        /** Fill-time mask growth, in page pixels. */
        maskDilation: Int = settings.maskDilation,
        onProgress: (String, Float) -> Unit,
    ): Page {
        val targets = page.text.filter { it.id in ids }
        if (targets.isEmpty()) return page
        applyThreading()
        val source = projects.pageBitmap(projectId, page) ?: return page
        val bubbles = page.regions.filter { it.kind == RegionKind.BUBBLE }.map { it.polygon }
        val panels = page.regions.filter { it.kind == RegionKind.PANEL }.map { it.box }
        val boxes = targets.map { it.box }
        val angles = targets.map { it.angle }
        val stored = if (fromMask) projects.maskBitmap(projectId, page) else null
        val base = stored ?: TextMask.ink(source, boxes, angles)
        if (base == null) {
            PipelineLog.line("inpaint: no lettering in ${targets.size} textbox(es), skipped")
            onProgress("Nothing to remove in ${pluralize(targets.size, "text box", "text boxes")}", 1f)
            return page
        }
        // The same fill-time growth the page path applies: one mask cell is
        // two page pixels, and the slider steps in twos. It is not written
        // into the stored mask, so filling twice does not compound it.
        val extraCells = maskDilation / 2
        val mask = if (extraCells > 0) TextMask.dilate(base, extraCells) else base
        val overlay = inpaint().inpaint(
            InpaintEngine.Request(
                source = source,
                mask = mask,
                maskScale = TextMask.SCALE,
                boxes = boxes,
                panels = panels,
                keepInsideBoxes = fromMask,
                grow = maskDilation,
            ),
            onProgress = { fraction -> onProgress("Inpainting ${pluralize(targets.size, "text box", "text boxes")}", fraction) },
        )
        if (mask !== base) mask.recycle()
        base.recycle()
        if (overlay == null) {
            onProgress("Nothing to remove in ${pluralize(targets.size, "text box", "text boxes")}", 1f)
            return page
        }
        return compositeOverlay(projectId, page, overlay)
    }

    suspend fun inpaintPage(
        projectId: String,
        page: Page,
        /** Fill-time mask growth, in page pixels; the settings value otherwise. */
        maskDilation: Int = settings.maskDilation,
        onProgress: (Float) -> Unit = {},
    ): Page {
        applyThreading()
        val source = projects.pageBitmap(projectId, page) ?: return page
        val stored = projects.maskBitmap(projectId, page)
        // No stored mask: a page imported without one (a .khr project, an
        // archive whose masks were dropped) used to reach the engine with
        // every box as a hole, which paints each rectangle over the artwork.
        // Rebuild the lettering from the boxes instead, and leave the page
        // alone when they hold no ink at all.
        val mask = stored ?: TextMask.build(
            page.width,
            page.height,
            planes = emptyList(),
            source = source,
            inkBoxes = page.text.map { it.box to it.angle },
        )?.also {
            PipelineLog.line(
                "inpaint: no stored mask for ${page.label}, rebuilt the ink mask",
            )
        }
        PipelineLog.line(
            "inpaint: mask " + (mask?.let { "${it.width}x${it.height}" } ?: "missing") +
                " for ${page.label}, ${page.text.size} box(es)",
        )
        if (mask == null) {
            // Nothing to erase: do not write an empty overlay over a page.
            PipelineLog.line("inpaint: nothing masked on ${page.label}, page left alone")
            return page
        }
        // Mask dilation belongs to the fill, not to the stored mask: a page
        // re-filled twice must not grow twice. One mask cell is two page pixels,
        // and the slider steps in twos.
        val extraCells = maskDilation / 2
        val effective = if (extraCells > 0) TextMask.dilate(mask, extraCells) else mask
        val bubbles = page.regions.filter { it.kind == RegionKind.BUBBLE }.map { it.polygon }
        val panels = page.regions.filter { it.kind == RegionKind.PANEL }.map { it.box }
        val boxes = page.text.map { it.box }
        val angles = page.text.map { it.angle }
        val overlay = inpaint().inpaint(
            InpaintEngine.Request(
                source = source,
                mask = effective,
                maskScale = TextMask.SCALE,
                boxes = boxes,
                panels = panels,
                keepInsideBoxes = true,
                grow = maskDilation,
            ),
            onProgress,
        )
        if (effective !== mask) effective.recycle()
        mask.recycle()
        if (overlay == null) {
            // Every mask cell was outside the boxes (or gone): leave the page
            // as it is. Replacing a good overlay with a transparent one is not
            // "untouched", it is losing the previous fill.
            PipelineLog.line("inpaint: nothing left to fill on ${page.label}, page left alone")
            return page
        }
        // A page-level inpaint rebuilds the overlay from scratch; keeping the
        // old one would preserve whatever wrong fill we are re-running to fix.
        return replaceOverlay(projectId, page, overlay)
    }

    /** Manual removal: paints the strokes into a mask and inpaints just that. */
    suspend fun removeRegion(
        projectId: String,
        page: Page,
        mask: Bitmap,
    ): Page {
        applyThreading()
        val source = projects.pageBitmap(projectId, page) ?: return page
        val overlay = inpaint().inpaint(
            InpaintEngine.Request(
                source = source,
                mask = mask,
                maskScale = TextMask.SCALE,
            ),
        )
        mask.recycle()
        if (overlay == null) return page
        return compositeOverlay(projectId, page, overlay)
    }

    private fun replaceOverlay(projectId: String, page: Page, overlay: Bitmap): Page {
        // The previous overlay is *not* deleted: undo points at it, and a file
        // that vanishes turns "undo the fill" into "undo every fill". Orphans
        // are swept when the project is next opened.
        val file = projects.newCleanupFile(projectId, page.id)
        val written = runCatching {
            file.outputStream().use { overlay.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.getOrDefault(false)
        overlay.recycle()
        if (!written) {
            file.delete()
            error("The filled page could not be written to ${file.name}.")
        }
        projects.invalidate(page)
        return page.copy(cleanupFile = file.name, status = PageStatus.CLEANED)
    }

    private fun compositeOverlay(projectId: String, page: Page, overlay: Bitmap): Page {
        val existing = projects.cleanupBitmap(projectId, page)?.copy(Bitmap.Config.ARGB_8888, true)
            ?: Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(existing)
        canvas.drawBitmap(overlay, 0f, 0f, Paint())
        overlay.recycle()
        val file = projects.newCleanupFile(projectId, page.id)
        val written = runCatching {
            file.outputStream().use { existing.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.getOrDefault(false)
        existing.recycle()
        if (!written) {
            file.delete()
            error("The filled page could not be written to ${file.name}.")
        }
        projects.invalidate(page)
        // A fresh name makes the canvas reload the overlay immediately. The
        // overlay it replaced stays on disk because undo points at it; the
        // project sweep removes it once nothing refers to it.
        return page.copy(cleanupFile = file.name, status = PageStatus.CLEANED)
    }

    fun close() {
        detector?.close()
        textMasker?.close()
        ocr?.close()
        inpaint?.close()
        detector = null
        detectorKey = null
        textMasker = null
        textMaskerKey = null
        ocr = null
        ocrKey = null
        inpaint = null
        inpaintKey = null
    }

    companion object {
        /**
         * Segments per translation request. The provider answered 11 segments in
         * 6 s and 25 in 33 s; 179 in one request (a whole chapter) ran past the
         * 90 s read timeout, so the batch is split and each call stays well
         * inside it.
         */
        
/**
 * A chunk that fails on the network gets two more tries before the batch
 * stops: three attempts, two seconds then four.
 */
private const val TRANSLATE_ATTEMPTS = 4
private const val TRANSLATE_RETRY_MS = 2_000L

        fun maskFromStrokes(width: Int, height: Int, strokes: List<Pair<Box, Float>>): Bitmap {
            val scale = TextMask.SCALE
            val mask = Bitmap.createBitmap(
                (width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            val canvas = Canvas(mask)
            canvas.drawColor(Color.BLACK)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            for ((box, radius) in strokes) {
                val left = box.left * scale
                val top = box.top * scale
                val right = box.right * scale
                val bottom = box.bottom * scale
                canvas.drawRoundRect(left, top, right, bottom, radius * scale, radius * scale, paint)
            }
            return mask
        }
    }
}
