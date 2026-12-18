package org.koitharu.kotatsu.mtl.domain

import org.koitharu.kotatsu.mtl.model.Box

const val DEFAULT_UNION_COVERAGE = 0.75f
const val MIN_UNION_COVERAGE = 0.50f
const val MAX_UNION_COVERAGE = 0.95f

/**
 * Indices of text boxes that are essentially the union of two or more smaller
 * boxes.
 *
 * The layout detector sometimes reports "sentence 1 + sentence 2" as one text
 * instance on a pass that sees the whole group, next to the two instances that
 * are the real lines, so the page gets three boxes where it should have two. A
 * box is treated as that union when at least two smaller boxes sit almost
 * entirely inside it and, together, fill it: a big box that merely contains two
 * small ones in its corners is not the same thing and is kept. [minCoverage] is
 * how much of the big box the smaller ones must fill together.
 */
fun unionBoxIndices(boxes: List<Box>, minCoverage: Float = DEFAULT_UNION_COVERAGE): Set<Int> {
    if (boxes.size < 3) return emptySet()
    val coverage = minCoverage.coerceIn(MIN_UNION_COVERAGE, MAX_UNION_COVERAGE)
    val dropped = HashSet<Int>()
    for ((index, box) in boxes.withIndex()) {
        val area = box.width * box.height
        if (area <= 0f) continue
        val contained = boxes.indices.filter { other ->
            val inner = boxes[other]
            val innerArea = inner.width * inner.height
            // 90 %, not 95: the union box is drawn a few pixels tighter than
            // the pieces on one side (a real 18.jpg case sat at 94 %), and a
            // threshold that strict let the union survive.
            innerArea < area * 0.9f && containment(box, inner) >= 0.9f
        }
        if (contained.size < 2) continue
        var union: Box? = null
        for (other in contained) {
            union = union?.union(boxes[other]) ?: boxes[other]
        }
        val unionArea = union!!.width * union.height
        if (unionArea >= area * coverage) dropped += index
    }
    return dropped
}

/** The share of the smaller box that lies inside the larger one. */
private fun containment(outer: Box, inner: Box): Float {
    val left = maxOf(outer.left, inner.left)
    val top = maxOf(outer.top, inner.top)
    val right = minOf(outer.right, inner.right)
    val bottom = minOf(outer.bottom, inner.bottom)
    val intersection = maxOf(0f, right - left) * maxOf(0f, bottom - top)
    val area = inner.width * inner.height
    return if (area <= 0f) 0f else intersection / area
}

/**
 * Indices of boxes that enclose exactly one other box: the bubble box the model
 * draws around a text box inside a square balloon.
 *
 * On 07.jpg all three square bubbles came back twice, a box hugging the
 * lettering (111x164) and a box on the balloon (239x298), the second a hundred
 * percent around the first. **The one worth keeping is the small one** — it hugs
 * the lettering, which is what OCR and the ink mask want, and the font floor
 * keeps the translation readable. Keeping the balloon box instead was the first
 * idea and is wrong for two reasons: it typesets into empty space, and it
 * contradicts [unionBoxIndices], which keeps the *pieces* and drops the box
 * around them — so a container that holds two pieces would have lost the pieces
 * to one rule and the container to the other, and the page would end up with
 * neither.
 *
 * Exactly one, because two or more is the union rule's case; that one keeps the
 * pieces and already drops the container. [dropped] carries the union rule's
 * answer so a box it removed is not counted as a piece here.
 */
fun singleContainerIndices(boxes: List<Box>, dropped: Set<Int> = emptySet()): Set<Int> {
    if (boxes.size < 2) return emptySet()
    val result = HashSet<Int>()
    for ((index, box) in boxes.withIndex()) {
        if (index in dropped) continue
        val area = box.width * box.height
        if (area <= 0f) continue
        val inside = boxes.indices.count { other ->
            other != index && other !in dropped && run {
                val inner = boxes[other]
                inner.width * inner.height < area * 0.85f && containment(box, inner) >= 0.9f
            }
        }
        if (inside == 1) result += index
    }
    return result
}
