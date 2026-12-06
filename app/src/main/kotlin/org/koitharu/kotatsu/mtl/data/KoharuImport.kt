package org.koitharu.kotatsu.mtl.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koitharu.kotatsu.mtl.model.Align
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.KoharuFonts
import org.koitharu.kotatsu.mtl.ai.PipelineLog
import org.koitharu.kotatsu.mtl.model.Languages
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.PageStatus
import org.koitharu.kotatsu.mtl.model.Project
import org.koitharu.kotatsu.mtl.model.Region
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.TextRole
import org.koitharu.kotatsu.mtl.model.Typography
import org.koitharu.kotatsu.mtl.model.WritingMode
import org.koitharu.kotatsu.mtl.model.newId
import java.io.File
import java.io.FileOutputStream
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Reads a koharu 3 project (`.khr`): SQLite with a page JSON tree and a
 * content-addressed blob/tile store.
 *
 * The page background is one image blob; cleanup/mask raster layers are grids
 * of 64 px zlib-compressed tiles (RGBA for cleanup, one alpha byte for masks).
 * They are composited into Lemon's single cleanup PNG and mask PNG per page.
 * Every fallback is deliberate: a missing or invalid background becomes a
 * white page, an unreadable blob or tile is skipped, an unknown layer kind is
 * ignored, and an unknown font resolves through [KoharuFonts]. A project that
 * is not a koharu database returns null; a failed import deletes the half-made
 * folder.
 */
