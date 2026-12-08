package com.jarvis.assistant.character

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.util.LruCache
import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlin.math.sqrt

/**
 * Memory-safe, cache-backed character bitmap loader supporting:
 * - APK assets & local imported files across any resolution / aspect ratio / EXIF orientation
 * - Native PNG alpha preservation (skips background removal when image already has clean transparency)
 * - Universal edge-connected uniform background removal (supports white, off-white, studio gray, black, or solid chroma backdrops)
 * - Video first-frame extraction for animated video templates
 * - Pure JVM-testable background keying method `removeUniformBorderBackground(src)`
 */
object CharacterBitmapLoader {

    private val memoryCache = object : LruCache<String, Bitmap>(28 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearMemoryCache() {
        memoryCache.evictAll()
    }

    fun loadSpriteBitmap(
        context: Context,
        template: CharacterTemplate,
        removeWhiteBackground: Boolean = true,
        maxDimensionPx: Int = 1150
    ): Bitmap? {
        val fileName = template.files.spriteFile.ifBlank { template.files.previewFile }
        val customPath = template.customization.customPreviewPath
        val key = "${template.id}|$fileName|$customPath|$maxDimensionPx|$removeWhiteBackground"
        memoryCache.get(key)?.let { if (!it.isRecycled) return it }

        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val lowMem = am?.isLowRamDevice == true
        val effectiveMax = if (lowMem) minOf(maxDimensionPx, 720) else maxDimensionPx

        // 1. Video preview frame extraction if preview points to .mp4/.webm/.mov
        val isVideoFile = customPath.isBlank() &&
            fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("mp4", "webm", "mov")
        if (isVideoFile) {
            val rawFrame = loadVideoFrame(appCtx, template, fileName, effectiveMax) ?: return null
            val cleaned = if (removeWhiteBackground && !hasExistingBorderTransparency(rawFrame)) {
                val cutout = removeUniformBorderBackground(rawFrame)
                if (cutout !== rawFrame) rawFrame.recycle()
                cutout
            } else rawFrame
            memoryCache.put(key, cleaned)
            return cleaned
        }

        // 2. Check disk cache for processed cutout PNG
        val cacheDir = File(appCtx.cacheDir, "char_cutout_v2").apply { mkdirs() }
        val safeId = key.hashCode().toUInt().toString(16)
        val cachedFile = File(cacheDir, "cutout_$safeId.png")
        if (removeWhiteBackground && cachedFile.exists() && cachedFile.length() > 512L) {
            runCatching {
                BitmapFactory.decodeFile(cachedFile.absolutePath)
            }.getOrNull()?.let { decoded ->
                memoryCache.put(key, decoded)
                return decoded
            }
        }

        // 3. Decode source bitmap safely with EXIF rotation + inSampleSize
        val rawBitmap = decodeSourceBitmap(appCtx, template, fileName, customPath, effectiveMax)
            ?: return null

        val finalBitmap = if (removeWhiteBackground && !hasExistingBorderTransparency(rawBitmap)) {
            val cutout = removeUniformBorderBackground(rawBitmap)
            if (cutout !== rawBitmap) {
                rawBitmap.recycle()
                runCatching {
                    cachedFile.outputStream().use { cutout.compress(Bitmap.CompressFormat.PNG, 95, it) }
                }
            }
            cutout
        } else {
            rawBitmap
        }

        memoryCache.put(key, finalBitmap)
        return finalBitmap
    }

    fun decodeFileForAnalysis(file: File, maxDimensionPx: Int = 720): Bitmap? {
        if (!file.exists()) return null
        val raw = decodeWithStream({ file.inputStream() }, maxDimensionPx, exifFile = file) ?: return null
        return if (!hasExistingBorderTransparency(raw)) removeUniformBorderBackground(raw) else raw
    }

    private fun loadVideoFrame(
        context: Context,
        template: CharacterTemplate,
        fileName: String,
        maxDim: Int
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (template.sourceType == CharacterSourceType.ASSET) {
                val assetPath = "${template.files.baseDirOrAssetFolder}/$fileName"
                context.assets.openFd(assetPath).use { afd ->
                    retriever.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            } else {
                val file = File(template.files.baseDirOrAssetFolder, fileName)
                retriever.setDataSource(file.absolutePath)
            }
            val frame = retriever.getFrameAtTime(300_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
                ?: return null
            if (maxOf(frame.width, frame.height) > maxDim) {
                val scale = maxDim.toFloat() / maxOf(frame.width, frame.height).toFloat()
                Bitmap.createScaledBitmap(
                    frame,
                    (frame.width * scale).toInt().coerceAtLeast(1),
                    (frame.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== frame) frame.recycle() }
            } else frame
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeSourceBitmap(
        context: Context,
        template: CharacterTemplate,
        fileName: String,
        customPath: String,
        maxDim: Int
    ): Bitmap? {
        if (customPath.isNotBlank()) {
            val f = File(customPath)
            if (f.exists()) {
                return decodeWithStream({ f.inputStream() }, maxDim, exifFile = f)
            }
        }
        return if (template.sourceType == CharacterSourceType.ASSET) {
            val assetPath = "${template.files.baseDirOrAssetFolder}/$fileName"
            decodeWithStream({ context.assets.open(assetPath) }, maxDim, exifFile = null)
        } else {
            val f = File(template.files.baseDirOrAssetFolder, fileName)
            if (!f.exists()) null else decodeWithStream({ f.inputStream() }, maxDim, exifFile = f)
        }
    }

    private fun decodeWithStream(openStream: () -> InputStream, maxDim: Int, exifFile: File?): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openStream().use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while ((bounds.outWidth / sample) > maxDim || (bounds.outHeight / sample) > maxDim) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            val decoded = openStream().use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
            applyExifIfNeeded(decoded, exifFile)
        } catch (_: Throwable) {
            null
        }
    }

    private fun applyExifIfNeeded(bmp: Bitmap, exifFile: File?): Bitmap {
        if (exifFile == null || !exifFile.exists()) return bmp
        return runCatching {
            val exif = ExifInterface(exifFile.absolutePath)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
                else -> return bmp
            }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
            if (rotated !== bmp) bmp.recycle()
            rotated
        }.getOrDefault(bmp)
    }

    /**
     * Checks if image already carries real border alpha transparency (e.g. cutout PNG / WebP).
     */
    fun hasExistingBorderTransparency(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w < 8 || h < 8) return false
        var transparentSamples = 0
        val stepX = maxOf(1, w / 8)
        val stepY = maxOf(1, h / 8)
        var total = 0
        for (x in 0 until w step stepX) {
            total += 2
            if (Color.alpha(bmp.getPixel(x, 0)) < 180) transparentSamples++
            if (Color.alpha(bmp.getPixel(x, h - 1)) < 180) transparentSamples++
        }
        for (y in 0 until h step stepY) {
            total += 2
            if (Color.alpha(bmp.getPixel(0, y)) < 180) transparentSamples++
            if (Color.alpha(bmp.getPixel(w - 1, y)) < 180) transparentSamples++
        }
        return total > 0 && transparentSamples.toFloat() / total.toFloat() >= 0.12f
    }

