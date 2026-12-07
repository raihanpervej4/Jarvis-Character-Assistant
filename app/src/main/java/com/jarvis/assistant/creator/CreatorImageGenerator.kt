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
import com.jarvis.assistant.ai.AiConnectorConstants
import com.jarvis.assistant.ai.AiProviderManager
import com.jarvis.assistant.ai.AiProviderType
import com.jarvis.assistant.ai.OpenAiCompatibleClient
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
    val providerUsed: String = "",
    val errorMessage: String? = null
)

/**
 * Generates real thumbnails, Reels covers, and social graphics using the connected
 * AI provider's image generation endpoint (Google Gemini Image/Imagen or OpenAI-compatible Images API).
 * Never synthesizes fake placeholder images on error.
 */
object CreatorImageGenerator {

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    fun generateImage(
        prompt: String,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): CreatorImageResult {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) {
            return CreatorImageResult(false, errorMessage = "Enter a topic or visual description first.")
        }

        return when (AiProviderManager.getActiveProviderType(prefs)) {
            AiProviderType.GEMINI -> generateWithGemini(cleanPrompt, prefs.apiKey.trim())
            AiProviderType.FREEMODEL -> generateWithOpenAiImages(
                baseUrl = AiConnectorConstants.FREEMODEL_BASE_URL,
                apiKey = prefs.freeModelApiKey.trim(),
                providerName = "FreeModel AI",
                prompt = cleanPrompt
            )
            AiProviderType.CUSTOM_OPENAI -> {
                val base = OpenAiCompatibleClient.normalizeAndValidateBaseUrl(prefs.customAiBaseUrl)
                    ?: return CreatorImageResult(false, errorMessage = "Invalid Custom OpenAI Base URL.")
                generateWithOpenAiImages(
                    baseUrl = base,
                    apiKey = prefs.customAiApiKey.trim(),
                    providerName = prefs.customAiName.ifBlank { "Custom OpenAI API" },
                    prompt = cleanPrompt
                )
            }
        }
    }

    private fun generateWithGemini(prompt: String, apiKey: String): CreatorImageResult {
        if (apiKey.isBlank()) {
            return CreatorImageResult(false, errorMessage = "Google Gemini API key not configured.")
        }
        // Try Gemini 2.0 Flash Image Generation REST endpoint first (widely enabled on AI Studio keys).
        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", "Generate a clean high-impact social media visual: $prompt")))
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

        try {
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
                                if (bmp != null) {
                                    return CreatorImageResult(true, bmp, "Gemini Image Generation")
                                }
                            }
                        }
                    }
                }
                val err = runCatching {
                    JSONObject(raw).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty()
                return CreatorImageResult(
                    success = false,
                    providerUsed = "Google Gemini AI",
                    errorMessage = "Image generation unavailable on current Gemini key/plan (HTTP ${resp.code}): ${err.ifBlank { resp.message }}"
                )
            }
        } catch (e: Exception) {
            return CreatorImageResult(false, providerUsed = "Google Gemini AI", errorMessage = e.message ?: "Image request failed")
        }
    }

    private fun generateWithOpenAiImages(
        baseUrl: String,
        apiKey: String,
        providerName: String,
        prompt: String
    ): CreatorImageResult {
        if (apiKey.isBlank()) {
            return CreatorImageResult(false, errorMessage = "$providerName API key missing.")
        }
        val payload = JSONObject().apply {
            put("prompt", prompt)
            put("n", 1)
            put("size", "1024x1024")
            put("response_format", "b64_json")
        }
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/images/generations")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty()
                    return CreatorImageResult(
                        false,
                        providerUsed = providerName,
                        errorMessage = "$providerName /images/generations returned HTTP ${resp.code}: ${err.ifBlank { resp.message }}"
                    )
                }
                val data0 = JSONObject(raw).optJSONArray("data")?.optJSONObject(0)
                val b64 = data0?.optString("b64_json").orEmpty()
                if (b64.isNotBlank()) {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) return CreatorImageResult(true, bmp, providerName)
                }
                val imgUrl = data0?.optString("url").orEmpty()
                if (imgUrl.isNotBlank()) {
                    client.newCall(Request.Builder().url(imgUrl).get().build()).execute().use { imgResp ->
                        val imgBytes = imgResp.body?.bytes()
                        if (imgResp.isSuccessful && imgBytes != null) {
                            val bmp = BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size)
                            if (bmp != null) return CreatorImageResult(true, bmp, providerName)
                        }
                    }
                }
                CreatorImageResult(false, providerUsed = providerName, errorMessage = "Provider returned no image data.")
            }
        } catch (e: Exception) {
            CreatorImageResult(false, providerUsed = providerName, errorMessage = e.message ?: "Network error")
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
