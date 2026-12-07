package com.jarvis.assistant.connectors

import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.util.PromptGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorsSystemTest {

    @Test
    fun exactlyTenOfficialConnectorsExist() {
        val expected = listOf(
            "WhatsApp", "Instagram", "Telegram", "YouTube", "GitHub",
            "Termux", "Spotify", "Gmail", "Facebook", "Pinterest"
        )
        val actual = ServiceConnectorId.values().map { it.displayName }
        assertEquals(10, actual.size)
        assertEquals(expected, actual)
    }

    @Test
    fun allConnectorsBelongToValidFilterCategories() {
        val ids = ServiceConnectorId.values().toList()
        assertEquals(3, ids.count { it.category == ConnectorCategory.MESSAGING })
        assertEquals(3, ids.count { it.category == ConnectorCategory.SOCIAL })
        assertEquals(2, ids.count { it.category == ConnectorCategory.MEDIA })
        assertEquals(2, ids.count { it.category == ConnectorCategory.DEVELOPER })
    }

    @Test
    fun strictModeIsolationPreventsPersonalityLeakage() {
        val gfPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_GIRLFRIEND,
            userName = "Raihan",
            memoryContext = "",
            language = "Hindi"
        )
        val angryPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_ANGRY_GF,
            userName = "Raihan",
            memoryContext = "",
            language = "Hindi"
        )
        val creatorPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_CONTENT_CREATOR,
            userName = "Raihan",
            memoryContext = "",
            language = "Hindi"
        )

        assertTrue(gfPrompt.contains("Pari", ignoreCase = true))
        assertFalse(gfPrompt.contains("Angry Kabir", ignoreCase = true))

        assertTrue(angryPrompt.contains("Kabir", ignoreCase = true))
        assertFalse(angryPrompt.contains("Pari", ignoreCase = true))

        assertTrue(creatorPrompt.contains("CONTENT CREATOR", ignoreCase = true))
        assertFalse(creatorPrompt.contains("Angry Kabir", ignoreCase = true))
        assertFalse(creatorPrompt.contains("Pari", ignoreCase = true))
    }
}
