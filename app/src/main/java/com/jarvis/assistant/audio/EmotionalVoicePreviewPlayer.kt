package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.jarvis.assistant.R

/**
 * Clean audio preview player for VoicePod presets (plays the bundled
 * `Emotional Female – Crying Voice` reference audio cleanly and stops on completion/toggle/exit).
 */
object EmotionalVoicePreviewPlayer {

    private var player: MediaPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var stateListener: ((Boolean) -> Unit)? = null

    fun isPlaying(): Boolean = runCatching { player?.isPlaying == true }.getOrDefault(false)

    fun togglePreview(
        context: Context,
        onStateChanged: (isPlaying: Boolean) -> Unit,
        onError: ((String) -> Unit)? = null
    ) {
        if (isPlaying()) {
            stop()
            return
        }
        stop()
        SpeechCoordinator.stopAll()
        stateListener = onStateChanged

        try {
            val mp = MediaPlayer.create(context.applicationContext, R.raw.voice_preview_emotional_crying)
            if (mp == null) {
                onStateChanged(false)
                onError?.invoke("Voice preview audio file could not be loaded.")
                return
            }
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setVolume(1.0f, 1.0f)
            mp.setOnCompletionListener {
                stop()
            }
            mp.setOnErrorListener { _, _, _ ->
                stop()
                onError?.invoke("Preview playback failed on this device.")
                true
            }
            player = mp
            mp.start()
            onStateChanged(true)
        } catch (e: Exception) {
            stop()
            onError?.invoke(e.message ?: "Unable to play voice preview.")
        }
    }

    fun stop() {
        val cb = stateListener
        stateListener = null
        try {
            player?.let { p ->
                if (p.isPlaying) p.stop()
                p.release()
            }
        } catch (_: Exception) {}
        player = null
        if (cb != null) {
            mainHandler.post { cb(false) }
        }
    }
}
