package com.jarvis.assistant.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SpeechCoordinatorTest {

    @Before
    fun resetState() {
        SpeechCoordinator.resetDedup()
        SpeechCoordinator.unregisterStopHandler(SpeechCoordinator.Engine.GEMINI_PCM)
        SpeechCoordinator.unregisterStopHandler(SpeechCoordinator.Engine.ELEVENLABS)
        SpeechCoordinator.unregisterStopHandler(SpeechCoordinator.Engine.ANDROID_TTS)
    }

    @Test
    fun preventsDuplicateSpeechWithinWindowAndAllowsDifferentOrExpiredSpeech() {
        assertTrue(SpeechCoordinator.shouldSpeak("Hello Boss, kaise ho!", windowMs = 4500L, nowMs = 1000L))
        // Duplicate with minor punctuation/case change inside 4500ms must be suppressed
        assertFalse(SpeechCoordinator.shouldSpeak("  hello boss kaise ho  ", windowMs = 4500L, nowMs = 2500L))
        // Different message is allowed immediately
        assertTrue(SpeechCoordinator.shouldSpeak("Charging laga diya Boss!", windowMs = 4500L, nowMs = 2600L))
        // Same message allowed again after cooldown window passes
        assertTrue(SpeechCoordinator.shouldSpeak("Charging laga diya Boss!", windowMs = 4500L, nowMs = 8000L))
    }

    @Test
    fun mutuallyExcludesOtherEnginesWheneverOneVoiceStarts() {
        val stopped = mutableListOf<SpeechCoordinator.Engine>()
        SpeechCoordinator.registerStopHandler(SpeechCoordinator.Engine.GEMINI_PCM) {
            stopped += SpeechCoordinator.Engine.GEMINI_PCM
        }
        SpeechCoordinator.registerStopHandler(SpeechCoordinator.Engine.GEMINI_PROACTIVE) {
            stopped += SpeechCoordinator.Engine.GEMINI_PROACTIVE
        }
        SpeechCoordinator.registerStopHandler(SpeechCoordinator.Engine.ELEVENLABS) {
            stopped += SpeechCoordinator.Engine.ELEVENLABS
        }
        SpeechCoordinator.registerStopHandler(SpeechCoordinator.Engine.ANDROID_TTS) {
            stopped += SpeechCoordinator.Engine.ANDROID_TTS
        }

        SpeechCoordinator.notifyStarting(SpeechCoordinator.Engine.ELEVENLABS)
        assertEquals(
            setOf(
                SpeechCoordinator.Engine.GEMINI_PCM,
                SpeechCoordinator.Engine.GEMINI_PROACTIVE,
                SpeechCoordinator.Engine.ANDROID_TTS
            ),
            stopped.toSet()
        )
        assertFalse(stopped.contains(SpeechCoordinator.Engine.ELEVENLABS))

        stopped.clear()
        SpeechCoordinator.notifyStarting(SpeechCoordinator.Engine.GEMINI_PCM)
        assertEquals(
            setOf(
                SpeechCoordinator.Engine.GEMINI_PROACTIVE,
                SpeechCoordinator.Engine.ELEVENLABS,
                SpeechCoordinator.Engine.ANDROID_TTS
            ),
            stopped.toSet()
        )
        assertFalse(stopped.contains(SpeechCoordinator.Engine.GEMINI_PCM))
    }
}
