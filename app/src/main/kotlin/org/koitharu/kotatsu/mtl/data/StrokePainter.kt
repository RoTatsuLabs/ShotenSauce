package org.koitharu.kotatsu.mtl.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page

/**
 * Writes a brush, eraser or remove-region stroke into the page's cleanup
 * overlay.
 *
 * The overlay is the same PNG inpainting writes, so painting and inpainting
 * share one layer instead of fighting over the artwork. The cached bitmap is
 * copied before drawing: `cleanupBitmap` hands out a shared instance and
 * mutating it in place would corrupt the cache.
 */
object StrokePainter {

    /** Returns the new cleanup file name. */
    fun paint(
        projects: ProjectRepository,
        projectId: String,
        page: Page,
        boxes: List<Pair<Box, Float>>,
        erase: Boolean,
        color: Long,
    ): String {
        val overlay = projects.cleanupBitmap(projectId, page)?.copy(Bitmap.Config.ARGB_8888, true)
            ?: Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(overlay)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = if (erase) Color.TRANSPARENT else color.toInt()
            style = Paint.Style.FILL
            if (erase) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        for ((box, radius) in boxes) {
            canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, radius, radius, paint)
        }
        val target = projects.newCleanupFile(projectId, page.id)
        target.outputStream().use { overlay.compress(Bitmap.CompressFormat.PNG, 100, it) }
        overlay.recycle()
        projects.invalidate(page)
        // The overlay this one replaces is kept: undo points at it, and undo
        // that finds no file looks like it undid every stroke. The sweep in
        // ProjectRepository clears unreferenced overlays when the project is
        // next opened.
        return target.name
    }
}
