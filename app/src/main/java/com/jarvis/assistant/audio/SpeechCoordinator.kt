package com.jarvis.assistant.audio

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates all speech output engines (Gemini Live AudioPlayer PCM, ElevenLabs MediaPlayer,
 * and Android TextToSpeech fallback) so only ONE voice speaks at a time and duplicate turns
 * within a short cooldown window are suppressed cleanly.
 */
object SpeechCoordinator {

    enum class Engine {
        GEMINI_PCM,
        GEMINI_PROACTIVE,
        ELEVENLABS,
        ANDROID_TTS
    }

    private val stopHandlers = ConcurrentHashMap<Engine, () -> Unit>()
    private val dedupLock = Any()
    private var lastNormalizedText: String = ""
    private var lastSpokenAtMs: Long = 0L

    fun registerStopHandler(engine: Engine, handler: () -> Unit) {
        stopHandlers[engine] = handler
    }

    fun unregisterStopHandler(engine: Engine) {
        stopHandlers.remove(engine)
    }

    /**
     * Stops every OTHER speech engine before [startingEngine] begins playing audio.
     */
    fun notifyStarting(startingEngine: Engine) {
        for ((engine, handler) in stopHandlers) {
            if (engine != startingEngine) {
                runCatching { handler.invoke() }
            }
        }
    }

    /**
     * Immediately stops all active speech engines across the app.
     */
    fun stopAll() {
        for ((_, handler) in stopHandlers) {
            runCatching { handler.invoke() }
        }
        com.jarvis.assistant.character.CharacterStateEngine.onSpeechAudioStopped()
    }

    fun normalizeForDedup(text: String): String {
        return text
            .trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Returns true if [text] should be spoken now, and records it so identical repetitions
     * inside [windowMs] (for example, duplicate turnComplete + generationComplete events)
     * are dropped cleanly.
     */
    fun shouldSpeak(
        text: String,
        windowMs: Long = 4500L,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val norm = normalizeForDedup(text)
        if (norm.isBlank()) return false
        synchronized(dedupLock) {
            if (norm == lastNormalizedText && (nowMs - lastSpokenAtMs) in 0 until windowMs) {
                return false
            }
            lastNormalizedText = norm
            lastSpokenAtMs = nowMs
            return true
        }
    }

    fun resetDedup() {
        synchronized(dedupLock) {
            lastNormalizedText = ""
            lastSpokenAtMs = 0L
        }
    }
}
