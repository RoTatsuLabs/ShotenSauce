package org.koitharu.kotatsu.mtl.ai

import org.koitharu.kotatsu.mtl.model.Box

/**
 * The inpaint mask's connected components and the 512 crops they are grouped
 * into.
 *
 * Pure functions over the mask: no bitmap, no session. Kept out of
 * [InpaintEngine] so the grouping rule can be read and tested on its own.
 */

/** One eight-connected run of masked pixels, in raster order. */
internal data class Component(
    val label: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val count: Int,
) {
    val centreX: Float get() = (left + right) / 2f
    val centreY: Float get() = (top + bottom) / 2f
}

internal class Labels(val labels: IntArray, val components: List<Component>)

/** Eight-connected labels, one per component, in raster order. */
internal fun labelAll(maskBits: BooleanArray, width: Int, height: Int): Labels {
    val labels = IntArray(maskBits.size)
    var maskCount = 0
    for (bit in maskBits) if (bit) maskCount++
    val stack = IntArray(maskCount.coerceAtLeast(1))
    val components = ArrayList<Component>()
    var next = 1
    for (start in maskBits.indices) {
        if (!maskBits[start] || labels[start] != 0) continue
        val label = next++
        var top = 0
        stack[top++] = start
        labels[start] = label
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var maxY = Int.MIN_VALUE
        var count = 0
        while (top > 0) {
            val index = stack[--top]
            count++
            val x = index % width
            val y = index / width
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            for (dy in -1..1) {
                val ny = y + dy
                if (ny !in 0 until height) continue
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    if (nx !in 0 until width) continue
                    val nextIndex = ny * width + nx
                    if (maskBits[nextIndex] && labels[nextIndex] == 0) {
                        labels[nextIndex] = label
                        stack[top++] = nextIndex
                    }
                }
            }
        }
        components += Component(label, minX, minY, maxX + 1, maxY + 1, count)
    }
    return Labels(labels, components)
}

/**
 * A crop the model sees whole, and the components to write back from it.
 * [panel] is the index of the panel the crop belongs to, or -1 for a component
 * outside every panel.
 */
internal data class Tile(
    var left: Int,
    var top: Int,
    var right: Int,
    var bottom: Int,
    val labels: MutableList<Int>,
    val panel: Int,
) {
    fun area(): Long = (right - left).toLong() * (bottom - top)
}

/**
 * Groups leftover components into crops the 512 model can see whole, as
 * koharu's window plan does: a component joins the tile that grows least while
 * the union stays within one model side, and only inside the panel that
 * component belongs to. 0.102 merges windows per panel, not across a gutter;
 * without that a crop on one panel could bring the next panel's artwork in as
 * context for the fill.
 *
 * A component larger than the model keeps its own tile and is scaled inside it,
 * the only case that has to lose resolution.
 */
internal fun planTiles(
    components: List<Component>,
    tileSize: Int,
    panels: List<Box> = emptyList(),
): List<Tile> {
    val tiles = ArrayList<Tile>()
    for (component in components.sortedBy { it.label }) {
        val panel = panelIndexOf(component, panels)
        val componentWidth = component.right - component.left
        val componentHeight = component.bottom - component.top
        if (componentWidth > tileSize || componentHeight > tileSize) {
            tiles += Tile(
                component.left,
                component.top,
                component.right,
                component.bottom,
                mutableListOf(component.label),
                panel,
            )
            continue
        }
        var best = -1
        var bestGrowth = Long.MAX_VALUE
        var bestLeft = 0
        var bestTop = 0
        var bestRight = 0
        var bestBottom = 0
        for (index in tiles.indices) {
            val tile = tiles[index]
            if (tile.panel != panel) continue
            val left = minOf(tile.left, component.left)
            val top = minOf(tile.top, component.top)
            val right = maxOf(tile.right, component.right)
            val bottom = maxOf(tile.bottom, component.bottom)
            if (right - left > tileSize || bottom - top > tileSize) continue
            val growth = (right - left).toLong() * (bottom - top) - tile.area()
            if (growth < bestGrowth) {
                best = index
                bestGrowth = growth
                bestLeft = left
                bestTop = top
                bestRight = right
                bestBottom = bottom
            }
        }
        if (best >= 0) {
            val tile = tiles[best]
            tile.left = bestLeft
            tile.top = bestTop
            tile.right = bestRight
            tile.bottom = bestBottom
            tile.labels += component.label
        } else {
            tiles += Tile(
                component.left,
                component.top,
                component.right,
                component.bottom,
                mutableListOf(component.label),
                panel,
            )
        }
    }
    return tiles.sortedWith(compareBy<Tile> { it.top }.thenBy { it.left })
}

/**
 * The panel a component sits in, by its bounding box's centre, or -1. The
 * smallest panel wins when panels overlap.
 */
private fun panelIndexOf(component: Component, panels: List<Box>): Int {
    var best = -1
    var bestArea = Float.MAX_VALUE
    for (index in panels.indices) {
        val panel = panels[index]
        if (!panel.contains(component.centreX, component.centreY)) continue
        val area = panel.width * panel.height
        if (area < bestArea) {
            best = index
            bestArea = area
        }
    }
    return best
}
