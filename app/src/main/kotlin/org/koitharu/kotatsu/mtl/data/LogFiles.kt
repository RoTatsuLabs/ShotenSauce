package org.koitharu.kotatsu.mtl.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import org.koitharu.kotatsu.mtl.ai.PipelineLog
import java.io.File

/**
 * The two actions under About → Logs: open the file this process is writing,
 * and open the folder the logs live in.
 *
 * Android has no intent that opens a folder directly, but the system Files app
 * answers one through the external-storage document provider. That only exists
 * for a folder on shared storage: before file access is granted the logs sit in
 * the app's private `filesDir`, where no other app can browse them, so
 * [browsableFolder] answers null and the screen leaves the folder button out.
 *
 * Each function returns false when nothing on the phone would take the intent,
 * so the caller can say so instead of failing silently.
 */
object LogFiles {

    /** The folder this launch writes, or null before the log is attached. */
    fun folder(): File? = PipelineLog.folder

    /** The log folder a file manager can show, or null while it is private. */
    fun browsableFolder(): File? {
        val folder = PipelineLog.folder ?: return null
        val shared = Environment.getExternalStorageDirectory().absolutePath
        return folder.takeIf { it.absolutePath.startsWith("$shared${File.separator}") }
    }

    /** Opens the current run's log in a text viewer, or shares it as a fallback. */
    @SuppressLint("UnsafeImplicitIntentLaunch") // a log viewer is whatever text app the phone has
    fun openCurrent(context: Context): Boolean {
        val file = PipelineLog.file()?.takeIf { it.isFile } ?: return false
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        }.getOrNull() ?: return false
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "text/plain")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (runCatching { context.startActivity(view) }.isSuccess) return true
        // A phone with no text viewer installed can still hand the file to an
        // app that reads it; the chooser is the honest fallback.
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return runCatching {
            context.startActivity(Intent.createChooser(send, "Open log"))
        }.isSuccess
    }

    /** Opens the log folder in the system Files app. */
    fun openFolder(context: Context): Boolean {
        val folder = browsableFolder() ?: return false
        val shared = Environment.getExternalStorageDirectory().absolutePath
        val relative = folder.absolutePath.removePrefix("$shared${File.separator}")
        if (relative == folder.absolutePath) return false
        // primary: is the document id of shared storage; the folder path
        // follows it, encoded by buildDocumentUri.
        val uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:$relative",
        )
        // Sent to the system Files app by name, so the app's own VIEW screens never answer it
        return FILES_APPS.any { files ->
            val intent = Intent(Intent.ACTION_VIEW)
                .setPackage(files)
                .setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            runCatching { context.startActivity(intent) }.isSuccess
        }
    }

    private val FILES_APPS = listOf("com.google.android.documentsui", "com.android.documentsui")
}
