package com.jarvis.assistant.ui.design

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.util.LruCache
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.FileOutputStream

/**
 * Modular asset registry & memory-safe media loader for UI Design Studio
 * (`assets/characters/...` and `assets/video_ui/...`).
 */
object UiDesignRegistry {

    private const val CHARACTERS_JSON = "characters/character_config/characters.json"
    private const val PROFILES_JSON = "characters/animations/profiles.json"
    private const val VIDEOS_JSON = "video_ui/video_config/videos.json"

    private val gson = Gson()
    private val bitmapCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    @Volatile
    private var cachedCharacters: List<CharacterUiItem>? = null

    @Volatile
    private var cachedProfiles: Map<String, CharacterAnimProfile>? = null

    @Volatile
    private var cachedVideos: List<VideoUiItem>? = null

    fun getCharacters(context: Context): List<CharacterUiItem> {
        cachedCharacters?.let { return it }
        return try {
            val json = context.applicationContext.assets.open(CHARACTERS_JSON).bufferedReader().use { it.readText() }
            val type = object : TypeToken<List<CharacterUiItem>>() {}.type
            val list: List<CharacterUiItem> = gson.fromJson(json, type) ?: emptyList()
            cachedCharacters = list
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getAnimationProfile(context: Context, profileId: String): CharacterAnimProfile {
        val profiles = cachedProfiles ?: try {
            val json = context.applicationContext.assets.open(PROFILES_JSON).bufferedReader().use { it.readText() }
            val type = object : TypeToken<Map<String, CharacterAnimProfile>>() {}.type
            val map: Map<String, CharacterAnimProfile> = gson.fromJson(json, type) ?: emptyMap()
            cachedProfiles = map
            map
        } catch (_: Exception) {
            emptyMap()
        }
        return profiles[profileId] ?: CharacterAnimProfile()
    }

    fun getVideos(context: Context): List<VideoUiItem> {
        cachedVideos?.let { return it }
        return try {
            val json = context.applicationContext.assets.open(VIDEOS_JSON).bufferedReader().use { it.readText() }
            val type = object : TypeToken<List<VideoUiItem>>() {}.type
            val list: List<VideoUiItem> = gson.fromJson(json, type) ?: emptyList()
            cachedVideos = list
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun findCharacterById(context: Context, id: String): CharacterUiItem? {
        val list = getCharacters(context)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun findVideoById(context: Context, id: String): VideoUiItem? {
        val list = getVideos(context)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun loadCharacterBitmap(
        context: Context,
        assetPath: String,
        stripWhiteBackground: Boolean = false,
        maxDimension: Int = 1024
    ): Bitmap? {
        if (assetPath.isBlank()) return null
        val cacheKey = "char|$assetPath|$stripWhiteBackground|$maxDimension"
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        return try {
            val appCtx = context.applicationContext
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appCtx.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxSide / sample > maxDimension) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var decoded = appCtx.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null

            if (stripWhiteBackground) {
                decoded = removeOuterWhiteBackdrop(decoded)
            }
            bitmapCache.put(cacheKey, decoded)
            decoded
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Removes ONLY connected outer pure-white studio backdrop pixels starting from image borders
     * via BFS flood fill so inner white clothing details remain 100% intact.
     */
    private fun removeOuterWhiteBackdrop(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0

        fun isWhite(px: Int): Boolean {
            val a = (px ushr 24) and 0xFF
            if (a < 20) return true
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            return r >= 240 && g >= 240 && b >= 240
        }

        fun enqueueIfWhite(idx: Int) {
            if (!visited[idx] && isWhite(pixels[idx])) {
                visited[idx] = true
                queue[tail++] = idx
            }
        }

        for (x in 0 until w) {
            enqueueIfWhite(x)
            enqueueIfWhite((h - 1) * w + x)
        }
        for (y in 0 until h) {
            enqueueIfWhite(y * w)
            enqueueIfWhite(y * w + (w - 1))
        }

        while (head < tail) {
            val idx = queue[head++]
            pixels[idx] = Color.TRANSPARENT
            val x = idx % w
            val y = idx / w
            if (x > 0) enqueueIfWhite(idx - 1)
            if (x < w - 1) enqueueIfWhite(idx + 1)
            if (y > 0) enqueueIfWhite(idx - w)
            if (y < h - 1) enqueueIfWhite(idx + w)
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    fun loadVideoThumbnail(context: Context, videoItem: VideoUiItem): Bitmap? {
        val cacheKey = "vthumb|${videoItem.id}"
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val retriever = MediaMetadataRetriever()
        return try {
            val appCtx = context.applicationContext
            var setOk = false
            try {
                appCtx.assets.openFd(videoItem.videoAsset).use { afd ->
                    retriever.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    setOk = true
                }
            } catch (_: Exception) {
                val cached = ensureCachedVideoFile(appCtx, videoItem.videoAsset)
                if (cached != null && cached.exists()) {
                    retriever.setDataSource(cached.absolutePath)
                    setOk = true
                }
            }
            if (!setOk) return null
            val frame = retriever.getFrameAtTime(600_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
            if (frame != null) {
                val scaled = Bitmap.createScaledBitmap(
                    frame,
                    360,
                    (frame.height * (360f / frame.width.coerceAtLeast(1))).toInt().coerceAtLeast(180),
                    true
                )
                if (scaled !== frame) frame.recycle()
                bitmapCache.put(cacheKey, scaled)
                scaled
            } else null
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    fun ensureCachedVideoFile(context: Context, assetPath: String): File? {
        return try {
            val dir = File(context.applicationContext.cacheDir, "ui_design_videos")
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, assetPath.replace("/", "_"))
            if (outFile.exists() && outFile.length() > 0L) return outFile
            context.applicationContext.assets.open(assetPath).use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
            outFile
        } catch (_: Exception) {
            null
        }
    }
}