class KoharuImport(
    private val context: Context,
    private val projects: ProjectRepository,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Language tags seen in the file being imported, by how many texts use each. */
    private val sourceTags = HashMap<String, Int>()
    private val targetTags = HashMap<String, Int>()

    fun isKoharu(uri: Uri): Boolean =
        displayName(uri).endsWith(".khr", ignoreCase = true)

    fun import(uri: Uri): Project? {
        val name = displayName(uri).substringBeforeLast('.').ifBlank { "Koharu project" }
        val temp = File(context.cacheDir, "koharu-${newId("in")}.khr")
        sourceTags.clear()
        targetTags.clear()
        var createdDir: File? = null
        return try {
            if (!copyLimited(uri, temp)) return null
            val db = SQLiteDatabase.openDatabase(temp.path, null, SQLiteDatabase.OPEN_READONLY)
            try {
                val meta = readMeta(db)
                val pageIds = readPageOrder(db)
                if (pageIds.isEmpty()) return null
                val pageRows = readPages(db)
                val now = System.currentTimeMillis()
                val project = Project(id = newId("p"), name = name, createdAt = now, lastUsedAt = now)
                val dir = projects.newFolder(name)
                projects.register(project, dir)
                createdDir = dir
                val pages = ArrayList<Page>()
                val styleFamilies = parseStyles(meta)
                for ((index, pageId) in pageIds.withIndex()) {
                    val root = pageRows[pageId] ?: continue
                    val page = readPage(db, project.id, index, root, styleFamilies)
                    if (page != null) pages += page
                }
                if (pages.isEmpty()) {
                    projects.discard(dir)
                    createdDir = null
                    return null
                }
                val scene = project.copy(
                    name = dir.name,
                    pages = pages,
                    sourceLanguage = pick(sourceTags) ?: "Japanese",
                    targetLanguage = pick(targetTags) ?: "English",
                )
                projects.save(scene)
                createdDir = null
                scene
            } finally {
                db.close()
            }
        } catch (_: Throwable) {
            createdDir?.let { projects.discard(it) }
            null
        } finally {
            temp.delete()
        }
    }

    /** The language most of the file's texts are in, as this app names it. */
    private fun pick(votes: Map<String, Int>): String? =
        votes.maxByOrNull { it.value }?.key?.let { Languages.nameOf(it) }

    // ---- database ----------------------------------------------------------

    private fun readMeta(db: SQLiteDatabase): JsonElement =
        db.rawQuery("SELECT meta FROM project LIMIT 1", null).use { cursor ->
            if (cursor.moveToFirst()) {
                runCatching { json.parseToJsonElement(cursor.getString(0)) }.getOrNull()
            } else {
                null
            }
        } ?: JsonObject(emptyMap())

    private fun readPageOrder(db: SQLiteDatabase): List<String> =
        db.rawQuery("SELECT pages FROM project LIMIT 1", null).use { cursor ->
            if (!cursor.moveToFirst()) return emptyList()
            val text = cursor.getString(0)
            runCatching {
                json.parseToJsonElement(text).jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }
            }.getOrElse { emptyList() }
        }

    private fun readPages(db: SQLiteDatabase): Map<String, JsonObject> {
        val result = LinkedHashMap<String, JsonObject>()
        db.rawQuery("SELECT id, page FROM pages", null).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val text = cursor.getString(1) ?: continue
                val parsed = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: continue
                result[id] = parsed
            }
        }
        return result
    }

    private fun readPage(
        db: SQLiteDatabase,
        projectId: String,
        index: Int,
        root: JsonObject,
        styleFamilies: Map<String, Map<String, String?>>,
    ): Page? {
        val pageId = newId("pg")
        val size = root["size"] as? JsonObject
        var width = size?.get("width")?.jsonPrimitive?.intOrNull ?: 0
        var height = size?.get("height")?.jsonPrimitive?.intOrNull ?: 0
        val backgroundHash = root["background"]?.jsonObject?.get("file")?.jsonPrimitive?.contentOrNull
        val backgroundBytes = backgroundHash?.let { blob(db, it) }
        // The page size decides how big a bitmap the renderer allocates, and it
        // comes from an untrusted file: a page claiming 60,000 px is 14 GB. Take
        // the decoded background's size whenever the claim is missing or absurd,
        // then clamp either way.
        val limits = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (backgroundBytes != null) {
            android.graphics.BitmapFactory.decodeByteArray(backgroundBytes, 0, backgroundBytes.size, limits)
        }
        val decodedWidth = limits.outWidth
        val decodedHeight = limits.outHeight
        val usable = width in 1..SceneFiles.MAX_PAGE_EDGE && height in 1..SceneFiles.MAX_PAGE_EDGE
        if (!usable && decodedWidth > 0 && decodedHeight > 0) {
            width = decodedWidth
            height = decodedHeight
        }
        width = SceneFiles.clampEdge(width)
        height = SceneFiles.clampEdge(height)
        val imageFile = writeBackground(projectId, pageId, backgroundBytes, width, height)
        val regions = ArrayList<Region>()
        val layers = ArrayList<TextLayer>()
        val cleanupIds = LinkedHashMap<String, Origin>()
        val maskIds = LinkedHashMap<String, Origin>()
        val rootLayers = root["layers"]?.jsonArray
        if (rootLayers != null) {
            walkLayers(rootLayers, null, regions, layers, cleanupIds, maskIds, styleFamilies, width, height)
        }
        val cleanupFile = compositeCleanup(db, projectId, pageId, cleanupIds, width, height)
        val maskFile = compositeMask(db, projectId, pageId, maskIds, width, height)
        val status = when {
            layers.any { it.translation.isNotBlank() } -> PageStatus.TRANSLATED
            layers.any { it.source.isNotBlank() } -> PageStatus.READ
            else -> PageStatus.DETECTED
        }
        return Page(
            id = pageId,
            label = (index + 1).toString(),
            imageFile = imageFile,
            width = width,
            height = height,
            cleanupFile = cleanupFile,
            maskFile = maskFile,
            regions = regions,
            text = layers,
            status = status,
        )
    }

    private fun writeBackground(
        projectId: String,
        pageId: String,
        bytes: ByteArray?,
        width: Int,
        height: Int,
    ): String {
        val magic = bytes?.take(12)
        val extension = when {
            magic == null || magic.size < 12 -> "png"
            magic[0] == 0xFF.toByte() && magic[1] == 0xD8.toByte() && magic[2] == 0xFF.toByte() -> "jpg"
            magic[0] == 0x89.toByte() && magic[1] == 0x50.toByte() -> "png"
            magic[0] == 'R'.code.toByte() && magic[8] == 'W'.code.toByte() -> "webp"
            else -> "png"
        }
        val valid = bytes != null && bytes.isNotEmpty() && runCatching {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            bounds.outWidth > 0 && bounds.outHeight > 0
        }.getOrDefault(false)
        val file = projects.newPageFile(projectId, pageId, if (valid) extension else "png")
        if (valid) {
            file.writeBytes(bytes)
            return file.name
        }
        // Fallback: a blank page so the project still opens.
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(android.graphics.Color.WHITE)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file.name
    }

    // ---- page tree ---------------------------------------------------------

    private fun walkLayers(
        array: JsonArray,
        parentBubble: String?,
        regions: MutableList<Region>,
        layers: MutableList<TextLayer>,
        cleanupIds: MutableMap<String, Origin>,
        maskIds: MutableMap<String, Origin>,
        styles: Map<String, Map<String, String?>>,
        pageWidth: Int,
        pageHeight: Int,
    ) {
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            when (obj["kind"]?.jsonPrimitive?.contentOrNull) {
                "panel", "balloon" -> {
                    val kind = if (obj["kind"]?.jsonPrimitive?.contentOrNull == "balloon") {
                        RegionKind.BUBBLE
                    } else {
                        RegionKind.PANEL
                    }
                    val id = newId("rg")
                    val outline = obj["outline"]?.jsonPrimitive?.contentOrNull
                    val box = pathBounds(outline) ?: Box(0f, 0f, pageWidth.toFloat(), pageHeight.toFloat())
                    regions += Region(id = id, kind = kind, box = box, polygon = boxPolygon(box))
                    val children = obj["children"]?.jsonArray
                    if (children != null) {
                        walkLayers(
                            children,
                            if (kind == RegionKind.BUBBLE) id else parentBubble,
                            regions, layers, cleanupIds, maskIds, styles, pageWidth, pageHeight,
                        )
                    }
                }

                "block" -> {
                    val layer = readBlock(obj, parentBubble, styles, pageWidth, pageHeight) ?: continue
                    layers += layer
                    part(obj["cleanup"])?.let { (id, origin) -> cleanupIds[id] = origin }
                    part(obj["mask"])?.let { (id, origin) -> maskIds[id] = origin }
                    val children = obj["children"]?.jsonArray
                    if (children != null) {
                        walkLayers(children, parentBubble, regions, layers, cleanupIds, maskIds, styles, pageWidth, pageHeight)
                    }
                }

                else -> Unit
            }
        }
    }

    private fun readBlock(
        obj: JsonObject,
        bubbleId: String?,
        styles: Map<String, Map<String, String?>>,
        pageWidth: Int,
        pageHeight: Int,
    ): TextLayer? {
        val source = obj["source"] as? JsonObject
        val translation = obj["translation"] as? JsonObject ?: source ?: return null
        val sourceText = quillText(source)
        val translationText = quillText(translation)
        vote(source, sourceText, sourceTags)
        vote(translation, translationText, targetTags)
        val chars = translation["style"]?.jsonObject?.get("chars")?.jsonObject
        val family = chars?.get("family")?.jsonPrimitive?.contentOrNull
            ?: metaFamily(translation, styles)
        val weight = chars?.get("weight")?.jsonPrimitive?.intOrNull
        val italic = chars?.get("italic")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
        val text = translationText.ifBlank { sourceText }
        val font = KoharuFonts.resolve(family, weight, italic, text)
        val size = chars?.get("size")?.jsonPrimitive?.floatOrNull?.coerceIn(6f, 300f) ?: 24f
        val fill = colorOf(chars?.get("fill")) ?: 0xFF000000L
        val strokeWidth = chars?.get("stroke_width")?.jsonPrimitive?.floatOrNull ?: 0f
        val stroke = colorOf(chars?.get("stroke")) ?: 0x00000000L
        val alignment = when (translation["style"]?.jsonObject?.get("align")?.jsonPrimitive?.contentOrNull) {
            "center" -> Align.CENTER
            "end", "right" -> Align.END
            else -> Align.START
        }
        val frame = translation["frame"] as? JsonObject
        val direction = frame?.get("direction")?.jsonPrimitive?.contentOrNull
        val box = frameBox(frame) ?: Box(
            pageWidth * 0.35f,
            pageHeight * 0.35f,
            pageWidth * 0.65f,
            pageHeight * 0.65f,
        )
        val fits = frame?.get("box")?.jsonObject?.get("fit")?.jsonPrimitive?.contentOrNull
        // koharu's shrink is the default and matches this app's auto-fit: the
        // set size unless the text would overflow. `best` fills the frame,
        // which auto-fit also handles; `none` and `grow` keep the size.
        val autoFit = fits == null || fits == "shrink" || fits == "best"
        val angle = angleOf(translation["transform"])
        val typography = Typography(
            font = font,
            autoFit = autoFit,
            size = size,
            color = fill,
            strokeColor = stroke,
            strokeWidth = strokeWidth.coerceAtLeast(0f),
            alignment = alignment,
            writingMode = when (direction) {
                "vertical" -> WritingMode.VERTICAL
                "horizontal" -> WritingMode.HORIZONTAL
                else -> WritingMode.AUTO
            },
        )
        return TextLayer(
            id = newId("tx"),
            bubbleId = bubbleId,
            source = sourceText,
            translation = translationText,
            box = box,
            angle = angle,
            typography = typography,
            visible = obj["visible"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true,
            opacity = obj["opacity"]?.jsonPrimitive?.floatOrNull?.coerceIn(0f, 1f) ?: 1f,
            role = if (obj["role"]?.jsonPrimitive?.contentOrNull == "sfx") {
                TextRole.SOUND_EFFECT
            } else {
                TextRole.DIALOGUE
            },
            direction = typography.writingMode,
            autoFrame = autoFit && bubbleId != null,
        )
    }

    private fun quillText(obj: JsonObject?): String {
        val content = obj?.get("content") as? JsonArray ?: return ""
        return content.mapNotNull { item ->
            runCatching {
                (item as? JsonObject)?.get("insert")?.jsonPrimitive?.contentOrNull
            }.getOrNull()
        }.joinToString("")
    }

    private fun vote(text: JsonObject?, value: String, votes: HashMap<String, Int>) {
        if (value.isBlank()) return
        val tag = text?.get("language")?.jsonPrimitive?.contentOrNull ?: return
        votes[tag] = (votes[tag] ?: 0) + 1
    }

    /** A block's `mask` or `cleanup` part: its tile layer id and grid origin. */
    private fun part(element: JsonElement?): Pair<String, Origin>? {
        val obj = element as? JsonObject ?: return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val offset = obj["offset"] as? JsonObject
        val x = offset?.get("x")?.jsonPrimitive?.intOrNull ?: 0
        val y = offset?.get("y")?.jsonPrimitive?.intOrNull ?: 0
        return id to Origin(x, y)
    }

    private data class Origin(val x: Int, val y: Int)

    private fun frameBox(frame: JsonObject?): Box? {
        val bounds = frame?.get("box")?.jsonObject?.get("bounds")?.jsonObject
        if (bounds != null) {
            val x = bounds["x"]?.jsonPrimitive?.floatOrNull
            val y = bounds["y"]?.jsonPrimitive?.floatOrNull
            val w = bounds["width"]?.jsonPrimitive?.floatOrNull
            val h = bounds["height"]?.jsonPrimitive?.floatOrNull
            if (x != null && y != null && w != null && h != null && w > 0f && h > 0f) {
                return Box(x, y, x + w, y + h)
            }
        }
        val path = frame?.get("path")?.jsonObject?.get("path")?.jsonPrimitive?.contentOrNull
        return pathBounds(path)
    }

    private fun angleOf(transform: JsonElement?): Float {
        val rows = transform as? JsonArray ?: return 0f
        val first = rows.getOrNull(0) as? JsonArray ?: return 0f
        val second = rows.getOrNull(1) as? JsonArray ?: return 0f
        // [[a, b, c], [d, e, f]] maps (x, y) to (a x + b y + c, d x + e y + f):
        // a quarter turn is a = e = 0, b = -1, d = 1, so the angle is
        // atan2(d, a), not atan2(b, a).
        val a = first.getOrNull(0)?.jsonPrimitive?.floatOrNull ?: 1f
        val d = second.getOrNull(0)?.jsonPrimitive?.floatOrNull ?: 0f
        val angle = Math.toDegrees(atan2(d.toDouble(), a.toDouble())).toFloat()
        return if (abs(angle) < 0.5f) 0f else angle
    }

    private fun colorOf(element: JsonElement?): Long? {
        val array = element as? JsonArray ?: return null
        if (array.size < 4) return null
        fun part(index: Int): Int =
            ((array[index].jsonPrimitive.floatOrNull ?: 0f).coerceIn(0f, 1f) * 255f).roundToInt()
        val a = part(3)
        return (a.toLong() shl 24) or
            (part(0).toLong() shl 16) or
            (part(1).toLong() shl 8) or
            part(2).toLong()
    }

    private fun pathBounds(path: String?): Box? {
        if (path.isNullOrBlank()) return null
        val numbers = Regex("-?\\d+(?:\\.\\d+)?").findAll(path)
            .mapNotNull { it.value.toFloatOrNull() }
            .toList()
        if (numbers.size < 2) return null
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var index = 0
        while (index + 1 < numbers.size) {
            val x = numbers[index]
            val y = numbers[index + 1]
            minX = minOf(minX, x)
            minY = minOf(minY, y)
            maxX = maxOf(maxX, x)
            maxY = maxOf(maxY, y)
            index += 2
        }
        if (maxX <= minX || maxY <= minY) return null
        return Box(minX, minY, maxX, maxY)
    }

    private fun boxPolygon(box: Box): List<org.koitharu.kotatsu.mtl.model.Pt> = listOf(
        org.koitharu.kotatsu.mtl.model.Pt(box.left, box.top),
        org.koitharu.kotatsu.mtl.model.Pt(box.right, box.top),
        org.koitharu.kotatsu.mtl.model.Pt(box.right, box.bottom),
        org.koitharu.kotatsu.mtl.model.Pt(box.left, box.bottom),
    )

    private fun parseStyles(meta: JsonElement): Map<String, Map<String, String?>> {
        val styles = (meta as? JsonObject)?.get("styles") as? JsonObject ?: return emptyMap()
        return styles.mapValues { (_, style) ->
            val obj = style as? JsonObject ?: return@mapValues emptyMap()
            obj.mapValues { (_, script) ->
                (script as? JsonObject)?.get("family")?.jsonPrimitive?.contentOrNull
            }
        }
    }

    private fun metaFamily(
        translation: JsonObject,
        styles: Map<String, Map<String, String?>>,
    ): String? {
        val kernel = translation["style"]?.jsonObject?.get("kernel")?.jsonPrimitive?.contentOrNull
        val language = translation["frame"]?.jsonObject?.get("language")?.jsonPrimitive?.contentOrNull
        val script = when (language) {
            "ja" -> "Jpan"
            "zh", "zh-cn", "zh-hans" -> "Hans"
            "zh-tw", "zh-hant" -> "Hant"
            "ko" -> "Hang"
            "ru" -> "Cyrl"
            "el" -> "Grek"
            else -> "Latn"
        }
        return styles[kernel ?: "antique"]?.get(script)
            ?: styles["antique"]?.get(script)
            ?: styles["antique"]?.get("Latn")
    }

    // ---- raster tiles ------------------------------------------------------

    private fun compositeCleanup(
        db: SQLiteDatabase,
        projectId: String,
        pageId: String,
        layers: Map<String, Origin>,
        width: Int,
        height: Int,
    ): String? {
        if (layers.isEmpty()) return null
        var touched = false
        val overlay = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(overlay)
        for ((layer, origin) in layers) {
            val tiles = readTiles(db, layer)
            for (tile in tiles) {
                val raw = inflate(tile.bytes) ?: continue
                if (raw.size != TILE * TILE * 4) continue
                val bitmap = Bitmap.createBitmap(TILE, TILE, Bitmap.Config.ARGB_8888)
                val pixels = IntArray(TILE * TILE)
                for (i in pixels.indices) {
                    val off = i * 4
                    val a = raw[off + 3].toInt() and 0xFF
                    val r = raw[off].toInt() and 0xFF
                    val g = raw[off + 1].toInt() and 0xFF
                    val b = raw[off + 2].toInt() and 0xFF
                    pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
                bitmap.setPixels(pixels, 0, TILE, 0, 0, TILE, TILE)
                // The block's part sets where its tile grid starts on the page.
                canvas.drawBitmap(
                    bitmap,
                    (origin.x + tile.x * TILE).toFloat(),
                    (origin.y + tile.y * TILE).toFloat(),
                    null,
                )
                bitmap.recycle()
                touched = true
            }
        }
        if (!touched) {
            overlay.recycle()
            return null
        }
        val file = projects.newCleanupFile(projectId, pageId)
        file.outputStream().use { overlay.compress(Bitmap.CompressFormat.PNG, 100, it) }
        overlay.recycle()
        return file.name
    }

    private fun compositeMask(
        db: SQLiteDatabase,
        projectId: String,
        pageId: String,
        layers: Map<String, Origin>,
        width: Int,
        height: Int,
    ): String? {
        if (layers.isEmpty()) return null
        var touched = false
        val mask = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(mask)
        for ((layer, origin) in layers) {
            for (tile in readTiles(db, layer)) {
                val raw = inflate(tile.bytes) ?: continue
                if (raw.size != TILE * TILE) continue
                val bitmap = Bitmap.createBitmap(TILE, TILE, Bitmap.Config.ARGB_8888)
                val pixels = IntArray(TILE * TILE) { index ->
                    val alpha = raw[index].toInt() and 0xFF
                    (alpha shl 24) or 0x00FFFFFF
                }
                bitmap.setPixels(pixels, 0, TILE, 0, 0, TILE, TILE)
                canvas.drawBitmap(
                    bitmap,
                    (origin.x + tile.x * TILE).toFloat(),
                    (origin.y + tile.y * TILE).toFloat(),
                    null,
                )
                bitmap.recycle()
                touched = true
            }
        }
        if (!touched) {
            mask.recycle()
            return null
        }
        val file = projects.newMaskFile(projectId, pageId)
        file.outputStream().use { mask.compress(Bitmap.CompressFormat.PNG, 100, it) }
        mask.recycle()
        return file.name
    }

    private data class Tile(val x: Int, val y: Int, val bytes: ByteArray)

    private fun readTiles(db: SQLiteDatabase, layer: String): List<Tile> {
        val tiles = ArrayList<Tile>()
        // One read per hash: a hostile database can point thousands of tile
        // rows at one blob, and reading it per row multiplied a 64 MB blob into
        // hundreds of gigabytes of heap. Repeats share the array, and the
        // unique bytes of a layer are capped as well.
        val byHash = HashMap<String, ByteArray?>()
        var unique = 0L
        db.rawQuery(
            "SELECT x, y, hash FROM tiles WHERE layer = ? LIMIT $MAX_TILES_PER_LAYER",
            arrayOf(layer),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val hash = cursor.getString(2) ?: continue
                val cached = byHash.containsKey(hash)
                val bytes = if (cached) {
                    byHash[hash]
                } else {
                    blob(db, hash).also { byHash[hash] = it }
                } ?: continue
                if (!cached) {
                    unique += bytes.size
                    if (unique > MAX_LAYER_BYTES) {
                        PipelineLog.line("koharu: layer $layer over its byte budget, rest skipped")
                        break
                    }
                }
                tiles += Tile(cursor.getInt(0), cursor.getInt(1), bytes)
            }
        }
        return tiles
    }

    /**
     * Reads one blob row.
     *
     * A page background is megabytes, and a plain `SELECT bytes` fails with
     * "Row too big to fit into CursorWindow" (the window is 2 MB), so the row is
     * read in `substr` pieces after asking for its length. `substr` keeps the
     * BLOB type, so no text decoding happens.
     */
    private fun blob(db: SQLiteDatabase, hash: String): ByteArray? {
        val size = db.rawQuery(
            "SELECT length(bytes) FROM blobs WHERE hash = ? LIMIT 1",
            arrayOf(hash),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            cursor.getLong(0)
        }
        if (size <= 0L || size > MAX_BLOB_BYTES) return null
        val bytes = ByteArray(size.toInt())
        var offset = 0
        while (offset < bytes.size) {
            val length = minOf(CHUNK_BYTES, bytes.size - offset)
            val part = db.rawQuery(
                "SELECT substr(bytes, ?, ?) FROM blobs WHERE hash = ? LIMIT 1",
                arrayOf((offset + 1).toString(), length.toString(), hash),
            ).use { cursor ->
                if (!cursor.moveToFirst()) return null
                cursor.getBlob(0)
            } ?: return null
            if (part.isEmpty()) return null
            System.arraycopy(part, 0, bytes, offset, part.size)
            offset += part.size
        }
        return bytes
    }

    private fun inflate(bytes: ByteArray): ByteArray? {
        val inflater = Inflater()
        inflater.setInput(bytes)
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        return try {
            var guard = 0
            while (!inflater.finished() && guard++ < 512) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buffer, 0, count)
                    if (out.size() > MAX_TILE_RAW_BYTES) return null
                }
            }
            if (out.size() == 0) null else out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    // ---- input -------------------------------------------------------------

    private fun copyLimited(uri: Uri, target: File): Boolean {
        val input = context.contentResolver.openInputStream(uri) ?: return false
        input.use { source ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_PROJECT_BYTES) return false
                    output.write(buffer, 0, count)
                }
            }
        }
        return true
    }

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')

    private companion object {
        const val TILE = 64
        const val CHUNK_BYTES = 512 * 1024
        const val MAX_PROJECT_BYTES = 1_536L * 1024 * 1024
        const val MAX_BLOB_BYTES = 64L * 1024 * 1024
        const val MAX_TILE_RAW_BYTES = 1024 * 1024
        const val MAX_TILES_PER_LAYER = 4096
        /** Unique blob bytes one tile layer may pull in. */
        const val MAX_LAYER_BYTES = 96L * 1024 * 1024
    }
}
