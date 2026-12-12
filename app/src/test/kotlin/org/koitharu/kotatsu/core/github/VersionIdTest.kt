package org.koitharu.kotatsu.core.github

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.BuildConfig

class VersionIdTest {

	@Test
	fun testVersionIdParse() {
		val version = VersionId("2.0")
		assertEquals(version.major, 2)
		assertEquals(version.minor, 0)
		assertEquals(version.build, 0)
		assertEquals(version.variantType, "")
		assertEquals(version.variantNumber, 0)
	}

	@Test
	fun testVersionIdVariantParse() {
		val version = VersionId("2.0.1-b1")
		assertEquals(version.major, 2)
		assertEquals(version.minor, 0)
		assertEquals(version.build, 1)
		assertEquals(version.variantType, "b")
		assertEquals(version.variantNumber, 1)
		val version2 = VersionId("2.0.1-beta1")
		assertEquals(compareValues(version, version2), 0)
	}

	@Test
	fun testTestBuildVersionsAreOrderedByRunNumber() {
		assertTrue(VersionId("preview.213") < VersionId("preview.214"))
		assertTrue(VersionId("preview.99") < VersionId("preview.100"))
		assertTrue(VersionId("prerelease.7") < VersionId("prerelease.8"))
		assertEquals(0, compareValues(VersionId("preview.213"), VersionId("preview.213")))
		// A test build is never newer than a regular release.
		assertTrue(VersionId("preview.500") < VersionId("1.2.3"))
	}

	@Test
	fun testUpdateChannel() {
		assertEquals("preview", updateChannelOf("preview.213"))
		assertEquals("preview", updateChannelOf("preview"))
		assertEquals("prerelease", updateChannelOf("prerelease.8"))
		assertEquals("prerelease", updateChannelOf("prerelease"))
		assertEquals(null, updateChannelOf("1.2.3"))
		assertEquals(null, updateChannelOf("1.3.0-beta1"))
		assertEquals(null, updateChannelOf("previews.1"))
	}

	@Test
	fun testVersionIdCompare() {
		val version1 = VersionId("1.99.99")
		val version2 = VersionId("2.0.0")
		assertTrue(version1 < version2)
	}
	
	@Test
	fun testVersionIdVariantCompare() {
		val version1 = VersionId("2.0.1-a2")
		val version2 = VersionId("2.0.1-b1")
		assertTrue(version1 < version2)
	}

	@Test
	fun testCurrentVersion() {
		assertTrue(
			BuildConfig.VERSION_NAME,
			BuildConfig.VERSION_NAME.matches(Regex("""\d+\.\d+(\.\d+)?(-[A-Za-z]+\d+)?""")),
		)
		val version = VersionId(BuildConfig.VERSION_NAME)
		assertTrue(version.major >= 0)
		assertTrue(version.minor >= 0)
		assertTrue(version.build >= 0)
	}
}
