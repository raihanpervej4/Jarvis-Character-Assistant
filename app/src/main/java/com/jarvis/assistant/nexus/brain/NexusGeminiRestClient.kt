package com.jarvis.assistant.nexus.brain

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class NexusRestResponse(
    val success: Boolean,
    val text: String,
    val errorCode: String? = null,
    val errorMessage: String? = null
)

/**
 * Lightweight Gemini REST client reusing the configured Gemini API key
 * for Brain Engine text reasoning & memory-grounded Chat fallback when Live WebSocket isn't active.
 */
object NexusGeminiRestClient {

    private const val TAG = "NexusGeminiRest"
    private const val MODEL_REST = "gemini-2.5-flash"
    private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun generateReasoningReply(
        apiKey: String,
        systemInstruction: String,
        userPrompt: String
    ): NexusRestResponse {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return NexusRestResponse(false, "", errorCode = "API_KEY_MISSING", errorMessage = "API key is missing")
        }

        val bodyJson = JSONObject().apply {
            if (systemInstruction.isNotBlank()) {
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
                })
            }
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.7)
                put("maxOutputTokens", 512)
            })
        }

        val url = "$BASE_URL/$MODEL_REST:generateContent?key=$cleanKey"
        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val code = when (resp.code) {
                        400, 401, 403 -> "API_KEY_INVALID"
                        429 -> "RESOURCE_EXHAUSTED"
                        else -> "HTTP_${resp.code}"
                    }
                    Log.w(TAG, "Gemini REST failed (${resp.code}): ${raw.take(240)}")
                    NexusRestResponse(false, "", errorCode = code, errorMessage = "HTTP ${resp.code}")
                } else {
                    val root = JSONObject(raw)
                    val candidates = root.optJSONArray("candidates")
                    val parts = candidates?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    val sb = StringBuilder()
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val t = parts.optJSONObject(i)?.optString("text", "").orEmpty()
                            if (t.isNotBlank()) sb.append(t)
                        }
                    }
                    val reply = sb.toString().trim()
                    if (reply.isNotBlank()) {
                        NexusRestResponse(true, reply)
                    } else {
                        NexusRestResponse(false, "", errorCode = "EMPTY_RESPONSE", errorMessage = "Empty model output")
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Gemini REST exception: ${e.message}")
            NexusRestResponse(false, "", errorCode = "NETWORK_UNAVAILABLE", errorMessage = e.message)
        }
    }
}
