package com.jarvis.assistant.character

import com.jarvis.assistant.audio.AudioFrequencyData
import com.jarvis.assistant.data.model.ConversationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiveCharacterSystemTest {

    @Test
    fun bundledCharactersContainExpectedTemplatesAndValidJson() {
        val candidates = listOf(
            File("app/src/main/assets/characters"),
            File("src/main/assets/characters")
        )
        val root = candidates.firstOrNull { it.exists() && it.isDirectory }
        assertNotNull("assets/characters directory must exist", root)

        val expectedIds = listOf(
            "myra_default",
            "character_01",
            "character_02",
            "character_03",
            "character_04",
            "character_05",
            "character_06"
        )
        for (id in expectedIds) {
            val dir = File(root, id)
            assertTrue("Missing character folder: $id", dir.isDirectory)
            val entries = dir.list()?.toList().orEmpty()
            val manifestFile = File(dir, "character.json")
            assertTrue("Missing character.json in $id", manifestFile.exists())

            val tpl = CharacterRepository.parseFolderTemplate(
                folderName = id,
                basePath = "characters/$id",
                sourceType = CharacterSourceType.ASSET,
                entries = entries,
                manifestJson = manifestFile.readText()
            )
            assertNotNull("Manifest parse failed for $id", tpl)
            assertTrue("Manifest had warnings for $id: ${tpl!!.validationWarnings}", tpl.validationWarnings.isEmpty())
        }
    }

    @Test
    fun folderWithoutManifestStillAutoDiscoversCompatibly() {
        val tpl = CharacterRepository.parseFolderTemplate(
            folderName = "my_custom_hero",
            basePath = "characters/my_custom_hero",
            sourceType = CharacterSourceType.ASSET,
            entries = listOf("preview.png"),
            manifestJson = null
        )
        assertNotNull(tpl)
        assertEquals("My Custom Hero", tpl!!.defaultName)
        assertEquals(CharacterRenderFormat.MESH_RIGGED_2D, tpl.renderFormat)
        assertTrue(tpl.capabilities.supportsLipSync)
    }

    @Test
    fun emptyOrAssetlessFolderIsRejectedCleanly() {
        val tpl = CharacterRepository.parseFolderTemplate(
            folderName = "broken_folder",
            basePath = "characters/broken_folder",
            sourceType = CharacterSourceType.LOCAL_IMPORT,
            entries = listOf("readme.txt"),
            manifestJson = null
        )
        assertNull(tpl)
    }

    @Test
    fun customizationRoundTripPreservesEditsAcrossRestart() {
        val original = CharacterCustomization(
            customName = "MYRA Cyber Edit",
            scale = 1.25f,
            offsetXNorm = -0.12f,
            offsetYNorm = 0.08f,
            animSpeed = 1.45f,
            lipSyncSensitivity = 1.6f,
            transitionMs = 150,
            preferredExpression = CharacterExpression.EXCITED,
            blinkingEnabled = false,
            auraColorHex = "#8B5CF6",
            auraIntensity = 1.2f,
            particlesEnabled = false
        )
        val json = CharacterRepository.serializeCustomization(original)
        val restored = CharacterRepository.deserializeCustomization(json, "#3B82F6")

        assertEquals("MYRA Cyber Edit", restored.customName)
        assertEquals(1.25f, restored.scale, 0.01f)
        assertEquals(-0.12f, restored.offsetXNorm, 0.01f)
        assertEquals(0.08f, restored.offsetYNorm, 0.01f)
        assertEquals(1.45f, restored.animSpeed, 0.01f)
        assertEquals(1.6f, restored.lipSyncSensitivity, 0.01f)
        assertEquals(150, restored.transitionMs)
        assertEquals(CharacterExpression.EXCITED, restored.preferredExpression)
        assertFalse(restored.blinkingEnabled)
        assertEquals("#8B5CF6", restored.auraColorHex)
        assertFalse(restored.particlesEnabled)
    }

    @Test
    fun visemeTimelineAndPcmClassifierProduceAccurateMouthShapesAndStopAtZero() {
        val timeline = VisemeLipSyncEngine.buildTextVisemeTimeline("Hello boom!", 1200L)
        assertTrue(timeline.isNotEmpty())

        val midSample = VisemeLipSyncEngine.sampleTimelineAt(timeline, 600L)
        assertTrue(midSample.intensity > 0f)

        val pastEndSample = VisemeLipSyncEngine.sampleTimelineAt(timeline, 2500L)
        assertEquals(MouthViseme.SIL, pastEndSample.viseme)
        assertEquals(0f, pastEndSample.intensity, 0.001f)

        val silentPcm = VisemeLipSyncEngine.classifyPcmFrequency(AudioFrequencyData(amplitude = 0.01f))
        assertEquals(MouthViseme.SIL, silentPcm.viseme)

        val wideVowel = VisemeLipSyncEngine.classifyPcmFrequency(
            AudioFrequencyData(amplitude = 0.78f, bass = 0.42f, mid = 0.74f, high = 0.28f)
        )
        assertEquals(MouthViseme.AA, wideVowel.viseme)
        assertTrue(wideVowel.intensity > 0.7f)

        val roundedVowel = VisemeLipSyncEngine.classifyPcmFrequency(
            AudioFrequencyData(amplitude = 0.68f, bass = 0.85f, mid = 0.40f, high = 0.12f)
        )
        assertEquals(MouthViseme.OH, roundedVowel.viseme)
    }

    @Test
    fun characterStateEnginePreventsUnsupportedExpressionsAndResetsOnAudioStop() {
        val limitedTpl = CharacterTemplate(
            id = "character_06",
            folderName = "character_06",
            sourceType = CharacterSourceType.ASSET,
            defaultName = "Furina Motion",
            subtitle = "Motion Loop",
            renderFormat = CharacterRenderFormat.ANIMATED_VIDEO,
            defaultAuraColorHex = "#3B82F6",
            rig = CharacterRigConfig(hasBlinking = false, hasGaze = false, hasMouthOverlay = false),
            capabilities = CharacterCapabilities(
                supportsLipSync = false,
                supportsBlinking = false,
                supportedExpressions = emptySet()
            ),
            files = CharacterAnimationFiles("characters/character_06", previewFile = "idle.mp4")
        )
        CharacterStateEngine.applyActiveTemplate(limitedTpl)
        CharacterStateEngine.inferExpressionFromText("Wow that is amazing and happy!")
        assertEquals(CharacterExpression.NEUTRAL, CharacterStateEngine.expression.value)

        // Ensure lip-sync does not run if character lacks lipSync support
        CharacterStateEngine.onPcmAudioFrame(AudioFrequencyData(amplitude = 0.85f, mid = 0.8f))
        assertEquals(MouthViseme.SIL, CharacterStateEngine.visemeFrame.value.viseme)

        // Switch to full expressive character & test state + audio stop
        val expressiveTpl = limitedTpl.copy(
            id = "myra_default",
            renderFormat = CharacterRenderFormat.MESH_RIGGED_2D,
            capabilities = CharacterCapabilities(
                supportsLipSync = true,
                supportedExpressions = setOf(CharacterExpression.NEUTRAL, CharacterExpression.HAPPY, CharacterExpression.THINKING, CharacterExpression.LISTENING)
            )
        )
        CharacterStateEngine.applyActiveTemplate(expressiveTpl)
        CharacterStateEngine.onConversationStateChanged(ConversationState.THINKING, isSessionOn = true, isMuted = false)
        assertEquals(CharacterEngineState.THINKING, CharacterStateEngine.engineState.value)
        assertEquals(CharacterExpression.THINKING, CharacterStateEngine.expression.value)

        CharacterStateEngine.onSpeechAudioStarted("Happy welcome!")
        assertEquals(CharacterEngineState.SPEAKING, CharacterStateEngine.engineState.value)
        assertEquals(CharacterExpression.HAPPY, CharacterStateEngine.expression.value)

        CharacterStateEngine.onPcmAudioFrame(AudioFrequencyData(amplitude = 0.82f, mid = 0.78f, bass = 0.4f, high = 0.25f))
        assertTrue(CharacterStateEngine.visemeFrame.value.intensity > 0f)

        CharacterStateEngine.onSpeechAudioStopped()
        assertEquals(MouthViseme.SIL, CharacterStateEngine.visemeFrame.value.viseme)
        assertEquals(0f, CharacterStateEngine.visemeFrame.value.intensity, 0.001f)
        assertEquals(CharacterEngineState.IDLE, CharacterStateEngine.engineState.value)
    }
}
