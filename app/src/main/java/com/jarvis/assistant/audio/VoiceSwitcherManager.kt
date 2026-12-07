package com.jarvis.assistant.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker
import com.jarvis.assistant.data.preferences.AppPreferences
import java.util.Locale

data class VoiceChangeResult(
    val success: Boolean,
    val selectedVoice: String,
    val engine: String, // "gemini" or "elevenlabs"
    val restartedLiveSession: Boolean,
    val message: String
)

/**
 * Pure voice-resolution & cycling logic (unit-tested on JVM) + Android runtime
 * voice switching for both Gemini Live voices and ElevenLabs custom presets.
 */
object VoiceSwitcherManager {

    data class GeminiVoiceOption(
        val name: String,
        val gender: String, // "female" or "male"
        val description: String
    )

    val GEMINI_VOICE_OPTIONS = listOf(
        GeminiVoiceOption("Aoede", "female", "Sweet, warm female voice"),
        GeminiVoiceOption("Kore", "female", "Bright, friendly female voice"),
        GeminiVoiceOption("Zephyr", "female", "Soft, calm female voice"),
        GeminiVoiceOption("Puck", "male", "Smart, energetic voice"),
        GeminiVoiceOption("Charon", "male", "Deep, calm male voice"),
        GeminiVoiceOption("Fenrir", "male", "Bold, confident male voice")
    )

    sealed class TargetResolution {
        data class GeminiVoice(val option: GeminiVoiceOption) : TargetResolution()
        data class ElevenLabsPreset(val item: ElevenLabsVoiceItem) : TargetResolution()
        data class ToggleElevenLabs(val enable: Boolean) : TargetResolution()
        object CycleNext : TargetResolution()
        object ListVoices : TargetResolution()
    }

    fun resolveRequestedVoice(rawQuery: String, currentGeminiVoice: String): TargetResolution {
        val q = rawQuery.trim().lowercase(Locale.ROOT)
        if (q.isBlank() || q == "next" || q == "change" || q == "switch" || q == "random") {
            return TargetResolution.CycleNext
        }
        if (q.contains("list") || q.contains("available") || q.contains("options") || q.contains("kaun") || q.contains("kon kon")) {
            return TargetResolution.ListVoices
        }

        if (q.contains("elevenlabs") || q.contains("eleven labs") || q.contains("custom voice")) {
            val turnOff = q.contains("off") || q.contains("band") || q.contains("bondho") || q.contains("stop") || q.contains("disable")
            return TargetResolution.ToggleElevenLabs(!turnOff)
        }

        // 1. Exact Gemini Live voice match (Aoede, Kore, Zephyr, Puck, Charon, Fenrir)
        GEMINI_VOICE_OPTIONS.firstOrNull { q.contains(it.name.lowercase(Locale.ROOT)) }?.let {
            return TargetResolution.GeminiVoice(it)
        }

        // 1b. Match Emotional Female – Crying Voice & Sukuna Male Voice aliases
        val wantsCryingFemale = listOf("crying", "emotional female", "cry voice", "anika", "rona", "roti hui", "kanna")
            .any { q.contains(it) }
        if (wantsCryingFemale) {
            return TargetResolution.ElevenLabsPreset(ElevenLabsVoiceEngine.BUILTIN_FREE_PRESETS.first())
        }
        if (q.contains("sukuna")) {
            return TargetResolution.ElevenLabsPreset(
                ElevenLabsVoiceEngine.BUILTIN_FREE_PRESETS.first {
                    it.name.startsWith(ElevenLabsVoiceEngine.SUKUNA_VOICE_NAME, ignoreCase = true)
                }
            )
        }

        // 2. Match ElevenLabs free presets if user names one (Anika, Sarah, Aria, Rachel, Laura, Alice, Antoni, Charlie)
        ElevenLabsVoiceEngine.BUILTIN_FREE_PRESETS.firstOrNull { preset ->
            val shortName = preset.name.substringBefore(" ").lowercase(Locale.ROOT)
            q.contains(shortName)
        }?.let {
            return TargetResolution.ElevenLabsPreset(it)
        }

        // 3. Natural Gender / Style aliases
        val wantsFemale = listOf("female", "girl", "woman", "lady", "ladki", "mei", "meye", "sweet", "soft", "pari")
            .any { q.contains(it) }
        if (wantsFemale) {
            val females = GEMINI_VOICE_OPTIONS.filter { it.gender == "female" }
            val nextFemale = females.firstOrNull { !it.name.equals(currentGeminiVoice, ignoreCase = true) } ?: females.first()
            return TargetResolution.GeminiVoice(nextFemale)
        }

        val wantsMale = listOf("male", "boy", "man", "guy", "ladka", "chhele", "chele", "deep", "kabir", "jarvis")
            .any { q.contains(it) }
        if (wantsMale) {
            val males = GEMINI_VOICE_OPTIONS.filter { it.gender == "male" }
            val nextMale = males.firstOrNull { !it.name.equals(currentGeminiVoice, ignoreCase = true) } ?: males.first()
            return TargetResolution.GeminiVoice(nextMale)
        }

        return TargetResolution.CycleNext
    }

