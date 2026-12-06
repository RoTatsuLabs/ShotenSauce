package org.koitharu.kotatsu.mtl.service

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri

/**
 * Plays the completion chime.
 *
 * The progress notification is deliberately silent (its channel is
 * IMPORTANCE_LOW), so a finished run is announced by this short sound instead:
 * the user picks one of the system sounds and a volume in Settings, and it
 * plays even when the app is in the background because the pipeline finishes
 * on its own thread.
 */
object CompletionSound {

    private var player: MediaPlayer? = null

    /** "default" means the system's default notification sound. */
    fun resolve(choice: String): String {
        if (choice.isBlank()) return ""
        if (choice != "default") return choice
        return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.toString().orEmpty()
    }

    fun play(context: Context, choice: String, volume: Float) {
        if (volume <= 0.01f) return
        val uri = resolve(choice)
        if (uri.isBlank()) return
        runCatching {
            player?.release()
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(context, Uri.parse(uri))
                setVolume(volume, volume)
                setOnCompletionListener {
                    it.release()
                    if (player === it) player = null
                }
                setOnErrorListener { mp, _, _ ->
                    mp.release()
                    if (player === mp) player = null
                    true
                }
                setOnPreparedListener { it.start() }
                prepareAsync()
            }
        }.onFailure {
            player?.release()
            player = null
        }
    }

    /** The sounds the Settings picker offers: "default" plus system tones. */
    fun choices(context: Context): List<Pair<String, String>> {
        val out = mutableListOf("default" to "Default notification")
        for (type in listOf(
            RingtoneManager.TYPE_NOTIFICATION,
            RingtoneManager.TYPE_ALARM,
            RingtoneManager.TYPE_RINGTONE,
        )) {
            if (out.size >= 11) break
            val manager = RingtoneManager(context).apply { setType(type) }
            val cursor = runCatching { manager.cursor }.getOrNull() ?: continue
            for (index in 0 until cursor.count) {
                if (out.size >= 11) break
                val title = runCatching {
                    cursor.moveToPosition(index)
                    cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX)
                }.getOrNull() ?: continue
                val uri = manager.getRingtoneUri(index)?.toString() ?: continue
                if (out.any { it.first == uri }) continue
                out += uri to title
            }
        }
        return out
    }
}
