package org.koitharu.kotatsu.mtl.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.koitharu.kotatsu.mtl.ai.PipelineLog
import java.io.File
import java.util.concurrent.Executors

/**
 * Mirrors the preferences to `Lemon MTL/settings.json` in phone storage, the way
 * projects and fonts already live there, so an uninstall does not take the
 * theme, favourites, colour history, languages and every other choice with it.
 *
 * Preferences stay the working copy — the whole app reads them synchronously —
 * and this file is a debounced snapshot written after a change. On a reinstall
 * only the keys the current install does not have are filled in, so anything
 * already chosen on this install wins.
 *
 * Two keys never reach the file: the API keys (a credential is the one thing
 * that must not be left in plain text on shared storage) and the SAF export
 * folder, whose persisted permission dies with the uninstall — restoring it
 * would point at a folder the app could no longer write to.
 */
class SettingsMirror(private val context: Context, private val prefs: SharedPreferences) {

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val writeTask = Runnable { worker.execute { runCatching { write() } } }

    /**
     * SharedPreferences holds listeners weakly, so this has to be a field: an
     * inline lambda would be collected and the mirror would stop updating.
     */
    private val changeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            handler.removeCallbacks(writeTask)
            handler.postDelayed(writeTask, DEBOUNCE_MS)
        }

    private var logged = false

    init {
        // A reinstall lands here before the view model reads anything.
        runCatching { restoreMissing() }
        prefs.registerOnSharedPreferenceChangeListener(changeListener)
    }

    /** Writes the current map now, coalescing with any pending write. */
    fun mirrorNow() {
        handler.removeCallbacks(writeTask)
        writeTask.run()
    }

    /**
     * Flushes a pending change, then stops the writer.
     *
     * Without the flush a setting changed in the last debounce window (the
     * theme, a language, a provider) was never written, which on a reinstall
     * is the one moment the file exists for.
     */
    fun close() {
        handler.removeCallbacks(writeTask)
        prefs.unregisterOnSharedPreferenceChangeListener(changeListener)
        mirrorNow()
        worker.shutdown()
    }

    /**
     * Adds every key the file has and this install does not. Values already in
     * preferences are never overwritten, so a setting changed before the
     * storage grant is not rolled back.
     */
    fun restoreMissing() {
        val file = file() ?: return
        if (!file.isFile) return
        if (file.length() > MAX_SETTINGS_BYTES) {
            PipelineLog.line("settings: ${file.name} is too large; ignored")
            return
        }
        val values = runCatching {
            JSONObject(file.readText()).optJSONObject("values")
        }.getOrNull() ?: return
        val edit = prefs.edit()
        var restored = 0
        values.keys().forEach { key ->
            if (isSecret(key) || key == EXPORT_TREE || prefs.contains(key)) return@forEach
            val entry = values.optJSONObject(key) ?: return@forEach
            when (entry.optString("t")) {
                "s" -> edit.putString(key, entry.optString("v"))
                "b" -> edit.putBoolean(key, entry.optBoolean("v"))
                "f" -> edit.putFloat(key, entry.optDouble("v").toFloat())
                "l" -> edit.putLong(key, entry.optLong("v"))
                "i" -> edit.putInt(key, entry.optInt("v"))
                else -> return@forEach
            }
            restored++
        }
        if (restored > 0) {
            edit.apply()
            PipelineLog.line("settings: restored $restored value(s) from ${file.parentFile?.name}/${file.name}")
        }
    }

    private fun write() {
        val file = file() ?: return
        val text = snapshot()
        if (
            file.isFile && file.length() <= MAX_SETTINGS_BYTES &&
            runCatching { file.readText() }.getOrNull() == text
        ) {
            return
        }
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(text)
            if (!temp.renameTo(file)) {
                file.writeText(text)
                temp.delete()
            }
        }.onSuccess {
            if (!logged) {
                logged = true
                PipelineLog.line("settings: mirrored to ${file.absolutePath} (${text.length} chars)")
            }
        }.onFailure {
            PipelineLog.line("settings: could not write ${file.name}: ${it.message}")
        }
    }

    private fun snapshot(): String {
        val values = JSONObject()
        prefs.all.forEach { (key, value) ->
            if (isSecret(key) || key == EXPORT_TREE) return@forEach
            val entry = JSONObject()
            when (value) {
                is String -> {
                    entry.put("t", "s")
                    entry.put("v", if (key.startsWith("base_")) stripUserInfo(value) else value)
                }
                is Boolean -> {
                    entry.put("t", "b")
                    entry.put("v", value)
                }
                is Float -> {
                    entry.put("t", "f")
                    entry.put("v", value.toDouble())
                }
                is Long -> {
                    entry.put("t", "l")
                    entry.put("v", value)
                }
                is Int -> {
                    entry.put("t", "i")
                    entry.put("v", value)
                }
                else -> return@forEach
            }
            values.put(key, entry)
        }
        return JSONObject()
            .put("version", 1)
            .put("values", values)
            .toString(2)
    }

    /** Null until storage access is granted; there is nowhere to write. */
    private fun file(): File? {
        if (!PhoneStorage.hasAccess(context)) return null
        return File(PhoneStorage.root(context), FILE_NAME)
    }

    private fun isSecret(key: String): Boolean =
        key == "gemini_key" || key.startsWith("key_") || key.endsWith("_key") ||
            // A per-install identifier has no business surviving an uninstall:
            // restoring it would carry the same session id to a new install.
            key == "opencode_session"

    /**
     * A Custom base URL may carry `user:password@`; that is a credential and
     * must not be written to shared storage. The live preference keeps it.
     */
    private fun stripUserInfo(url: String): String =
        url.replace(Regex("^(https?://)[^/@]+@", RegexOption.IGNORE_CASE), "$1")

    private companion object {
        const val FILE_NAME = "settings.json"
        const val EXPORT_TREE = "export_tree_uri"
        const val DEBOUNCE_MS = 700L

        /** A settings snapshot bigger than this is corrupt; do not read it. */
        const val MAX_SETTINGS_BYTES = 4L * 1024 * 1024
    }
}
