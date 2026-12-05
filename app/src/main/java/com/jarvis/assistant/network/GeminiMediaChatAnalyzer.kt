package com.jarvis.assistant.network

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.util.PromptGenerator
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class MediaAnalysisResult(
    val success: Boolean,
    val fileName: String,
    val mediaKind: String, // "video" or "image"
    val replyText: String,
    val errorMessage: String? = null
)

/**
 * Multimodal Gemini 2.5 Flash analyzer for Chat screen video & photo uploads.
 * Streams full videos through Gemini Files API (observing both video frames and spoken audio),
 * with automatic keyframe extraction fallback via MediaMetadataRetriever for oversized/slow uploads.
 */
object GeminiMediaChatAnalyzer {

    private const val TAG = "GeminiMediaAnalyzer"
    private const val VISION_MODEL = "gemini-2.5-flash"
    private const val BASE_API = "https://generativelanguage.googleapis.com"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    suspend fun analyzeUri(
        context: Context,
        uri: Uri,
        userQuestion: String,
        onProgress: (String) -> Unit = {}
    ): MediaAnalysisResult {
        val ctx = context.applicationContext
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val apiKey = prefs?.apiKey?.trim().orEmpty()
        if (apiKey.isBlank()) {
            return MediaAnalysisResult(
                success = false,
                fileName = "attachment",
                mediaKind = "video",
                replyText = "",
                errorMessage = "Gemini API Key missing. Please set it in Settings."
            )
        }

        val mime = ctx.contentResolver.getType(uri)?.lowercase().orEmpty()
        val (fileName, fileSize) = queryFileMeta(ctx, uri)
        val isVideo = mime.startsWith("video/") ||
            fileName.endsWith(".mp4", true) ||
            fileName.endsWith(".mkv", true) ||
            fileName.endsWith(".mov", true) ||
            fileName.endsWith(".webm", true) ||
            fileName.endsWith(".3gp", true)

        val systemPersonaPrompt = try {
            val mem = JarvisApp.instance.memoryManager.getSystemPromptContext()
            PromptGenerator.generateSystemPrompt(
                personality = prefs?.personality.orEmpty(),
                userName = prefs?.userName.orEmpty(),
                memoryContext = mem,
                language = prefs?.language.orEmpty()
            )
        } catch (_: Exception) {
            "You are JARVIS, a natural emotional voice assistant."
        }

        val cleanQuestion = userQuestion.trim().ifBlank {
            if (isVideo) {
                "Watch every scene and listen to every word/sound in this uploaded video carefully. Tell me everything happening in it and respond naturally in my language & your active personality!"
            } else {
                "Look closely at everything in this photo and respond naturally in my language & your active personality!"
            }
        }

        if (!isVideo) {
            onProgress("Looking at photo...")
            val jpeg = encodeImageUriToJpeg(ctx, uri)
                ?: return MediaAnalysisResult(false, fileName, "image", "", "Could not read photo.")
            val reply = callGenerateContentInlineParts(
                apiKey = apiKey,
                systemInstruction = systemPersonaPrompt,
                userPrompt = cleanQuestion,
                inlineParts = listOf("image/jpeg" to jpeg)
            )
            return if (reply.isNotBlank()) {
                MediaAnalysisResult(true, fileName, "image", reply)
            } else {
                MediaAnalysisResult(false, fileName, "image", "", "Could not analyze photo.")
            }
        }

        // Video analysis: Primary Gemini Files API (watches visuals + hears full audio track)
        val effectiveMime = if (mime.startsWith("video/")) mime else "video/mp4"
        if (fileSize in 1..(300L * 1024L * 1024L)) {
            onProgress("Uploading video to JARVIS brain...")
            val uploaded = uploadViaGeminiResumableFilesApi(ctx, uri, fileName, effectiveMime, fileSize, apiKey)
            if (uploaded != null) {
                val (fileNameRemote, fileUriRemote) = uploaded
                onProgress("Watching video & listening to audio...")
                val active = waitUntilFileActive(fileNameRemote, apiKey)
                if (active) {
                    val reply = callGenerateContentFileUri(
                        apiKey = apiKey,
                        systemInstruction = systemPersonaPrompt,
                        userPrompt = cleanQuestion,
                        mimeType = effectiveMime,
                        fileUri = fileUriRemote
                    )
                    deleteRemoteFileQuietly(fileNameRemote, apiKey)
                    if (reply.isNotBlank()) {
                        return MediaAnalysisResult(true, fileName, "video", reply)
                    }
                } else {
                    deleteRemoteFileQuietly(fileNameRemote, apiKey)
                }
            }
        }

        // Fallback: Extract 8 representative video frames locally so visuals are still analyzed reliably
        onProgress("Analyzing video frames...")
        val frames = extractVideoKeyframesJpeg(ctx, uri, maxFrames = 8)
        if (frames.isEmpty()) {
            return MediaAnalysisResult(false, fileName, "video", "", "Could not upload or read frames from this video.")
        }
        val framePrompt = "$cleanQuestion\n(Note: Here are chronological keyframes extracted across the video so you can see everything that happens.)"
        val reply = callGenerateContentInlineParts(
            apiKey = apiKey,
            systemInstruction = systemPersonaPrompt,
            userPrompt = framePrompt,
            inlineParts = frames.map { "image/jpeg" to it }
        )
        return if (reply.isNotBlank()) {
            MediaAnalysisResult(true, fileName, "video", reply)
        } else {
            MediaAnalysisResult(false, fileName, "video", "", "Gemini could not generate a response for this video.")
        }
    }

