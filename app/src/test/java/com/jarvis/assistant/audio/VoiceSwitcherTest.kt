package com.jarvis.assistant.audio

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSwitcherTest {

    @Test
    fun parsesMultilingualVoiceChangeCommands() {
        val phrases = listOf(
            "change your voice",
            "apni aawaz change karo",
            "voice change karo",
            "ladki ki aawaz lagao",
            "Kore voice lagao",
            "nijer voice change koro",
            "তোমার ভয়েস চেঞ্জ করো"
        )
        for (phrase in phrases) {
            val res = CommandParser.parse(phrase)
            assertTrue("Expected ChangeVoice for '$phrase' but got ${res.command}", res.command is JarvisCommand.ChangeVoice)
        }
    }

    @Test
    fun resolvesSpecificGenderAndNamedVoicesCorrectly() {
        val female = VoiceSwitcherManager.resolveRequestedVoice("ladki ki aawaz", "Puck")
        assertTrue(female is VoiceSwitcherManager.TargetResolution.GeminiVoice)
        assertEquals("female", (female as VoiceSwitcherManager.TargetResolution.GeminiVoice).option.gender)

        val male = VoiceSwitcherManager.resolveRequestedVoice("male voice", "Aoede")
        assertTrue(male is VoiceSwitcherManager.TargetResolution.GeminiVoice)
        assertEquals("male", (male as VoiceSwitcherManager.TargetResolution.GeminiVoice).option.gender)

        val kore = VoiceSwitcherManager.resolveRequestedVoice("switch to Kore", "Puck")
        assertTrue(kore is VoiceSwitcherManager.TargetResolution.GeminiVoice)
        assertEquals("Kore", (kore as VoiceSwitcherManager.TargetResolution.GeminiVoice).option.name)

        val next = VoiceSwitcherManager.nextGeminiVoice("Aoede")
        assertEquals("Kore", next.name)
    }
}
