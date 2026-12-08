package com.jarvis.assistant.character

import com.jarvis.assistant.audio.AudioFrequencyData
import com.jarvis.assistant.data.model.ConversationState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Centralized Character State Engine coordinating:
 * - Conversation state <-> CharacterEngineState
 * - Emotion / expression selection strictly gated by active template capabilities
 * - Synchronized lip-sync visemes across PCM, ElevenLabs MP3, Gemini Native & Android TTS
 * - Instant conflict-free reset whenever audio finishes, is interrupted, or errors occur.
 */
object CharacterStateEngine {

    private val _engineState = MutableStateFlow(CharacterEngineState.IDLE)
    val engineState: StateFlow<CharacterEngineState> = _engineState.asStateFlow()

    private val _expression = MutableStateFlow(CharacterExpression.NEUTRAL)
    val expression: StateFlow<CharacterExpression> = _expression.asStateFlow()

    private val _visemeFrame = MutableStateFlow(VisemeFrame())
    val visemeFrame: StateFlow<VisemeFrame> = _visemeFrame.asStateFlow()

    private val _activeCharacterId = MutableStateFlow("myra_default")
    val activeCharacterId: StateFlow<String> = _activeCharacterId.asStateFlow()

    private val _supportedExpressions = MutableStateFlow(CharacterExpression.values().toSet())

    @Volatile
    private var lipSyncEnabled = true
    @Volatile
    private var lipSyncSensitivity = 1f
    @Volatile
    private var isSpeakingAudioActive = false

    fun applyActiveTemplate(template: CharacterTemplate) {
        _activeCharacterId.value = template.id
        _supportedExpressions.value = template.capabilities.supportedExpressions
        lipSyncEnabled = template.capabilities.supportsLipSync && template.customization.lipSyncEnabled
        lipSyncSensitivity = template.customization.lipSyncSensitivity.coerceIn(0.4f, 2.0f)

        val prefExp = template.customization.preferredExpression
        _expression.value = filterSupportedExpression(prefExp)
    }

    fun onConversationStateChanged(
        convState: ConversationState,
        isSessionOn: Boolean,
        isMuted: Boolean,
        hasError: Boolean = false
    ) {
        val next = when {
            hasError -> CharacterEngineState.ERROR
            !isSessionOn || isMuted -> CharacterEngineState.IDLE
            convState == ConversationState.SPEAKING -> CharacterEngineState.SPEAKING
            convState == ConversationState.LISTENING -> CharacterEngineState.LISTENING
            convState == ConversationState.THINKING -> CharacterEngineState.THINKING
            else -> CharacterEngineState.IDLE
        }
        _engineState.value = next

        if (next != CharacterEngineState.SPEAKING && !isSpeakingAudioActive) {
            _visemeFrame.value = VisemeFrame()
        }

        val inferredExp = when (next) {
            CharacterEngineState.LISTENING -> CharacterExpression.LISTENING
            CharacterEngineState.THINKING, CharacterEngineState.PROCESSING -> CharacterExpression.THINKING
            CharacterEngineState.ERROR -> CharacterExpression.CONFUSED
            CharacterEngineState.HAPPY -> CharacterExpression.HAPPY
            CharacterEngineState.IDLE -> CharacterExpression.NEUTRAL
            CharacterEngineState.SPEAKING -> _expression.value.let {
                if (it == CharacterExpression.LISTENING || it == CharacterExpression.THINKING) {
                    CharacterExpression.NEUTRAL
                } else it
            }
        }
        _expression.value = filterSupportedExpression(inferredExp)
    }

    /**
     * Infers natural emotional expression from assistant response text while strictly
     * respecting the selected character's capability flags (never forces unsupported expressions).
     */
    fun inferExpressionFromText(text: String) {
        val lower = text.trim().lowercase()
        if (lower.isBlank()) return
        val candidate = when {
            lower.contains("sorry") || lower.contains("sad") || lower.contains("dukh") || lower.contains("afsos") ->
                CharacterExpression.SAD
            lower.contains("wow") || lower.contains("amazing") || lower.contains("incredible") || lower.contains("sach mein") || lower.contains("really?!") ->
                CharacterExpression.SURPRISED
            lower.contains("congrats") || lower.contains("awesome") || lower.contains("let's go") || lower.contains("fantastic") || lower.contains("yay") ->
                CharacterExpression.EXCITED
            lower.contains("happy") || lower.contains("love") || lower.contains("welcome") || lower.contains("glad") || lower.contains("shona") || lower.contains("jaan") || lower.contains("haha") ->
                CharacterExpression.HAPPY
            lower.contains("not sure") || lower.contains("confused") || lower.contains("check") || lower.contains("?") && lower.length < 80 ->
                CharacterExpression.CONFUSED
            else -> CharacterExpression.NEUTRAL
        }
        _expression.value = filterSupportedExpression(candidate)
    }

    fun setManualExpression(exp: CharacterExpression) {
        _expression.value = filterSupportedExpression(exp)
    }

    fun onPcmAudioFrame(freq: AudioFrequencyData) {
        if (!lipSyncEnabled || freq.amplitude <= 0.015f) {
            _visemeFrame.value = VisemeFrame()
            if (freq.amplitude <= 0.005f) {
                isSpeakingAudioActive = false
            }
            return
        }
        isSpeakingAudioActive = true
        _visemeFrame.value = VisemeLipSyncEngine.classifyPcmFrequency(freq, lipSyncSensitivity)
    }

    fun onSpeechAudioStarted(text: String? = null) {
        isSpeakingAudioActive = true
        _engineState.value = CharacterEngineState.SPEAKING
        if (!text.isNullOrBlank()) {
            inferExpressionFromText(text)
        }
    }

    fun onExternalVisemeFrame(frame: VisemeFrame) {
        if (!lipSyncEnabled) {
            _visemeFrame.value = VisemeFrame()
            return
        }
        isSpeakingAudioActive = true
        val boostedIntensity = (frame.intensity * lipSyncSensitivity).coerceIn(0f, 1f)
        _visemeFrame.value = frame.copy(intensity = boostedIntensity)
    }

    fun onSpeechAudioStopped() {
        isSpeakingAudioActive = false
        _visemeFrame.value = VisemeFrame()
        if (_engineState.value == CharacterEngineState.SPEAKING) {
            _engineState.value = CharacterEngineState.IDLE
        }
    }

    private fun filterSupportedExpression(candidate: CharacterExpression): CharacterExpression {
        val supported = _supportedExpressions.value
        if (supported.isEmpty()) return CharacterExpression.NEUTRAL
        if (candidate in supported) return candidate
        return when {
            CharacterExpression.NEUTRAL in supported -> CharacterExpression.NEUTRAL
            else -> supported.first()
        }
    }
}
