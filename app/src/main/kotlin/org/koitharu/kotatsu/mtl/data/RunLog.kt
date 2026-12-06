package org.koitharu.kotatsu.mtl.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.mtl.ai.PipelineLog
import java.io.File

/**
 * One project's part of a run: the pages it covers and, for a textbox run,
 * the layers it touches.
 */
@Serializable
data class SavedPlan(
    val projectId: String,
    val projectName: String,
    val pages: List<String>,
    val textIds: List<String>? = null,
)

/**
 * A run written to `Lemon MTL/runs.json` before and during the work.
 *
 * Android can kill the process at any point; the log is what lets the app show
 * the run as paused instead of forgetting it, and resume from the first page
 * that was not finished. A plain file, not preferences, so the state can be
 * read and edited by hand when something goes wrong.
 */
@Serializable
data class SavedRun(
    val id: String,
    val plans: List<SavedPlan>,
    val stages: List<String>,
    val finished: List<String> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
)

object RunLog {

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val lock = Any()

    /** A run log bigger than this is corrupt; do not read it at startup. */
    private const val MAX_LOG_BYTES = 4L * 1024 * 1024

    fun file(root: File): File = File(root, "runs.json")

    fun read(root: File): List<SavedRun> = synchronized(lock) {
        runCatching {
            val file = file(root)
            if (!file.isFile || file.length() > MAX_LOG_BYTES) {
                emptyList()
            } else {
                json.decodeFromString<List<SavedRun>>(file.readText())
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Writes the log atomically: a process killed mid-write must not leave a
     * truncated `runs.json`, which would read as "no runs" and lose every
     * resumable one.
     */
    fun write(root: File, runs: List<SavedRun>) = synchronized(lock) {
        runCatching {
            val target = file(root)
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "${target.name}.tmp")
            temp.writeText(json.encodeToString(runs))
            if (!temp.renameTo(target)) {
                target.writeText(temp.readText())
                temp.delete()
            }
        }.onFailure {
            PipelineLog.line("runs.json could not be written: ${it.message}")
        }
    }
}
