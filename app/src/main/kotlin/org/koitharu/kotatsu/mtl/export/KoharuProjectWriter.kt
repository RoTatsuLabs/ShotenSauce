package org.koitharu.kotatsu.mtl.export

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.koitharu.kotatsu.mtl.data.ProjectRepository
import org.koitharu.kotatsu.mtl.data.SettingsRepository
import org.koitharu.kotatsu.mtl.model.Align
import org.koitharu.kotatsu.mtl.model.KoharuFonts
import org.koitharu.kotatsu.mtl.model.Languages
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.Pt
import org.koitharu.kotatsu.mtl.model.Project
import org.koitharu.kotatsu.mtl.model.Region
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.TextDefaults
import org.koitharu.kotatsu.mtl.model.TextRole
import org.koitharu.kotatsu.mtl.model.WritingMode
import org.koitharu.kotatsu.mtl.render.PageRenderer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Writes a koharu 3 project (`.khr`): a SQLite database with one JSON page per
 * row and a content-addressed blob store.
 *
 * The schema and the JSON are koharu's own, as `koharu-scene` defines them:
 * `PRAGMA application_id` must be "KHRU" or koharu refuses the file before
 * reading a row, `Page`/`Background`/`Block`/`Text`/`Frame` reject an unknown
 * field, and a block's `mask` and `cleanup` parts carry their kind's fields
 * inline, with no `kind` key of their own.
 *
 * The background is the *clean* page - source artwork with the clean-up overlay
 * composited, no typeset text - and every Lemon text layer becomes a block with
 * its source and translation, so the file opens on the desktop showing the
 * translation over cleaned artwork. Inpainting is flattened into the
 * background: koharu's per-block clean-up and mask tile layers are written as
 * empty parts, because reproducing them would mean re-cutting the overlay into
 * its 64 px tiles for no gain.
 *
 * Blob keys are SHA-256 of the bytes, not koharu's BLAKE3. The key is opaque:
 * koharu looks a blob up by the string in the page JSON and never recomputes
 * it, so a file written here opens and re-saves cleanly.
 */
object KoharuProjectWriter {

    private const val VERSION = "1.3.0"

    /** `0x4B48_5255`, "KHRU": koharu's marker for a database it wrote. */
    private const val APPLICATION_ID = 0x4B485255

    private val json = Json { encodeDefaults = false }

    fun write(
        context: Context,
        projects: ProjectRepository,
        settings: SettingsRepository,
        project: Project,
        pages: List<Page>,
        output: OutputStream,
    ) {
        val work = File(context.cacheDir, "koharu-${UUID.randomUUID()}")
        work.mkdirs()
        val file = File(work, "export.khr")
        try {
            writeDatabase(context, projects, settings, project, pages, file)
            file.inputStream().use { it.copyTo(output) }
        } finally {
            file.delete()
            work.delete()
        }
    }

    private fun writeDatabase(
        context: Context,
        projects: ProjectRepository,
        settings: SettingsRepository,
        project: Project,
        pages: List<Page>,
        file: File,
    ) {
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            // `application_id` must land in an empty file, before the first
            // table creates a page: koharu refuses a database whose marker
            // isn't "KHRU" before it reads a row. Its page size of 16 KB is
            // Android's to choose (it pins 4 KB), which koharu reads happily.
            db.execSQL("PRAGMA application_id=$APPLICATION_ID")
            db.execSQL(
                "CREATE TABLE project(id TEXT PRIMARY KEY, version TEXT NOT NULL, pages TEXT NOT NULL, meta TEXT NOT NULL)",
            )
            db.execSQL("CREATE TABLE pages(id TEXT PRIMARY KEY, page TEXT NOT NULL)")
            db.execSQL(
                "CREATE TABLE tiles(layer TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, hash TEXT NOT NULL, PRIMARY KEY(layer,x,y))",
            )
            db.execSQL("CREATE TABLE blobs(hash TEXT PRIMARY KEY, bytes BLOB NOT NULL)")
            val meta = readMeta(context)
            val sourceTag = Languages.tag(project.sourceLanguage)
            val targetTag = Languages.tag(project.targetLanguage)
            val pageIds = pages.map { UUID.randomUUID().toString() }
            db.beginTransaction()
            try {
                pages.forEachIndexed { index, page ->
                    val pageId = pageIds[index]
                    val background = cleanPage(context, projects, settings, project, page)
                    val hash = sha256(background)
                    val blob = ContentValues().apply {
                        put("hash", hash)
                        put("bytes", background)
                    }
                    db.insertWithOnConflict("blobs", null, blob, SQLiteDatabase.CONFLICT_IGNORE)
                    val row = ContentValues().apply {
                        put("id", pageId)
                        put(
                            "page",
                            pageJson(
                                pageId,
                                page,
                                hash,
                                sourceTag,
                                targetTag,
                                context,
                                settings.fonts(),
                                settings.textDefaults(),
                            ).toString(),
                        )
                    }
                    db.insert("pages", null, row)
                }
                val ids = buildJsonArray { pageIds.forEach { add(it) } }
                val row = ContentValues().apply {
                    put("id", UUID.randomUUID().toString())
                    put("version", VERSION)
                    put("pages", ids.toString())
                    put("meta", meta.toString())
                }
                db.insert("project", null, row)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            db.close()
        }
    }

