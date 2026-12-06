package org.koitharu.kotatsu.mtl.data

import android.content.Context
import java.io.File

/**
 * One answer to "where do projects, fonts and models live?", so they cannot disagree.
 *
 * They sit in the app's own folder on shared storage (`Android/data/<app>/files/MTL`),
 * which needs no permission, is reachable from a file manager and is removed with the app.
 */
object PhoneStorage {

    fun hasAccess(context: Context): Boolean = context.getExternalFilesDir(null) != null

    fun root(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "MTL")
}
