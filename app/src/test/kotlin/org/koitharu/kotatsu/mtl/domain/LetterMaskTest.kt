package org.koitharu.kotatsu.mtl.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LetterMaskTest {

	private val side = 60
	private val white = 0xFFFFFFFF.toInt()
	private val black = 0xFF000000.toInt()
	private val grey = 0xFF909090.toInt()
	private val box = LetterMask.Area(10, 10, 50, 50)

	private fun page(color: Int) = IntArray(side * side) { color }

	private fun IntArray.fill(x: IntRange, y: IntRange, color: Int) {
		for (row in y) for (col in x) this[row * side + col] = color
	}

	private fun at(x: Int, y: Int) = y * side + x

	@Test
	fun lettersOnWhitePaperAreOnlyPainted() {
		val pixels = page(white).apply { fill(25..28, 20..40, black) }
		val bits = BooleanArray(side * side) { true }
		val painted = LetterMask.refine(pixels, side, side, listOf(box), bits, 1)
		assertTrue(painted[at(26, 30)])
		assertFalse(bits[at(26, 30)])
		// The blank part of the box is no longer masked
		assertFalse(painted[at(15, 15)])
		assertFalse(bits[at(15, 15)])
	}

	@Test
	fun lettersOnGreyGoToTheModel() {
		val pixels = page(grey).apply { fill(25..28, 20..40, black) }
		val bits = BooleanArray(side * side) { true }
		val painted = LetterMask.refine(pixels, side, side, listOf(box), bits, 1)
		assertTrue(bits[at(26, 30)])
		assertFalse(painted[at(26, 30)])
		assertFalse(bits[at(15, 15)])
	}

	@Test
	fun inkCrossingTheEdgeStays() {
		val pixels = page(white).apply {
			fill(0..59, 12..13, black)
			fill(25..28, 20..40, black)
		}
		val bits = BooleanArray(side * side)
		val painted = LetterMask.refine(pixels, side, side, listOf(box), bits, 1)
		assertFalse(painted[at(30, 12)])
		assertTrue(painted[at(26, 30)])
	}

	@Test
	fun busyArtworkKeepsTheCoarseMask() {
		val pixels = IntArray(side * side) { if ((it % side + it / side) % 2 == 0) black else white }
		val bits = BooleanArray(side * side) { true }
		LetterMask.refine(pixels, side, side, listOf(box), bits, 1)
		assertTrue(bits[at(15, 15)])
	}
}
