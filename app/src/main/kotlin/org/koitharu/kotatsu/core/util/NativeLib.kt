package org.koitharu.kotatsu.core.util

/**
 * Loads the app's Rust library. Every caller keeps a Kotlin fallback, so a missing or
 * unloadable library only costs speed.
 */
object NativeLib {

	val isLoaded: Boolean by lazy {
		try {
			System.loadLibrary("shoten_native")
			true
		} catch (_: UnsatisfiedLinkError) {
			false
		}
	}
}
