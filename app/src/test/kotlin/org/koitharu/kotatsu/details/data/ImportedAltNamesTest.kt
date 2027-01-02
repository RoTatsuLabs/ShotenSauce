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

	@Test
	fun `punctuation and spacing do not make a new name`() {
		val own = listOf("The Ancient One", "Eternal Supreme")
		val imported = listOf("the ancient  one!", "Eternal-Supreme", "Main Title", "New One", "new one")
		assertEquals(own + "New One", ImportedAltNames.merge(own, imported, shown = listOf("main title")))
	}

	@Test
	fun `names stored under the description come back apart`() {
		val stored = ImportedAltNames.join("A story.", listOf("One"), "Alternative Names:")
		assertEquals("A story.", ImportedAltNames.split(stored).description.toString())
		assertEquals(listOf("One"), ImportedAltNames.split(stored).names)
	}
}
