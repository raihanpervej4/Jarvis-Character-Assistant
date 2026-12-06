package com.jarvis.assistant.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Clean HTTP + SSE client for FreeModel (`https://freemodel.in/v1`) and
 * any Custom OpenAI-Compatible Chat Completions endpoint.
 * Never logs API keys or credentials.
 */
object OpenAiCompatibleClient {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun normalizeAndValidateBaseUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
            if ((scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()) {
                trimmed
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun testConnection(baseUrl: String, apiKey: String, modelId: String): AiConnectionTestResult {
        val normalizedUrl = normalizeAndValidateBaseUrl(baseUrl)
            ?: return AiConnectionTestResult(false, 0L, emptyList(), "Invalid API Base URL. Use https://...")
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return AiConnectionTestResult(false, 0L, emptyList(), "API Key cannot be empty.")
        }

        val start = System.currentTimeMillis()
        return try {
            val modelsReq = Request.Builder()
                .url("$normalizedUrl/models")
                .addHeader("Authorization", "Bearer $cleanKey")
                .addHeader("Accept", "application/json")
                .get()
                .build()

            client.newCall(modelsReq).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                val bodyStr = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val models = parseModelsList(bodyStr)
                    val msg = if (models.isNotEmpty()) {
                        "Connected (${elapsed}ms) • ${models.size} models available"
                    } else {
                        "Connected (${elapsed}ms)"
                    }
                    return AiConnectionTestResult(true, elapsed, models, msg)
                }
                if (resp.code == 401 || resp.code == 403) {
                    return AiConnectionTestResult(false, elapsed, emptyList(), "Authentication failed (HTTP ${resp.code}). Check API key.")
                }
            }

            // Fallback verification via a tiny chat completion request when /models is not exposed.
            val probeModel = modelId.trim().ifBlank { "gpt-4o-mini" }
            val probePayload = JSONObject().apply {
                put("model", probeModel)
                put("max_tokens", 8)
                put("stream", false)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", "ping")
                    })
                })
            }
            val chatReq = Request.Builder()
                .url("$normalizedUrl/chat/completions")
                .addHeader("Authorization", "Bearer $cleanKey")
                .addHeader("Content-Type", "application/json")
                .post(probePayload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(chatReq).execute().use { chatResp ->
                val elapsed = System.currentTimeMillis() - start
                val chatBody = chatResp.body?.string().orEmpty()
                if (chatResp.isSuccessful) {
                    AiConnectionTestResult(true, elapsed, emptyList(), "Connected (${elapsed}ms) • Model ready")
                } else {
                    val apiErr = extractErrorMessage(chatBody)
                    AiConnectionTestResult(
                        false,
                        elapsed,
                        emptyList(),
                        "HTTP ${chatResp.code}: ${apiErr.ifBlank { "Request rejected" }}"
                    )
                }
            }
        } catch (e: Exception) {
            AiConnectionTestResult(false, 0L, emptyList(), "Connection error: ${e.message ?: "Network failure"}")
        }
    }

    fun chatCompletion(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        providerDisplayName: String,
        request: AiChatRequest,
        onDelta: (String) -> Unit = {}
    ): AiChatResult {
        val normalizedUrl = normalizeAndValidateBaseUrl(baseUrl)
            ?: return AiChatResult(false, "", providerDisplayName, modelId, "Invalid API base URL.")
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return AiChatResult(false, "", providerDisplayName, modelId, "$providerDisplayName API key is missing.")
        }
        val effectiveModel = modelId.trim().ifBlank { "gpt-4o-mini" }

        val messages = JSONArray().apply {
            if (request.systemPrompt.isNotBlank()) {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", request.systemPrompt)
                })
            }
            for ((u, a) in request.history.takeLast(8)) {
                if (u.isNotBlank()) {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", u)
                    })
                }
                if (a.isNotBlank()) {
                    put(JSONObject().apply {
                        put("role", "assistant")
                        put("content", a)
                    })
                }
            }
            put(JSONObject().apply {
                put("role", "user")
                put("content", request.userMessage)
            })
        }

        val payload = JSONObject().apply {
            put("model", effectiveModel)
            put("messages", messages)
            put("temperature", request.temperature.toDouble())
            put("stream", request.stream)
        }

        val httpReq = Request.Builder()
            .url("$normalizedUrl/chat/completions")
            .addHeader("Authorization", "Bearer $cleanKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", if (request.stream) "text/event-stream, application/json" else "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            client.newCall(httpReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    val errDetail = extractErrorMessage(errBody)
                    return AiChatResult(
                        false,
                        "",
                        providerDisplayName,
                        effectiveModel,
                        "HTTP ${resp.code}: ${errDetail.ifBlank { resp.message }}"
                    )
                }

                val contentType = resp.header("Content-Type")?.lowercase().orEmpty()
                val body = resp.body ?: return AiChatResult(false, "", providerDisplayName, effectiveModel, "Empty response.")

                if (request.stream && contentType.contains("text/event-stream")) {
                    val fullText = StringBuilder()
                    BufferedReader(InputStreamReader(body.byteStream())).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val trimmed = line!!.trim()
                            if (!trimmed.startsWith("data:")) continue
                            val data = trimmed.removePrefix("data:").trim()
                            if (data == "[DONE]") break
                            val deltaText = parseSseDelta(data)
                            if (deltaText.isNotEmpty()) {
                                fullText.append(deltaText)
                                onDelta(fullText.toString())
                            }
                        }
                    }
                    val finalStr = fullText.toString().trim()
                    if (finalStr.isBlank()) {
                        AiChatResult(false, "", providerDisplayName, effectiveModel, "No response tokens received.")
                    } else {
                        AiChatResult(true, finalStr, providerDisplayName, effectiveModel)
                    }
                } else {
                    val rawJson = body.string()
                    val text = parseStandardCompletion(rawJson)
                    if (text.isBlank()) {
                        AiChatResult(false, "", providerDisplayName, effectiveModel, "Empty model response.")
                    } else {
                        onDelta(text)
                        AiChatResult(true, text, providerDisplayName, effectiveModel)
                    }
                }
            }
        } catch (e: Exception) {
            AiChatResult(false, "", providerDisplayName, effectiveModel, e.message ?: "Request failed")
        }
    }

    private fun parseModelsList(raw: String): List<String> {
        return try {
            val root = JSONObject(raw)
            val data = root.optJSONArray("data") ?: return emptyList()
            val out = ArrayList<String>(data.length())
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id")?.trim().orEmpty()
                if (id.isNotBlank()) out.add(id)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseSseDelta(jsonChunk: String): String {
        return try {
            val root = JSONObject(jsonChunk)
            val choices = root.optJSONArray("choices") ?: return ""
            val choice0 = choices.optJSONObject(0) ?: return ""
            val delta = choice0.optJSONObject("delta")
            if (delta != null && delta.has("content")) {
                delta.optString("content", "")
            } else {
                choice0.optJSONObject("message")?.optString("content", "") ?: ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun parseStandardCompletion(raw: String): String {
        return try {
            val root = JSONObject(raw)
            val choices = root.optJSONArray("choices") ?: return ""
            choices.optJSONObject(0)?.optJSONObject("message")?.optString("content", "")?.trim() ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun extractErrorMessage(raw: String): String {
        if (raw.isBlank()) return ""
        return try {
            val root = JSONObject(raw)
            root.optJSONObject("error")?.optString("message")?.trim()
                ?: root.optString("message").trim()
        } catch (_: Exception) {
            raw.take(140)
        }
    }
}