    /** Source + clean-up, no text: what koharu shows under the blocks. */
    private fun cleanPage(
        context: Context,
        projects: ProjectRepository,
        settings: SettingsRepository,
        project: Project,
        page: Page,
    ): ByteArray {
        val clean = PageRenderer.render(
            context = context,
            project = project,
            page = page.copy(text = emptyList()),
            source = projects.pageBitmap(project.id, page),
            cleanup = projects.cleanupBitmap(project.id, page),
            fontStack = settings.fonts(),
            defaults = settings.textDefaults(),
        ).bitmap
        val out = ByteArrayOutputStream()
        clean.compress(Bitmap.CompressFormat.PNG, 100, out)
        clean.recycle()
        return out.toByteArray()
    }

    // ---- page JSON ---------------------------------------------------------

    private fun pageJson(
        pageId: String,
        page: Page,
        backgroundHash: String,
        sourceTag: String,
        targetTag: String,
        context: Context,
        fontStack: List<String>,
        defaults: TextDefaults,
    ): JsonObject {
        val regions = page.regions.filter {
            it.kind == RegionKind.BUBBLE || it.kind == RegionKind.PANEL || it.kind == RegionKind.ONOMATOPOEIA
        }
        val holders = LinkedHashMap<String, MutableList<TextLayer>>()
        for (region in regions) holders[region.id] = ArrayList()
        val loose = ArrayList<TextLayer>()
        for (layer in page.text) {
            val bubble = layer.bubbleId?.let { id -> regions.firstOrNull { it.id == id } }
            val holder = bubble ?: regions.firstOrNull {
                it.kind == RegionKind.PANEL &&
                    it.box.contains(layer.box.centerX, layer.box.centerY)
            }
            if (holder != null) holders[holder.id]?.add(layer) else loose += layer
        }
        val layers = ArrayList<JsonObject>()
        // A balloon holds only blocks and texts, so a panel's blocks sit in it,
        // and a block outside every region sits on the page itself, which
        // may_hold allows.
        for (region in regions) {
            val blocks = holders[region.id].orEmpty().map {
                block(it, page, context, fontStack, defaults, sourceTag, targetTag)
            }
            val kind = if (region.kind == RegionKind.BUBBLE) "balloon" else "panel"
            layers += container(kind, regionPath(region), blocks)
        }
        layers += loose.map {
            block(it, page, context, fontStack, defaults, sourceTag, targetTag)
        }
        return buildJsonObject {
            put("id", pageId)
            putJsonObject("size") {
                put("width", page.width.coerceAtLeast(1))
                put("height", page.height.coerceAtLeast(1))
            }
            putJsonObject("background") {
                put("file", backgroundHash)
                put("visible", true)
            }
            put("layers", JsonArray(layers))
        }
    }

    private fun container(kind: String, outline: String, children: List<JsonObject>): JsonObject =
        buildJsonObject {
            put("id", uuid())
            put("name", "")
            put("visible", true)
            put("locked", false)
            put("opacity", 1.0)
            put("blend", "pass_through")
            put("attributes", buildJsonObject {})
            put("kind", kind)
            put("outline", outline)
            put("children", JsonArray(children))
        }

