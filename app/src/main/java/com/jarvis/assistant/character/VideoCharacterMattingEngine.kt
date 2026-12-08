package com.jarvis.assistant.character

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Extracts, isolates (removes room/video background using on-device ML Kit neural
 * segmentation + spatial center-subject isolation), and caches transparent RGBA character
 * frames for video templates such as `character_06` ("Furina Hydro Stage").
 */
object VideoCharacterMattingEngine {

    private const val TAG = "VideoMatting"
    private const val TARGET_FRAME_COUNT = 54
    private const val MAX_DIM_PX = 500

    data class MattedVideoFrame(
        val bitmap: Bitmap,
        val rigOffsetX: Float = 0f,
        val rigOffsetY: Float = 0f
    )

    data class MattedClip(
        val templateId: String,
        val frames: List<MattedVideoFrame>,
        val frameIntervalMs: Long = 85L
    )

    fun loadOrExtractMattedFrames(
        context: Context,
        template: CharacterTemplate,
        isCancelled: () -> Boolean,
        onPreviewFrameReady: (MattedVideoFrame) -> Unit
    ): MattedClip? {
        val appCtx = context.applicationContext
        val cacheDir = File(appCtx.cacheDir, "video_matting_v5/${template.id}").apply { mkdirs() }
        val metaFile = File(cacheDir, "frames_meta.txt")

        // 1. Fast path: load already-isolated transparent frames from disk cache
        if (metaFile.exists() && metaFile.length() > 16L) {
            val cached = loadFromDiskCache(cacheDir, metaFile, isCancelled)
            if (cached.isNotEmpty()) {
                onPreviewFrameReady(cached.first())
                return MattedClip(template.id, cached, frameIntervalMs = 85L)
            }
        }

        // 2. Decode frames from bundled asset MP4 or local MP4, segment background cleanly, and cache
        val fileName = template.files.idleFile.ifBlank { template.files.previewFile }
        if (fileName.isBlank()) return null

        val retriever = MediaMetadataRetriever()
        var segmenter: Segmenter? = null

        return try {
            if (template.sourceType == CharacterSourceType.ASSET) {
                val assetPath = "${template.files.baseDirOrAssetFolder}/$fileName"
                appCtx.assets.openFd(assetPath).use { afd ->
                    retriever.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            } else {
                val f = File(template.files.baseDirOrAssetFolder, fileName)
                retriever.setDataSource(f.absolutePath)
            }

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceIn(1000L, 40_000L) ?: 8_000L

            val framesOut = ArrayList<MattedVideoFrame>(TARGET_FRAME_COUNT)
            val metaLines = ArrayList<String>(TARGET_FRAME_COUNT)
            var refHeadCx = -1f
            var refHeadTopY = -1f
            var detectedChromaGreen: Boolean? = null

            for (i in 0 until TARGET_FRAME_COUNT) {
                if (isCancelled()) break
                val tsUs = ((i.toLong() * durationMs) / TARGET_FRAME_COUNT) * 1000L
                val rawFrame = retriever.getFrameAtTime(tsUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: continue

                val scaled = scaleDownKeepingAspect(rawFrame, MAX_DIM_PX)
                if (scaled !== rawFrame && !rawFrame.isRecycled) rawFrame.recycle()

                if (detectedChromaGreen == null) {
                    detectedChromaGreen = isChromaGreenBackdrop(scaled)
                    if (!detectedChromaGreen) {
                        segmenter = Segmentation.getClient(
                            SelfieSegmenterOptions.Builder()
                                .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
                                .enableRawSizeMask()
                                .build()
                        )
                    }
                }

                val matted = if (detectedChromaGreen == true) {
                    keyChromaGreenFrame(scaled)
                } else {
                    segmentSubjectOut(segmenter!!, scaled, suppressRightChibi = (template.id == "character_06"))
                }
                if (matted !== scaled && !scaled.isRecycled) scaled.recycle()

                val (headCx, headTopY) = estimateHeadAnchor(matted)
                if (refHeadCx < 0f) {
                    refHeadCx = headCx
                    refHeadTopY = headTopY
                }
                val rawDx = headCx - refHeadCx
                val rawDy = headTopY - refHeadTopY
                val dx = if (abs(rawDx) < 0.008f) 0f else rawDx.coerceIn(-0.08f, 0.08f)
                val dy = if (abs(rawDy) < 0.008f) 0f else rawDy.coerceIn(-0.06f, 0.06f)

                val outFile = File(cacheDir, "f_%03d.webp".format(i))
                saveTransparentWebp(matted, outFile)

                val item = MattedVideoFrame(matted, dx, dy)
                framesOut.add(item)
                metaLines.add("f_%03d.webp|$dx|$dy".format(i))

                if (i == 0) {
                    onPreviewFrameReady(item)
                }
            }

            if (framesOut.size >= 4 && !isCancelled()) {
                metaFile.writeText(metaLines.joinToString("\n"))
            }
            if (framesOut.isEmpty()) null else MattedClip(template.id, framesOut, frameIntervalMs = 80L)
        } catch (t: Throwable) {
            Log.e(TAG, "Video matting failed for ${template.id}: ${t.message}", t)
            null
        } finally {
            runCatching { segmenter?.close() }
            runCatching { retriever.release() }
        }
    }

    private fun loadFromDiskCache(
        cacheDir: File,
        metaFile: File,
        isCancelled: () -> Boolean
    ): List<MattedVideoFrame> {
        val out = ArrayList<MattedVideoFrame>(TARGET_FRAME_COUNT)
        val lines = runCatching { metaFile.readLines() }.getOrDefault(emptyList())
        for (line in lines) {
            if (isCancelled()) break
            val parts = line.split('|')
            if (parts.isEmpty()) continue
            val imgFile = File(cacheDir, parts[0])
            if (!imgFile.exists()) continue
            val bmp = BitmapFactory.decodeFile(imgFile.absolutePath) ?: continue
            val dx = parts.getOrNull(1)?.toFloatOrNull() ?: 0f
            val dy = parts.getOrNull(2)?.toFloatOrNull() ?: 0f
            out.add(MattedVideoFrame(bmp, dx, dy))
        }
        return out
    }

    private fun scaleDownKeepingAspect(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val curMax = max(w, h)
        if (curMax <= maxDim) return src.copy(Bitmap.Config.ARGB_8888, false)
        val scale = maxDim.toFloat() / curMax.toFloat()
        val nw = (w * scale).toInt().coerceAtLeast(32)
        val nh = (h * scale).toInt().coerceAtLeast(32)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    private fun isGreenPixel(rgb: Int): Boolean {
        val r = (rgb ushr 16) and 0xFF
        val g = (rgb ushr 8) and 0xFF
        val b = rgb and 0xFF
        return g >= 115 && (g - max(r, b)) >= 36
    }

    private fun isPureNeonGreen(rgb: Int): Boolean {
        val r = (rgb ushr 16) and 0xFF
        val g = (rgb ushr 8) and 0xFF
        val b = rgb and 0xFF
        return g >= 165 && (g - max(r, b)) >= 72
    }

    private fun isChromaGreenBackdrop(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w < 16 || h < 16) return false
        var hits = 0
        var total = 0
        val stepX = max(1, w / 16)
        val stepY = max(1, h / 16)
        for (x in 0 until w step stepX) {
            total += 2
            if (isGreenPixel(bmp.getPixel(x, 2))) hits++
            if (isGreenPixel(bmp.getPixel(x, h - 3))) hits++
        }
        for (y in 0 until h step stepY) {
            total += 2
            if (isGreenPixel(bmp.getPixel(2, y))) hits++
            if (isGreenPixel(bmp.getPixel(w - 3, y))) hits++
        }
        return total > 0 && hits.toFloat() / total.toFloat() >= 0.65f
    }

    private fun keyChromaGreenFrame(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val total = w * h
        val pixels = IntArray(total)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val bg = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0

        fun enqueueIfGreen(idx: Int, pureOnly: Boolean) {
            if (!bg[idx]) {
                val px = pixels[idx]
                if (if (pureOnly) isPureNeonGreen(px) else isGreenPixel(px)) {
                    bg[idx] = true
                    queue[tail++] = idx
                }
            }
        }

        for (x in 0 until w) {
            enqueueIfGreen(x, pureOnly = false)
            enqueueIfGreen((h - 1) * w + x, pureOnly = false)
        }
        for (y in 0 until h) {
            enqueueIfGreen(y * w, pureOnly = false)
            enqueueIfGreen(y * w + (w - 1), pureOnly = false)
        }
        // Clear enclosed green gaps between hair strands / arms / curls
        for (i in 0 until total) {
            enqueueIfGreen(i, pureOnly = true)
        }

        while (head < tail) {
            val idx = queue[head++]
            val x = idx % w
            val y = idx / w
            if (x > 0) enqueueIfGreen(idx - 1, pureOnly = false)
            if (x < w - 1) enqueueIfGreen(idx + 1, pureOnly = false)
            if (y > 0) enqueueIfGreen(idx - w, pureOnly = false)
            if (y < h - 1) enqueueIfGreen(idx + w, pureOnly = false)
        }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (bg[i]) {
                    pixels[i] = 0x00000000
                    continue
                }
                var bgAdj = 0
                if (x > 0 && bg[i - 1]) bgAdj++
                if (x < w - 1 && bg[i + 1]) bgAdj++
                if (y > 0 && bg[i - w]) bgAdj++
                if (y < h - 1 && bg[i + w]) bgAdj++

                val rgb = pixels[i]
                var r = (rgb ushr 16) and 0xFF
                var g = (rgb ushr 8) and 0xFF
                var b = rgb and 0xFF
                val maxRB = max(r, b)
                if (g > maxRB) {
                    val excess = g - maxRB
                    if (bgAdj > 0) g = maxRB
                    else if (excess > 12) g = maxRB + (excess / 4)
                }
                val a = when {
                    bgAdj >= 3 -> 130
                    bgAdj >= 1 -> 215
                    else -> 255
                }
                pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun segmentSubjectOut(
        segmenter: Segmenter,
        src: Bitmap,
        suppressRightChibi: Boolean
    ): Bitmap {
        val argb = if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)
        val latch = CountDownLatch(1)
        var maskResult: SegmentationMask? = null

        segmenter.process(InputImage.fromBitmap(argb, 0))
            .addOnSuccessListener { mask ->
                maskResult = mask
                latch.countDown()
            }
            .addOnFailureListener {
                latch.countDown()
            }

        latch.await(2_500L, TimeUnit.MILLISECONDS)
        val mask = maskResult ?: return argb

        val w = argb.width
        val h = argb.height
        val mw = mask.width
        val mh = mask.height
        val buf = mask.buffer
        buf.rewind()

        val rawConf = FloatArray(mw * mh)
        for (i in rawConf.indices) {
            rawConf[i] = if (buf.hasRemaining()) buf.float else 0f
        }

        val pixels = IntArray(w * h)
        argb.getPixels(pixels, 0, w, 0, 0, w, h)

        for (y in 0 until h) {
            val my = (y.toFloat() / h.toFloat()) * (mh - 1)
            val y0 = my.toInt().coerceIn(0, mh - 1)
            val y1 = (y0 + 1).coerceAtMost(mh - 1)
            val wy = my - y0

            for (x in 0 until w) {
                val nx = x.toFloat() / w.toFloat()
                val mx = nx * (mw - 1)
                val x0 = mx.toInt().coerceIn(0, mw - 1)
                val x1 = (x0 + 1).coerceAtMost(mw - 1)
                val wx = mx - x0

                val c00 = rawConf[y0 * mw + x0]
                val c10 = rawConf[y0 * mw + x1]
                val c01 = rawConf[y1 * mw + x0]
                val c11 = rawConf[y1 * mw + x1]

                val top = c00 + (c10 - c00) * wx
                val bot = c01 + (c11 - c01) * wx
                var conf = top + (bot - top) * wy

                if (suppressRightChibi && nx > 0.77f && (y.toFloat() / h.toFloat()) > 0.30f) {
                    conf *= 0.15f
                }

                // Soft feathered edge alpha mapping: crisp opaque center, clean smooth edges
                val alphaFactor = ((conf - 0.34f) / 0.42f).coerceIn(0f, 1f)
                val smoothAlpha = (alphaFactor * alphaFactor * (3f - 2f * alphaFactor) * 255f).toInt().coerceIn(0, 255)
                val px = pixels[y * w + x]
                pixels[y * w + x] = (smoothAlpha shl 24) or (px and 0x00FFFFFF)
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun estimateHeadAnchor(bmp: Bitmap): Pair<Float, Float> {
        val w = bmp.width
        val h = bmp.height
        val rowPixels = IntArray(w)
        var minY = -1
        var xSum = 0L
        var cnt = 0L

        for (y in (h * 0.04f).toInt() until (h * 0.45f).toInt()) {
            bmp.getPixels(rowPixels, 0, w, 0, y, w, 1)
            var rowHits = 0
            var rowX = 0L
            for (x in (w * 0.20f).toInt() until (w * 0.78f).toInt()) {
                if (((rowPixels[x] ushr 24) and 0xFF) > 140) {
                    rowHits++
                    rowX += x.toLong()
                }
            }
            if (rowHits >= max(4, w / 28)) {
                if (minY < 0) minY = y
                if (y <= minY + (h * 0.18f).toInt()) {
                    xSum += rowX
                    cnt += rowHits.toLong()
                }
            }
        }
        val cx = if (cnt > 0L) (xSum.toFloat() / cnt.toFloat()) / w.toFloat() else 0.50f
        val topY = if (minY >= 0) minY.toFloat() / h.toFloat() else 0.08f
        return cx to topY
    }

    @Suppress("DEPRECATION")
    private fun saveTransparentWebp(bmp: Bitmap, file: File) {
        runCatching {
            file.outputStream().use { fos ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    bmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, fos)
                } else {
                    bmp.compress(Bitmap.CompressFormat.WEBP, 90, fos)
                }
            }
        }
    }
}
