package com.jarvis.assistant.character

import com.jarvis.assistant.audio.AudioFrequencyData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CharacterAlignmentAndBackgroundTest {

    private fun resolveCharactersRoot(): File {
        val candidates = listOf(
            File("app/src/main/assets/characters"),
            File("src/main/assets/characters")
        )
        return candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: error("assets/characters directory not found")
    }

    private fun parseBundledTemplate(id: String): CharacterTemplate {
        val dir = File(resolveCharactersRoot(), id)
        assertTrue("Missing character dir $id", dir.isDirectory)
        val entries = dir.list()?.toList().orEmpty()
        val manifest = File(dir, "character.json").readText()
        val tpl = CharacterRepository.parseFolderTemplate(
            folderName = id,
            basePath = "characters/$id",
            sourceType = CharacterSourceType.ASSET,
            entries = entries,
            manifestJson = manifest
        )
        assertNotNull("Failed to parse $id", tpl)
        return tpl!!
    }

    @Test
    fun allFifteenCharactersHaveValidDistinctRigsBlinkingAndLipSync() {
        val ids = listOf(
            "myra_default",
            "character_01",
            "character_02",
            "character_03",
            "character_04",
            "character_05",
            "character_06",
            "character_07",
            "character_08",
            "character_09",
            "character_10",
            "character_11",
            "character_12",
            "character_13",
            "character_14"
        )
        val rigs = ids.map { id ->
            val tpl = parseBundledTemplate(id)
            assertTrue("Validation warnings on $id: ${tpl.validationWarnings}", tpl.validationWarnings.isEmpty())
            assertTrue("$id must enable blinking", tpl.capabilities.supportsBlinking)
            assertTrue("$id must enable lipSync", tpl.capabilities.supportsLipSync)
            assertTrue("$id rig must enable hasBlinking", tpl.effectiveRig.hasBlinking)
            assertTrue("$id rig must enable hasMouthOverlay", tpl.effectiveRig.hasMouthOverlay)

            val rig = AvatarPositionController.sanitizeRig(tpl.effectiveRig)
            assertTrue("$id mouthY (${rig.mouthY}) must be below eyeLeftY (${rig.eyeLeftY})", rig.mouthY > rig.eyeLeftY)
            assertTrue("$id mouthY (${rig.mouthY}) must be below eyeRightY (${rig.eyeRightY})", rig.mouthY > rig.eyeRightY)
            assertTrue("$id mouthY (${rig.mouthY}) must stay above neckY (${rig.neckY})", rig.mouthY < rig.neckY)
            assertTrue("$id left eye (${rig.eyeLeftX}) must be left of mouthX (${rig.mouthX})", rig.eyeLeftX < rig.mouthX)
            assertTrue("$id right eye (${rig.eyeRightX}) must be right of mouthX (${rig.mouthX})", rig.eyeRightX > rig.mouthX)
            id to rig
        }.toMap()

        // Non-default characters must preserve their own independent facial geometry rather than cloning myra_default
        val defaultMouthY = rigs.getValue("myra_default").mouthY
        val distinctMouthPositions = rigs.values.map { it.mouthY }.distinct().size
        assertTrue("Templates must maintain per-character mouth positions", distinctMouthPositions >= 10)
        assertTrue("character_01 mouthY differs from myra_default", kotlin.math.abs(rigs.getValue("character_01").mouthY - defaultMouthY) > 0.01f)
        assertTrue("character_10 mouthY differs from myra_default", kotlin.math.abs(rigs.getValue("character_10").mouthY - defaultMouthY) > 0.10f)
    }

    @Test
    fun sheruAndNewCutoutsUseTransparentPngs() {
        val sheruDir = File(resolveCharactersRoot(), "character_07")
        val pngFile = File(sheruDir, "preview.png")
        val oldJpg = File(sheruDir, "preview.jpg")
        assertTrue("character_07/preview.png cutout must exist", pngFile.exists() && pngFile.length() > 10_000L)
        assertFalse("Old palace background character_07/preview.jpg must be removed", oldJpg.exists())

        for (id in listOf("character_07", "character_08", "character_09", "character_10", "character_11")) {
            val f = File(resolveCharactersRoot(), "$id/preview.png")
            assertTrue("$id/preview.png cutout must exist", f.exists() && f.length() > 10_000L)
            val tpl = parseBundledTemplate(id)
            assertEquals("preview.png", tpl.files.previewFile)
            assertEquals("preview.png", tpl.files.spriteFile)
        }

        for (vidId in listOf("character_06", "character_12", "character_13", "character_14")) {
            val vidFile = File(resolveCharactersRoot(), "$vidId/idle.mp4")
            assertTrue("$vidId/idle.mp4 must exist", vidFile.exists() && vidFile.length() > 100_000L)
            val tpl = parseBundledTemplate(vidId)
            assertEquals(CharacterRenderFormat.ANIMATED_VIDEO, tpl.renderFormat)
            assertEquals("idle.mp4", tpl.files.idleFile)
            assertTrue("$vidId video character must enable lipSync", tpl.capabilities.supportsLipSync)
        }
    }

    @Test
    fun speechStartVisemeAndStopReturnMouthToRestingState() {
        val sheru = parseBundledTemplate("character_07")
        CharacterStateEngine.applyActiveTemplate(sheru)
        CharacterStateEngine.onSpeechAudioStarted("Namaste Raihan Sir")
        assertEquals(CharacterEngineState.SPEAKING, CharacterStateEngine.engineState.value)

        CharacterStateEngine.onPcmAudioFrame(AudioFrequencyData(amplitude = 0.72f, pitchHz = 210f, bass = 0.55f, mid = 0.70f, high = 0.25f))
        assertTrue(CharacterStateEngine.visemeFrame.value.intensity > 0.1f)

        CharacterStateEngine.onExternalVisemeFrame(VisemeFrame(viseme = MouthViseme.AA, intensity = 0.85f))
        assertEquals(MouthViseme.AA, CharacterStateEngine.visemeFrame.value.viseme)

        CharacterStateEngine.onSpeechAudioStopped()
        assertEquals(CharacterEngineState.IDLE, CharacterStateEngine.engineState.value)
        assertEquals(MouthViseme.SIL, CharacterStateEngine.visemeFrame.value.viseme)
        assertEquals(0f, CharacterStateEngine.visemeFrame.value.intensity, 0.001f)
    }
}