    private fun block(
        layer: TextLayer,
        page: Page,
        context: Context,
        fontStack: List<String>,
        defaults: TextDefaults,
        sourceTag: String,
        targetTag: String,
    ): JsonObject {
        // koharu stores one size per block; the app draws auto-fit text at a
        // size it works out per page, so the fitted size is what koharu has to
        // receive - its base size stays 24 otherwise, which is what showed
        // every box at 24. `best` then lets koharu's own fit adjust to its
        // metrics, and a fixed layer keeps its size with `none`.
        val fittedSize = PageRenderer.fittedFontSize(
            context,
            page,
            layer,
            fontStack,
            defaults,
        )
        val style = textStyle(layer, fittedSize)
        val frame = frame(layer, page)
        val transform = transform(layer, page)
        val direction = if (layer.typography.writingMode == WritingMode.VERTICAL) {
            "vertical"
        } else {
            "horizontal"
        }
        return buildJsonObject {
            put("id", uuid())
            put("name", "")
            put("visible", layer.visible)
            put("locked", false)
            put("opacity", layer.opacity.coerceIn(0f, 1f).toDouble())
            put("blend", "pass_through")
            put("attributes", buildJsonObject {})
            put("kind", "block")
            // `sfx` is koharu's "text drawn on the artwork" role, which is what
            // this app's free text usually is; only a layer marked as a sound
            // effect is written as `sfx`, so narration round-trips as `text`.
            put("role", if (layer.role == TextRole.SOUND_EFFECT) "sfx" else "text")
            put("source", text(layer.source, style, frame, sourceTag, transform, direction))
            // Absent, not empty: koharu's `Option<Text>` reads null as "not
            // translated yet", which is what a blank layer means here.
            put(
                "translation",
                if (layer.translation.isBlank()) {
                    JsonNull
                } else {
                    text(layer.translation, style, frame, targetTag, transform, direction)
                },
            )
            put("mask", part(mask = true))
            put("cleanup", part(mask = false))
            put("children", JsonArray(emptyList()))
        }
    }

    /** A block's own mask or clean-up part: kind fields inline, no `kind`. */
    private fun part(mask: Boolean): JsonObject = buildJsonObject {
        put("id", uuid())
        put("name", "")
        put("visible", true)
        put("locked", false)
        put("opacity", 1.0)
        put("blend", "normal")
        put("attributes", buildJsonObject {})
        if (mask) put("mode", "add")
        putJsonObject("offset") {
            put("x", 0)
            put("y", 0)
        }
        put("children", JsonArray(emptyList()))
    }

    private fun textStyle(layer: TextLayer, fittedSize: Float): JsonObject {
        val typography = layer.typography
        val font = KoharuFonts.toKoharu(typography.font)
        return buildJsonObject {
            putJsonObject("chars") {
                put("family", font.family)
                font.weight?.let { put("weight", it) }
                font.italic?.let { put("italic", it) }
                put("size", fittedSize.toDouble())
                put("fill", rgba(typography.color))
                if (typography.strokeWidth > 0f && alpha(typography.strokeColor) > 0) {
                    put("stroke", rgba(typography.strokeColor))
                    put("stroke_width", typography.strokeWidth.toDouble())
                }
            }
            put(
                "align",
                when (typography.alignment) {
                    Align.CENTER -> "center"
                    Align.END -> "end"
                    else -> "start"
                },
            )
        }
    }

    private fun frame(layer: TextLayer, page: Page): JsonObject {
        // The app frames a lone dialogue layer in its balloon; writing the
        // detected box here put koharu's text in a smaller frame than the one
        // the app fitted, so the size could not match either.
        val box = PageRenderer.frameFor(layer, page)
        val typography = layer.typography
        // `anchor` says where the lines sit along the block axis. This app
        // centres them vertically in the box for horizontal text, so a
        // horizontal frame anchored at `start` renders every line at the top
        // edge - which is what koharu did with the first exports. Vertical text
        // stacks its columns across the box, so there this app's horizontal
        // alignment *is* the block axis.
        val anchor = if (typography.writingMode != WritingMode.VERTICAL) {
            "center"
        } else {
            when (typography.alignment) {
                Align.START -> "start"
                Align.END -> "end"
                else -> "center"
            }
        }
        return buildJsonObject {
            putJsonObject("box") {
                putJsonObject("bounds") {
                    put("x", box.left.toDouble())
                    put("y", box.top.toDouble())
                    put("width", box.width.toDouble())
                    put("height", box.height.toDouble())
                }
                // The size written above is already the fitted one, so shrink
                // keeps it and only steps in if koharu's metrics need; it also
                // reads back as auto-fit. A fixed layer or an exact per-box
                // size keeps its size with none.
                val exact = typography.sizeOverride > 0f
                put("fit", if (typography.autoFit && !exact) "shrink" else "none")
                put("anchor", anchor)
            }
        }
    }

