package org.koitharu.kotatsu.mtl.ai

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The pipeline's log: the in-memory ring the app can show, logcat, and — once
 * [attach] has been called — a file in the app's own tree.
 *
 * The file exists for the run nobody watched: a batch started before bed and
 * found stopped in the morning has to say why. One file per process, named with
 * the moment it started, and the ten newest are kept so a chapter of runs
 * leaves a readable trail without filling the phone.
 */
object PipelineLog {
    private val lines = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)
    private var file: File? = null
    private var writer: java.io.BufferedWriter? = null

    /** Where the log goes, so the UI can tell the user where to look. */
    var folder: File? = null
        private set

    /**
     * Starts the file for this process: `<folder>/run-YYMMDD-HHMMSS.log`.
     * Called once, at startup, with the app's own storage root.
     */
    fun attach(folder: File) {
        synchronized(lines) {
            if (writer != null) return
            runCatching {
                folder.mkdirs()
                val name = "run-" + SimpleDateFormat("yyMMdd-HHmmss", Locale.US).format(Date()) + ".log"
                val target = File(folder, name)
                writer = target.bufferedWriter()
                file = target
                this.folder = folder
                prune(folder, keep = 10)
                writer?.let { out ->
                    out.write(stamp.format(Date()) + "  log: " + target.absolutePath)
                    out.newLine()
                    out.flush()
                }
            }
        }
    }

    fun line(message: String) {
        synchronized(lines) {
            lines.addLast(message)
            while (lines.size > 200) lines.removeFirst()
            val out = writer
            if (out != null) {
                runCatching {
                    out.write(stamp.format(Date()))
                    out.write("  ")
                    out.write(message)
                    out.newLine()
                    out.flush()
                }
            }
        }
        android.util.Log.d("LemonMTL", message)
    }

    fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

    /** The file this process is writing, or null before [attach]. */
    fun file(): File? = synchronized(lines) { file }

    private fun prune(folder: File, keep: Int) {
        val logs = folder.listFiles { f -> f.isFile && f.name.startsWith("run-") && f.name.endsWith(".log") }
            ?: return
        logs.sortedByDescending { it.lastModified() }.drop(keep).forEach { it.delete() }
    }
}
