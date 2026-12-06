package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.TextLayer
import org.koitharu.kotatsu.mtl.model.TextRole
import org.koitharu.kotatsu.mtl.model.Typography

/**
 * Page edits as pure functions. The view model calls these and stores the
 * result; no Android class is involved, so the rules are unit-testable.
 */
object LayerEdits {

    /** Moves a layer by page pixels, pinning its frame so the drag sticks. */
    fun move(page: Page, layerId: String, dx: Float, dy: Float): Page {
        val layer = page.text.firstOrNull { it.id == layerId } ?: return page
        val frame = Frames.resolve(layer, page)
        val moved = BoxMath.translate(frame, dx, dy)
        return replace(page, layer.copy(box = moved, autoFrame = false))
    }

    /** Sets a layer's frame from a grip drag. */
    fun resize(page: Page, layerId: String, box: Box): Page {
        val layer = page.text.firstOrNull { it.id == layerId } ?: return page
        // The frame is not kept inside the page: a box the translation or the
        // minimum pushed past the edge must not jump back when it is resized.
        return replace(page, layer.copy(box = box, autoFrame = false))
    }

    /** Hands the frame back to the balloon it belongs to. */
    fun fitToBalloon(page: Page, layerId: String): Page {
        val layer = page.text.firstOrNull { it.id == layerId } ?: return page
        // A custom free-text box is pinned to its own rectangle; fitting it to
        // the balloon is the explicit way to make it balloon text again.
        return replace(page, layer.copy(autoFrame = true, role = TextRole.DIALOGUE))
    }

    /**
     * Marks a layer as a sound effect or back to free text. Both are pinned to
     * their own box; the role only decides how koharu receives it.
     */
    fun setRole(page: Page, layerId: String, role: TextRole): Page =
        update(page, layerId) { it.copy(role = role) }

    /**
     * Sets a layer's rotation. The box stays axis-aligned; the renderer turns
     * the text and the frame around the box centre, so moving and resizing keep
     * working on the same rectangle.
     */
    fun rotate(page: Page, layerId: String, degrees: Float): Page =
        update(page, layerId) { it.copy(angle = Rotation.normalize(degrees)) }

    fun typography(page: Page, ids: Set<String>, transform: (Typography) -> Typography): Page {
        if (ids.isEmpty()) return page
        return page.copy(
            text = page.text.map { layer ->
                if (layer.id in ids) layer.copy(typography = transform(layer.typography)) else layer
            },
        )
    }

    fun setSource(page: Page, layerId: String, text: String): Page =
        update(page, layerId) { it.copy(source = text) }

    fun setTranslation(page: Page, layerId: String, text: String): Page =
        update(page, layerId) { it.copy(translation = text) }

    fun toggleVisibility(page: Page, layerId: String): Page =
        update(page, layerId) { it.copy(visible = !it.visible) }

    /** Removes layers; the returned page is the same instance when nothing matches. */
    fun delete(page: Page, ids: Set<String>): Page {
        if (ids.isEmpty() || page.text.none { it.id in ids }) return page
        return page.copy(text = page.text.filterNot { it.id in ids })
    }

    /** Moves a layer up (+1, later in draw order) or down (-1). */
    fun reorder(page: Page, layerId: String, delta: Int): Page {
        val list = page.text.toMutableList()
        val index = list.indexOfFirst { it.id == layerId }
        val target = index + delta
        if (index < 0 || target !in list.indices) return page
        val layer = list.removeAt(index)
        list.add(target, layer)
        return page.copy(text = list)
    }

    private fun update(page: Page, layerId: String, transform: (TextLayer) -> TextLayer): Page {
        if (page.text.none { it.id == layerId }) return page
        return replace(page, page.text.first { it.id == layerId }.let(transform))
    }

    private fun replace(page: Page, layer: TextLayer): Page =
        page.copy(text = page.text.map { if (it.id == layer.id) layer else it })
}