    private fun text(
        value: String,
        style: JsonObject,
        frame: JsonObject,
        language: String,
        transform: JsonArray,
        direction: String,
    ): JsonObject = buildJsonObject {
        if (value.isEmpty()) {
            put("content", JsonArray(emptyList()))
        } else {
            putJsonArray("content") {
                add(buildJsonObject { put("insert", value) })
            }
        }
        put("style", style)
        put("frame", frame)
        put("direction", direction)
        put("language", language)
        put("transform", transform)
    }

    /**
     * The layer's rotate grip as koharu's affine, which turns the frame about
     * the page origin; this app turns it about the box centre, so the
     * translation puts the centre back. Only a quarter turn survives: koharu
     * has no "rotate the box" value, and a free angle would shear the lettering
     * rather than spin it.
     */
    private fun transform(layer: TextLayer, page: Page): JsonArray {
        val quarter = Math.round(layer.angle / 90f) * 90f
        val snapped = abs(layer.angle - quarter) < 0.5f
        val radians = if (snapped) quarter.toDouble() * PI / 180.0 else 0.0
        val cos = cos(radians)
        val sin = sin(radians)
        // The renderer turns the text with the frame it was laid out in, which
        // for a lone dialogue layer is the balloon frame, not the detected box.
        // Pivoting on the box centre moved a rotated block in koharu.
        val frame = PageRenderer.frameFor(layer, page)
        val cx = frame.centerX.toDouble()
        val cy = frame.centerY.toDouble()
        val c = if (snapped) cx - cx * cos + cy * sin else 0.0
        val f = if (snapped) cy - cx * sin - cy * cos else 0.0
        // Rounding leaves -0.0 and 1e-17; write plain zeros.
        fun clean(value: Double): Double =
            if (abs(value) < 1e-9) 0.0 else Math.round(value * 1e6) / 1e6
        return buildJsonArray {
            add(buildJsonArray { add(clean(cos)); add(clean(-sin)); add(clean(c)) })
            add(buildJsonArray { add(clean(sin)); add(clean(cos)); add(clean(f)) })
        }
    }

    private fun rgba(color: Long): JsonArray {
        val a = ((color ushr 24) and 0xFF).toDouble() / 255.0
        val r = ((color ushr 16) and 0xFF).toDouble() / 255.0
        val g = ((color ushr 8) and 0xFF).toDouble() / 255.0
        val b = (color and 0xFF).toDouble() / 255.0
        return buildJsonArray { add(r); add(g); add(b); add(a) }
    }

    private fun alpha(color: Long): Int = ((color ushr 24) and 0xFF).toInt()

    // ---- geometry ----------------------------------------------------------

    private fun regionPath(region: Region): String =
        if (region.polygon.size >= 3) polygonPath(region.polygon) else rectPath(
            region.box.left,
            region.box.top,
            region.box.right,
            region.box.bottom,
        )

    private fun polygonPath(points: List<Pt>): String = buildString {
        points.forEachIndexed { index, point ->
            if (index == 0) append("M") else append(" L")
            append(n(point.x)).append(',').append(n(point.y))
        }
        append(" Z")
    }

    private fun rectPath(left: Float, top: Float, right: Float, bottom: Float): String =
        "M${n(left)},${n(top)} L${n(right)},${n(top)} L${n(right)},${n(bottom)} L${n(left)},${n(bottom)} Z"

    /**
     * A coordinate as a plain decimal. `Float.toString` gives `1.0E-4` for a
     * small value, which koharu's SVG path parser rejects, and one bad number
     * makes it refuse the whole page.
     */
    private fun n(value: Float): String {
        val rounded = Math.round(value * 1000f) / 1000f
        if (rounded == rounded.toInt().toFloat()) return rounded.toInt().toString()
        return String.format(java.util.Locale.US, "%.3f", rounded).trimEnd('0').trimEnd('.')
    }

    // ---- helpers -----------------------------------------------------------

    private fun readMeta(context: Context): JsonElement = runCatching {
        val text = context.assets.open("koharu_meta.json").bufferedReader().use { it.readText() }
        json.parseToJsonElement(text)
    }.getOrElse { buildJsonObject { put("styles", buildJsonObject {}) } }

    private fun uuid(): String = UUID.randomUUID().toString()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
