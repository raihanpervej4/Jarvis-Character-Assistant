package com.jarvis.assistant.character

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PointF
import android.media.FaceDetector
import android.util.LruCache
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class FaceDetectionResult(
    val rig: CharacterRigConfig,
    val confidence: Float,
    val sourceMethod: String,
    val imageSignature: String
)

/**
 * Intelligent Hybrid Face & Facial Landmark Detector for JARVIS / MYRA Avatar System.
 *
 * Detects face, eye centers, mouth center/boundaries, head spine, and neck pinch for:
 * 1) Real human portraits via Android's built-in `FaceDetector`
 * 2) Stylized / Anime / Illustrated / Chibi / Non-human characters via pure Kotlin
 *    silhouette width-transition + eye-cluster symmetry + horizontal lip-gradient analysis
 *
 * Caches results keyed per-character & per-image-signature so detection runs only once per upload.
 */
object UniversalFaceLandmarkDetector {

    private val detectionCache = LruCache<String, FaceDetectionResult>(24)

    fun computeBitmapSignature(bmp: Bitmap): String {
        val w = bmp.width
        val h = bmp.height
        val p1 = bmp.getPixel(w / 2, h / 4)
        val p2 = bmp.getPixel(w / 2, h / 2)
        val p3 = bmp.getPixel(w / 3, h / 3)
        return "${w}x${h}_${p1}_${p2}_${p3}"
    }

    fun detectOrCached(bmp: Bitmap, characterId: String): FaceDetectionResult {
        val sig = computeBitmapSignature(bmp)
        val cacheKey = "$characterId|$sig"
        detectionCache.get(cacheKey)?.let { return it }

        val detected = runCatching { tryAndroidFaceDetector(bmp, sig) }.getOrNull()
            ?: runPixelLandmarkAnalysis(bmp, sig)

        detectionCache.put(cacheKey, detected)
        return detected
    }

    private fun tryAndroidFaceDetector(bmp: Bitmap, signature: String): FaceDetectionResult? {
        // Android FaceDetector requires even width and RGB_565
        val targetMax = 320
        val scale = min(1f, targetMax.toFloat() / max(bmp.width, bmp.height).toFloat())
        var sw = (bmp.width * scale).toInt().coerceAtLeast(32)
        if (sw % 2 != 0) sw--
        val sh = (bmp.height * scale).toInt().coerceAtLeast(32)

        val rgb565 = Bitmap.createBitmap(sw, sh, Bitmap.Config.RGB_565)
        val canvas = Canvas(rgb565)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(bmp, null, android.graphics.Rect(0, 0, sw, sh), null)

        val detector = FaceDetector(sw, sh, 1)
        val faces = arrayOfNulls<FaceDetector.Face>(1)
        val count = detector.findFaces(rgb565, faces)
        rgb565.recycle()

        if (count <= 0) return null
        val face = faces[0] ?: return null
        val mid = PointF()
        face.getMidPoint(mid)
        val eyesDist = face.eyesDistance()
        if (eyesDist <= 4f) return null

        val midX = (mid.x / sw.toFloat()).coerceIn(0.15f, 0.85f)
        val eyeY = (mid.y / sh.toFloat()).coerceIn(0.06f, 0.80f)
        val halfEyeX = ((eyesDist * 0.5f) / sw.toFloat()).coerceIn(0.02f, 0.18f)
        val normEyeDistY = (eyesDist / sh.toFloat()).coerceIn(0.03f, 0.30f)

        val mouthY = (eyeY + normEyeDistY * 0.94f).coerceIn(0.10f, 0.90f)
        val neckY = (eyeY + normEyeDistY * 1.65f).coerceIn(mouthY + 0.03f, 0.95f)
        val mouthW = (halfEyeX * 1.15f).coerceIn(0.026f, 0.14f)
        val mouthH = (mouthW * 0.34f).coerceIn(0.010f, 0.05f)

        val rig = AvatarPositionController.sanitizeRig(
            CharacterRigConfig(
                spineX = midX,
                neckY = neckY,
                eyeLeftX = midX - halfEyeX,
                eyeLeftY = eyeY,
                eyeRightX = midX + halfEyeX,
                eyeRightY = eyeY,
                eyeW = (halfEyeX * 0.88f).coerceIn(0.022f, 0.10f),
                eyeH = (halfEyeX * 0.32f).coerceIn(0.009f, 0.04f),
                mouthX = midX,
                mouthY = mouthY,
                mouthW = mouthW,
                mouthH = mouthH,
                hasHairPhysics = true,
                hasClothPhysics = neckY < 0.72f,
                hasBlinking = true,
                hasGaze = true,
                hasMouthOverlay = true
            )
        )
        return FaceDetectionResult(
            rig = rig,
            confidence = face.confidence().coerceIn(0.4f, 1f),
            sourceMethod = "android_face_detector",
            imageSignature = signature
        )
    }

