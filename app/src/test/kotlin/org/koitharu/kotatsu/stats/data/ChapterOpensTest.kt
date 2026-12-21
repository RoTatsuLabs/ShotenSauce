package org.koitharu.kotatsu.stats.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterOpensTest {

	private val minute = 60_000L

	@Test
	fun `a glance does not count`() {
		assertNull(null.afterVisit(1L, 2L, 0L, 5_000L))
	}

	@Test
	fun `coming back soon is the same visit`() {
		val first = null.afterVisit(1L, 2L, 0L, minute)!!
		val again = first.afterVisit(1L, 2L, 10 * minute, 11 * minute)!!

		assertEquals(1, again.count)
		assertEquals(11 * minute, again.lastAt)
	}

	@Test
	fun `coming back later counts again`() {
		val first = null.afterVisit(1L, 2L, 0L, minute)!!
		val again = first.afterVisit(1L, 2L, 60 * minute, 61 * minute)!!

		assertEquals(2, again.count)
	}
}
