package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.jarvis.assistant.R
import com.jarvis.assistant.character.CharacterStateEngine
import com.jarvis.assistant.character.MouthViseme
import com.jarvis.assistant.character.VisemeFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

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
    private var visualizer: Visualizer? = null
    @Volatile private var lastVisualizerFrameMs = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fadeOutRunnable = Runnable { fadeOutAndStop() }
    private val lipSyncFallbackRunnable = object : Runnable {
        override fun run() {
            val mp = mediaPlayer ?: return
            if (!runCatching { mp.isPlaying }.getOrDefault(false)) return
            val now = SystemClock.uptimeMillis()
            if (now - lastVisualizerFrameMs > 140L) {
                val posSec = runCatching { mp.currentPosition / 1000f }.getOrDefault(0f)
                val pulse = (0.38f + 0.36f * abs(sin(posSec * 6.5f)) + 0.18f * sin(posSec * 14.2f)).coerceIn(0.15f, 0.90f)
                val vis = if (pulse > 0.62f) MouthViseme.AA else if (pulse > 0.42f) MouthViseme.OH else MouthViseme.EE
                CharacterStateEngine.onExternalVisemeFrame(
                    VisemeFrame(viseme = vis, intensity = pulse, bass = pulse * 0.5f, mid = pulse * 0.8f, high = pulse * 0.35f)
                )
            }
            mainHandler.postDelayed(this, 45L)
        }
    }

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
            CharacterStateEngine.onSpeechAudioStarted()
            attachAudioVisualizer(player)
            player.start()
            mainHandler.post(lipSyncFallbackRunnable)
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
        CharacterStateEngine.onSpeechAudioStopped()
        try {
            visualizer?.enabled = false
            visualizer?.release()
        } catch (_: Exception) {}
        visualizer = null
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

    private fun attachAudioVisualizer(player: MediaPlayer) {
        try {
            val captureSize = Visualizer.getCaptureSizeRange()[1].coerceIn(128, 1024)
            val vis = Visualizer(player.audioSessionId)
            vis.captureSize = captureSize
            vis.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                        if (waveform == null || waveform.isEmpty()) return
                        var sumSq = 0.0
                        var diffSum = 0.0
                        var prev = 0
                        for (i in waveform.indices) {
                            val s = (waveform[i].toInt() and 0xFF) - 128
                            sumSq += (s * s).toDouble()
                            if (i > 0) diffSum += abs(s - prev).toDouble()
                            prev = s
                        }
                        val rms = (sqrt(sumSq / waveform.size) / 56.0).toFloat().coerceIn(0f, 1f)
                        val highRatio = (diffSum / (waveform.size * 48.0)).toFloat().coerceIn(0f, 1f)
                        lastVisualizerFrameMs = SystemClock.uptimeMillis()
                        CharacterStateEngine.onPcmAudioFrame(
                            AudioFrequencyData(
                                amplitude = rms,
                                pitchHz = 190f + highRatio * 90f,
                                bass = rms * (1f - highRatio * 0.45f),
                                mid = rms * 0.85f,
                                high = highRatio * rms
                            )
                        )
                    }

                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) = Unit
                },
                Visualizer.getMaxCaptureRate() / 2,
                true,
                false
            )
            vis.enabled = true
            visualizer = vis
        } catch (e: Throwable) {
            Log.d(TAG, "Visualizer unavailable (falling back to beat cadence): ${e.message}")
        }
    }
}
