package com.jarvis.assistant.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.SpeechCoordinator
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.util.PromptGenerator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Centralized ModeManager guaranteeing strict per-mode isolation:
 * - Only ONE personality mode is active at any time.
 * - Switching modes immediately clears active conversation buffers & short-term memory,
 *   updates preferences & default voice, generates a clean isolated system prompt, and
 *   reinitializes any running live AI session cleanly without restarting the app.
 */
object ModeManager {

    private val _activeMode = MutableStateFlow(GeminiConstants.PERSONALITY_ASSISTANT)
    val activeMode: StateFlow<String> = _activeMode.asStateFlow()

    private val modeScopedHistory = ConcurrentHashMap<String, MutableList<Pair<String, String>>>()

    fun getActiveMode(prefs: AppPreferences = JarvisApp.instance.preferences): String {
        val current = prefs.personality.ifBlank { GeminiConstants.PERSONALITY_ASSISTANT }
        if (_activeMode.value != current) {
            _activeMode.value = current
        }
        return current
    }

    fun getScopedHistory(mode: String = getActiveMode()): List<Pair<String, String>> {
        return synchronized(modeScopedHistory) {
            modeScopedHistory[mode]?.toList() ?: emptyList()
        }
    }

    fun recordTurnForActiveMode(userText: String, assistantText: String, mode: String = getActiveMode()) {
        val u = userText.trim()
        val a = assistantText.trim()
        if (u.isBlank() && a.isBlank()) return
        synchronized(modeScopedHistory) {
            val list = modeScopedHistory.getOrPut(mode) { mutableListOf() }
            list.add(u to a)
            if (list.size > 12) list.removeAt(0)
        }
    }

    fun clearModeContext(mode: String? = null) {
        synchronized(modeScopedHistory) {
            if (mode == null) modeScopedHistory.clear() else modeScopedHistory.remove(mode)
        }
    }

    fun buildIsolatedSystemPrompt(
        prefs: AppPreferences = JarvisApp.instance.preferences,
        memoryContext: String = "",
        favoriteSong: String = "",
        isTorchOn: Boolean = false
    ): String {
        val active = getActiveMode(prefs)
        return PromptGenerator.generateSystemPrompt(
            personality = active,
            userName = prefs.userName,
            memoryContext = memoryContext,
            favoriteSong = favoriteSong,
            userBirthday = prefs.userBirthday,
            userLocation = prefs.userLocation,
            isTorchOn = isTorchOn,
            language = prefs.language,
            isSilentExecutionMode = prefs.isSilentExecutionMode,
            voice = prefs.voice,
            isEmotionalCryingVoice = prefs.isEmotionalCryingVoiceSelected,
            isSukunaVoice = prefs.isSukunaVoiceSelected
        )
    }

    fun switchMode(
        context: Context,
        newMode: String,
        updateDefaultVoice: Boolean = true,
        speakConfirmation: Boolean = false,
        restartLiveSession: Boolean = true
    ): String {
        val appCtx = context.applicationContext
        val prefs = try {
            (appCtx as? JarvisApp)?.preferences ?: AppPreferences(appCtx)
        } catch (_: Exception) {
            AppPreferences(appCtx)
        }

        val previousMode = prefs.personality
        val targetMode = canonicalizeMode(newMode)

        // 1. Stop any in-flight speech or audio from the previous mode immediately.
        SpeechCoordinator.stopAll()
        IndianFemaleVoiceSpeaker.stopSpeaking(stopElevenLabs = true)

        // 2. Clear previous mode's short-term context so zero instructions/tone bleed into the new mode.
        if (previousMode != targetMode) {
            clearModeContext(previousMode)
            try {
                (appCtx as? JarvisApp)?.memoryManager?.clearShortTermMemory()
            } catch (_: Exception) {}
        }

        // 3. Persist the single active mode and matching voice independently.
        prefs.personality = targetMode
        if (updateDefaultVoice) {
            prefs.voice = defaultVoiceForMode(targetMode)
            if (targetMode != GeminiConstants.PERSONALITY_GIRLFRIEND) {
                prefs.isStageVoiceSelected = false
                if (defaultVoiceForMode(targetMode) == "Fenrir" || defaultVoiceForMode(targetMode) == "Charon") {
                    prefs.isEmotionalCryingVoiceSelected = false
                }
            }
        }
        _activeMode.value = targetMode

        val confirmation = confirmationMessageForMode(targetMode)

        // 4. Reinitialize running live session immediately with zero stale systemInstruction.
        if (restartLiveSession && JarvisConversationService.isSessionOn.value) {
            val delayMs = if (speakConfirmation) 1800L else 120L
            Handler(Looper.getMainLooper()).postDelayed({
                if (JarvisConversationService.isSessionOn.value) {
                    JarvisConversationService.restartSession()
                }
            }, delayMs)
        }

        if (speakConfirmation && confirmation.isNotBlank()) {
            IndianFemaleVoiceSpeaker.speak(
                context = appCtx,
                utteranceId = "mode_switch_${System.currentTimeMillis()}",
                text = confirmation,
                languageCode = if (prefs.language.equals("English", true)) "en" else "hi",
                allowOverMusic = true,
                respectDnd = false
            )
        }

        return confirmation
    }

