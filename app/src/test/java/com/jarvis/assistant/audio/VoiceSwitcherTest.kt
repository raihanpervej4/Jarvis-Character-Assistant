package com.jarvis.assistant.audio

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.util.PromptGenerator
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

    @Test
    fun parsesAngryAndGirlfriendPersonalityModeCommands() {
        val angry = CommandParser.parse("angry mode lagao")
        assertTrue(angry.command is JarvisCommand.ChangePersonality)
        assertEquals(GeminiConstants.PERSONALITY_ANGRY_GF, (angry.command as JarvisCommand.ChangePersonality).personality)

        val gf = CommandParser.parse("girlfriend mode on karo")
        assertTrue(gf.command is JarvisCommand.ChangePersonality)
        assertEquals(GeminiConstants.PERSONALITY_GIRLFRIEND, (gf.command as JarvisCommand.ChangePersonality).personality)

        val normal = CommandParser.parse("jarvis mode lagao")
        assertTrue(normal.command is JarvisCommand.ChangePersonality)
        assertEquals(GeminiConstants.PERSONALITY_ASSISTANT, (normal.command as JarvisCommand.ChangePersonality).personality)
    }

    @Test
    fun doesNotHijackSingingRequestsAsVoiceChangeOrYouTube() {
        val phrases = listOf(
            "apni aawaz me ekta romantic gaan gao",
            "tomar golay ekta gaan koro",
            "sing a sad song for me",
            "gana gaa ke sunao"
        )
        for (phrase in phrases) {
            val res = CommandParser.parse(phrase)
            assertTrue("Should pass to conversational singing LLM instead of $res", res.command == null)
        }
    }

    @Test
    fun resolvesAndShapesEmotionalFemaleCryingVoice() {
        val resolved = VoiceSwitcherManager.resolveRequestedVoice("emotional female crying voice", "Puck")
        assertTrue(resolved is VoiceSwitcherManager.TargetResolution.ElevenLabsPreset)
        assertEquals(
            ElevenLabsVoiceEngine.EMOTIONAL_CRYING_VOICE_ID,
            (resolved as VoiceSwitcherManager.TargetResolution.ElevenLabsPreset).item.voiceId
        )

        val prosody = ElevenLabsVoiceEngine.prosodyForContext(GeminiConstants.PERSONALITY_GIRLFRIEND, isEmotionalCrying = true)
        assertTrue("Expected low stability for expressive vocal tremor", prosody.stability <= 0.20)
        assertTrue("Expected high style boost", prosody.style >= 0.85)
        assertTrue("Expected softer slower delivery speed", prosody.speed < 1.0)

        val shaped = ElevenLabsVoiceEngine.shapeEmotionalCryingText("Tum kahan the, main intezaar kar rahi thi. Ab aa gaye ho.")
        assertTrue(shaped.contains("..."))

        val prompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_GIRLFRIEND,
            userName = "Raihan",
            isEmotionalCryingVoice = true
        )
        assertTrue(prompt.contains("EMOTIONAL FEMALE"))
        assertTrue(prompt.contains("crying", ignoreCase = true))
    }
}
