package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class AudioPlayer(
    private val onPlaybackStateChanged: (isPlaying: Boolean) -> Unit,
    private val onPlaybackAmplitude: (amplitude: Float) -> Unit,
    private val onPlaybackFrequency: ((AudioFrequencyData) -> Unit)? = null
) {
    companion object {
        private const val TAG = "AudioPlayer"
        const val SAMPLE_RATE = 24000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // 20ms sub-frame window at 24kHz 16-bit mono = 480 frames = 960 bytes
        private const val SUBFRAME_FRAMES = 480
        private const val SUBFRAME_BYTES = SUBFRAME_FRAMES * 2
    }

    private data class FrameMetric(
        val endFrame: Long,
        val freq: AudioFrequencyData
    )

    private var audioTrack: AudioTrack? = null
    private val trackLock = Any()
    private val audioQueue = LinkedBlockingQueue<ByteArray>()
    private val frameMetrics = ConcurrentLinkedDeque<FrameMetric>()
    private val isRunning = AtomicBoolean(false)
    private val isPlayingState = AtomicBoolean(false)
    private var playbackThread: Thread? = null

    @Volatile
    private var totalFramesWritten = 0L

    @Volatile
    private var baseHeadPosition = 0L

    init {
        initAudioTrack()
    }

    private fun initAudioTrack() {
        val minBufferSize = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        // ~0.68s headroom (32,768 bytes) balances zero underrun with low lip-sync latency
        val bufferSize = maxOf(minBufferSize * 4, 32768)

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .setEncoding(AUDIO_FORMAT)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack = track
        totalFramesWritten = 0L
        baseHeadPosition = 0L
        frameMetrics.clear()
    }

    private val isTurnComplete = AtomicBoolean(false)
    private val isPausedByCaller = AtomicBoolean(false)

    fun notifyTurnComplete() {
        isTurnComplete.set(true)
    }

    fun pausePlayback() {
        isPausedByCaller.set(true)
        synchronized(trackLock) {
            runCatching {
                audioTrack?.takeIf { it.state == AudioTrack.STATE_INITIALIZED && it.playState == AudioTrack.PLAYSTATE_PLAYING }?.pause()
            }
        }
        onPlaybackAmplitude(0f)
        onPlaybackFrequency?.invoke(AudioFrequencyData())
    }

    fun resumePlayback() {
        isPausedByCaller.set(false)
        synchronized(trackLock) {
            runCatching {
                audioTrack?.takeIf { it.state == AudioTrack.STATE_INITIALIZED && isPlayingState.get() }?.play()
            }
        }
    }

    fun start() {
        if (isRunning.get()) return
        isRunning.set(true)

        playbackThread = Thread {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            } catch (_: Exception) {}
            var silenceCounter = 0
            var lastHeadSample = -1L
            var stalledHeadCycles = 0

            while (isRunning.get()) {
                try {
                    if (isPausedByCaller.get()) {
                        Thread.sleep(25)
                        continue
                    }

                    if (!isPlayingState.get()) {
                        val firstChunk = audioQueue.poll(25, TimeUnit.MILLISECONDS)
                        if (firstChunk != null && firstChunk.isNotEmpty()) {
                            isTurnComplete.set(false)
                            isPlayingState.set(true)
                            silenceCounter = 0
                            stalledHeadCycles = 0
                            lastHeadSample = -1L
                            onPlaybackStateChanged(true)

                            synchronized(trackLock) {
                                audioTrack?.let { track ->
                                    if (track.state == AudioTrack.STATE_INITIALIZED &&
                                        track.playState != AudioTrack.PLAYSTATE_PLAYING
                                    ) {
                                        try {
                                            baseHeadPosition = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                                            totalFramesWritten = 0L
                                            frameMetrics.clear()
                                            track.play()
                                        } catch (e: Exception) {
                                            Log.e(TAG, "Error calling play(): ${e.message}")
                                        }
                                    }
                                }
                            }

                            enqueueMetricsAndWrite(firstChunk)
                            emitHeadSyncedMetrics()
                        }
                        continue
                    }

                    // Drain available audio chunks without blocking playback head sync too long
                    val chunk = audioQueue.poll(18, TimeUnit.MILLISECONDS)
                    if (chunk != null && chunk.isNotEmpty()) {
                        silenceCounter = 0
                        enqueueMetricsAndWrite(chunk)
                        emitHeadSyncedMetrics()
                    } else {
                        silenceCounter++
                        val head = emitHeadSyncedMetrics()
                        if (head == lastHeadSample) {
                            stalledHeadCycles++
                        } else {
                            stalledHeadCycles = 0
                            lastHeadSample = head
                        }

                        // Wait until the hardware AudioTrack playback head catches up to the last written audio
                        val hwDrained = head >= (totalFramesWritten - SUBFRAME_FRAMES) || stalledHeadCycles >= 10
                        val shouldFinish = ((isTurnComplete.get() && silenceCounter >= 4) || silenceCounter >= 35) && hwDrained

                        if (shouldFinish && isPlayingState.get()) {
                            isPlayingState.set(false)
                            frameMetrics.clear()
                            onPlaybackAmplitude(0f)
                            onPlaybackFrequency?.invoke(AudioFrequencyData())
                            onPlaybackStateChanged(false)
                        }
                    }
                } catch (e: InterruptedException) {
                    break
                } catch (e: Exception) {
                    Log.e(TAG, "Error in playback worker: ${e.message}")
                }
            }
        }.apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun enqueueAudio(pcmData: ByteArray) {
        if (pcmData.size >= 16) {
            val validLen = pcmData.size and 1.inv()
            val aligned = if (validLen == pcmData.size) pcmData else pcmData.copyOf(validLen)
            audioQueue.offer(aligned)
        }
    }

    /**
     * Instantly flushes audio playback upon interruption.
     */
    fun flush() {
        audioQueue.clear()
        frameMetrics.clear()
        isTurnComplete.set(true)
        synchronized(trackLock) {
            try {
                audioTrack?.let {
                    if (it.state == AudioTrack.STATE_INITIALIZED) {
                        try { it.pause() } catch (_: Exception) {}
                        try { it.flush() } catch (_: Exception) {}
                        try { it.stop() } catch (_: Exception) {}
                    }
                    totalFramesWritten = 0L
                    baseHeadPosition = 0L
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error flushing AudioTrack: ${e.message}")
            }
        }
        if (isPlayingState.getAndSet(false)) {
            onPlaybackStateChanged(false)
            onPlaybackAmplitude(0f)
            onPlaybackFrequency?.invoke(AudioFrequencyData())
        }
    }

    fun isPlaying(): Boolean = isPlayingState.get() || !audioQueue.isEmpty()

    fun release() {
        isRunning.set(false)
        playbackThread?.interrupt()
        playbackThread = null
        audioQueue.clear()
        frameMetrics.clear()

        synchronized(trackLock) {
            try {
                audioTrack?.let {
                    if (it.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        it.stop()
                    }
                    it.release()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error releasing AudioTrack: ${e.message}")
            } finally {
                audioTrack = null
            }
        }
    }

    private fun enqueueMetricsAndWrite(chunk: ByteArray) {
        // Slice into 20ms windows so syllable peaks stay crisp AND emitHeadSyncedMetrics() ticks every ~20ms
        var offset = 0
        while (offset < chunk.size - 1 && isRunning.get() && isPlayingState.get()) {
            val sliceLen = minOf(SUBFRAME_BYTES, chunk.size - offset) and 1.inv()
            if (sliceLen <= 0) break
            val slice = chunk.copyOfRange(offset, offset + sliceLen)
            val freq = AudioUtils.analyzeFrequency(slice, slice.size, SAMPLE_RATE)
            val frames = (sliceLen / 2).toLong()
            totalFramesWritten += frames
            frameMetrics.offerLast(FrameMetric(totalFramesWritten, freq))
            while (frameMetrics.size > 400) {
                frameMetrics.pollFirst()
            }
            writeToTrack(slice)
            emitHeadSyncedMetrics()
            offset += sliceLen
        }
    }

    private fun emitHeadSyncedMetrics(): Long {
        val currentHead = synchronized(trackLock) {
            val track = audioTrack
            if (track != null && track.state == AudioTrack.STATE_INITIALIZED) {
                val rawHead = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                maxOf(0L, rawHead - baseHeadPosition)
            } else {
                totalFramesWritten
            }
        }

        // Advance past frames that have already finished playing out of the speaker
        var activeMetric: FrameMetric? = frameMetrics.peekFirst()
        while (activeMetric != null && activeMetric.endFrame < currentHead) {
            frameMetrics.pollFirst()
            activeMetric = frameMetrics.peekFirst()
        }

        val freq = activeMetric?.freq ?: AudioFrequencyData()
        onPlaybackAmplitude(freq.amplitude)
        onPlaybackFrequency?.invoke(freq)
        return currentHead
    }

    private fun writeToTrack(chunk: ByteArray) {
        synchronized(trackLock) {
            var track = audioTrack
            if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                initAudioTrack()
                track = audioTrack
            }
            track?.let { t ->
                if (t.state == AudioTrack.STATE_INITIALIZED && t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    try {
                        baseHeadPosition = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                        t.play()
                    } catch (_: Exception) {}
                }
                val written = t.write(chunk, 0, chunk.size)
                if (written < 0) {
                    Log.w(TAG, "AudioTrack write failed ($written). Reinitializing AudioTrack...")
                    try { t.release() } catch (_: Exception) {}
                    initAudioTrack()
                    audioTrack?.let { reloaded ->
                        try {
                            if (reloaded.state == AudioTrack.STATE_INITIALIZED) {
                                reloaded.play()
                                reloaded.write(chunk, 0, chunk.size)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Error playing recreated track: ${e.message}")
                        }
                    }
                }
            }
        }
    }
}
