package org.koitharu.kotatsu.mtl.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class Pt(val x: Float, val y: Float)

/** Axis-aligned rectangle in page pixels. */
@Serializable
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun inset(amount: Float) = Box(left + amount, top + amount, right - amount, bottom - amount)

    fun contains(x: Float, y: Float): Boolean = x >= left && x <= right && y >= top && y <= bottom

    fun intersects(other: Box): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    fun union(other: Box) = Box(
        minOf(left, other.left),
        minOf(top, other.top),
        maxOf(right, other.right),
        maxOf(bottom, other.bottom),
    )

    fun clampTo(width: Int, height: Int) = Box(
        left.coerceIn(0f, width.toFloat()),
        top.coerceIn(0f, height.toFloat()),
        right.coerceIn(0f, width.toFloat()),
        bottom.coerceIn(0f, height.toFloat()),
    )

    companion object {
        fun fromCenter(cx: Float, cy: Float, w: Float, h: Float) =
            Box(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }
}

/** What the layout model found. Regions are analysis data, not layers. */
@Serializable
enum class RegionKind { TEXT, BUBBLE, PANEL, ONOMATOPOEIA }

@Serializable
data class Region(
    val id: String,
    val kind: RegionKind,
    val box: Box,
    /** Bubble outline, page pixels. Empty for text and panel regions. */
    val polygon: List<Pt> = emptyList(),
    val angle: Float = 0f,
    val score: Float = 0f,
)

@Serializable
enum class WritingMode { AUTO, HORIZONTAL, VERTICAL }

@Serializable
enum class Align { START, CENTER, END }

@Serializable
data class Typography(
    val font: String = Fonts.CCWILDWORDS,
    val autoFit: Boolean = true,
    val size: Float = 24f,
    /**
     * The size this box is drawn at when above 0; 0 lets auto-fit choose it.
     *
     * Serialized under the key `minSize` because that is what 1.82-1.92 called
     * it, when it was a floor. It is the actual size now: the size control
     * resizes the frame to fit it, and the renderer draws exactly this size.
     * The global minimum font size is no longer applied on every layout; it is
     * a one-time action in Settings -> Fonts.
     */
    @SerialName("minSize")
    val sizeOverride: Float = 0f,
    /**
     * The global minimum has been considered for this box once, or the user has
     * chosen its size/resized it. A run skips a flagged box, so reducing a size
     * by hand is not undone by the next minimum pass.
     */
    val minApplied: Boolean = false,
    /**
     * The one-time auto-fit to a bubble has considered this box. A later run
     * skips it, so a size the user chose afterwards is not overwritten; the
     * Settings action applies the fit again on request.
     */
    val bubbleApplied: Boolean = false,
    val color: Long = 0xFF000000,
    val strokeColor: Long = 0xFFFFFFFF,
    val strokeWidth: Float = 0f,
    val alignment: Align = Align.CENTER,
    val writingMode: WritingMode = WritingMode.AUTO,
    val lineHeight: Float = 1.2f,
)

@Serializable
enum class TextRole {
    /** Detected balloon text, fitted to its balloon until it is moved. */
    DIALOGUE,

    /** A box the user drew: narration, a caption, translated lettering. */
    FREE_TEXT,

    /**
     * Redrawn sound effect. Treated like [FREE_TEXT] on the canvas, but it
     * leaves as koharu's `sfx` role, where a narration box leaves as `text`.
     */
    SOUND_EFFECT,
}

@Serializable
data class TextLayer(
    val id: String,
    val regionId: String? = null,
    val bubbleId: String? = null,
    val source: String = "",
    val translation: String = "",
    val box: Box,
    val angle: Float = 0f,
    val typography: Typography = Typography(),
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val role: TextRole = TextRole.DIALOGUE,
    /** Writing direction the OCR stage measured; AUTO when unknown. */
    val direction: WritingMode = WritingMode.AUTO,
    /**
     * True while the frame is derived from the balloon. The first manual move
     * or resize pins [box] as the frame so the drag is what the user sees.
     */
    val autoFrame: Boolean = true,
    /**
     * The balloon's 100 % frame, saved when a bubble fit sized this box. The visible
     * [box] may be trimmed or moved afterwards; a later fit scales this frame to the
     * current percentage, so the base is never lost. Null until a fit ran.
     */
    val bubbleBox: Box? = null,
) {
    /**
     * What the canvas draws: the translation only. An untranslated layer stays
     * blank on the page instead of showing source text over the artwork; the
     * source is still editable in Properties.
     */
    val text: String get() = translation
}

@Serializable
enum class PageStatus { PENDING, DETECTED, READ, TRANSLATED, CLEANED }

@Serializable
data class Page(
    val id: String,
    val label: String,
    val imageFile: String,
    val width: Int,
    val height: Int,
    /** Inpainting overlay, null until inpainting has run. */
    val cleanupFile: String? = null,
    /** The overlay can be hidden without throwing it away. */
    val cleanupVisible: Boolean = true,
    /** Text mask PNG produced by detection, kept for re-inpainting. */
    val maskFile: String? = null,
    val regions: List<Region> = emptyList(),
    val text: List<TextLayer> = emptyList(),
    val status: PageStatus = PageStatus.PENDING,
) {
    val hasText: Boolean get() = text.isNotEmpty()
}

@Serializable
data class Project(
    val id: String,
    val name: String,
    val createdAt: Long,
    /** When the project was last opened or written by a run; 0 on an older scene. */
    val lastUsedAt: Long = 0,
    /**
     * Marked by hand from the project list. The app does not infer it: a
     * project whose pages read "translated" everywhere can still be marked
     * done, and one with a blank page can be marked translated on purpose.
     */
    val translated: Boolean = false,
    val pages: List<Page> = emptyList(),
    val sourceLanguage: String = "Japanese",
    val targetLanguage: String = "English",
    val instructions: String = "",
)

