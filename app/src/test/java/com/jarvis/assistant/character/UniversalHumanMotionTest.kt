package com.jarvis.assistant.character

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max

class UniversalHumanMotionTest {

    private fun resolveAssetsCharactersRoot(): File {
        val candidates = listOf(
            File("app/src/main/assets/characters"),
            File("src/main/assets/characters")
        )
        return candidates.first { it.exists() && it.isDirectory }
    }

    @Test
    fun allEightBundledCharacterTemplatesAreLoadedWithTailoredHumanProfiles() {
        val root = resolveAssetsCharactersRoot()
        val expectedIds = listOf(
            "myra_default",
            "character_01",
            "character_02",
            "character_03",
            "character_04",
            "character_05",
            "character_06",
            "character_07"
        )

        val profilesById = mutableMapOf<String, UniversalHumanMotionController.HumanMotionProfile>()
        for (id in expectedIds) {
            val dir = File(root, id)
            assertTrue("Missing character template folder: $id", dir.isDirectory)
            val entries = dir.list()?.toList().orEmpty()
            val manifest = File(dir, "character.json")
            assertTrue("Missing character.json in $id", manifest.exists())

            val tpl = CharacterRepository.parseFolderTemplate(
                folderName = id,
                basePath = "characters/$id",
                sourceType = CharacterSourceType.ASSET,
                entries = entries,
                manifestJson = manifest.readText()
            )
            assertNotNull("Failed parsing character template $id", tpl)
            assertTrue("Validation warnings on $id: ${tpl!!.validationWarnings}", tpl.validationWarnings.isEmpty())
            assertTrue("Every template must enable idle animation: $id", tpl.capabilities.supportsIdleAnimation)

            val profile = UniversalHumanMotionController.profileForTemplate(tpl, tpl.effectiveRig)
            profilesById[id] = profile

            // Simulate 12 seconds of continuous idle frames per character template
            val out = UniversalHumanMotionController.MotionSample()
            var maxTilt = 0f
            var maxWeightShift = 0f
            var maxChestLift = 0f
            var maxShoulderLift = 0f
            var prevChestLift = 0f
            var maxFrameStepDelta = 0f

            for (step in 0..720) {
                val t = step * (1f / 60f)
                UniversalHumanMotionController.sampleKinematics(
                    timeSec = t,
                    mode = UniversalHumanMotionController.MotionMode.IDLE,
                    profile = profile,
                    stateIntensity = tpl.customization.idleIntensity,
                    speechSmoothAmp = 0f,
                    speechSmoothBass = 0f,
                    out = out
                )
                maxTilt = max(maxTilt, abs(out.targetHeadTiltDeg))
                maxWeightShift = max(maxWeightShift, abs(out.weightShiftNorm))
                maxChestLift = max(maxChestLift, abs(out.chestLiftNorm))
                maxShoulderLift = max(maxShoulderLift, abs(out.shoulderLiftNorm))
                if (step > 0) {
                    maxFrameStepDelta = max(maxFrameStepDelta, abs(out.chestLiftNorm - prevChestLift))
                }
                prevChestLift = out.chestLiftNorm
            }

            // Strictly verify subtle human breathing & zero excessive wobble/shaking/water distortion
            assertTrue("$id must breathe subtly in idle", maxChestLift > 0.0005f)
            assertTrue("$id must have subtle shoulder lift in idle", maxShoulderLift > 0.0004f)
            assertTrue("$id head tilt ($maxTilt deg) must remain calm and natural", maxTilt <= 1.1f)
            assertTrue("$id posture shift ($maxWeightShift) must remain grounded", maxWeightShift <= 0.0025f)
            assertTrue("$id frame-to-frame delta ($maxFrameStepDelta) must be silky smooth", maxFrameStepDelta < 0.00015f)
            assertTrue("$id hair flow amplitude must avoid jelly waves", profile.hairTipSwayMaxNorm <= 0.0025f)
            assertTrue("$id cloth drape amplitude must avoid watery ripples", profile.clothHemSwayMaxNorm <= 0.0028f)
        }

        // Verify structural differentiation instead of identical hardcoded animation values:
        // myra_default (neckY=0.165) = FULL_BODY, character_03 Zenitsu (neckY=0.280) = MEDIUM_PORTRAIT
        assertEquals(
            UniversalHumanMotionController.FramingArchetype.FULL_BODY,
            profilesById["myra_default"]!!.archetype
        )
        assertEquals(
            UniversalHumanMotionController.FramingArchetype.MEDIUM_PORTRAIT,
            profilesById["character_03"]!!.archetype
        )
        assertTrue(
            "Medium portrait must use smaller weight shift than full-body sprite",
            profilesById["character_03"]!!.weightShiftMaxNorm < profilesById["myra_default"]!!.weightShiftMaxNorm
        )
    }

    @Test
    fun humanRespiratoryCurveInhalesHoldsExhalesAndRestsNaturally() {
        val period = 4.4f
        val start = UniversalHumanMotionController.humanBreath01(0.0f, period)
        val crest = UniversalHumanMotionController.humanBreath01(period * 0.42f, period)
        val exhaleMid = UniversalHumanMotionController.humanBreath01(period * 0.68f, period)
        val pauseEnd = UniversalHumanMotionController.humanBreath01(period * 0.95f, period)

        assertEquals(0f, start, 0.01f)
        assertEquals(1f, crest, 0.01f)
        assertTrue("Exhale mid ($exhaleMid) should be relaxing smoothly down", exhaleMid in 0.25f..0.75f)
        assertEquals("Rest pause at bottom of exhale", 0f, pauseEnd, 0.01f)
    }

    @Test
    fun staticCloseupPortraitAdaptsProportionallyWithoutStretchingOrClothWarping() {
        val staticCloseupRig = CharacterRigConfig(
            spineX = 0.50f,
            neckY = 0.48f,
            eyeLeftX = 0.43f,
            eyeLeftY = 0.30f,
            eyeRightX = 0.57f,
            eyeRightY = 0.30f,
            mouthX = 0.50f,
            mouthY = 0.39f,
            hasHairPhysics = true,
            hasClothPhysics = true
        )
        val staticTpl = CharacterRepository.parseFolderTemplate(
            folderName = "static_portrait_user",
            basePath = "local/static_portrait_user",
            sourceType = CharacterSourceType.LOCAL_IMPORT,
            entries = listOf("preview.png"),
            manifestJson = null
        )!!
        val profile = UniversalHumanMotionController.profileForTemplate(staticTpl, staticCloseupRig)
        assertEquals(UniversalHumanMotionController.FramingArchetype.CLOSEUP_BUST, profile.archetype)
        assertFalse("Close-up bust should disable lower coat hem deformation", profile.supportsClothDrape)
        assertEquals(0f, profile.armRelaxPendulumNorm, 0.0001f)
        assertTrue(profile.breathChestRiseNorm > 0f)
    }
}
