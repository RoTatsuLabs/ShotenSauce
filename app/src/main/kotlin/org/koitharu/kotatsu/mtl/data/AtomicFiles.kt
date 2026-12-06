package org.koitharu.kotatsu.mtl.data

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Replaces [target] with [bytes] through a sibling temp file.
 *
 * `renameTo` was best-effort: when it failed the old code wrote the real file
 * directly, so a kill mid-write could leave a truncated `project.json` under
 * the real name and the project vanished from the list. [Files.move] with
 * ATOMIC_MOVE does not have that window; the plain move and the byte copy are
 * fallbacks for a file system that refuses an atomic replace.
 */
fun replaceFile(target: File, bytes: ByteArray) {
    val temp = File(target.parentFile, "${target.name}.tmp")
    temp.writeBytes(bytes)
    moveIntoPlace(temp, target)
}

/** Completes a temp file written by the caller. */
fun moveIntoPlace(temp: File, target: File) {
    val atomic = runCatching {
        Files.move(
            temp.toPath(),
            target.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }.isSuccess
    if (atomic) return
    val moved = runCatching {
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }.isSuccess
    if (moved) return
    // Last resort: stream it, so a large export does not need both copies in
    // the heap at once.
    temp.inputStream().use { input ->
        target.outputStream().use { output -> input.copyTo(output) }
    }
    temp.delete()
}
