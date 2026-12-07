package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.PresetReverb
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.jarvis.assistant.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StageSongTrack(val rawResId: Int, val displayTitle: String, val useReverb: Boolean) {
    RICHA(R.raw.stage_song_richa, "Richa Stage Song", useReverb = true),
    SHERU_BHAI(R.raw.sheru_bhai_song, "Sheru Bhai Song", useReverb = false)
}

/**
 * Plays bundled real-stage singing / character music video tracks:
 * - [StageSongTrack.RICHA] ([R.raw.stage_song_richa]) with concert-hall reverb
 * - [StageSongTrack.SHERU_BHAI] ([R.raw.sheru_bhai_song]) with live stage video feed sync
 */
object StageSongPlayer {

    private const val TAG = "StageSongPlayer"
    private const val CLEAN_STOP_MS = 58_500L

    private var mediaPlayer: MediaPlayer? = null
    private var presetReverb: PresetReverb? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fadeOutRunnable = Runnable { fadeOutAndStop() }

    private val _activeTrack = MutableStateFlow<StageSongTrack?>(null)
    val activeTrack: StateFlow<StageSongTrack?> = _activeTrack.asStateFlow()

    @Synchronized
    fun isPlaying(): Boolean = mediaPlayer?.isPlaying == true

    @Synchronized
    fun currentPositionMs(): Int = runCatching { mediaPlayer?.currentPosition ?: 0 }.getOrDefault(0)

    @Synchronized
    fun play(
        context: Context,
        track: StageSongTrack = StageSongTrack.RICHA,
        onComplete: (() -> Unit)? = null
    ) {
        stop()
        SpeechCoordinator.stopAll()
        try {
            val appCtx = context.applicationContext
            val player = MediaPlayer.create(appCtx, track.rawResId) ?: run {
                Log.w(TAG, "Failed to create MediaPlayer for ${track.displayTitle}")
                return
            }
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setVolume(1.0f, 1.0f)

            if (track.useReverb) {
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
            _activeTrack.value = track
            player.start()
            if (track == StageSongTrack.RICHA) {
                mainHandler.postDelayed(fadeOutRunnable, CLEAN_STOP_MS)
            }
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
        _activeTrack.value = null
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
