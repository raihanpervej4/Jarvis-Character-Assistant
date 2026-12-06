package com.jarvis.assistant.ai

enum class AiProviderType {
    GEMINI,
    FREEMODEL,
    CUSTOM_OPENAI
}

data class AiProviderCapabilities(
    val supportsNativeLiveAudio: Boolean,
    val supportsVision: Boolean,
    val supportsToolCalling: Boolean,
    val supportsStreaming: Boolean
)

data class AiChatRequest(
    val systemPrompt: String,
    val userMessage: String,
    val history: List<Pair<String, String>> = emptyList(),
    val stream: Boolean = true,
    val temperature: Float = 0.7f
)

data class AiChatResult(
    val success: Boolean,
    val text: String,
    val providerName: String,
    val modelId: String,
    val errorMessage: String? = null
)

data class AiConnectionTestResult(
    val success: Boolean,
    val latencyMs: Long,
    val discoveredModels: List<String> = emptyList(),
    val statusMessage: String
)

object AiConnectorConstants {
    const val FREEMODEL_BASE_URL = "https://freemodel.in/v1"
    val FREEMODEL_SUGGESTED_MODELS = listOf(
        "gpt-4o-mini",
        "gpt-4o",
        "llama-3.3-70b-versatile",
        "deepseek-chat",
        "qwen-2.5-72b"
    )
    val CUSTOM_FORMATS = listOf(
        "OpenAI Chat Completions"
    )
}
