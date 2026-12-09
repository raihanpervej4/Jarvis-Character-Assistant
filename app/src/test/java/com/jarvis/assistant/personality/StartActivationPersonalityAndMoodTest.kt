package com.jarvis.assistant.personality

import com.jarvis.assistant.data.model.GeminiConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartActivationPersonalityAndMoodTest {

    @Test
    fun personalityRemainsInactiveUntilStartAndGreetsOnlyOncePerActivation() {
        val store = InMemoryPersonalityStore()
        var now = 1_750_000_000_000L
        val pm = PersonalityManager(store, timeProvider = { now }, hourProvider = { 10 })

        assertFalse("Personality must remain inactive when app opens before START", pm.isSessionActivated.value)

        // Pressing START initializes personality, mood, and generates ONE greeting
        val g1 = pm.activateOnSessionStart(
            personality = GeminiConstants.PERSONALITY_ASSISTANT,
            moodPref = "Playful",
            userName = "Raihan Sir",
            languagePref = "Hindi",
            sessionToken = "tok_1"
        )
        assertTrue(pm.isSessionActivated.value)
        assertEquals(GeminiConstants.PERSONALITY_ASSISTANT, pm.activeSessionPersonality.value)
        assertEquals(AssistantMood.PLAYFUL, pm.activeResponseMood.value)
        assertNotNull("START button must generate personalized greeting", g1)
        assertTrue(g1!!.isNotBlank())

        // Mic listen / unmute cycle sharing the same session token must NOT re-greet
        val repeatedSameSession = pm.activateOnSessionStart(
            personality = GeminiConstants.PERSONALITY_ASSISTANT,
            moodPref = "Playful",
            userName = "Raihan Sir",
            languagePref = "Hindi",
            sessionToken = "tok_1"
        )
        assertNull("Microphone listen transitions must never generate another greeting", repeatedSameSession)

        // Deactivate cleanly on STOP, then a brand new START activation generates a fresh greeting
        pm.deactivateSession()
        assertFalse(pm.isSessionActivated.value)

        now += 5_000L
        val g2 = pm.activateOnSessionStart(
            personality = GeminiConstants.PERSONALITY_GIRLFRIEND,
            moodPref = "Caring",
            userName = "Raihan Sir",
            languagePref = "Hindi",
            sessionToken = "tok_2"
        )
        assertNotNull(g2)
        assertNotEquals(g1, g2)
        assertEquals(GeminiConstants.PERSONALITY_GIRLFRIEND, pm.activeSessionPersonality.value)
        assertEquals(AssistantMood.CARING, pm.activeResponseMood.value)
    }

    @Test
    fun allSixMoodsDirectlyShapeAiSystemPromptAndContextAdaptation() {
        val store = InMemoryPersonalityStore()
        val pm = PersonalityManager(store)
        pm.activateOnSessionStart(
            personality = GeminiConstants.PERSONALITY_ASSISTANT,
            moodPref = "Auto",
            userName = "Raihan Sir",
            languagePref = "Hindi",
            sessionToken = "mood_test"
        )

        val moods = listOf(
            AssistantMood.FRIENDLY,
            AssistantMood.FUNNY,
            AssistantMood.SARCASTIC,
            AssistantMood.SERIOUS,
            AssistantMood.CARING,
            AssistantMood.PLAYFUL
        )

        val blocks = moods.map { mood ->
            pm.setPreferredMood(mood.key)
            assertEquals(mood, pm.activeResponseMood.value)
            val prompt = pm.buildAlwaysActivePromptBlock(
                activeLanguagePref = "Hindi",
                configuredUserName = "Raihan Sir",
                activeModePersona = GeminiConstants.PERSONALITY_ASSISTANT
            )
            assertTrue("Prompt must mention ${mood.label}", prompt.contains(mood.label, ignoreCase = true))
            assertTrue("Prompt must maintain active personality lock", prompt.contains(GeminiConstants.PERSONALITY_ASSISTANT))
            prompt
        }

        // Every mood must emit distinct behavioral instructions (not just a UI label)
        assertEquals(6, blocks.distinct().size)

        // Switching back to Auto adapts mood dynamically from user context
        pm.setPreferredMood("Auto")
        pm.onUserUtterance("Yaar aaj bahut udaas lag raha hai, mood off hai")
        assertEquals(AssistantMood.CARING, pm.activeResponseMood.value)

        pm.onUserUtterance("Boss focus karo, important error fix karna hai")
        assertEquals(AssistantMood.SERIOUS, pm.activeResponseMood.value)

        pm.onUserUtterance("Be sarcastic today!")
        assertEquals(AssistantMood.SARCASTIC, pm.activeResponseMood.value)
    }
}
