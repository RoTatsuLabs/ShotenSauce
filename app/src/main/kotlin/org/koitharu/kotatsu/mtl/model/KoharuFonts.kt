package org.koitharu.kotatsu.mtl.model

import kotlin.math.abs

/**
 * Bridges koharu 3's font families and the faces this app can set.
 *
 * KOHARU names a face by family + weight + italic and resolves the family per
 * script; this app stores one family id per face. Import maps the desktop name
 * onto the closest face the library offers, and export does the reverse.
 * Unknown desktop families (many CJK system fonts are not in the koharu font
 * store) fall back to Adobe Heiti for CJK and CC Wild Words for everything else,
 * so imported text is never rendered blank.
 */
object KoharuFonts {

    data class Resolved(val family: String, val weight: Int?, val italic: Boolean?)

    private fun norm(value: String?): String =
        value.orEmpty().lowercase().filter { it.isLetterOrDigit() }

    fun isCjk(char: Char): Boolean =
        char.code in 0x3040..0x30FF || char.code in 0x4E00..0x9FFF ||
            char.code in 0x3400..0x4DBF || char.code in 0xAC00..0xD7AF ||
            char.code in 0xF900..0xFAFF || char.code in 0x3000..0x303F

    fun defaultFor(text: String): String =
        if (text.any(::isCjk)) Fonts.ADOBE_HEITI else Fonts.CCWILDWORDS

    /**
     * The dataset face nearest a family/weight/italic, as an app font id.
     *
     * The koharu font catalog is the same `mayocream/fonts` set the app's
     * library indexes, so a family that came from it resolves to the exact
     * face - the old bundled ids for the eighteen, `hf:<file>` for the rest -
     * instead of falling back to CC Wild Words. Null when the catalog has no
     * such family (a desktop system font, say).
     */
    private fun libraryFace(family: String, bold: Boolean, slanted: Boolean): String? {
        val key = norm(family)
        if (key.isBlank()) return null
        val faces = FontLibrary.all().filter { norm(it.family) == key }
        if (faces.isEmpty()) return null
        fun weightOf(entry: FontLibrary.Entry): Int =
            if (entry.file.contains("bold", true) || entry.name.contains("bold", true)) 700 else 400
        fun italicOf(entry: FontLibrary.Entry): Boolean =
            entry.file.contains("italic", true) || entry.name.contains("italic", true)
        val target = if (bold) 700 else 400
        return faces.minByOrNull { entry ->
            abs(weightOf(entry) - target) * 10 + if (italicOf(entry) == slanted) 0 else 1
        }?.id
    }

