package com.jarvis.assistant.creator

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.preferences.AppPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class CreatorImageResult(
    val success: Boolean,
    val bitmap: Bitmap? = null,
    val errorMessage: String? = null
)

data class CreatorTextResult(
    val success: Boolean,
    val text: String = "",
    val errorMessage: String? = null
)

/**
 * Uses the existing connected Google Gemini / AI Studio API key cleanly
 * for Content Creator Mode strategy generation and thumbnail/cover image generation.
 */
object CreatorImageGenerator {

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    fun generateTextStrategy(
        prompt: String,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): CreatorTextResult {
        val apiKey = prefs.apiKey.trim()
        if (apiKey.isBlank()) {
            return CreatorTextResult(false, errorMessage = "Google Gemini API key not configured. Enter your key in Settings → Gemini Live API & Model.")
        }
        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", "You are a world-class Social Media Content Creator Strategist.")))
            })
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", prompt)))
            }))
        }
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optJSONObject("error")?.optString("message") }.getOrNull().orEmpty()
                    return CreatorTextResult(false, errorMessage = "Gemini HTTP ${resp.code}: ${err.ifBlank { resp.message }}")
                }
                val parts = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                val out = buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            append(parts.optJSONObject(i)?.optString("text").orEmpty())
                        }
                    }
                }.trim()
                if (out.isBlank()) CreatorTextResult(false, errorMessage = "Empty Gemini response.")
                else CreatorTextResult(true, text = out)
            }
        } catch (e: Exception) {
            CreatorTextResult(false, errorMessage = e.message ?: "Request failed")
        }
    }

    fun generateImage(
        prompt: String,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): CreatorImageResult {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) {
            return CreatorImageResult(false, errorMessage = "Enter a topic or visual description first.")
        }
        val apiKey = prefs.apiKey.trim()
        if (apiKey.isBlank()) {
            return CreatorImageResult(false, errorMessage = "Google Gemini API key not configured. Enter your key in Settings.")
        }

        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", "Generate a clean high-impact social media visual: $cleanPrompt")))
            }))
            put("generationConfig", JSONObject().apply {
                put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
            })
        }
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash-preview-image-generation:generateContent?key=$apiKey")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val parts = JSONObject(raw)
                        .optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val inline = parts.optJSONObject(i)?.optJSONObject("inlineData")
                            val b64 = inline?.optString("data").orEmpty()
                            if (b64.isNotBlank()) {
                                val bytes = Base64.decode(b64, Base64.DEFAULT)
                                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                if (bmp != null) return CreatorImageResult(true, bmp)
                            }
                        }
                    }
                }
                val err = runCatching { JSONObject(raw).optJSONObject("error")?.optString("message") }.getOrNull().orEmpty()
                CreatorImageResult(
                    success = false,
                    errorMessage = "Image generation unavailable on current Gemini key/plan (HTTP ${resp.code}): ${err.ifBlank { resp.message }}"
                )
            }
        } catch (e: Exception) {
            CreatorImageResult(false, errorMessage = e.message ?: "Image request failed")
        }
    }

    fun saveBitmapToDownloads(context: Context, bmp: Bitmap, prefix: String = "myra_creator"): String? {
        val name = "${prefix}_${System.currentTimeMillis()}.png"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "image/png")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    return "Downloads/$name"
                }
            }
            val file = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name)
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            file.absolutePath
        } catch (_: Exception) {
            null
        }
    }
}
