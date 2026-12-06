package org.koitharu.kotatsu.mtl.ai

import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Pt
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Polygon helpers: largest blob boundary tracing and simplification. */
object Polygons {

    /**
     * Returns the outline of the largest positive blob in [mask] (side × side),
     * in normalised 0..1 coordinates. Empty when nothing is above the threshold.
     */
    fun largestContour(mask: FloatArray, side: Int, resolution: Int = 96): List<Pt> {
        val grid = BooleanArray(resolution * resolution)
        var any = false
        for (y in 0 until resolution) {
            val sy = ((y + 0.5f) / resolution * side).toInt().coerceIn(0, side - 1)
            for (x in 0 until resolution) {
                val sx = ((x + 0.5f) / resolution * side).toInt().coerceIn(0, side - 1)
                if (mask[sy * side + sx] > 0f) {
                    grid[y * resolution + x] = true
                    any = true
                }
            }
        }
        if (!any) return emptyList()

        val labels = IntArray(grid.size) { -1 }
        var best = -1
        var bestSize = 0
        var label = 0
        val stack = IntArray(grid.size)
        for (start in grid.indices) {
            if (!grid[start] || labels[start] >= 0) continue
            var top = 0
            stack[top++] = start
            labels[start] = label
            var size = 0
            while (top > 0) {
                val index = stack[--top]
                size++
                val x = index % resolution
                val y = index / resolution
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        val ny = y + dy
                        if (nx !in 0 until resolution || ny !in 0 until resolution) continue
                        val next = ny * resolution + nx
                        if (grid[next] && labels[next] < 0) {
                            labels[next] = label
                            stack[top++] = next
                        }
                    }
                }
            }
            if (size > bestSize) {
                bestSize = size
                best = label
            }
            label++
        }
        if (best < 0 || bestSize < 12) return emptyList()

        // Moore boundary tracing around the chosen component.
        val points = mutableListOf<Pt>()
        var startX = -1
        var startY = -1
        outer@ for (y in 0 until resolution) {
            for (x in 0 until resolution) {
                if (labels[y * resolution + x] == best) {
                    startX = x
                    startY = y
                    break@outer
                }
            }
        }
        if (startX < 0) return emptyList()

        fun inside(x: Int, y: Int) =
            x in 0 until resolution && y in 0 until resolution && labels[y * resolution + x] == best

        var cx = startX
        var cy = startY
        var direction = 0
        val dxs = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)
        val dys = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        val firstX = cx
        val firstY = cy
        var guard = 0
        do {
            points += Pt(cx / resolution.toFloat(), cy / resolution.toFloat())
            var moved = false
            // Start scanning from the direction we came in, rotated back by 2.
            for (step in 0 until 8) {
                val dir = (direction + 6 + step) % 8
                val nx = cx + dxs[dir]
                val ny = cy + dys[dir]
                if (inside(nx, ny)) {
                    direction = dir
                    cx = nx
                    cy = ny
                    moved = true
                    break
                }
            }
            if (!moved) break
            guard++
        } while ((cx != firstX || cy != firstY) && guard < resolution * resolution)

        if (points.size < 4) return emptyList()
        return simplify(points, 0.004f)
    }

    /** Ramer–Douglas–Peucker. */
    fun simplify(points: List<Pt>, epsilon: Float): List<Pt> {
        if (points.size < 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.size - 1] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.size - 1)
        while (stack.isNotEmpty()) {
            val (first, last) = stack.removeLast()
            var maxDistance = 0f
            var index = -1
            val a = points[first]
            val b = points[last]
            for (i in first + 1 until last) {
                val distance = distanceToSegment(points[i], a, b)
                if (distance > maxDistance) {
                    maxDistance = distance
                    index = i
                }
            }
            if (index > 0 && maxDistance > epsilon) {
                keep[index] = true
                stack.addLast(first to index)
                stack.addLast(index to last)
            }
        }
        val result = mutableListOf<Pt>()
        for (i in points.indices) if (keep[i]) result += points[i]
        return result
    }

    private fun distanceToSegment(point: Pt, a: Pt, b: Pt): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared == 0f) return hypot(point.x - a.x, point.y - a.y)
        val t = (((point.x - a.x) * dx + (point.y - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
        return hypot(point.x - (a.x + t * dx), point.y - (a.y + t * dy))
    }

    /** Point-in-polygon test (ray casting). */
    fun contains(polygon: List<Pt>, x: Float, y: Float): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[j]
            if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y + 1e-9f) + a.x) {
                inside = !inside
            }
            j = i
        }
        return inside
    }

    fun bounds(polygon: List<Pt>): Box {
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (point in polygon) {
            left = min(left, point.x)
            top = min(top, point.y)
            right = max(right, point.x)
            bottom = max(bottom, point.y)
        }
        return Box(left, top, right, bottom)
    }

    fun area(box: Box): Float = abs(box.width) * abs(box.height)

    /** Squared distance from a point to the nearest polygon edge. */
    fun edgeDistanceSquared(polygon: List<Pt>, x: Float, y: Float): Float {
        if (polygon.size < 2) return Float.MAX_VALUE
        var best = Float.MAX_VALUE
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val distance = distanceToSegment(Pt(x, y), polygon[j], polygon[i])
            if (distance < best) best = distance
            j = i
        }
        return best * best
    }

    fun iou(a: Box, b: Box): Float {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        val interWidth = max(0f, interRight - interLeft)
        val interHeight = max(0f, interBottom - interTop)
        val intersection = interWidth * interHeight
        val union = area(a) + area(b) - intersection
        return if (union <= 0f) 0f else intersection / union
    }
}
