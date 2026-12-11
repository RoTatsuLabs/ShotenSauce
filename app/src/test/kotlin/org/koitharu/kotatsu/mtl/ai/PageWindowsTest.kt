package org.koitharu.kotatsu.mtl.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.mtl.model.Box

class PageWindowsTest {

	private fun found(
		window: Int,
		top: Int,
		windowHeight: Int,
		count: Int,
		local: Box,
		score: Float = 0.9f,
		group: Int = 1,
	) = PageWindows.place(group, 1L, local, score, window, top, windowHeight, count)

	@Test
	fun normalPagesAreReadWhole() {
		assertEquals(listOf(0), PageWindows.tops(940, 1300))
		assertEquals(listOf(0), PageWindows.tops(1000, 1500))
		assertEquals(listOf(0), PageWindows.tops(800, 800))
	}

	@Test
	fun tallPagesGetOverlappingSquareWindows() {
		assertEquals(listOf(0, 732), PageWindows.tops(940, 1672))
		assertEquals(listOf(0, 626, 1253, 1880), PageWindows.tops(940, 2820))
	}

	@Test
	fun windowCountIsCapped() {
		assertEquals(PageWindows.MAX_WINDOWS, PageWindows.tops(500, 20000).size)
	}

	@Test
	fun windowsCoverThePageAndOverlap() {
		val width = 940
		val height = 4100
		val tops = PageWindows.tops(width, height)
		assertEquals(0, tops.first())
		assertEquals(height - width, tops.last())
		for (index in 1 until tops.size) {
			assertTrue(tops[index] - tops[index - 1] <= width)
		}
	}

	@Test
	fun lastWindowIsNeverTallerThanThePage() {
		assertEquals(940, PageWindows.windowHeight(940, 1672, 732))
		assertEquals(500, PageWindows.windowHeight(940, 1000, 500))
	}

	@Test
	fun placeShiftsIntoPageCoordinatesAndFlagsCuts() {
		val upper = found(0, 0, 940, 2, Box(100f, 800f, 300f, 940f))
		assertEquals(800f, upper.box.top, 0.01f)
		assertTrue(upper.cutBottom)
		assertTrue(!upper.cutTop)
		val lower = found(1, 732, 940, 2, Box(100f, 0f, 300f, 60f))
		assertEquals(732f, lower.box.top, 0.01f)
		assertEquals(792f, lower.box.bottom, 0.01f)
		assertTrue(lower.cutTop)
		assertTrue(!lower.cutBottom)
	}

	@Test
	fun singleWindowResultIsUnchanged() {
		val a = found(0, 0, 900, 1, Box(10f, 10f, 100f, 60f), 0.9f)
		val b = found(0, 0, 900, 1, Box(300f, 400f, 380f, 480f), 0.8f)
		val merged = PageWindows.merge(listOf(a, b), 0.7f)
		assertEquals(2, merged.size)
	}

	@Test
	fun tallBoxCutByBothWindowsIsJoined() {
		// A box on page rows 700..1000 is taller than the 188 px overlap, so the
		// first window ends it at 940 and the second one starts it at 732.
		val upper = found(0, 0, 940, 2, Box(100f, 700f, 300f, 940f), 0.8f)
		val lower = found(1, 732, 940, 2, Box(110f, 0f, 310f, 268f), 0.9f)
		val merged = PageWindows.merge(listOf(upper, lower), 0.7f)
		assertEquals(1, merged.size)
		val box = merged.first().box
		assertEquals(700f, box.top, 0.01f)
		assertEquals(1000f, box.bottom, 0.01f)
		assertEquals(100f, box.left, 0.01f)
		assertEquals(310f, box.right, 0.01f)
		assertEquals(0.9f, merged.first().score, 0.001f)
	}

	@Test
	fun boxesFarApartAreNotJoined() {
		val upper = found(0, 0, 940, 2, Box(100f, 840f, 300f, 940f))
		val lower = found(1, 732, 940, 2, Box(600f, 0f, 800f, 60f))
		assertEquals(2, PageWindows.merge(listOf(upper, lower), 0.7f).size)
	}

	@Test
	fun fragmentInsideALargerBoxFromAnotherWindowIsDropped() {
		val whole = found(0, 0, 940, 2, Box(100f, 700f, 400f, 900f), 0.9f)
		val piece = found(1, 732, 940, 2, Box(120f, 0f, 390f, 150f), 0.8f)
		val merged = PageWindows.merge(listOf(whole, piece), 0.7f)
		assertEquals(1, merged.size)
		assertEquals(700f, merged.first().box.top, 0.01f)
	}

	@Test
	fun sameBoxReadByBothWindowsIsKeptOnce() {
		val first = found(0, 0, 940, 2, Box(100f, 760f, 300f, 860f), 0.7f)
		val second = found(1, 732, 940, 2, Box(100f, 28f, 300f, 128f), 0.95f)
		val merged = PageWindows.merge(listOf(first, second), 0.7f)
		assertEquals(1, merged.size)
		assertEquals(0.95f, merged.first().score, 0.001f)
	}

	@Test
	fun balloonsAndTextAreMergedSeparately() {
		val balloon = found(0, 0, 940, 2, Box(50f, 600f, 500f, 900f), 0.9f, group = 0)
		val text = found(1, 732, 940, 2, Box(60f, 0f, 400f, 100f), 0.9f, group = 1)
		assertEquals(2, PageWindows.merge(listOf(balloon, text), 0.7f).size)
	}
}