    private fun runPixelLandmarkAnalysis(bmp: Bitmap, signature: String): FaceDetectionResult {
        val targetW = min(96, bmp.width).coerceAtLeast(24)
        val targetH = ((bmp.height.toFloat() / bmp.width.toFloat()) * targetW).toInt().coerceIn(24, 144)
        val scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
        val pixels = IntArray(targetW * targetH)
        scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        if (scaled !== bmp) scaled.recycle()

        val rig = analyzePixelGrid(pixels, targetW, targetH)
        return FaceDetectionResult(
            rig = rig,
            confidence = 0.72f,
            sourceMethod = "silhouette_cv_detector",
            imageSignature = signature
        )
    }

    /**
     * Pure Kotlin ARGB grid facial & silhouette detector (100% JVM unit-testable).
     * Works on full-body sprites, half-body portraits, close-up cropped faces, off-center characters,
     * anime art, and studio cutouts across any aspect ratio.
     */
    fun analyzePixelGrid(pixels: IntArray, w: Int, h: Int): CharacterRigConfig {
        if (w < 8 || h < 8 || pixels.size < w * h) return CharacterRigConfig()

        // 1. Find isolated non-transparent character foreground bounds
        var minX = w
        var maxX = 0
        var minY = h
        var maxY = 0
        val rowCount = IntArray(h)
        val rowSumX = LongArray(h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val px = pixels[y * w + x]
                val a = (px ushr 24) and 0xFF
                if (a >= 48) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    rowCount[y]++
                    rowSumX[y] += x.toLong()
                }
            }
        }

        val charW = (maxX - minX + 1)
        val charH = (maxY - minY + 1)
        if (charW < 6 || charH < 6) return CharacterRigConfig()

        // 2. Locate head center-of-mass (top 22%..40% of character bounds) & silhouette neck pinch
        val upperStart = (minY + (charH * 0.05f).toInt()).coerceIn(minY, maxY)
        val upperEnd = (minY + (charH * 0.45f).toInt()).coerceIn(upperStart + 3, maxY)

        var bestHeadWidth = 0
        var widestHeadY = upperStart
        var headXSum = 0L
        var headPixelSum = 0L

        for (y in upperStart..((upperStart + upperEnd) / 2).coerceAtLeast(upperStart)) {
            if (rowCount[y] > bestHeadWidth) {
                bestHeadWidth = rowCount[y]
                widestHeadY = y
            }
            headXSum += rowSumX[y]
            headPixelSum += rowCount[y].toLong()
        }

        val spinePxX = if (headPixelSum > 0L) {
            (headXSum.toFloat() / headPixelSum.toFloat()).coerceIn(minX + charW * 0.15f, maxX - charW * 0.15f)
        } else {
            (minX + maxX) * 0.5f
        }

        // Detect neck pinch below widest head row (narrower width followed by shoulder flare)
        var neckPinchY = (minY + charH * 0.22f).toInt()
        var minWidthBelowHead = Int.MAX_VALUE
        val pinchSearchStart = (widestHeadY + max(2, charH / 20)).coerceAtMost(maxY)
        val pinchSearchEnd = (minY + (charH * 0.46f).toInt()).coerceIn(pinchSearchStart, maxY)
        for (y in pinchSearchStart..pinchSearchEnd) {
            if (rowCount[y] in 2 until minWidthBelowHead) {
                minWidthBelowHead = rowCount[y]
                neckPinchY = y
            }
        }

        // Handle close-up portrait vs full-body ratio cleanly:
        val aspectRatio = w.toFloat() / h.toFloat()
        val isLikelyPortraitOrBust = aspectRatio > 0.72f || minWidthBelowHead >= bestHeadWidth * 0.88f
        val headHeightNorm = if (isLikelyPortraitOrBust) {
            ((maxY - minY).toFloat() * 0.68f / h.toFloat()).coerceIn(0.24f, 0.78f)
        } else {
            ((neckPinchY - minY).toFloat() / h.toFloat()).coerceIn(0.11f, 0.34f)
        }

        val headTopNorm = (minY.toFloat() / h.toFloat())
        val neckYNorm = (headTopNorm + headHeightNorm).coerceIn(headTopNorm + 0.11f, 0.92f)
        val spineXNorm = (spinePxX / w.toFloat()).coerceIn(0.18f, 0.82f)

        // 3. Scan luminance/gradient inside upper-face window around spineX for Eyes Row and Mouth Row
        val eyeSearchMinY = ((headTopNorm + headHeightNorm * 0.28f) * h).toInt().coerceIn(minY, maxY)
        val eyeSearchMaxY = ((headTopNorm + headHeightNorm * 0.58f) * h).toInt().coerceIn(eyeSearchMinY, maxY)
        val halfFaceSpan = max(3, ((charW * 0.22f) / 2f).toInt())
        val cx = spinePxX.toInt().coerceIn(2, w - 3)

        var bestEyeY = (eyeSearchMinY + eyeSearchMaxY) / 2
        var bestEyeContrast = -1.0
        for (y in eyeSearchMinY..eyeSearchMaxY) {
            var leftDark = 0.0
            var rightDark = 0.0
            var leftVar = 0.0
            var rightVar = 0.0
            var prevL = -1
            var prevR = -1
            for (dx in 2..halfFaceSpan) {
                val lx = (cx - dx).coerceIn(0, w - 1)
                val rx = (cx + dx).coerceIn(0, w - 1)
                val lumL = luminance(pixels[y * w + lx])
                val lumR = luminance(pixels[y * w + rx])
                leftDark += (255 - lumL)
                rightDark += (255 - lumR)
                if (prevL >= 0) leftVar += abs(lumL - prevL)
                if (prevR >= 0) rightVar += abs(lumR - prevR)
                prevL = lumL
                prevR = lumR
            }
            val symmetry = min(leftDark, rightDark) / (max(leftDark, rightDark) + 1.0)
            val score = (leftVar + rightVar) * (0.4 + 0.6 * symmetry)
            if (score > bestEyeContrast) {
                bestEyeContrast = score
                bestEyeY = y
            }
        }

        val eyeYNorm = (bestEyeY.toFloat() / h.toFloat()).coerceIn(headTopNorm + 0.04f, neckYNorm - 0.04f)

        // Mouth sits below eyes and above chin/neck; scan central vertical gradient
        val mouthMinY = (bestEyeY + max(2, (headHeightNorm * h * 0.20f).toInt())).coerceIn(bestEyeY + 1, maxY)
        val mouthMaxY = ((headTopNorm + headHeightNorm * 0.88f) * h).toInt().coerceIn(mouthMinY, maxY)
        val mouthHalfSpan = max(2, (halfFaceSpan * 0.55f).toInt())

        var bestMouthY = ((eyeYNorm + (neckYNorm - eyeYNorm) * 0.54f) * h).toInt().coerceIn(mouthMinY, mouthMaxY)
        var bestMouthScore = -1.0
        for (y in mouthMinY until mouthMaxY) {
            var edgeEnergy = 0.0
            for (dx in -mouthHalfSpan..mouthHalfSpan) {
                val pxX = (cx + dx).coerceIn(0, w - 1)
                val cTop = pixels[max(0, y - 1) * w + pxX]
                val cMid = pixels[y * w + pxX]
                val cBot = pixels[min(h - 1, y + 1) * w + pxX]
                if (((cMid ushr 24) and 0xFF) < 64) continue
                val dy = abs(luminance(cBot) - luminance(cTop))
                val redness = (((cMid ushr 16) and 0xFF) - ((cMid ushr 8) and 0xFF)).coerceAtLeast(0)
                edgeEnergy += dy + redness * 0.4
            }
            if (edgeEnergy > bestMouthScore) {
                bestMouthScore = edgeEnergy
                bestMouthY = y
            }
        }

        val eyeSepNorm = ((charW.toFloat() / w.toFloat()) * 0.11f).coerceIn(0.032f, 0.11f)
        val mouthYNorm = (bestMouthY.toFloat() / h.toFloat()).coerceIn(eyeYNorm + 0.025f, neckYNorm - 0.015f)
        val mouthWNorm = (eyeSepNorm * 1.10f).coerceIn(0.028f, 0.11f)
        val mouthHNorm = (headHeightNorm * 0.075f).coerceIn(0.010f, 0.040f)

        return AvatarPositionController.sanitizeRig(
            CharacterRigConfig(
                spineX = spineXNorm,
                neckY = neckYNorm,
                eyeLeftX = spineXNorm - eyeSepNorm,
                eyeLeftY = eyeYNorm,
                eyeRightX = spineXNorm + eyeSepNorm,
                eyeRightY = eyeYNorm,
                eyeW = (eyeSepNorm * 0.85f).coerceIn(0.026f, 0.09f),
                eyeH = (headHeightNorm * 0.07f).coerceIn(0.010f, 0.035f),
                mouthX = spineXNorm,
                mouthY = mouthYNorm,
                mouthW = mouthWNorm,
                mouthH = mouthHNorm,
                hasHairPhysics = true,
                hasClothPhysics = neckYNorm < 0.72f,
                hasBlinking = true,
                hasGaze = true,
                hasMouthOverlay = true
            )
        )
    }

    private fun luminance(px: Int): Int {
        val r = (px ushr 16) and 0xFF
        val g = (px ushr 8) and 0xFF
        val b = px and 0xFF
        return (r * 3 + g * 4 + b) ushr 3
    }
}