    /**
     * Smart exterior flood-fill background remover supporting:
     * - Solid white / off-white backdrops
     * - Solid dark / pure black studio backdrops (`#000000` - `#181818`)
     * - Uniform pastel / gray / chroma studio backdrops
     * Preserves internal details cleanly (eyes, white suits/shirts, hair highlights)
     * and aborts if background would remove > 88% of center subject area.
     */
    fun removeUniformBorderBackground(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 12 || h < 12) return src

        val total = w * h
        val pixels = IntArray(total)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val cleaned = removeUniformBorderBackgroundFromPixels(pixels, w, h) ?: return src
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(cleaned, 0, w, 0, 0, w, h)
        return out
    }

    internal fun removeUniformBorderBackgroundFromPixels(pixels: IntArray, w: Int, h: Int): IntArray? {
        val total = w * h
        // Sample border pixels along top, left, right edges
        val samplePixels = ArrayList<Int>(24)
        for (x in intArrayOf(2, w / 4, (w * 3) / 4, w - 3)) {
            samplePixels.add(pixels[2 * w + x.coerceIn(0, w - 1)])
        }
        for (y in intArrayOf(h / 4, h / 2, (h * 3) / 4)) {
            samplePixels.add(pixels[y * w + 2])
            samplePixels.add(pixels[y * w + (w - 3)])
        }

        // Group around dominant border color (must match at least 60% of sampled border points)
        var bestSeed = samplePixels.first()
        var bestMatches = 0
        for (cand in samplePixels) {
            val matches = samplePixels.count { colorDistance(cand, it) <= 34.0 }
            if (matches > bestMatches) {
                bestMatches = matches
                bestSeed = cand
            }
        }
        if (bestMatches < (samplePixels.size * 0.55f).toInt()) {
            return null // Natural complex scene background — do not cut blindly
        }

        // Compute average seed color among matching border samples
        var rSum = 0; var gSum = 0; var bSum = 0; var cnt = 0
        for (p in samplePixels) {
            if (colorDistance(bestSeed, p) <= 34.0) {
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
                cnt++
            }
        }
        val bgColor = if (cnt > 0) {
            (0xFF shl 24) or ((rSum / cnt) shl 16) or ((gSum / cnt) shl 8) or (bSum / cnt)
        } else bestSeed

        val threshold = 42.0
        val out = pixels.copyOf()
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0

        fun isBgPixel(px: Int): Boolean {
            val a = (px ushr 24) and 0xFF
            if (a < 32) return true
            return colorDistance(px, bgColor) <= threshold
        }

        fun enqueue(idx: Int) {
            if (!visited[idx] && isBgPixel(out[idx])) {
                visited[idx] = true
                queue[tail++] = idx
            }
        }

        for (x in 0 until w) {
            enqueue(x)
            enqueue((h - 1) * w + x)
        }
        for (y in 0 until h) {
            enqueue(y * w)
            enqueue(y * w + (w - 1))
        }

        if (tail == 0) return null

        while (head < tail) {
            val idx = queue[head++]
            out[idx] = out[idx] and 0x00FFFFFF
            val x = idx % w
            val y = idx / w
            if (x > 0) enqueue(idx - 1)
            if (x < w - 1) enqueue(idx + 1)
            if (y > 0) enqueue(idx - w)
            if (y < h - 1) enqueue(idx + w)
        }

        // Safety check: ensure we didn't remove almost the entire character (>= 12% opaque remains)
        val removedFraction = tail.toFloat() / total.toFloat()
        if (removedFraction < 0.02f || removedFraction > 0.90f) {
            return null
        }

        // 1px soft feather around boundary to eliminate harsh outline halos
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                if (visited[idx]) continue
                if (visited[idx - 1] || visited[idx + 1] || visited[idx - w] || visited[idx + w]) {
                    val px = out[idx]
                    val a = (px ushr 24) and 0xFF
                    val dist = colorDistance(px, bgColor)
                    if (dist < threshold * 1.65) {
                        val factor = ((dist - threshold * 0.7) / (threshold * 0.95)).coerceIn(0.25, 1.0)
                        val newA = (a * factor).toInt().coerceIn(32, a)
                        out[idx] = (newA shl 24) or (px and 0x00FFFFFF)
                    }
                }
            }
        }
        return out
    }

    private fun colorDistance(c1: Int, c2: Int): Double {
        val dr = ((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF)
        val dg = ((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF)
        val db = (c1 and 0xFF) - (c2 and 0xFF)
        return sqrt((dr * dr + dg * dg + db * db).toDouble())
    }
}