    fun defaultVoiceForMode(mode: String): String {
        return when (canonicalizeMode(mode)) {
            GeminiConstants.PERSONALITY_GIRLFRIEND,
            GeminiConstants.PERSONALITY_COMPANION -> "Aoede"
            GeminiConstants.PERSONALITY_ANGRY_GF,
            GeminiConstants.PERSONALITY_BOYFRIEND -> "Fenrir"
            GeminiConstants.PERSONALITY_CONTENT_CREATOR,
            GeminiConstants.PERSONALITY_ULTRA_ROAST,
            GeminiConstants.PERSONALITY_TECHGPT_X -> "Puck"
            else -> "Charon"
        }
    }

    fun canonicalizeMode(raw: String): String {
        val trimmed = raw.trim()
        return GeminiConstants.SUPPORTED_PERSONALITIES.firstOrNull {
            it.equals(trimmed, ignoreCase = true)
        } ?: when {
            trimmed.contains("creator", true) || trimmed.contains("youtube", true) -> GeminiConstants.PERSONALITY_CONTENT_CREATOR
            trimmed.contains("roast", true) || trimmed.contains("savage", true) || trimmed.contains("comedy", true) || trimmed.contains("joke", true) -> GeminiConstants.PERSONALITY_ULTRA_ROAST
            trimmed.contains("angry", true) -> GeminiConstants.PERSONALITY_ANGRY_GF
            trimmed.contains("girlfriend", true) || trimmed.contains("pari", true) -> GeminiConstants.PERSONALITY_GIRLFRIEND
            trimmed.contains("boyfriend", true) -> GeminiConstants.PERSONALITY_BOYFRIEND
            trimmed.contains("raihan", true) || trimmed.contains("techgpt", true) -> GeminiConstants.PERSONALITY_TECHGPT_X
            else -> GeminiConstants.PERSONALITY_ASSISTANT
        }
    }

    fun confirmationMessageForMode(mode: String): String {
        return when (canonicalizeMode(mode)) {
            GeminiConstants.PERSONALITY_ANGRY_GF ->
                "Waah, ab Angry Mode yaad aaya?! Thik hai, main Kabir abhi gussa hoon... zyada mazak mat banana mera, samjhe?!"
            GeminiConstants.PERSONALITY_GIRLFRIEND ->
                "Aww shona! Girlfriend Mode activate ho gaya hai. Ab bolo meri jaan, kya baat karni hai?"
            GeminiConstants.PERSONALITY_BOYFRIEND ->
                "Hey, Kabir Boyfriend Mode ready hai! Batao kya chal raha hai?"
            GeminiConstants.PERSONALITY_CONTENT_CREATOR ->
                "Content Creator Mode active! Main aapka YouTube, Instagram, Facebook aur viral content strategist ready hoon."
            GeminiConstants.PERSONALITY_TECHGPT_X ->
                "Raihan Official 7 Neural Core activated."
            GeminiConstants.PERSONALITY_ULTRA_ROAST ->
                "Arey Boss! Ultra Roast Mode chalu ho gaya hai! Ab sambhal kar baat kijiyega, aaj full comedy aur savage comebacks chalenge!"
            else ->
                "Boss, standard assistant mode activate ho gaya hai."
        }
    }
}
