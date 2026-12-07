package com.jarvis.assistant.character

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.jarvis.assistant.audio.AudioFrequencyData
import java.io.File
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Synchronized Viseme & Phoneme Lip-Sync Engine:
 * 1. Converts real-time 20ms PCM frequency bands -> exact MouthViseme shapes.
 * 2. Decodes ElevenLabs MP3 audio tracks via Android MediaExtractor + MediaCodec into
 *    25ms hardware-accurate RMS + band envelopes synced to MediaPlayer.currentPosition.
 * 3. Maps Android TextToSpeech onRangeStart word slices & fallback timelines into smooth visemes.
 */
object VisemeLipSyncEngine {

    data class TimedVisemeKey(
        val startMs: Long,
        val endMs: Long,
        val viseme: MouthViseme,
        val intensity: Float
    )

    data class DecodedAudioEnvelope(
        val stepMs: Long,
        val energies: FloatArray,
        val durationMs: Long
    )

    fun classifyPcmFrequency(freq: AudioFrequencyData, sensitivity: Float = 1f): VisemeFrame {
        val scaledAmp = (freq.amplitude * sensitivity).coerceIn(0f, 1f)
        if (scaledAmp < 0.035f) {
            return VisemeFrame(
                viseme = MouthViseme.SIL,
                intensity = 0f,
                bass = 0f,
                mid = 0f,
                high = 0f,
                pitchHz = freq.pitchHz
            )
        }
        val bass = (freq.bass * sensitivity).coerceIn(0f, 1f)
        val mid = (freq.mid * sensitivity).coerceIn(0f, 1f)
        val high = (freq.high * sensitivity).coerceIn(0f, 1f)

        val viseme = when {
            scaledAmp < 0.11f -> MouthViseme.PP
            high > mid * 1.15f && high > bass * 1.25f -> MouthViseme.SS
            high > bass * 1.15f && scaledAmp < 0.45f -> MouthViseme.FF
            bass > mid * 1.15f && high < 0.30f -> if (scaledAmp > 0.55f) MouthViseme.OH else MouthViseme.OO
            mid > high * 1.1f && scaledAmp >= 0.55f -> MouthViseme.AA
            high > 0.35f && mid > 0.30f -> MouthViseme.EE
            scaledAmp >= 0.35f -> MouthViseme.DD
            else -> MouthViseme.II
        }

        return VisemeFrame(
            viseme = viseme,
            intensity = scaledAmp,
            bass = bass,
            mid = mid,
            high = high,
            pitchHz = freq.pitchHz
        )
    }

    /**
     * Generates a timestamped viseme sequence from spoken text (English / Hindi / Hinglish / Bengali transliterated or Unicode).
     */
    fun buildTextVisemeTimeline(text: String, estimatedDurationMs: Long): List<TimedVisemeKey> {
        val clean = text.trim()
        if (clean.isEmpty() || estimatedDurationMs <= 0L) return emptyList()

        val sequence = extractVisemesFromText(clean)
        if (sequence.isEmpty()) return emptyList()

        val slotMs = (estimatedDurationMs.toFloat() / sequence.size).coerceAtLeast(38f)
        val out = ArrayList<TimedVisemeKey>(sequence.size)
        var cursor = 0f
        for (v in sequence) {
            val start = cursor.toLong()
            val end = ((cursor + slotMs).toLong()).coerceAtMost(estimatedDurationMs)
            val intensity = when (v) {
                MouthViseme.SIL -> 0f
                MouthViseme.PP -> 0.25f
                MouthViseme.AA -> 0.92f
                MouthViseme.OH -> 0.80f
                MouthViseme.EE -> 0.72f
                else -> 0.62f
            }
            out.add(TimedVisemeKey(start, end, v, intensity))
            cursor += slotMs
        }
        return out
    }

