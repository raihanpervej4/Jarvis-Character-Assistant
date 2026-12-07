package com.jarvis.assistant.hologram

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin

/**
 * Lightweight procedural hologram synthesizer producing crisp futuristic SFX
 * with live enable/volume control and zero heavy asset decoding lag.
 */
object HologramSoundEngine {

    @Volatile var enabled: Boolean = true
    @Volatile var volume: Float = 0.7f

    fun playActivation() = playSweep(280f, 920f, 260)
    fun playSelect() = playSweep(620f, 1080f, 110)
    fun playScan() = playSweep(420f, 680f, 220)
    fun playGestureClick() = playSweep(820f, 980f, 65)
    fun playCreateObject() = playSweep(340f, 1280f, 220)
    fun playShutdown() = playSweep(760f, 190f, 250)

    private fun playSweep(startHz: Float, endHz: Float, durationMs: Int) {
        if (!enabled || volume <= 0.02f) return
        Thread {
            try {
                val sampleRate = 22050
                val count = (sampleRate * durationMs) / 1000
                val pcm = ShortArray(count)
                val vol = volume.coerceIn(0f, 1f)
                var phase = 0.0
                for (i in 0 until count) {
                    val t = i.toFloat() / count
                    val freq = startHz + (endHz - startHz) * t
                    val env = sin(PI * t) * vol * 0.45
                    phase += 2.0 * PI * freq / sampleRate
                    pcm[i] = (sin(phase) * Short.MAX_VALUE * env).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(durationMs.toLong() + 40L)
                track.stop()
                track.release()
            } catch (_: Exception) {}
        }.apply {
            isDaemon = true
            name = "HoloSfx"
            start()
        }
    }
}
