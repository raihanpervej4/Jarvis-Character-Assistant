package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.PresetReverb
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.jarvis.assistant.R

/**
 * Plays the bundled real-stage singing performance ([R.raw.stage_song_richa])
 * with concert-hall reverb and a clean fade-out before the outro.
 */
object StageSongPlayer {

    private const val TAG = "StageSongPlayer"
    private const val CLEAN_STOP_MS = 58_500L

    private var mediaPlayer: MediaPlayer? = null
    private var presetReverb: PresetReverb? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fadeOutRunnable = Runnable { fadeOutAndStop() }

    @Synchronized
    fun isPlaying(): Boolean = mediaPlayer?.isPlaying == true

    @Synchronized
    fun play(context: Context, onComplete: (() -> Unit)? = null) {
        stop()
        SpeechCoordinator.stopAll()
        try {
            val appCtx = context.applicationContext
            val player = MediaPlayer.create(appCtx, R.raw.stage_song_richa) ?: run {
                Log.w(TAG, "Failed to create MediaPlayer for R.raw.stage_song_richa")
                return
            }
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setVolume(1.0f, 1.0f)

            // Attach subtle concert hall reverb for authentic live-stage acoustics.
            try {
                val reverb = PresetReverb(0, player.audioSessionId)
                reverb.preset = PresetReverb.PRESET_LARGEHALL
                reverb.enabled = true
                player.attachAuxEffect(reverb.id)
                player.setAuxEffectSendLevel(0.45f)
                presetReverb = reverb
            } catch (e: Exception) {
                Log.d(TAG, "PresetReverb unavailable on this device: ${e.message}")
            }

            player.setOnCompletionListener {
                stop()
                onComplete?.invoke()
            }
            player.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "StageSongPlayer error what=$what extra=$extra")
                stop()
                true
            }

            mediaPlayer = player
            player.start()
            mainHandler.postDelayed(fadeOutRunnable, CLEAN_STOP_MS)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to play stage song: ${e.message}", e)
            stop()
        }
    }

    private fun fadeOutAndStop() {
        val player = mediaPlayer ?: return
        var step = 0
        val totalSteps = 10
        val stepDelayMs = 90L
        fun tick() {
            val current = mediaPlayer ?: return
            if (current !== player || !current.isPlaying) return
            step++
            val vol = (1.0f - step.toFloat() / totalSteps).coerceAtLeast(0f)
            try {
                current.setVolume(vol, vol)
            } catch (_: Exception) {}
            if (step >= totalSteps) {
                stop()
            } else {
                mainHandler.postDelayed({ tick() }, stepDelayMs)
            }
        }
        tick()
    }

    @Synchronized
    fun stop() {
        mainHandler.removeCallbacksAndMessages(null)
        try {
            presetReverb?.enabled = false
            presetReverb?.release()
        } catch (_: Exception) {}
        presetReverb = null
        try {
            mediaPlayer?.apply {
                if (isPlaying) stop()
                release()
            }
        } catch (_: Exception) {}
        mediaPlayer = null
    }
}
