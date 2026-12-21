package org.koitharu.kotatsu.wrapped

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.wrapped.domain.WrappedSeason
import java.time.LocalDate

class WrappedSeasonTest {

	@Test
	fun `shows for the whole of December`() {
		assertEquals(2026, WrappedSeason.promotedYear(LocalDate.of(2026, 12, 1), 2026))
		assertEquals(2026, WrappedSeason.promotedYear(LocalDate.of(2026, 12, 31), 2026))
	}

	@Test
	fun `hidden outside December`() {
		assertNull(WrappedSeason.promotedYear(LocalDate.of(2026, 11, 30), 2026))
		assertNull(WrappedSeason.promotedYear(LocalDate.of(2027, 1, 1), 2026))
		assertNull(WrappedSeason.promotedYear(LocalDate.of(2026, 6, 15), 2026))
	}

	@Test
	fun `hidden when nothing was read this year`() {
		assertNull(WrappedSeason.promotedYear(LocalDate.of(2026, 12, 10), null))
		assertNull(WrappedSeason.promotedYear(LocalDate.of(2026, 12, 10), 2025))
	}
}
