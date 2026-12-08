package com.jarvis.assistant.personality

import com.jarvis.assistant.ai.ModeManager
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.util.PromptGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MyraPersonalitySystemTest {

    private fun hasDevanagari(text: String): Boolean = text.any { it in '\u0900'..'\u097F' }

    @Test
    fun startupGreetingsRotateAcrossFirstSecondThirdActivationsAndSurviveRestart() {
        val store = InMemoryPersonalityStore()
        var currentNow = 1_700_000_000_000L

        // 1st app activation
        val pm1 = PersonalityManager(store, timeProvider = { currentNow }, hourProvider = { 9 })
        val g1 = pm1.greetingManager.nextGreetingIfAllowed(ActivationTrigger.APP_LAUNCH, 9, currentNow, ConversationLanguage.HINGLISH)
        assertNotNull("First launch must produce a greeting", g1)
        assertFalse("Hinglish greeting must not use Devanagari", hasDevanagari(g1!!))

        // Duplicate Activity recreation immediately must be suppressed
        val recreated = pm1.greetingManager.nextGreetingIfAllowed(
            ActivationTrigger.APP_LAUNCH, 9, currentNow + 500L, ConversationLanguage.HINGLISH, isRecreatedLifecycle = true
        )
        assertNull("Recreated Activity must not repeat greeting", recreated)

        // Simulate app restart 2 minutes later (new manager reading persistent store) -> must produce DIFFERENT greeting, NEVER "Bahut din ho gaye"
        currentNow += 120_000L
        val pm2 = PersonalityManager(store, timeProvider = { currentNow }, hourProvider = { 9 })
        val g2 = pm2.greetingManager.nextGreetingIfAllowed(ActivationTrigger.APP_LAUNCH, 9, currentNow, ConversationLanguage.HINGLISH)
        assertNotNull("Second activation after restart must produce a greeting", g2)
        assertNotEquals("Second greeting must differ from first", g1, g2)
        assertFalse("Must not claim long absence on quick restart", g2!!.contains("Bahut din", ignoreCase = true))
        assertFalse(hasDevanagari(g2))

        // Simulate 3rd app restart -> must produce another distinct greeting
        currentNow += 120_000L
        val pm3 = PersonalityManager(store, timeProvider = { currentNow }, hourProvider = { 9 })
        val g3 = pm3.greetingManager.nextGreetingIfAllowed(ActivationTrigger.APP_LAUNCH, 9, currentNow, ConversationLanguage.HINGLISH)
        assertNotNull("Third activation must produce a greeting", g3)
        assertNotEquals("Third greeting must differ from second", g2, g3)
        assertNotEquals("Third greeting must differ from first", g1, g3)
        assertFalse(hasDevanagari(g3!!))

        // Simulate long absence (>= 20 hours later) -> eligible for long-absence greeting
        currentNow += 20L * 60L * 60L * 1000L
        val pmLong = PersonalityManager(store, timeProvider = { currentNow }, hourProvider = { 14 })
        val gLong = pmLong.greetingManager.nextGreetingIfAllowed(ActivationTrigger.APP_LAUNCH, 14, currentNow, ConversationLanguage.HINGLISH)
        assertNotNull(gLong)
        assertTrue("Long absence should welcome after gap cleanly", gLong!!.contains("Bahut din ho gaye") || gLong != g3)
    }

    @Test
    fun wakeWordActivationProducesNonRepeatingHinglishGreetings() {
        val store = InMemoryPersonalityStore()
        var now = 1_700_000_000_000L
        val pm = PersonalityManager(store, timeProvider = { now }, hourProvider = { 18 })

        val wake1 = pm.nextWakeWordGreeting()
        now += 15_000L
        val wake2 = pm.nextWakeWordGreeting()

        assertNotNull(wake1)
        assertNotNull(wake2)
        assertNotEquals("Consecutive wake greetings should vary", wake1, wake2)
        assertFalse(hasDevanagari(wake1!!))
        assertFalse(hasDevanagari(wake2!!))
    }

    @Test
    fun smartSilenceDetectionRespectsInterruptionsQuietRequestsAndIncompleteThoughts() {
        val store = InMemoryPersonalityStore()
        var now = 1_700_000_000_000L
        val pm = PersonalityManager(store, timeProvider = { now }, hourProvider = { 15 })
        pm.onSessionStarted()

        // User leaves an incomplete sentence
        pm.onUserUtterance("Boss main soch raha tha ki...")
        val lastSpeechMs = now

        // After only 3 seconds -> MUST NOT interrupt
        val tooEarly = pm.checkSilenceFollowUp(
            nowMs = now + 3_000L,
            lastUserSpeechMs = lastSpeechMs,
            lastAssistantPlaybackEndMs = lastSpeechMs,
            isSessionOn = true,
            isMicMuted = false,
            isUserCurrentlySpeaking = false,
            isAssistantSpeaking = false,
            isAutonomousTaskRunning = false,
            isPhoneCallActive = false,
            isExternalMediaPlaying = false,
            userRequestedQuiet = false
        )
        assertNull("Never jump in immediately after a short pause", tooEarly)

        // During phone call or media playback -> MUST stay silent
        val blockedByCall = pm.checkSilenceFollowUp(
            nowMs = now + 15_000L,
            lastUserSpeechMs = lastSpeechMs,
            lastAssistantPlaybackEndMs = lastSpeechMs,
            isSessionOn = true,
            isMicMuted = false,
            isUserCurrentlySpeaking = false,
            isAssistantSpeaking = false,
            isAutonomousTaskRunning = false,
            isPhoneCallActive = true,
            isExternalMediaPlaying = false,
            userRequestedQuiet = false
        )
        assertNull("Must respect active phone calls", blockedByCall)

        // After 8 seconds on an incomplete sentence -> gentle natural invitation
        val followUp1 = pm.checkSilenceFollowUp(
            nowMs = now + 8_000L,
            lastUserSpeechMs = lastSpeechMs,
            lastAssistantPlaybackEndMs = lastSpeechMs,
            isSessionOn = true,
            isMicMuted = false,
            isUserCurrentlySpeaking = false,
            isAssistantSpeaking = false,
            isAutonomousTaskRunning = false,
            isPhoneCallActive = false,
            isExternalMediaPlaying = false,
            userRequestedQuiet = false
        )
        assertNotNull("Should follow up naturally after thoughtful silence on incomplete thought", followUp1)
        assertFalse(hasDevanagari(followUp1!!))

        // Immediate cooldown check -> must NOT spam follow-up again right away
        val cooldownBlocked = pm.checkSilenceFollowUp(
            nowMs = now + 12_000L,
            lastUserSpeechMs = lastSpeechMs,
            lastAssistantPlaybackEndMs = lastSpeechMs,
            isSessionOn = true,
            isMicMuted = false,
            isUserCurrentlySpeaking = false,
            isAssistantSpeaking = false,
            isAutonomousTaskRunning = false,
            isPhoneCallActive = false,
            isExternalMediaPlaying = false,
            userRequestedQuiet = false
        )
        assertNull("Must honor contextual cooldown after previous follow-up", cooldownBlocked)

        // User asks MYRA to stay quiet -> proactive follow-ups stop cleanly
        pm.onUserUtterance("Chup raho abhi please")
        val mutedByUser = pm.checkSilenceFollowUp(
            nowMs = now + 40_000L,
            lastUserSpeechMs = now + 13_000L,
            lastAssistantPlaybackEndMs = now + 13_000L,
            isSessionOn = true,
            isMicMuted = false,
            isUserCurrentlySpeaking = false,
            isAssistantSpeaking = false,
            isAutonomousTaskRunning = false,
            isPhoneCallActive = false,
            isExternalMediaPlaying = false,
            userRequestedQuiet = true
        )
        assertNull("Must stop proactive follow-ups when user requests silence", mutedByUser)
    }

    @Test
    fun moodContextAndDialogueVariationAdaptAcrossMoodsAndLanguagesWithoutRepetition() {
        val store = InMemoryPersonalityStore()
        val pm = PersonalityManager(store)

        val happy = pm.onUserUtterance("Aaj bahut maza aa gaya yaar, awesome din tha!")
        assertEquals(MoodState.HAPPY, happy.mood)
        assertEquals(ConversationLanguage.HINGLISH, happy.language)
        assertFalse(hasDevanagari(happy.adaptiveOpeningHint))

        val sad = pm.onUserUtterance("Yaar aaj thoda udaas feel ho raha hai, mood off hai")
        assertEquals(MoodState.SAD, sad.mood)

        val angry = pm.onUserUtterance("Bahut gussa aa raha hai aaj sab bekar hai")
        assertEquals(MoodState.ANGRY, angry.mood)

        val playful = pm.onUserUtterance("Haha lol tum bhi poori nautanki ho")
        assertEquals(MoodState.PLAYFUL, playful.mood)

        val busy = pm.onUserUtterance("Jaldi short mein batao, abhi meeting hai")
        assertEquals(MoodState.BUSY, busy.mood)

        val bengali = pm.onUserUtterance("আমি আজ একটু কাজ নিয়ে ব্যস্ত আছি")
        assertEquals(ConversationLanguage.BENGALI, bengali.language)

        // Verify DialogueVariationManager never repeats recent lines
        val pool = listOf("Line one", "Line two", "Line three")
        val p1 = pm.variationManager.selectNonRepeating(pool)
        val p2 = pm.variationManager.selectNonRepeating(pool)
        val p3 = pm.variationManager.selectNonRepeating(pool)
        assertEquals(setOf(p1, p2, p3).size, 3)

        // Privacy wipe clears history cleanly
        pm.clearAllPersonalityData()
        assertTrue(pm.variationManager.getRecentResponses().isEmpty())
        assertTrue(pm.greetingManager.getGreetingHistory().isEmpty())
    }

    @Test
    fun ultraRoastModeIsSingleUnifiedComedyModeRestrictedToBengaliAndHinglish() {
        assertEquals(GeminiConstants.PERSONALITY_ULTRA_ROAST, ModeManager.canonicalizeMode("Ultra Roast Mode"))
        assertEquals(GeminiConstants.PERSONALITY_ULTRA_ROAST, ModeManager.canonicalizeMode("roast"))
        assertEquals(GeminiConstants.PERSONALITY_ULTRA_ROAST, ModeManager.canonicalizeMode("savage comedy"))

        // Only ONE Ultra Roast Mode in supported personalities (no duplicate Funny/Savage/Joke modes)
        val comedicModes = GeminiConstants.SUPPORTED_PERSONALITIES.filter {
            it.contains("Roast", true) || it.contains("Funny", true) || it.contains("Savage", true) || it.contains("Joke", true)
        }
        assertEquals(listOf(GeminiConstants.PERSONALITY_ULTRA_ROAST), comedicModes)

        val roastPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_ULTRA_ROAST,
            userName = "Raihan Sir",
            language = "Hindi"
        )
        assertTrue(roastPrompt.contains("Ultra Roast Mode", ignoreCase = true))
        assertTrue(roastPrompt.contains("NEVER reply in English", ignoreCase = true))
        assertTrue(roastPrompt.contains("Raihan Sir", ignoreCase = true))
        assertTrue(roastPrompt.contains("NEVER use hate speech", ignoreCase = true))
    }
}