object Fonts {
    const val CCWILDWORDS = "CCWildWords"
    const val CCWILDWORDS_BOLD = "CCWildWords Bold"
    const val CCWILDWORDS_ITALIC = "CCWildWords Italic"
    const val CCWILDWORDS_LOWER = "CCWildWordsLower"
    const val CC_MEANWHILE = "CCMeanwhile"
    const val CC_VICTORY = "CCVictorySpeech"
    const val CC_YADA = "CCYadaYada"
    const val ACME = "ACMESecretAgent"
    const val CHAINSAW = "Chainsawz"
    const val CHEWED_PEN = "ChewedPen"
    const val CHAR = "Char"
    const val TEN_CENT = "TenCentSoviet"
    const val ANIME_ACE = "Anime Ace 3 BB"
    const val ASHCAN = "Ashcan BB"
    const val ASHCAN_BOLD = "Ashcan BB Bold"
    const val CREATIVE_BLOCK = "CreativeBlock BB"
    const val KOMIKA_SLICK = "Komika Slick"
    const val ADOBE_HEITI = "Adobe Heiti Std"
    const val SYSTEM = "System"

    /**
     * The face each id downloads from koharu's font dataset. Nothing is bundled:
     * these ids are what projects already store, so the mapping keeps them
     * working while the bytes come from the library.
     */
    val REMOTE = mapOf(
        CCWILDWORDS to "CCWildWords Regular.otf",
        CCWILDWORDS_BOLD to "CCWildWords Bold.otf",
        CCWILDWORDS_ITALIC to "CCWildWords Italic.otf",
        CCWILDWORDS_LOWER to "CCWildWordsLower Regular.otf",
        CC_MEANWHILE to "CCMeanwhile-Regular.ttf",
        CC_VICTORY to "CCVictorySpeech Regular.otf",
        CC_YADA to "CCYadaYadaYada.otf",
        ACME to "ACME Secret Agent BB.otf",
        CHAINSAW to "Chainsawz BB.otf",
        CHEWED_PEN to "Chewed Pen BB.otf",
        CHAR to "Char BB.otf",
        TEN_CENT to "10 Cent Soviet.ttf",
        ANIME_ACE to "Anime Ace 3 BB Italic.otf",
        ASHCAN to "Ashcan BB.otf",
        ASHCAN_BOLD to "Ashcan BB Bold.otf",
        CREATIVE_BLOCK to "CreativeBlock BB Regular.otf",
        KOMIKA_SLICK to "Komika Slick.ttf",
        ADOBE_HEITI to "Adobe 黑体 Std R.otf",
    )

    val LABELS = mapOf(
        CCWILDWORDS to "CC Wild Words",
        CCWILDWORDS_BOLD to "CC Wild Words Bold",
        CCWILDWORDS_ITALIC to "CC Wild Words Italic",
        CCWILDWORDS_LOWER to "CC Wild Words Lower",
        CC_MEANWHILE to "CC Meanwhile",
        CC_VICTORY to "CC Victory Speech",
        CC_YADA to "CC Yada Yada Yada",
        ACME to "ACME Secret Agent",
        CHAINSAW to "Chainsawz",
        CHEWED_PEN to "Chewed Pen",
        CHAR to "Char",
        TEN_CENT to "10 Cent Soviet",
        ANIME_ACE to "Anime Ace 3 BB Italic",
        ASHCAN to "Ashcan BB",
        ASHCAN_BOLD to "Ashcan BB Bold",
        CREATIVE_BLOCK to "Creative Block BB",
        KOMIKA_SLICK to "Komika Slick",
        ADOBE_HEITI to "Adobe Heiti Std",
        SYSTEM to "System",
    )

    /**
     * Fallback for characters the layer's own face lacks, after the favourites.
     * Short on purpose: every entry is a face to try per glyph, and the library
     * holds a thousand of them.
     */
    val STACK = listOf(
        CCWILDWORDS_LOWER,
        ADOBE_HEITI,
        SYSTEM,
    )

    fun label(id: String): String = LABELS[id] ?: id
}

/** A font file the user imported; [file] is the name under filesDir/fonts. */
data class LocalFont(val id: String, val label: String, val file: String)

/**
 * The font choices the pickers show: the library koharu pulls from, plus the
 * files the user imported. Labels for every id resolve here, so each call site
 * reads the same name. The Settings tab manages the imported faces; the
 * library is browsed through the picker's search.
 */
object FontCatalog {

    /** Imported ids are `newId("local")`, i.e. `local-<hash>`. */
    const val PREFIX = "local-"

    fun isLocal(id: String): Boolean = id.startsWith(PREFIX)

    @Volatile
    private var localFonts: List<LocalFont> = emptyList()

    fun update(list: List<LocalFont>) {
        localFonts = list
    }

    fun local(): List<LocalFont> = localFonts

    fun label(id: String): String =
        Fonts.LABELS[id] ?: localFonts.firstOrNull { it.id == id }?.label
            ?: FontLibrary.label(id) ?: id

    fun fileFor(id: String): String? = localFonts.firstOrNull { it.id == id }?.file

    /**
     * The whole library in its own order, then imported faces. The picker
     * searches it rather than scrolling; the unfiltered list is not capped.
     */
    fun ids(): List<String> {
        val imported = localFonts.map { it.id }
        return FontLibrary.all().map { it.id } + imported.filterNot { FontLibrary.isLibrary(it) }
    }
}

fun newId(prefix: String): String = "$prefix-${UUID.randomUUID().toString().take(8)}"
