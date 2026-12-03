package com.jarvis.assistant.automation.notifications

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartNotificationReaderTest {

    @Test
    fun emptyHistoryReturnsExactRequiredPhraseAddressingBoss() {
        val summary = SmartNotificationReaderManager.formatSummary(emptyList(), "hi")
        assertEquals(SmartNotificationReaderManager.NO_NOTIFICATIONS_PHRASE, summary)
    }

    @Test
    fun singleAndMultipleSummariesIdentifyAppsAskConfirmationAndAddressBoss() {
        val now = System.currentTimeMillis()
        val one = listOf(
            SmartNotificationItem("1", "com.whatsapp", "WhatsApp", "Rahul", "Hello Boss", now)
        )
        val oneSummary = SmartNotificationReaderManager.formatSummary(one, "hi")
        assertTrue(oneSummary.contains("Boss"))
        assertTrue(oneSummary.contains("WhatsApp"))
        assertTrue(oneSummary.contains("padhkar sunaun"))

        val many = listOf(
            SmartNotificationItem("1", "com.whatsapp", "WhatsApp", "Rahul", "Hi", now),
            SmartNotificationItem("2", "com.instagram.android", "Instagram", "riya", "Nice reel", now),
            SmartNotificationItem("3", "com.google.android.gm", "Gmail", "Team", "Update", now)
        )
        val manySummary = SmartNotificationReaderManager.formatSummary(many, "hi")
        assertTrue(manySummary.contains("Boss"))
        assertTrue(manySummary.contains("WhatsApp"))
        assertTrue(manySummary.contains("Instagram"))
        assertTrue(manySummary.contains("Gmail"))
        assertTrue(manySummary.contains("kaunsa"))
    }

    @Test
    fun voiceQueriesRecognizedInHindiHinglishEnglishAndBengali() {
        val queries = listOf(
            "Jarvis, kya notification aaya hai?",
            "Mere phone mein kya message aaya?",
            "What notifications did I receive?",
            "Amar ki notification esheche?"
        )
        for (q in queries) {
            val res = CommandParser.parse(q)
            assertTrue("Expected SmartNotificationAction for '$q'", res.command is JarvisCommand.SmartNotificationAction)
            assertEquals("summary", (res.command as JarvisCommand.SmartNotificationAction).action)
        }
    }
}
