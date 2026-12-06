package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.TextLayer

/**
 * What a run may change on a page the user may be editing at the same time.
 *
 * A run works on its own copy of the project, and a stage finishes minutes
 * after it started one. Writing that copy over the page as it is on disk threw
 * away anything typed in the meantime — a translation typed while the provider
 * was thinking, a box moved while OCR ran. So a stage owns only the fields it
 * produces, and this is the rule for the two text fields:
 *
 *  - [source] true (OCR): the transcript is the stage's, unless the user typed a
 *    source that differs from the one the run started from; then the whole
 *    layer is theirs. A translation typed while OCR ran also stays.
 *  - [source] false (translation): the provider's answer is applied unless the
 *    stored translation differs from what the run started from, which means the
 *    user edited it while the request was in flight.
 *
 * The layout (box, autoFrame and typography) is the run's only when the layer
 * still has the layout the stage started with; a box the user moved, resized or
 * restyled during the stage stays theirs. That is how the global minimum and
 * the grow-to-fit correction reach the saved page without overwriting an edit.
 */
object StageMerge {

    fun text(
        current: List<TextLayer>,
        incoming: List<TextLayer>,
        previous: List<TextLayer>?,
        source: Boolean,
    ): List<TextLayer> {
        val produced = incoming.associateBy { it.id }
        val before = previous?.associateBy { it.id }
        return current.map { layer ->
            val fresh = produced[layer.id] ?: return@map layer
            val old = before?.get(layer.id)
            val layoutUntouched = old == null ||
                (layer.box == old.box &&
                    layer.typography == old.typography &&
                    layer.autoFrame == old.autoFrame)
            val base = if (layoutUntouched) {
                layer.copy(
                    box = fresh.box,
                    autoFrame = fresh.autoFrame,
                    typography = fresh.typography,
                )
            } else {
                layer
            }
            if (source) {
                // The user typed a corrected source: the whole layer is theirs,
                // including the layout the run fitted for the machine read.
                if (old != null && layer.source != old.source) return@map layer
                val translation = if (old != null && layer.translation != old.translation) {
                    layer.translation
                } else {
                    fresh.translation
                }
                base.copy(source = fresh.source, translation = translation)
            } else {
                if (old != null && layer.translation != old.translation) return@map layer
                base.copy(translation = fresh.translation)
            }
        }
    }

    /**
     * The layout a stage that does not own the words may settle.
     *
     * The fill runs after the translation, and the text boxes are cut to their
     * text once the fill no longer needs the roomy frame for its mask. That is
     * a layout change carried by a stage whose page otherwise only adds the
     * overlay. A box the user moved, resized or restyled while the fill ran is
     * theirs, exactly as in [text].
     */
    fun layout(
        current: List<TextLayer>,
        incoming: List<TextLayer>,
        previous: List<TextLayer>?,
    ): List<TextLayer> {
        val produced = incoming.associateBy { it.id }
        val before = previous?.associateBy { it.id }
        return current.map { layer ->
            val fresh = produced[layer.id] ?: return@map layer
            val old = before?.get(layer.id)
            val untouched = old == null ||
                (layer.box == old.box &&
                    layer.typography == old.typography &&
                    layer.autoFrame == old.autoFrame &&
                    // The crop was measured for the run's text. A translation
                    // (or source) typed while the fill ran keeps its frame, or
                    // the shorter run text would pin a box the longer words
                    // cannot fit.
                    layer.source == old.source &&
                    layer.translation == old.translation)
            if (!untouched) {
                layer
            } else {
                layer.copy(
                    box = fresh.box,
                    autoFrame = fresh.autoFrame,
                    typography = fresh.typography,
                )
            }
        }
    }
}
