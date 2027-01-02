package org.koitharu.kotatsu.details.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class DescriptionHeaderTest {

	@Test
	fun takesRatingAndTypeFromTheTop() {
		val header = DescriptionHeader.parse("★★★✬☆ 7.4\n\nManga\n\n\n\nCerita berawal.\n\nLanjut.")
		assertEquals(0.74f, header.rating!!, 0.001f)
		assertEquals("manga", header.type)
		assertEquals("Cerita berawal.\n\nLanjut.", header.text.toString())
	}

	@Test
	fun takesThemFromTheBottom() {
		val header = DescriptionHeader.parse("Story.\n\nType: Manhwa\n★★★★☆ 4.0")
		assertEquals(0.8f, header.rating!!, 0.001f)
		assertEquals("manhwa", header.type)
		assertEquals("Story.", header.text.toString())
	}

	@Test
	fun leavesOrdinaryTextAlone() {
		val text = "Manga artist Rin\nmoves out.\n\nA 5 ★ story."
		val header = DescriptionHeader.parse(text)
		assertSame(text, header.text)
		assertNull(header.rating)
		assertNull(header.type)
	}

	@Test
	fun headerOnlyLeavesNoText() {
		assertNull(DescriptionHeader.parse("★★★★★ 10\nManhua").text)
		assertNull(DescriptionHeader.parse("☆☆☆☆☆ 0").rating)
	}
}
