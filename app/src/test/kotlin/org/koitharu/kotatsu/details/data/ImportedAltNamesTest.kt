package org.koitharu.kotatsu.details.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportedAltNamesTest {

	@Test
	fun `names under the heading leave the description`() {
		val split = ImportedAltNames.split("A story.\n\nAlternative Names:\nOne\nTwo")
		assertEquals("A story.", split.description.toString())
		assertEquals(listOf("One", "Two"), split.names)
	}

	@Test
	fun `a description of names only is no description`() {
		val split = ImportedAltNames.split("Nama Alternatif:\nSatu")
		assertNull(split.description)
		assertEquals(listOf("Satu"), split.names)
	}

	@Test
	fun `the words inside a sentence are left alone`() {
		val text = "He has many Alternative Names: none of them good."
		assertEquals(text, ImportedAltNames.split(text).description.toString())
		assertEquals(emptyList<String>(), ImportedAltNames.split(text).names)
	}

	@Test
	fun `titles are merged without repeats`() {
		assertEquals(listOf("A", "B", "C"), ImportedAltNames.merge(listOf("A", "B"), listOf("b", "C")))
	}
}
