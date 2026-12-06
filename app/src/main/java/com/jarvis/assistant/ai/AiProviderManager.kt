package com.jarvis.assistant.ai

import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.preferences.AppPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Centralized AI Brain Manager.
 * Guarantees mutually exclusive provider selection (only ONE AI provider is active at a time)
 * and routes requests across Google Gemini AI, FreeModel AI, or Custom OpenAI-Compatible APIs.
 */
object AiProviderManager {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val geminiRestClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun getActiveProviderType(prefs: AppPreferences = JarvisApp.instance.preferences): AiProviderType {
        return when (prefs.activeAiProvider.uppercase()) {
            "FREEMODEL" -> AiProviderType.FREEMODEL
            "CUSTOM_OPENAI" -> AiProviderType.CUSTOM_OPENAI
            else -> AiProviderType.GEMINI
        }
    }

    /** Mutual exclusion: activating one provider automatically turns all others OFF. */
    fun setActiveProvider(type: AiProviderType, prefs: AppPreferences = JarvisApp.instance.preferences) {
        prefs.activeAiProvider = when (type) {
            AiProviderType.GEMINI -> "GEMINI"
            AiProviderType.FREEMODEL -> "FREEMODEL"
            AiProviderType.CUSTOM_OPENAI -> "CUSTOM_OPENAI"
        }
    }

    fun getActiveProviderDisplayName(prefs: AppPreferences = JarvisApp.instance.preferences): String {
        return when (getActiveProviderType(prefs)) {
            AiProviderType.GEMINI -> "Google Gemini AI"
            AiProviderType.FREEMODEL -> "FreeModel AI"
            AiProviderType.CUSTOM_OPENAI -> prefs.customAiName.ifBlank { "Custom OpenAI API" }
        }
    }

    fun getActiveModelDisplay(prefs: AppPreferences = JarvisApp.instance.preferences): String {
        return when (getActiveProviderType(prefs)) {
            AiProviderType.GEMINI -> prefs.aiModel
            AiProviderType.FREEMODEL -> prefs.freeModelId.ifBlank { "gpt-4o-mini" }
            AiProviderType.CUSTOM_OPENAI -> prefs.customAiModelId.ifBlank { "gpt-4o-mini" }
        }
    }

    fun getActiveCapabilities(prefs: AppPreferences = JarvisApp.instance.preferences): AiProviderCapabilities {
        return when (getActiveProviderType(prefs)) {
            AiProviderType.GEMINI -> AiProviderCapabilities(
                supportsNativeLiveAudio = true,
                supportsVision = true,
                supportsToolCalling = true,
                supportsStreaming = true
            )
            AiProviderType.FREEMODEL, AiProviderType.CUSTOM_OPENAI -> AiProviderCapabilities(
                supportsNativeLiveAudio = false,
                supportsVision = false,
                supportsToolCalling = false,
                supportsStreaming = true
            )
        }
    }

    fun hasActiveCredentials(prefs: AppPreferences = JarvisApp.instance.preferences): Boolean {
        return when (getActiveProviderType(prefs)) {
            AiProviderType.GEMINI -> prefs.apiKey.isNotBlank()
            AiProviderType.FREEMODEL -> prefs.freeModelApiKey.isNotBlank()
            AiProviderType.CUSTOM_OPENAI ->
                OpenAiCompatibleClient.normalizeAndValidateBaseUrl(prefs.customAiBaseUrl) != null &&
                    prefs.customAiApiKey.isNotBlank()
        }
    }

    fun testGeminiConnection(apiKey: String): AiConnectionTestResult {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return AiConnectionTestResult(false, 0L, emptyList(), "Gemini API Key is empty.")
        }
        val start = System.currentTimeMillis()
        return try {
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models?key=$cleanKey")
                .get()
                .build()
            geminiRestClient.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                if (resp.isSuccessful) {
                    AiConnectionTestResult(true, elapsed, emptyList(), "Connected (${elapsed}ms) • Gemini ready")
                } else {
                    AiConnectionTestResult(false, elapsed, emptyList(), "HTTP ${resp.code}: Invalid key or network error")
                }
            }
        } catch (e: Exception) {
            AiConnectionTestResult(false, 0L, emptyList(), "Connection failed: ${e.message ?: "Network error"}")
        }
    }

    fun chat(
        request: AiChatRequest,
        prefs: AppPreferences = JarvisApp.instance.preferences,
        onDelta: (String) -> Unit = {}
    ): AiChatResult {
        return when (getActiveProviderType(prefs)) {
            AiProviderType.GEMINI -> chatViaGeminiRest(request, prefs, onDelta)
            AiProviderType.FREEMODEL -> OpenAiCompatibleClient.chatCompletion(
                baseUrl = AiConnectorConstants.FREEMODEL_BASE_URL,
                apiKey = prefs.freeModelApiKey,
                modelId = prefs.freeModelId.ifBlank { "gpt-4o-mini" },
                providerDisplayName = "FreeModel AI",
                request = request,
                onDelta = onDelta
            )
            AiProviderType.CUSTOM_OPENAI -> OpenAiCompatibleClient.chatCompletion(
                baseUrl = prefs.customAiBaseUrl,
                apiKey = prefs.customAiApiKey,
                modelId = prefs.customAiModelId.ifBlank { "gpt-4o-mini" },
                providerDisplayName = prefs.customAiName.ifBlank { "Custom OpenAI API" },
                request = request,
                onDelta = onDelta
            )
        }
    }

    private fun chatViaGeminiRest(
        request: AiChatRequest,
        prefs: AppPreferences,
        onDelta: (String) -> Unit
    ): AiChatResult {
        val apiKey = prefs.apiKey.trim()
        val model = "gemini-2.5-flash"
        if (apiKey.isBlank()) {
            return AiChatResult(false, "", "Google Gemini AI", model, "Gemini API Key missing.")
        }

        val contents = JSONArray().apply {
            for ((u, a) in request.history.takeLast(6)) {
                if (u.isNotBlank()) {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", u)))
                    })
                }
                if (a.isNotBlank()) {
                    put(JSONObject().apply {
                        put("role", "model")
                        put("parts", JSONArray().put(JSONObject().put("text", a)))
                    })
                }
            }
            put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", request.userMessage)))
            })
        }

        val payload = JSONObject().apply {
            if (request.systemPrompt.isNotBlank()) {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", request.systemPrompt)))
                })
            }
            put("contents", contents)
            put("generationConfig", JSONObject().put("temperature", request.temperature.toDouble()))
        }

        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            geminiRestClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return AiChatResult(false, "", "Google Gemini AI", model, "HTTP ${resp.code}: ${resp.message}")
                }
                val root = JSONObject(raw)
                val parts = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                val text = buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            append(parts.optJSONObject(i)?.optString("text").orEmpty())
                        }
                    }
                }.trim()
                if (text.isBlank()) {
                    AiChatResult(false, "", "Google Gemini AI", model, "Empty Gemini response.")
                } else {
                    onDelta(text)
                    AiChatResult(true, text, "Google Gemini AI", model)
                }
            }
        } catch (e: Exception) {
            AiChatResult(false, "", "Google Gemini AI", model, e.message ?: "Gemini request failed")
        }
    }
}
