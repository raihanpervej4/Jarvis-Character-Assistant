package com.jarvis.assistant.hologram

import com.jarvis.assistant.ai.ModeManager
import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.util.PromptGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeAndHologramTest {

    @Test
    fun modePromptsAreStrictlyIsolatedWithZeroPersonalityLeakage() {
        val angryPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_ANGRY_GF,
            userName = "Raihan Sir"
        )
        assertTrue(angryPrompt.contains("Angry Male Mode"))
        assertTrue(angryPrompt.contains("STRICT MODE ISOLATION (ANGRY KABIR ONLY)"))
        assertFalse(angryPrompt.contains("In Girlfriend Mode:"))

        val gfPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_GIRLFRIEND,
            userName = "Raihan Sir"
        )
        assertTrue(gfPrompt.contains("Girlfriend Mode"))
        assertTrue(gfPrompt.contains("STRICT MODE ISOLATION (GIRLFRIEND PARI ONLY)"))
        assertFalse(gfPrompt.contains("In Angry Mode:"))

        val creatorPrompt = PromptGenerator.generateSystemPrompt(
            personality = GeminiConstants.PERSONALITY_CONTENT_CREATOR,
            userName = "Raihan Sir"
        )
        assertTrue(creatorPrompt.contains("Content Creator Mode"))
        assertTrue(creatorPrompt.contains("STRICT MODE ISOLATION (CONTENT CREATOR MODE ONLY)"))
        assertFalse(creatorPrompt.contains("Angry Kabir"))
        assertFalse(creatorPrompt.contains("Loving Pari"))

        ModeManager.recordTurnForActiveMode("gf msg", "gf reply", GeminiConstants.PERSONALITY_GIRLFRIEND)
        ModeManager.clearModeContext(GeminiConstants.PERSONALITY_GIRLFRIEND)
        assertTrue(ModeManager.getScopedHistory(GeminiConstants.PERSONALITY_GIRLFRIEND).isEmpty())
    }

    @Test
    fun contentCreatorAndHologramVoiceCommandsParseProperly() {
        val creatorCmd = CommandParser.parse("activate content creator mode")
        assertTrue(creatorCmd.command is JarvisCommand.ChangePersonality)
        assertEquals(
            GeminiConstants.PERSONALITY_CONTENT_CREATOR,
            (creatorCmd.command as JarvisCommand.ChangePersonality).personality
        )

        val holoOpen = CommandParser.parse("JARVIS, I am building a project")
        assertTrue(holoOpen.command is JarvisCommand.HologramAction)
        assertEquals("open", (holoOpen.command as JarvisCommand.HologramAction).action)

        val holoTool = CommandParser.parse("JARVIS, add a new tool to my hand")
        assertTrue(holoTool.command is JarvisCommand.HologramAction)
        assertEquals("install_tool", (holoTool.command as JarvisCommand.HologramAction).action)

        val holoZoom = CommandParser.parse("zoom in")
        assertTrue(holoZoom.command is JarvisCommand.HologramAction)
    }

    @Test
    fun objMeshParserNormalizesValidTriangleObj() {
        val sampleObj = """
            v 0.0 0.0 0.0
            v 2.0 0.0 0.0
            v 0.0 2.0 0.0
            f 1 2 3
        """.trimIndent().byteInputStream()
        val lines = ObjMeshParser.parseToNormalizedLines(sampleObj)
        assertNotNull(lines)
        assertTrue(lines!!.size >= 18) // 3 edges * 2 vertices * 3 floats
    }
}
