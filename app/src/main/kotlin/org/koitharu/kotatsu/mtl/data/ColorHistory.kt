package org.koitharu.kotatsu.mtl.data

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList

/**
 * The two fixed swatches plus the colours the user has actually picked.
 *
 * One palette is shared by everything that takes a colour — text fill, outline
 * and the brush — so a colour picked with the eyedropper, or chosen once in
 * any colour box, is in all three rows. Desktop koharu kept fill and border
 * lists apart; the fork merged them at the user's request.
 *
 * The list is persisted through [SettingsRepository] so it survives a restart,
 * and it is capped so the row stays one line. The role keys are still written
 * so an older install's two lists merge cleanly on first launch.
 */
object ColorHistory {

    const val ROLE_FILL = "fill"
    const val ROLE_STROKE = "stroke"
    const val ROLE_BRUSH = "brush"

    private val ROLES = listOf(ROLE_FILL, ROLE_STROKE, ROLE_BRUSH)

    /** Black and white: always present, never duplicated into the history. */
    val DEFAULTS = listOf(0xFF000000L, 0xFFFFFFFFL)

    private const val MAX = 6

    private val recentColors: SnapshotStateList<Long> = mutableStateListOf()
    private var persist: ((String, List<Long>) -> Unit)? = null

    /** Called once from the view model, before any ColorRow is composed. */
    fun attach(settings: SettingsRepository) {
        persist = { role, colors -> settings.setRecentColors(role, colors) }
        if (recentColors.isNotEmpty()) return
        // First launch after the merge: take the freshest from every stored
        // list, without duplicates.
        val merged = ROLES.flatMap { settings.recentColors(it) }.distinct().take(MAX)
        recentColors.addAll(merged)
        if (recentColors.isNotEmpty()) save()
    }

    /** The shared history; read inside composition so it recomposes on change. */
    fun recent(): List<Long> = recentColors

    fun isDefault(color: Long): Boolean = DEFAULTS.any { it == color }

    /**
     * Records a colour the user applied. Black, white and fully transparent
     * are skipped because they are already fixed swatches (or not a colour at
     * all); the alpha is kept, so a half-transparent colour is its own entry.
     */
    fun remember(color: Long) {
        if (((color ushr 24) and 0xFFL) == 0L) return
        if (isDefault(color)) return
        recentColors.removeAll { it == color }
        recentColors.add(0, color)
        while (recentColors.size > MAX) recentColors.removeAt(recentColors.size - 1)
        save()
    }

    private fun save() {
        val snapshot = recentColors.toList()
        val write = persist ?: return
        for (role in ROLES) write(role, snapshot)
    }
}
