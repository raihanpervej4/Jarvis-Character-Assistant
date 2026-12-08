package com.jarvis.assistant.character

import com.jarvis.assistant.audio.AudioFrequencyData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AvatarUniversalSystemTest {

    private fun rgb(r: Int, g: Int, b: Int, a: Int = 255): Int {
        return ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }

    /**
     * Synthesizes a character figure with distinct head, dark eyes, red/dark mouth line,
     * narrow neck pinch, and wider shoulders/torso against a chosen background pixel fill.
     */
    private fun createSyntheticCharacterGrid(
        w: Int,
        h: Int,
        bgColor: Int,
        centerXNorm: Float,
        topNorm: Float,
        headRadiusNormW: Float,
        headHeightNorm: Float,
        transparentBg: Boolean = false
    ): Triple<IntArray, Float, Float> {
        val pixels = IntArray(w * h) { if (transparentBg) 0 else bgColor }
        val cx = (centerXNorm * w).toInt()
        val headTop = (topNorm * h).toInt().coerceAtLeast(2)
        val headH = (headHeightNorm * h).toInt().coerceAtLeast(10)
        val headBottom = (headTop + headH).coerceAtMost(h - 12)
        val headRx = (headRadiusNormW * w).toInt().coerceAtLeast(5)
        val skinColor = rgb(235, 198, 172)
        val outfitColor = rgb(44, 62, 120)
        val eyeColor = rgb(20, 20, 30)
        val mouthColor = rgb(165, 42, 48)

        // Draw oval head
        val headCy = (headTop + headBottom) / 2
        val headRy = maxOf(4, headH / 2)
        for (y in headTop..headBottom) {
            for (x in (cx - headRx)..(cx + headRx)) {
                if (x !in 0 until w || y !in 0 until h) continue
                val nx = (x - cx).toFloat() / headRx.toFloat()
                val ny = (y - headCy).toFloat() / headRy.toFloat()
                if (nx * nx + ny * ny <= 1.0f) {
                    pixels[y * w + x] = skinColor
                }
            }
        }

        // Narrow neck pinch
        val neckTop = headBottom + 1
        val neckBottom = (neckTop + maxOf(3, h / 18)).coerceAtMost(h - 6)
        val neckHalfW = maxOf(2, headRx / 3)
        for (y in neckTop..neckBottom) {
            for (x in (cx - neckHalfW)..(cx + neckHalfW)) {
                if (x in 0 until w && y in 0 until h) {
                    pixels[y * w + x] = skinColor
                }
            }
        }

        // Wide torso / shoulders
        val torsoTop = neckBottom + 1
        val torsoBottom = (h - 3).coerceAtLeast(torsoTop + 4)
        val shoulderHalfW = (headRx * 1.45f).toInt()
        for (y in torsoTop..torsoBottom) {
            for (x in (cx - shoulderHalfW)..(cx + shoulderHalfW)) {
                if (x in 0 until w && y in 0 until h) {
                    pixels[y * w + x] = outfitColor
                }
            }
        }

        // Place dark eyes ~38% down the head
        val eyeY = headTop + (headH * 0.38f).toInt()
        val eyeDx = maxOf(2, (headRx * 0.42f).toInt())
        for (dx in -1..1) {
            for (dy in 0..1) {
                val lx = (cx - eyeDx + dx).coerceIn(0, w - 1)
                val rx = (cx + eyeDx + dx).coerceIn(0, w - 1)
                val py = (eyeY + dy).coerceIn(0, h - 1)
                pixels[py * w + lx] = eyeColor
                pixels[py * w + rx] = eyeColor
            }
        }

        // Place distinct mouth band ~72% down the head
        val mouthY = headTop + (headH * 0.72f).toInt()
        val mouthHalf = maxOf(2, (headRx * 0.36f).toInt())
        for (dx in -mouthHalf..mouthHalf) {
            val px = (cx + dx).coerceIn(0, w - 1)
            pixels[mouthY * w + px] = mouthColor
        }

        val expectedMouthX = cx.toFloat() / w.toFloat()
        val expectedMouthY = mouthY.toFloat() / h.toFloat()
        return Triple(pixels, expectedMouthX, expectedMouthY)
    }

    @Test
    fun universalBackgroundRemovalHandlesWhiteBlackChromaAndNaturalScenesCleanly() {
        val w = 48
        val h = 64

        // 1. Solid white backdrop
        val (whiteBgGrid, _, _) = createSyntheticCharacterGrid(w, h, rgb(255, 255, 255), 0.5f, 0.08f, 0.16f, 0.24f)
        val whiteRemoved = CharacterBitmapLoader.removeUniformBorderBackgroundFromPixels(whiteBgGrid, w, h)
        assertNotNull("White studio background should be removed cleanly", whiteRemoved)
        assertEquals("Corner should become transparent", 0, (whiteRemoved!![0] ushr 24) and 0xFF)
        assertEquals("Center torso should remain opaque", 255, (whiteRemoved[(h / 2) * w + (w / 2)] ushr 24) and 0xFF)

        // 2. Solid black #000000 backdrop
        val (blackBgGrid, _, _) = createSyntheticCharacterGrid(w, h, rgb(0, 0, 0), 0.5f, 0.08f, 0.16f, 0.24f)
        val blackRemoved = CharacterBitmapLoader.removeUniformBorderBackgroundFromPixels(blackBgGrid, w, h)
        assertNotNull("Black #000000 studio background should be removed cleanly", blackRemoved)
        assertEquals("Corner black pixel should become transparent", 0, (blackRemoved!![0] ushr 24) and 0xFF)
        assertEquals("Center torso should remain opaque", 255, (blackRemoved[(h / 2) * w + (w / 2)] ushr 24) and 0xFF)

        // 3. Solid emerald studio chroma backdrop
        val (chromaGrid, _, _) = createSyntheticCharacterGrid(w, h, rgb(18, 175, 92), 0.5f, 0.08f, 0.16f, 0.24f)
        val chromaRemoved = CharacterBitmapLoader.removeUniformBorderBackgroundFromPixels(chromaGrid, w, h)
        assertNotNull("Chroma studio backdrop should be removed cleanly", chromaRemoved)
        assertEquals(0, (chromaRemoved!![0] ushr 24) and 0xFF)

        // 4. Complex multi-color natural backdrop must NOT blindly erode
        val naturalGrid = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            rgb((x * 5) % 255, (y * 4) % 255, ((x + y) * 3) % 255)
        }
        val naturalResult = CharacterBitmapLoader.removeUniformBorderBackgroundFromPixels(naturalGrid, w, h)
        assertNull("Non-uniform natural backdrop should not be erased blindly", naturalResult)
    }

    @Test
    fun faceLandmarkDetectorFindsDistinctLandmarksAcrossFiveDifferentCharacterGeometries() {
        // Test 5 completely different sizes, aspect ratios, head positions, and face offsets:
        // Char 1: Square close-up portrait centered
        val (p1, expMx1, _) = createSyntheticCharacterGrid(64, 64, 0, centerXNorm = 0.50f, topNorm = 0.10f, headRadiusNormW = 0.22f, headHeightNorm = 0.45f, transparentBg = true)
        val rig1 = UniversalFaceLandmarkDetector.analyzePixelGrid(p1, 64, 64)

        // Char 2: Tall narrow mobile sprite left-shifted face
        val (p2, expMx2, _) = createSyntheticCharacterGrid(60, 96, 0, centerXNorm = 0.36f, topNorm = 0.08f, headRadiusNormW = 0.16f, headHeightNorm = 0.20f, transparentBg = true)
        val rig2 = UniversalFaceLandmarkDetector.analyzePixelGrid(p2, 60, 96)

        // Char 3: Landscape 1200x800 aspect sprite right-shifted lower face
        val (p3, expMx3, _) = createSyntheticCharacterGrid(96, 64, 0, centerXNorm = 0.68f, topNorm = 0.22f, headRadiusNormW = 0.14f, headHeightNorm = 0.28f, transparentBg = true)
        val rig3 = UniversalFaceLandmarkDetector.analyzePixelGrid(p3, 96, 64)

        // Char 4: Full-body tall character centered low top margin
        val (p4, _, _) = createSyntheticCharacterGrid(64, 96, 0, centerXNorm = 0.50f, topNorm = 0.18f, headRadiusNormW = 0.15f, headHeightNorm = 0.18f, transparentBg = true)
        val rig4 = UniversalFaceLandmarkDetector.analyzePixelGrid(p4, 64, 96)

        // Char 5: High-head sprite near very top edge with white background removed first
        val (p5Raw, _, _) = createSyntheticCharacterGrid(56, 84, rgb(255, 255, 255), centerXNorm = 0.58f, topNorm = 0.05f, headRadiusNormW = 0.18f, headHeightNorm = 0.22f, transparentBg = false)
        val p5Clean = CharacterBitmapLoader.removeUniformBorderBackgroundFromPixels(p5Raw, 56, 84)!!
        val rig5 = UniversalFaceLandmarkDetector.analyzePixelGrid(p5Clean, 56, 84)

        val rigs = listOf(rig1, rig2, rig3, rig4, rig5)
        for (r in rigs) {
            assertTrue("mouthY (${r.mouthY}) must be below eyeLeftY (${r.eyeLeftY})", r.mouthY > r.eyeLeftY)
            assertTrue("mouthY (${r.mouthY}) must be above neckY (${r.neckY})", r.mouthY < r.neckY)
            assertTrue("mouthX (${r.mouthX}) in valid range", r.mouthX in 0.10f..0.90f)
        }

        assertEquals(expMx1, rig1.mouthX, 0.07f)
        assertEquals(expMx2, rig2.mouthX, 0.08f)
        assertEquals(expMx3, rig3.mouthX, 0.08f)
        // Left-shifted Char 2 and Right-shifted Char 3 must NOT collapse onto a single hardcoded coordinate
        assertTrue("Char 2 and Char 3 mouthX must reflect distinct face centers", abs(rig3.mouthX - rig2.mouthX) > 0.20f)
    }

    @Test
    fun positionControllerPreservesAspectRatioRoundTripsCoordinatesAndPreventsCrossCharacterJump() {
        // Portrait screen (1080x1600) hosting wide landscape sprite (1200x800)
        val wideOnPortrait = AvatarPositionController.computeLayout(
            viewW = 1080,
            viewH = 1600,
            bmpW = 1200,
            bmpH = 800
        )
        assertEquals(1200f / 800f, wideOnPortrait.layoutW / wideOnPortrait.layoutH, 0.01f)
        assertTrue(wideOnPortrait.layoutW <= 1080f)
        assertTrue(wideOnPortrait.layoutH <= 1600f)

        // Landscape screen (1920x1080) hosting tall character sprite (736x1104)
        val tallOnLandscape = AvatarPositionController.computeLayout(
            viewW = 1920,
            viewH = 1080,
            bmpW = 736,
            bmpH = 1104
        )
        assertEquals(736f / 1104f, tallOnLandscape.layoutW / tallOnLandscape.layoutH, 0.01f)
        assertTrue(tallOnLandscape.layoutH <= 1080f)

        // Exact bidirectional coordinate round-trip (screen <-> imageNorm)
        val targetNx = 0.63f
        val targetNy = 0.21f
        val (sx, sy) = AvatarPositionController.imageNormToScreen(targetNx, targetNy, tallOnLandscape)
        val (rtNx, rtNy) = AvatarPositionController.screenToImageNorm(sx, sy, tallOnLandscape)
        assertEquals(targetNx, rtNx, 0.002f)
        assertEquals(targetNy, rtNy, 0.002f)

        // Two characters with identical dimensions but different rigs must share identical geometric bounds (zero drift)
        val layoutCharA = AvatarPositionController.computeLayout(1080, 1600, 800, 1200)
        val layoutCharB = AvatarPositionController.computeLayout(1080, 1600, 800, 1200)
        assertEquals(layoutCharA.layoutLeft, layoutCharB.layoutLeft, 0.01f)
        assertEquals(layoutCharA.layoutTop, layoutCharB.layoutTop, 0.01f)
    }

    @Test
    fun manualCalibrationSavesPerCharacterWithoutBleedAcrossCharactersOrTemplates() {
        val rigA = CharacterRigConfig(spineX = 0.42f, mouthX = 0.42f, mouthY = 0.24f, neckY = 0.30f)
        val customA = CharacterCustomization(
            customName = "Custom Fighter",
            calibratedRig = rigA,
            calibratedImageKey = "sig_fighter_123",
            calibrationSource = "manual"
        )
        val serialized = CharacterRepository.serializeCustomization(customA)
        val restoredA = CharacterRepository.deserializeCustomization(serialized, "#3B82F6")

        assertNotNull(restoredA.calibratedRig)
        assertEquals(0.42f, restoredA.calibratedRig!!.mouthX, 0.005f)
        assertEquals(0.24f, restoredA.calibratedRig!!.mouthY, 0.005f)
        assertEquals("manual", restoredA.calibrationSource)
        assertEquals("sig_fighter_123", restoredA.calibratedImageKey)

        // Verify Character B template uses its own rig cleanly without picking up Character A's calibration
        val tplA = CharacterTemplate(
            id = "char_a",
            folderName = "char_a",
            sourceType = CharacterSourceType.LOCAL_IMPORT,
            defaultName = "Char A",
            subtitle = "Custom",
            renderFormat = CharacterRenderFormat.MESH_RIGGED_2D,
            defaultAuraColorHex = "#3B82F6",
            rig = CharacterRigConfig(),
            capabilities = CharacterCapabilities(),
            files = CharacterAnimationFiles("local/char_a", previewFile = "sprite.png"),
            customization = restoredA
        )
        val rigB = CharacterRigConfig(spineX = 0.65f, mouthX = 0.65f, mouthY = 0.14f, neckY = 0.20f)
        val tplB = tplA.copy(
            id = "char_b",
            defaultName = "Char B",
            rig = rigB,
            customization = CharacterCustomization()
        )
        assertEquals(0.42f, tplA.effectiveRig.mouthX, 0.005f)
        assertEquals(0.65f, tplB.effectiveRig.mouthX, 0.005f)
        assertNotEquals(tplA.effectiveRig.mouthX, tplB.effectiveRig.mouthX, 0.01f)
    }

    @Test
    fun speechStateEngineImmediatelyResetsMouthToNeutralOnSilencePauseOrStop() {
        val tpl = CharacterTemplate(
            id = "myra_test",
            folderName = "myra_test",
            sourceType = CharacterSourceType.ASSET,
            defaultName = "MYRA",
            subtitle = "Test",
            renderFormat = CharacterRenderFormat.MESH_RIGGED_2D,
            defaultAuraColorHex = "#6366F1",
            rig = CharacterRigConfig(),
            capabilities = CharacterCapabilities(supportsLipSync = true),
            files = CharacterAnimationFiles("characters/myra_default", spriteFile = "preview.png")
        )
        CharacterStateEngine.applyActiveTemplate(tpl)
        CharacterStateEngine.onSpeechAudioStarted("Testing synchronization")
        assertEquals(CharacterEngineState.SPEAKING, CharacterStateEngine.engineState.value)

        // High voice energy drives mouth open
        CharacterStateEngine.onPcmAudioFrame(AudioFrequencyData(amplitude = 0.78f, bass = 0.45f, mid = 0.80f, high = 0.30f))
        assertTrue(CharacterStateEngine.visemeFrame.value.intensity > 0.2f)

        // Immediate silence gap mid-speech must close mouth cleanly instead of lingering open
        CharacterStateEngine.onPcmAudioFrame(AudioFrequencyData(amplitude = 0.005f, bass = 0f, mid = 0f, high = 0f))
        assertEquals(MouthViseme.SIL, CharacterStateEngine.visemeFrame.value.viseme)
        assertEquals(0f, CharacterStateEngine.visemeFrame.value.intensity, 0.001f)

        // Stop cancels speech state cleanly
        CharacterStateEngine.onSpeechAudioStopped()
        assertEquals(CharacterEngineState.IDLE, CharacterStateEngine.engineState.value)
        assertEquals(MouthViseme.SIL, CharacterStateEngine.visemeFrame.value.viseme)
    }
}