    fun nextGeminiVoice(current: String): GeminiVoiceOption {
        val idx = GEMINI_VOICE_OPTIONS.indexOfFirst { it.name.equals(current, ignoreCase = true) }
        return GEMINI_VOICE_OPTIONS[(idx + 1) % GEMINI_VOICE_OPTIONS.size]
    }

    fun applyVoiceCommand(
        context: Context,
        rawTarget: String,
        actionHint: String = "change",
        speakConfirmation: Boolean = true,
        delayRestartForLiveTool: Boolean = false
    ): VoiceChangeResult {
        val appContext = context.applicationContext
        val prefs = try {
            (appContext as? JarvisApp)?.preferences ?: AppPreferences(appContext)
        } catch (_: Exception) {
            AppPreferences(appContext)
        }

        val query = if (actionHint.equals("list", ignoreCase = true)) "list" else rawTarget
        val resolution = resolveRequestedVoice(query, prefs.voice)

        when (resolution) {
            is TargetResolution.ListVoices -> {
                val names = GEMINI_VOICE_OPTIONS.joinToString(", ") { "${it.name} (${it.gender})" }
                val msg = "Boss, mere paas Gemini voices hain: $names. Aur ElevenLabs mein Sarah, Aria, Rachel, Laura, Alice, Antoni, Charlie bhi hain. Kisi bhi voice ka naam boliye ya kahiye 'ladki ki aawaz lagao' / 'aawaz change karo'!"
                if (speakConfirmation) {
                    IndianFemaleVoiceSpeaker.speak(
                        context = appContext,
                        utteranceId = "voice_list_${System.currentTimeMillis()}",
                        text = msg,
                        languageCode = "hi",
                        allowOverMusic = true,
                        respectDnd = false
                    )
                }
                return VoiceChangeResult(true, prefs.voice, "gemini", false, msg)
            }

            is TargetResolution.ToggleElevenLabs -> {
                if (resolution.enable && prefs.elevenLabsApiKey.isBlank()) {
                    val msg = "Boss, ElevenLabs API key abhi Settings mein set nahi hai. Pehle Settings mein ElevenLabs key daal dijiye, ya main apni Aoede, Kore, Puck, Charon, Fenrir voices turant change kar sakti hoon."
                    return VoiceChangeResult(false, prefs.voice, "gemini", false, msg)
                }
                SpeechCoordinator.stopAll()
                prefs.elevenLabsEnabled = resolution.enable
                prefs.elevenLabsLiveEnabled = resolution.enable
                val willRestart = !resolution.enable && JarvisConversationService.isSessionOn.value
                if (willRestart) scheduleSessionRestart(delayRestartForLiveTool)
                val msg = if (resolution.enable) {
                    "Boss, ElevenLabs custom voice (${prefs.elevenLabsVoiceName.ifBlank { prefs.elevenLabsVoiceId }}) activate kar di hai!"
                } else {
                    "Boss, ElevenLabs off karke Gemini voice (${prefs.voice}) wapas lagaa di hai."
                }
                if (speakConfirmation) {
                    IndianFemaleVoiceSpeaker.speak(appContext, "voice_switch_${System.currentTimeMillis()}", msg, "hi", allowOverMusic = true, respectDnd = false)
                }
                return VoiceChangeResult(true, if (resolution.enable) prefs.elevenLabsVoiceName else prefs.voice, if (resolution.enable) "elevenlabs" else "gemini", willRestart, msg)
            }

            is TargetResolution.ElevenLabsPreset -> {
                val isCryingPreset = resolution.item.voiceId == ElevenLabsVoiceEngine.EMOTIONAL_CRYING_VOICE_ID &&
                    resolution.item.name.contains("Crying", ignoreCase = true)
                val isSukunaPreset = resolution.item.name.startsWith(ElevenLabsVoiceEngine.SUKUNA_VOICE_NAME, ignoreCase = true)
                if (prefs.elevenLabsApiKey.isBlank()) {
                    val fallbackOpt = when {
                        isSukunaPreset -> GEMINI_VOICE_OPTIONS.first { it.name == "Fenrir" }
                        resolution.item.name.contains("Male", true) -> GEMINI_VOICE_OPTIONS.first { it.name == "Charon" }
                        else -> GEMINI_VOICE_OPTIONS.first { it.name == "Aoede" }
                    }
                    prefs.voice = fallbackOpt.name
                    prefs.isEmotionalCryingVoiceSelected = isCryingPreset
                    prefs.isSukunaVoiceSelected = isSukunaPreset
                    val liveOn = JarvisConversationService.isSessionOn.value
                    if (liveOn) scheduleSessionRestart(delayRestartForLiveTool)
                    val msg = when {
                        isCryingPreset -> "Boss, Emotional Female – Crying Voice activate kar di hai (Gemini expressive voice fallback)."
                        isSukunaPreset -> "Boss, Sukuna Male Voice activate kar diya hai!"
                        else -> "Boss, ElevenLabs API key set nahi hone ki wajah se '${fallbackOpt.name}' voice lagaa di hai (${fallbackOpt.description})."
                    }
                    val chosenName = when {
                        isCryingPreset -> ElevenLabsVoiceEngine.EMOTIONAL_CRYING_VOICE_NAME
                        isSukunaPreset -> ElevenLabsVoiceEngine.SUKUNA_VOICE_NAME
                        else -> fallbackOpt.name
                    }
                    return VoiceChangeResult(true, chosenName, "gemini", liveOn, msg)
                }
                SpeechCoordinator.stopAll()
                prefs.isEmotionalCryingVoiceSelected = isCryingPreset
                prefs.isSukunaVoiceSelected = isSukunaPreset
                prefs.elevenLabsEnabled = true
                prefs.elevenLabsLiveEnabled = true
                prefs.elevenLabsVoiceId = resolution.item.voiceId
                prefs.elevenLabsVoiceName = resolution.item.name
                val msg = "Boss, '${resolution.item.name}' set kar di hai! Ab se isi aawaz mein baat karunga."
                if (speakConfirmation) {
                    IndianFemaleVoiceSpeaker.speak(appContext, "voice_el_${System.currentTimeMillis()}", msg, "hi", allowOverMusic = true, respectDnd = false)
                }
                return VoiceChangeResult(true, resolution.item.name, "elevenlabs", false, msg)
            }

            is TargetResolution.GeminiVoice, TargetResolution.CycleNext -> {
                if (prefs.elevenLabsEnabled && resolution is TargetResolution.CycleNext && prefs.elevenLabsApiKey.isNotBlank()) {
                    SpeechCoordinator.stopAll()
                    val presets = ElevenLabsVoiceEngine.BUILTIN_FREE_PRESETS
                    val curIdx = presets.indexOfFirst { it.voiceId == prefs.elevenLabsVoiceId }
                    val nextPreset = presets[(curIdx + 1) % presets.size]
                    prefs.elevenLabsVoiceId = nextPreset.voiceId
                    prefs.elevenLabsVoiceName = nextPreset.name
                    val msg = "Boss, ElevenLabs ki nayi voice '${nextPreset.name}' lagaa di hai!"
                    if (speakConfirmation) {
                        IndianFemaleVoiceSpeaker.speak(appContext, "voice_el_next_${System.currentTimeMillis()}", msg, "hi", allowOverMusic = true, respectDnd = false)
                    }
                    return VoiceChangeResult(true, nextPreset.name, "elevenlabs", false, msg)
                }

                // Switch Gemini Live voice cleanly
                SpeechCoordinator.stopAll()
                prefs.isEmotionalCryingVoiceSelected = false
                prefs.isSukunaVoiceSelected = false
                if (prefs.elevenLabsEnabled) {
                    prefs.elevenLabsLiveEnabled = false
                }
                val chosen = if (resolution is TargetResolution.GeminiVoice) {
                    resolution.option
                } else {
                    nextGeminiVoice(prefs.voice)
                }
                prefs.voice = chosen.name
                val liveOn = JarvisConversationService.isSessionOn.value
                if (liveOn) {
                    scheduleSessionRestart(delayRestartForLiveTool)
                }
                val msg = "Boss, voice change karke '${chosen.name}' (${chosen.description}) lagaa di hai!" +
                    if (liveOn) " Ek second mein nayi aawaz ke saath connect ho rahi hoon." else ""
                if (speakConfirmation) {
                    IndianFemaleVoiceSpeaker.speak(appContext, "voice_gemini_${System.currentTimeMillis()}", msg, "hi", allowOverMusic = true, respectDnd = false)
                }
                return VoiceChangeResult(true, chosen.name, "gemini", liveOn, msg)
            }
        }
    }

    fun applyPersonalityCommand(
        context: Context,
        personality: String,
        speakConfirmation: Boolean = true
    ): String {
        return com.jarvis.assistant.ai.ModeManager.switchMode(
            context = context,
            newMode = personality,
            updateDefaultVoice = true,
            speakConfirmation = speakConfirmation,
            restartLiveSession = true
        )
    }

    private fun scheduleSessionRestart(delayLongerForLiveReply: Boolean) {
        val delayMs = if (delayLongerForLiveReply) 2200L else 600L
        Handler(Looper.getMainLooper()).postDelayed({
            if (JarvisConversationService.isSessionOn.value) {
                JarvisConversationService.restartSession()
            }
        }, delayMs)
    }
}
