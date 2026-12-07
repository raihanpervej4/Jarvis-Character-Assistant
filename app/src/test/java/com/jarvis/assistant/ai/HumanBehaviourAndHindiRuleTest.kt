package com.jarvis.assistant.ai

import com.jarvis.assistant.companion.CompanionConfig
import com.jarvis.assistant.companion.CompanionSettings
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.util.PromptGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanBehaviourAndHindiRuleTest {

    @Test
    fun proactiveCompanionAndBatteryAlertsAreDisabledByDefault() {
        val cfg = CompanionConfig()
        assertFalse(cfg.autoSpeakingEnabled)
        assertFalse(cfg.welcomeEnabled)
        assertFalse(cfg.morningGreetingEnabled)
        assertFalse(cfg.dailyCheckInEnabled)
        assertFalse(cfg.batteryAlertEnabled)
        assertFalse(cfg.remindersEnabled)
        assertFalse(cfg.goodNightEnabled)
        assertEquals(CompanionSettings.LANG_HINDI, cfg.companionLanguage)
    }

    @Test
    fun permanentHindiLanguageMandateAppliesAcrossModesAndDefaults() {
        assertEquals("Hindi", GeminiConstants.DEFAULT_LANGUAGE)

        val autoFallbackPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_ASSISTANT,
            userName = "Raihan",
            language = "Auto"
        )
        assertTrue(autoFallbackPrompt.contains("STRICT SPOKEN LANGUAGE MANDATE - Hindi ONLY"))
        assertTrue(autoFallbackPrompt.contains("ALWAYS reply cleanly in natural, fluent Hindi"))

        for (mode in listOf(
            GeminiConstants.PERSONALITY_ASSISTANT,
            GeminiConstants.PERSONALITY_GIRLFRIEND,
            GeminiConstants.PERSONALITY_ANGRY_GF,
            GeminiConstants.PERSONALITY_CONTENT_CREATOR
        )) {
            val p = PromptGenerator.generateSystemPrompt(personality = mode, userName = "Raihan")
            assertTrue("Missing Hindi mandate in mode=$mode", p.contains("Hindi"))
            assertTrue("Missing Human-Like Behaviour Engine in mode=$mode", p.contains("HUMAN-LIKE BEHAVIOUR ENGINE"))
        }

        val explicitBengali = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_ASSISTANT,
            userName = "Raihan",
            language = "Bengali"
        )
        assertTrue(explicitBengali.contains("STRICT SPOKEN LANGUAGE MANDATE - Bengali ONLY"))
    }

    @Test
    fun humanBehaviourEngineDetectsEmotionsAvoidsRepetitionAndStaysGrounded() {
        HumanBehaviourEngine.resetSessionContext()

        assertEquals(ConversationalEmotion.SAD, HumanBehaviourEngine.analyzeUserUtterance("Aaj bahut udas aur akela lag raha hai"))
        assertEquals(ConversationalEmotion.FRUSTRATED, HumanBehaviourEngine.analyzeUserUtterance("Yeh kyun kaam nahi kar raha, bahut gussa aa raha hai"))
        assertEquals(ConversationalEmotion.EXCITED, HumanBehaviourEngine.analyzeUserUtterance("Maza aa gaya yaar, kamaal ho gaya!"))
        assertEquals(ConversationalEmotion.TEASING, HumanBehaviourEngine.analyzeUserUtterance("Haha tum bahut nautanki karti ho"))
        assertEquals(ConversationalEmotion.CURIOUS, HumanBehaviourEngine.analyzeUserUtterance("Yeh quantum computing kaise kaam karta hai?"))

        HumanBehaviourEngine.recordAssistantReply("Haan Boss, main aapki madad ke liye hamesha tayyar hoon.")
        val directive = HumanBehaviourEngine.buildPromptDirective(ConversationalEmotion.CURIOUS)
        assertTrue(directive.contains("Never claim to have a real human body"))
        assertTrue(directive.contains("AVOID REPETITION"))
        assertTrue(directive.contains("Haan Boss"))

        HumanBehaviourEngine.resetSessionContext()
    }
}