    private fun queryFileMeta(context: Context, uri: Uri): Pair<String, Long> {
        var name = "video_${System.currentTimeMillis()}.mp4"
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: name
                    if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                }
            }
        }
        if (size <= 0L) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0L) size = afd.length
                }
            }
        }
        return name to size
    }

    private fun uploadViaGeminiResumableFilesApi(
        context: Context,
        uri: Uri,
        displayName: String,
        mimeType: String,
        byteLength: Long,
        apiKey: String
    ): Pair<String, String>? {
        return try {
            val initBody = JSONObject().apply {
                put("file", JSONObject().apply {
                    put("display_name", displayName)
                })
            }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

            val initReq = Request.Builder()
                .url("$BASE_API/upload/v1beta/files?key=$apiKey")
                .addHeader("X-Goog-Upload-Protocol", "resumable")
                .addHeader("X-Goog-Upload-Command", "start")
                .addHeader("X-Goog-Upload-Header-Content-Length", byteLength.toString())
                .addHeader("X-Goog-Upload-Header-Content-Type", mimeType)
                .post(initBody)
                .build()

            val uploadUrl = client.newCall(initReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Files API start failed: HTTP ${resp.code}")
                    return null
                }
                resp.header("X-Goog-Upload-URL")
            } ?: return null

            val streamBody = object : RequestBody() {
                override fun contentType() = mimeType.toMediaType()
                override fun contentLength(): Long = byteLength
                override fun writeTo(sink: BufferedSink) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            sink.write(buffer, 0, read)
                        }
                    } ?: throw IllegalStateException("Cannot open input stream for $uri")
                }
            }

            val uploadReq = Request.Builder()
                .url(uploadUrl)
                .addHeader("Content-Length", byteLength.toString())
                .addHeader("X-Goog-Upload-Offset", "0")
                .addHeader("X-Goog-Upload-Command", "upload, finalize")
                .post(streamBody)
                .build()

            client.newCall(uploadReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Files API upload failed: HTTP ${resp.code} ${raw.take(200)}")
                    return null
                }
                val fileObj = JSONObject(raw).optJSONObject("file") ?: return null
                val remoteName = fileObj.optString("name", "")
                val remoteUri = fileObj.optString("uri", "")
                if (remoteName.isBlank() || remoteUri.isBlank()) null else (remoteName to remoteUri)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Resumable video upload error: ${e.message}")
            null
        }
    }

    private fun waitUntilFileActive(remoteName: String, apiKey: String): Boolean {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 45_000L) {
            try {
                val req = Request.Builder()
                    .url("$BASE_API/v1beta/$remoteName?key=$apiKey")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return false
                    val state = JSONObject(resp.body?.string().orEmpty()).optString("state", "")
                    if (state.equals("ACTIVE", ignoreCase = true)) return true
                    if (state.equals("FAILED", ignoreCase = true)) return false
                }
                Thread.sleep(1500L)
            } catch (_: Exception) {
                return false
            }
        }
        return false
    }

    private fun deleteRemoteFileQuietly(remoteName: String, apiKey: String) {
        try {
            val req = Request.Builder()
                .url("$BASE_API/v1beta/$remoteName?key=$apiKey")
                .delete()
                .build()
            client.newCall(req).execute().close()
        } catch (_: Exception) {}
    }

    private fun callGenerateContentFileUri(
        apiKey: String,
        systemInstruction: String,
        userPrompt: String,
        mimeType: String,
        fileUri: String
    ): String {
        val parts = JSONArray().apply {
            put(JSONObject().put("fileData", JSONObject().apply {
                put("mimeType", mimeType)
                put("fileUri", fileUri)
            }))
            put(JSONObject().put("text", userPrompt))
        }
        return executeGenerateContent(apiKey, systemInstruction, parts)
    }

    private fun callGenerateContentInlineParts(
        apiKey: String,
        systemInstruction: String,
        userPrompt: String,
        inlineParts: List<Pair<String, ByteArray>>
    ): String {
        val parts = JSONArray().apply {
            for ((mime, bytes) in inlineParts) {
                put(JSONObject().put("inlineData", JSONObject().apply {
                    put("mimeType", mime)
                    put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                }))
            }
            put(JSONObject().put("text", userPrompt))
        }
        return executeGenerateContent(apiKey, systemInstruction, parts)
    }

    private fun executeGenerateContent(
        apiKey: String,
        systemInstruction: String,
        parts: JSONArray
    ): String {
        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            })
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", parts)
            }))
        }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

        val req = Request.Builder()
            .url("$BASE_API/v1beta/models/$VISION_MODEL:generateContent?key=$apiKey")
            .post(payload)
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.w(TAG, "generateContent HTTP ${resp.code}: ${raw.take(240)}")
                    return ""
                }
                val candidates = JSONObject(raw).optJSONArray("candidates") ?: return ""
                val first = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
                val sb = StringBuilder()
                for (i in 0 until first.length()) {
                    sb.append(first.optJSONObject(i)?.optString("text", "") ?: "")
                }
                sb.toString().trim()
            }
        } catch (e: Exception) {
            Log.w(TAG, "generateContent error: ${e.message}")
            ""
        }
    }

    private fun encodeImageUriToJpeg(context: Context, uri: Uri): ByteArray? {
        return try {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
            compressScaledJpeg(bmp, maxDim = 1280, quality = 82)
        } catch (_: Exception) {
            null
        }
    }

    private fun extractVideoKeyframesJpeg(context: Context, uri: Uri, maxFrames: Int): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (durationMs <= 0L) {
                retriever.frameAtTime?.let { out += compressScaledJpeg(it, maxDim = 720, quality = 75) }
                return out
            }
            val count = maxFrames.coerceIn(2, 8)
            for (i in 0 until count) {
                val us = ((durationMs * (i + 0.5) / count).toLong()) * 1000L
                val bmp = retriever.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (bmp != null) {
                    out += compressScaledJpeg(bmp, maxDim = 720, quality = 72)
                    bmp.recycle()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Keyframe extraction failed: ${e.message}")
        } finally {
            runCatching { retriever.release() }
        }
        return out
    }

    private fun compressScaledJpeg(bmp: Bitmap, maxDim: Int, quality: Int): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val scale = if (maxOf(w, h) > maxDim) maxDim.toFloat() / maxOf(w, h).toFloat() else 1f
        val target = if (scale < 1f) {
            Bitmap.createScaledBitmap(bmp, (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), true)
        } else {
            bmp
        }
        val baos = ByteArrayOutputStream()
        target.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        if (target !== bmp) target.recycle()
        return baos.toByteArray()
    }
}
