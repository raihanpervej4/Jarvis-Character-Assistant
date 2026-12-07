package com.jarvis.assistant.character

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.util.LruCache
import java.io.File
import java.io.InputStream
import java.util.Locale

/**
 * Memory-safe, cache-backed character bitmap loader supporting:
 * - APK assets & local imported files
 * - Video first-frame extraction for preview thumbnails
 * - Automatic low-RAM safe downsampling
 * - Fast corner-connected white-background transparency keying (cached on disk)
 */
object CharacterBitmapLoader {

    private val memoryCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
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
            return loadVideoFrame(appCtx, template, fileName, effectiveMax)?.also {
                memoryCache.put(key, it)
            }
        }

        // 2. Check disk cache for already-cutout PNG
        val cacheDir = File(appCtx.cacheDir, "char_cutout").apply { mkdirs() }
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

        // 3. Decode source bitmap safely with inSampleSize
        val rawBitmap = decodeSourceBitmap(appCtx, template, fileName, customPath, effectiveMax)
            ?: return null

        val finalBitmap = if (removeWhiteBackground && hasOpaqueWhiteCorners(rawBitmap)) {
            val cutout = keyOutEdgeConnectedWhite(rawBitmap)
            if (cutout !== rawBitmap) rawBitmap.recycle()
            runCatching {
                cachedFile.outputStream().use { cutout.compress(Bitmap.CompressFormat.PNG, 95, it) }
            }
            cutout
        } else {
            rawBitmap
        }

        memoryCache.put(key, finalBitmap)
        return finalBitmap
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
                return decodeWithStream({ f.inputStream() }, maxDim)
            }
        }
        return if (template.sourceType == CharacterSourceType.ASSET) {
            val assetPath = "${template.files.baseDirOrAssetFolder}/$fileName"
            decodeWithStream({ context.assets.open(assetPath) }, maxDim)
        } else {
            val f = File(template.files.baseDirOrAssetFolder, fileName)
            if (!f.exists()) null else decodeWithStream({ f.inputStream() }, maxDim)
        }
    }

    private fun decodeWithStream(openStream: () -> InputStream, maxDim: Int): Bitmap? {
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
            openStream().use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun hasOpaqueWhiteCorners(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w < 8 || h < 8) return false
        val corners = intArrayOf(
            bmp.getPixel(0, 0),
            bmp.getPixel(w - 1, 0),
            bmp.getPixel(0, h - 1),
            bmp.getPixel(w - 1, h - 1)
        )
        return corners.count { px ->
            Color.alpha(px) > 235 &&
                Color.red(px) >= 232 &&
                Color.green(px) >= 232 &&
                Color.blue(px) >= 232
        } >= 2
    }

    /**
     * Flood-fills only exterior pixels connected to borders that are near-white low-chroma,
     * preserving internal whites (shirts, eyes, socks, wraps) cleanly with soft edge feathering.
     */
    private fun keyOutEdgeConnectedWhite(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val total = w * h
        val pixels = IntArray(total)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val visited = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0

        fun isBgWhite(px: Int): Boolean {
            val a = (px ushr 24) and 0xFF
            if (a < 32) return true
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val lum = (r * 3 + g * 4 + b) ushr 3
            return lum >= 224 && (maxC - minC) <= 28
        }

        fun enqueueIfBg(idx: Int) {
            if (!visited[idx] && isBgWhite(pixels[idx])) {
                visited[idx] = true
                queue[tail++] = idx
            }
        }

        for (x in 0 until w) {
            enqueueIfBg(x)
            enqueueIfBg((h - 1) * w + x)
        }
        for (y in 0 until h) {
            enqueueIfBg(y * w)
            enqueueIfBg(y * w + (w - 1))
        }

        while (head < tail) {
            val idx = queue[head++]
            pixels[idx] = pixels[idx] and 0x00FFFFFF
            val x = idx % w
            val y = idx / w
            if (x > 0) enqueueIfBg(idx - 1)
            if (x < w - 1) enqueueIfBg(idx + 1)
            if (y > 0) enqueueIfBg(idx - w)
            if (y < h - 1) enqueueIfBg(idx + w)
        }

        // Feather 1px boundary pixels against white background to remove halo artifacts
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                if (visited[idx]) continue
                val nearBg = visited[idx - 1] || visited[idx + 1] || visited[idx - w] || visited[idx + w]
                if (nearBg) {
                    val px = pixels[idx]
                    val a = (px ushr 24) and 0xFF
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    val minC = minOf(r, g, b)
                    if (minC > 180) {
                        val newA = ((255 - minC) * a / 75).coerceIn(40, a)
                        pixels[idx] = (newA shl 24) or (px and 0x00FFFFFF)
                    }
                }
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }
}
