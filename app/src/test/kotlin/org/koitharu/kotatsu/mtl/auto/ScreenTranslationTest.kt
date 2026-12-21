package org.koitharu.kotatsu.mtl.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.mtl.model.Box
import org.koitharu.kotatsu.mtl.model.Page
import org.koitharu.kotatsu.mtl.model.Region
import org.koitharu.kotatsu.mtl.model.RegionKind
import org.koitharu.kotatsu.mtl.model.TextLayer

class ScreenTranslationTest {

	private fun page(text: List<TextLayer>, regions: List<Region> = emptyList()) =
		Page(id = "p", label = "p", imageFile = "p.jpg", width = 800, height = 1200, regions = regions, text = text)

	private fun line(id: String, box: Box, source: String = "text") = TextLayer(id = id, source = source, box = box)

	@Test
	fun `a line against a cut side is left for later`() {
		val page = page(listOf(line("a", Box(100f, 0f, 300f, 60f)), line("b", Box(100f, 400f, 300f, 460f))))
		assertEquals(setOf("a"), ScreenTranslation.cutOff(page, top = true, bottom = false, left = false, right = false))
	}

	@Test
	fun `a side that is the page's own edge cuts nothing`() {
		val page = page(listOf(line("a", Box(100f, 0f, 300f, 60f)), line("b", Box(100f, 1140f, 300f, 1200f))))
		assertTrue(ScreenTranslation.cutOff(page, top = false, bottom = false, left = false, right = false).isEmpty())
	}

	@Test
	fun `a line in the middle is kept`() {
		val page = page(listOf(line("a", Box(100f, 300f, 300f, 360f))))
		assertTrue(ScreenTranslation.cutOff(page, top = true, bottom = true, left = true, right = true).isEmpty())
	}

	@Test
	fun `a balloon that reaches the cut takes its lettering with it`() {
		// The lettering is clear of the edge, but the balloon around it goes on past the bottom
		val balloon = Region("b", RegionKind.BUBBLE, Box(80f, 1000f, 400f, 1200f))
		val page = page(listOf(line("a", Box(150f, 1050f, 330f, 1120f))), listOf(balloon))
		assertEquals(setOf("a"), ScreenTranslation.cutOff(page, top = false, bottom = true, left = false, right = false))
	}

	@Test
	fun `a box with nothing read in it is not counted`() {
		val page = page(listOf(line("a", Box(100f, 0f, 300f, 60f), source = "")))
		assertTrue(ScreenTranslation.cutOff(page, top = true, bottom = false, left = false, right = false).isEmpty())
	}
}
