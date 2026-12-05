package com.jarvis.assistant.companion

import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.util.PromptGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartCompanionTest {

    @Test
    fun allDialoguesAddressUserAsBossAndSupportThreeLanguages() {
        val langs = listOf("Hindi", "Bengali", "English")
        for (lang in langs) {
            val welcome = CompanionDialogueEngine.pickWelcomeDialogue(lang, emptyList(), 0)
            val morning = CompanionDialogueEngine.pickMorningGreeting(lang, emptyList(), 0)
            val checkIn = CompanionDialogueEngine.pickDailyCheckIn(lang, emptyList(), 0)
            val night = CompanionDialogueEngine.pickGoodNightGreeting(lang, emptyList(), 0)
            val reminder = CompanionDialogueEngine.formatReminderDialogue("Drink water", lang, 0)

            assertTrue("Welcome missing Boss ($lang): ${welcome.text}", welcome.text.contains("Boss", ignoreCase = true) || welcome.text.contains("বস"))
            assertTrue("Morning missing Boss ($lang): ${morning.text}", morning.text.contains("Boss", ignoreCase = true) || morning.text.contains("বস"))
            assertTrue("Check-in missing Boss ($lang): ${checkIn.text}", checkIn.text.contains("Boss", ignoreCase = true) || checkIn.text.contains("বস"))
            assertTrue("Good-night missing Boss ($lang): ${night.text}", night.text.contains("Boss", ignoreCase = true) || night.text.contains("বস"))
            assertTrue("Reminder missing Boss ($lang): ${reminder.text}", reminder.text.contains("Boss", ignoreCase = true) || reminder.text.contains("বস"))
        }
    }

    @Test
    fun avoidsRepeatingRecentDialogueLines() {
        val first = CompanionDialogueEngine.pickDailyCheckIn("English", emptyList(), 0)
        val second = CompanionDialogueEngine.pickDailyCheckIn("English", listOf(first.text), 0)
        assertNotEquals(first.text, second.text)
    }

    @Test
    fun quietHoursWindowHandlesOvernightAndSameDayRangesCorrectly() {
        // Overnight: 23:00 (1380) to 06:30 (390)
        assertTrue(CompanionSettings.isMinuteInQuietWindow(23 * 60 + 30, 23 * 60, 6 * 60 + 30))
        assertTrue(CompanionSettings.isMinuteInQuietWindow(2 * 60, 23 * 60, 6 * 60 + 30))
        assertFalse(CompanionSettings.isMinuteInQuietWindow(10 * 60, 23 * 60, 6 * 60 + 30))

        // Same-day: 13:00 (780) to 15:00 (900)
        assertTrue(CompanionSettings.isMinuteInQuietWindow(14 * 60, 13 * 60, 15 * 60))
        assertFalse(CompanionSettings.isMinuteInQuietWindow(16 * 60, 13 * 60, 15 * 60))
    }

    @Test
    fun autoModeRotatesAcrossHindiEnglishAndBengali() {
        val codes = (0..2).map { CompanionDialogueEngine.resolveLanguageCode(CompanionSettings.LANG_AUTO, it) }.toSet()
        assertEquals(setOf("hi", "en", "bn"), codes)
    }

    @Test
    fun angryAndSweetGirlfriendModesGenerateDistinctAuthenticDialoguesAndPrompts() {
        for (lang in listOf("Hindi", "Bengali", "English")) {
            val angryLine = CompanionDialogueEngine.pickDailyCheckIn(
                languageSetting = lang,
                recentPhrases = emptyList(),
                rotationIndex = 0,
                personality = GeminiConstants.PERSONALITY_ANGRY_GF
            )
            val sweetLine = CompanionDialogueEngine.pickDailyCheckIn(
                languageSetting = lang,
                recentPhrases = emptyList(),
                rotationIndex = 0,
                personality = GeminiConstants.PERSONALITY_GIRLFRIEND
            )
            assertNotEquals(angryLine.text, sweetLine.text)
            assertTrue(angryLine.text.contains("Boss", ignoreCase = true) || angryLine.text.contains("বস"))
            assertTrue(sweetLine.text.contains("Boss", ignoreCase = true) || sweetLine.text.contains("বস"))
        }

        val angryPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_ANGRY_GF,
            userName = "Boss"
        )
        assertTrue(angryPrompt.contains("Angry Male Mode"))
        assertTrue(angryPrompt.contains("Kabir"))
        assertTrue(angryPrompt.contains("karta hoon"))
        assertFalse(angryPrompt.contains("Sir, I have opened"))

        val gfPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_GIRLFRIEND,
            userName = "Boss"
        )
        assertTrue(gfPrompt.contains("Sweet & Deeply Loving Girlfriend Mode"))
        assertTrue(gfPrompt.contains("main nahi soungi", ignoreCase = true))
        assertTrue(gfPrompt.contains("PERMANENT TOTAL MEMORY MANDATE"))
        assertTrue(gfPrompt.contains("save_permanent_memory"))
        assertTrue(gfPrompt.contains("SINGING YOURSELF IN YOUR OWN VOICE"))
        assertFalse(gfPrompt.contains("Sir, I have opened"))
    }
}