    fun sampleTimelineAt(timeline: List<TimedVisemeKey>, positionMs: Long): VisemeFrame {
        if (timeline.isEmpty() || positionMs < 0L) return VisemeFrame()
        var low = 0
        var high = timeline.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val key = timeline[mid]
            when {
                positionMs < key.startMs -> high = mid - 1
                positionMs > key.endMs -> low = mid + 1
                else -> {
                    return VisemeFrame(
                        viseme = key.viseme,
                        intensity = key.intensity,
                        bass = if (key.viseme == MouthViseme.OH || key.viseme == MouthViseme.OO) key.intensity else key.intensity * 0.45f,
                        mid = key.intensity * 0.75f,
                        high = if (key.viseme == MouthViseme.SS || key.viseme == MouthViseme.EE || key.viseme == MouthViseme.FF) key.intensity else key.intensity * 0.35f,
                        timestampMs = positionMs
                    )
                }
            }
        }
        return VisemeFrame()
    }

    fun extractVisemesFromText(text: String): List<MouthViseme> {
        val result = ArrayList<MouthViseme>(text.length)
        val lower = text.lowercase()
        var i = 0
        while (i < lower.length) {
            val c = lower[i]
            val next = lower.getOrNull(i + 1)
            when {
                c.isWhitespace() || c == ',' || c == '.' || c == '!' || c == '?' -> {
                    if (result.lastOrNull() != MouthViseme.SIL) result.add(MouthViseme.SIL)
                }
                c == 't' && next == 'h' -> { result.add(MouthViseme.TH); i++ }
                c == 'c' && next == 'h' -> { result.add(MouthViseme.CH); i++ }
                c == 's' && next == 'h' -> { result.add(MouthViseme.CH); i++ }
                c == 'o' && next == 'o' -> { result.add(MouthViseme.OO); i++ }
                c == 'e' && next == 'e' -> { result.add(MouthViseme.II); i++ }
                c in "pbm\u092a\u092b\u092c\u092d\u092e\u09AA\u09AB\u09AC\u09AD\u09AE" -> result.add(MouthViseme.PP)
                c in "fv" -> result.add(MouthViseme.FF)
                c in "tdl\u0924\u0925\u0926\u0927\u0932\u09A4\u09A5\u09A6\u09A7\u09B2" -> result.add(MouthViseme.DD)
                c in "kg\u0915\u0916\u0917\u0918\u0995\u0996\u0997\u0998" -> result.add(MouthViseme.KK)
                c in "sz\u0938\u0936\u0937\u09B8\u09B6\u09B7" -> result.add(MouthViseme.SS)
                c in "n\u0928\u0923\u09A8\u09A3" -> result.add(MouthViseme.NN)
                c in "r\u0930\u09B0\u09DC" -> result.add(MouthViseme.RR)
                c in "a\u0905\u0906\u093E\u0985\u0986\u09BE" -> result.add(MouthViseme.AA)
                c in "e\u090F\u0947\u098F\u09C7" -> result.add(MouthViseme.EE)
                c in "iy\u0907\u0908\u093F\u0940\u0987\u0988\u09BF\u09C0" -> result.add(MouthViseme.II)
                c in "o\u0913\u094B\u0993\u09CB" -> result.add(MouthViseme.OH)
                c in "uw\u0909\u090A\u0941\u0942\u0989\u098A\u09C1\u09C2" -> result.add(MouthViseme.OO)
                c in "jh" -> result.add(MouthViseme.CH)
                c.isLetter() -> result.add(MouthViseme.AA)
            }
            i++
        }
        return result
    }

    /**
     * Decodes a compressed audio file (e.g. ElevenLabs MP3) using Android MediaExtractor + MediaCodec
     * into 25ms normalized RMS energy windows so lip-sync follows actual audio loudness rather than a loop.
     */
    fun decodeFileEnvelope(audioFile: File, stepMs: Long = 25L): DecodedAudioEnvelope? {
        if (!audioFile.exists() || audioFile.length() <= 0L) return null
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(audioFile.absolutePath)
            var trackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIdx = i
                    format = f
                    break
                }
            }
            if (trackIdx < 0 || format == null) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(trackIdx)

            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 1
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 0L

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val windowSamples = ((sampleRate * stepMs) / 1000L).toInt().coerceAtLeast(160) * channels
            val energyList = ArrayList<Float>(256)
            var sumSq = 0.0
            var sampleAcc = 0

            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false
            val timeoutUs = 6_000L

            while (!sawOutputEos) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(timeoutUs)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx) ?: continue
                        val read = extractor.readSampleData(inBuf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, timeoutUs)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val remaining = shortBuf.remaining()
                        for (s in 0 until remaining) {
                            val sample = shortBuf.get().toDouble()
                            sumSq += sample * sample
                            sampleAcc++
                            if (sampleAcc >= windowSamples) {
                                val rms = sqrt(sumSq / sampleAcc)
                                energyList.add((rms / 3400.0).toFloat().coerceIn(0f, 1f))
                                sumSq = 0.0
                                sampleAcc = 0
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        sawOutputEos = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && sawInputEos) {
                    sawOutputEos = true
                }
            }

            if (sampleAcc > 0) {
                val rms = sqrt(sumSq / sampleAcc)
                energyList.add((rms / 3400.0).toFloat().coerceIn(0f, 1f))
            }

            if (energyList.isEmpty()) return null
            val finalDuration = if (durationUs > 0L) durationUs / 1000L else energyList.size * stepMs
            DecodedAudioEnvelope(stepMs, energyList.toFloatArray(), finalDuration)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