    /** The face to draw a koharu family/weight/italic with, never null. */
    fun resolve(family: String?, weight: Int?, italic: Boolean?, text: String): String {
        val name = norm(family)
        val bold = (weight ?: 0) >= 600
        val slanted = italic == true
        if (name.isBlank()) return defaultFor(text)
        // A family from koharu's own catalog, first: BadaBoom BB and the
        // other library faces are not in the hand list below, and defaulting
        // them to CC Wild Words is what changed the font on every import.
        libraryFace(family.orEmpty(), bold, slanted)?.let { return it }
        return when {
            name == "ccwildwords" || name == "ccwildwordsregular" -> when {
                bold -> Fonts.CCWILDWORDS_BOLD
                slanted -> Fonts.CCWILDWORDS_ITALIC
                else -> Fonts.CCWILDWORDS
            }
            name == "ccwildwordsbold" -> Fonts.CCWILDWORDS_BOLD
            name == "ccwildwordsitalic" -> Fonts.CCWILDWORDS_ITALIC
            name == "ccwildwordslower" -> Fonts.CCWILDWORDS_LOWER
            name == "ccvictoryspeech" || name == "ccvictoryspeechlower" -> Fonts.CC_VICTORY
            name == "ccmeanwhile" -> Fonts.CC_MEANWHILE
            name == "ccyadayada" || name == "ccyadayadayada" -> Fonts.CC_YADA
            name == "acmesecretagent" || name == "acmesecretagentbb" -> Fonts.ACME
            name == "chainsawz" || name == "chainsawzbb" -> Fonts.CHAINSAW
            name == "chewedpen" || name == "chewedpenbb" -> Fonts.CHEWED_PEN
            name == "char" || name == "charbb" -> Fonts.CHAR
            name == "10centsoviet" || name == "tencentsoviet" -> Fonts.TEN_CENT
            name == "animeace3bb" || name == "animeace3bbitalic" -> Fonts.ANIME_ACE
            name == "ashcanbb" -> if (bold) Fonts.ASHCAN_BOLD else Fonts.ASHCAN
            name == "ashcanbbb" -> Fonts.ASHCAN_BOLD
            name == "creativeblockbb" -> Fonts.CREATIVE_BLOCK
            name == "komikaslick" -> Fonts.KOMIKA_SLICK
            name.contains("heiti") || name.contains("黑体") -> Fonts.ADOBE_HEITI
            // KOHARU's CJK and Japanese families: none of them are in the
            // koharu font store, so use the Han face; the renderer's
            // system fallback covers kana the face lacks.
            name.contains("宋体") || name.contains("正黑") || name.contains("明體") ||
                name.contains("ゴシック") || name.contains("明朝") || name.contains("思源") ||
                name.contains("方正") || name.contains("華康") || name.contains("瀬戸") ||
                name.contains("スランプ") || name.contains("楷書") || name.contains("楷体") ->
                Fonts.ADOBE_HEITI
            else -> defaultFor(text)
        }
    }

    /**
     * The koharu family/weight/italic for one of this app's font ids.
     *
     * A library face carries its dataset family in `FontLibrary`, which is
     * what koharu needs: the old fallback to CC Wild Words made every
     * `hf:` face export as CC Wild Words.
     */
    fun toKoharu(id: String): Resolved {
        val entry = FontLibrary.get(id)
        if (entry != null && id.startsWith(FontLibrary.PREFIX)) {
            val weight = if (
                entry.file.contains("bold", true) || entry.name.contains("bold", true)
            ) 700 else null
            val italic = if (
                entry.file.contains("italic", true) || entry.name.contains("italic", true)
            ) true else null
            return Resolved(entry.family, weight, italic)
        }
        return when (id) {
            Fonts.CCWILDWORDS -> Resolved("CCWildWords", null, null)
            Fonts.CCWILDWORDS_BOLD -> Resolved("CCWildWords", 700, null)
            Fonts.CCWILDWORDS_ITALIC -> Resolved("CCWildWords", null, true)
            Fonts.CCWILDWORDS_LOWER -> Resolved("CCWildWordsLower", null, null)
            Fonts.CC_MEANWHILE -> Resolved("CCMeanwhile", null, null)
            Fonts.CC_VICTORY -> Resolved("CCVictorySpeech", null, null)
            Fonts.CC_YADA -> Resolved("CCYadaYada", null, null)
            Fonts.ACME -> Resolved("ACME Secret Agent", null, null)
            Fonts.CHAINSAW -> Resolved("Chainsawz", null, null)
            Fonts.CHEWED_PEN -> Resolved("Chewed Pen", null, null)
            Fonts.CHAR -> Resolved("Char", null, null)
            Fonts.TEN_CENT -> Resolved("10 Cent Soviet", null, null)
            Fonts.ANIME_ACE -> Resolved("Anime Ace 3 BB", null, true)
            Fonts.ASHCAN -> Resolved("Ashcan BB", null, null)
            Fonts.ASHCAN_BOLD -> Resolved("Ashcan BB", 700, null)
            Fonts.CREATIVE_BLOCK -> Resolved("CreativeBlock BB", null, null)
            Fonts.KOMIKA_SLICK -> Resolved("Komika Slick", null, null)
            Fonts.ADOBE_HEITI -> Resolved("Adobe 黑体 Std", null, null)
            else -> Resolved("CCWildWords", null, null)
        }
    }
}
