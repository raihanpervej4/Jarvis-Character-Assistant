package com.jarvis.assistant.automation.instagram

import com.jarvis.assistant.audio.BatteryVoiceMonitor
import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import com.jarvis.assistant.automation.social.OwnerSocialLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InstagramVoiceAutomationTest {

    @Test
    fun parsesAllTenRequestedInstagramVoiceCommands() {
        val cases = listOf(
            "Jarvis, Instagram kholo." to "open_instagram",
            "Jarvis, amar Instagram message check koro." to "check_messages",
            "Jarvis, sob message er reply dao." to "reply_all_messages",
            "Jarvis, Instagram e photo upload koro." to "upload_photo",
            "Jarvis, ei video ta Instagram e post koro." to "post_video",
            "Jarvis, ekta caption likhe dao." to "write_caption",
            "Jarvis, amar latest post er comment check koro." to "check_latest_comments",
            "Jarvis, comment gulor reply dao." to "reply_all_comments",
            "Jarvis, Instagram e amar follower count bolo." to "get_follower_count",
            "Jarvis, Instagram automation bondho koro." to "disable_automation"
        )

        for ((phrase, expectedAction) in cases) {
            val res = CommandParser.parse(phrase)
            val cmd = res.command
            assertTrue("Expected InstagramAction for '$phrase' but got $cmd", cmd is JarvisCommand.InstagramAction)
            assertEquals("Mismatch for '$phrase'", expectedAction, (cmd as JarvisCommand.InstagramAction).action)
        }
    }

    @Test
    fun ownerInstagramProfileCommandDoesNotCollideWithOpenInstagram() {
        val ownerCmd = CommandParser.parse("Open my Instagram profile").command
        assertTrue(ownerCmd is JarvisCommand.OpenOwnerSocial)
        assertEquals(
            OwnerSocialLinks.SocialPlatform.INSTAGRAM,
            (ownerCmd as JarvisCommand.OpenOwnerSocial).platform
        )

        val appCmd = CommandParser.parse("Jarvis, Instagram kholo").command
        assertTrue(appCmd is JarvisCommand.InstagramAction)
        assertEquals("open_instagram", (appCmd as JarvisCommand.InstagramAction).action)
    }

    @Test
    fun batteryVoiceNotificationPhrasesMatchExactSpecification() {
        assertEquals("Boss, charging laga diya!", BatteryVoiceMonitor.PHRASE_CHARGER_CONNECTED)
        assertEquals("Boss, charger nikal diya!", BatteryVoiceMonitor.PHRASE_CHARGER_DISCONNECTED)
        assertEquals("Boss, charge ma do!", BatteryVoiceMonitor.PHRASE_BATTERY_10)
        assertEquals("Boss, full charge ho gaya!", BatteryVoiceMonitor.PHRASE_BATTERY_100)
    }
}
