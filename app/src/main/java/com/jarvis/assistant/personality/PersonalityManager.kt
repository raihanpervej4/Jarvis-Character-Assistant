package com.jarvis.assistant.personality

import android.content.Context
import android.media.AudioManager
import android.telephony.TelephonyManager
import com.jarvis.assistant.ai.ConversationalEmotion
import com.jarvis.assistant.ai.HumanBehaviourEngine
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker
import com.jarvis.assistant.companion.SpeakResult
import com.jarvis.assistant.data.model.GeminiConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

/**
 * Permanent Always-Active MYRA Human Personality Coordinator.
 *
 * Operates automatically without requiring any mode toggle or manual switch:
 * - Orchestrates smart rotating startup & wake-word greetings ([GreetingManager])
 * - Continuously tracks mood, language cues, topics & incomplete sentences
 *   ([MoodContextAnalyzer], [ConversationContextManager])
 * - Handles natural context-aware silence check-ins ([SilenceDetectionManager])
 * - Enforces response variation & Hinglish (Latin script) formatting ([DialogueVariationManager])
 */
class PersonalityManager(
    private val store: PersonalityStore,
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
    private val hourProvider: () -> Int = { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
) {

    val moodAnalyzer = MoodContextAnalyzer()
    val variationManager = DialogueVariationManager(store)
    val greetingManager = GreetingManager(store)
    val contextManager = ConversationContextManager(store)
    val silenceDetectionManager = SilenceDetectionManager(contextManager, variationManager)

    private val _currentMood = MutableStateFlow(MoodState.NEUTRAL)
    val currentMood: StateFlow<MoodState> = _currentMood.asStateFlow()

    companion object {
        @Volatile
        private var sharedInstance: PersonalityManager? = null

        fun getInstance(context: Context): PersonalityManager {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: PersonalityManager(SharedPrefsPersonalityStore(context)).also {
                    sharedInstance = it
                }
            }
        }

        fun getIfInitialized(): PersonalityManager? = sharedInstance
    }

    /**
     * Automatically speaks ONE non-repeating startup greeting on fresh app launch.
     * Skips cleanly during Activity recreation, active sessions, phone calls, or media playback.
     */
    fun triggerAppLaunchGreetingIfAppropriate(
        context: Context,
        isRecreatedActivity: Boolean,
        activeLanguagePref: String = ""
    ): String? {
        if (isRecreatedActivity) return null
        if (JarvisConversationService.isSessionOn.value) return null
        if (isPhoneCallOrExternalMediaActive(context)) return null

        val lang = moodAnalyzer.detectLanguage("", activeLanguagePref)
        val greeting = greetingManager.nextGreetingIfAllowed(
            trigger = ActivationTrigger.APP_LAUNCH,
            hourOfDay = hourProvider(),
            nowMs = timeProvider(),
            language = lang,
            isRecreatedLifecycle = false
        ) ?: return null

        val spoke = IndianFemaleVoiceSpeaker.speak(
            context = context.applicationContext,
            utteranceId = "myra_startup_${System.currentTimeMillis()}",
            text = greeting,
            languageCode = lang.code,
            allowOverMusic = false,
            respectDnd = true,
            bypassBusyGuard = false
        )
        if (spoke == SpeakResult.QUEUED) {
            variationManager.recordSpokenResponse(greeting)
            return greeting
        }
        return null
    }

    /**
     * Picks ONE fresh Hinglish/contextual greeting when woken by wake-word standby or fresh wake trigger.
     */
    fun nextWakeWordGreeting(activeLanguagePref: String = ""): String? {
        val lang = contextManager.getPreferredLanguage().let {
            if (activeLanguagePref.equals("Bengali", ignoreCase = true)) ConversationLanguage.BENGALI
            else if (activeLanguagePref.equals("English", ignoreCase = true)) ConversationLanguage.ENGLISH
            else it
        }
        val line = greetingManager.nextGreetingIfAllowed(
            trigger = ActivationTrigger.WAKE_WORD,
            hourOfDay = hourProvider(),
            nowMs = timeProvider(),
            language = lang,
            isRecreatedLifecycle = false
        ) ?: return null
        variationManager.recordSpokenResponse(line)
        return line
    }

    fun onSessionStarted() {
        silenceDetectionManager.onSessionReset()
    }

    fun onUserUtterance(userText: String, activeLanguagePref: String = ""): MoodAnalysis {
        val analysis = moodAnalyzer.analyze(userText, activeLanguagePref)
        _currentMood.value = analysis.mood
        contextManager.recordUserUtterance(userText, analysis)
        silenceDetectionManager.onUserSpoke()
        syncToHumanBehaviourEngine(analysis.mood)
        return analysis
    }

    fun onAssistantUtterance(assistantText: String) {
        variationManager.recordSpokenResponse(assistantText)
    }

    fun checkSilenceFollowUp(
        nowMs: Long = timeProvider(),
        lastUserSpeechMs: Long,
        lastAssistantPlaybackEndMs: Long,
        isSessionOn: Boolean,
        isMicMuted: Boolean,
        isUserCurrentlySpeaking: Boolean,
        isAssistantSpeaking: Boolean,
        isAutonomousTaskRunning: Boolean,
        isPhoneCallActive: Boolean,
        isExternalMediaPlaying: Boolean,
        userRequestedQuiet: Boolean
    ): String? {
        return silenceDetectionManager.evaluateFollowUp(
            nowMs = nowMs,
            lastUserSpeechMs = lastUserSpeechMs,
            lastAssistantPlaybackEndMs = lastAssistantPlaybackEndMs,
            isSessionOn = isSessionOn,
            isMicMuted = isMicMuted,
            isUserCurrentlySpeaking = isUserCurrentlySpeaking,
            isAssistantSpeaking = isAssistantSpeaking,
            isAutonomousTaskRunning = isAutonomousTaskRunning,
            isPhoneCallActive = isPhoneCallActive,
            isExternalMediaPlaying = isExternalMediaPlaying,
            userRequestedQuiet = userRequestedQuiet,
            mood = _currentMood.value
        )
    }

    /**
     * Generates the always-active core MYRA personality directive embedded into the LLM/Live prompt.
     */
    fun buildAlwaysActivePromptBlock(
        activeLanguagePref: String = "",
        configuredUserName: String = "",
        activeModePersona: String = GeminiConstants.PERSONALITY_ASSISTANT
    ): String {
        val detectedLang = if (activeLanguagePref.equals("Bengali", ignoreCase = true)) {
            ConversationLanguage.BENGALI
        } else if (activeLanguagePref.equals("English", ignoreCase = true)) {
            ConversationLanguage.ENGLISH
        } else {
            contextManager.getPreferredLanguage()
        }

        val mood = _currentMood.value
        val addressRule = if (activeModePersona == GeminiConstants.PERSONALITY_GIRLFRIEND ||
            activeModePersona == GeminiConstants.PERSONALITY_ANGRY_GF ||
            activeModePersona == GeminiConstants.PERSONALITY_BOYFRIEND
        ) {
            "Follow active relationship mode's address rules while staying completely natural and human."
        } else {
            val preferred = configuredUserName.ifBlank { contextManager.getPreferredName() }
            "Naturally address the user as '$preferred' or warmly as 'Boss' — blend naturally into sentences without robotic repetition."
        }

        val languageRule = when (detectedLang) {
            ConversationLanguage.BENGALI ->
                "User is conversing in Bengali — reply naturally in conversational Bengali unless they switch back to Hindi/Hinglish or English."
            ConversationLanguage.ENGLISH ->
                "User is conversing in English — reply warmly in natural conversational English unless they switch back to Hinglish."
            ConversationLanguage.HINGLISH ->
                "PRIMARY LANGUAGE = HINGLISH (Hindi written strictly in English/Latin letters, e.g., 'Boss, aap kya karna chahte hain?', 'Raihan Sir, main aapki madad kar sakti hoon.'). NEVER output Hindi in Devanagari script (अ आ इ... FORBIDDEN!). Only switch to Bengali or English if the user explicitly speaks/asks in Bengali or English."
        }

        val moodGuidance = when (mood) {
            MoodState.HAPPY -> "User sounds cheerful (${mood.label}) — share genuine warmth, light enthusiasm, and conversational spark (e.g., 'Wah Boss! Aaj toh aap bahut khush lag rahe hain!')."
            MoodState.SAD -> "User may feel low (${mood.label}) — stay gentle, empathetic, and comforting without forcing positivity (e.g., 'Kya hua Raihan Sir? Agar batana chahein toh main sun rahi hoon.')."
            MoodState.ANGRY -> "User sounds frustrated (${mood.label}) — stay calm, patient, reassuring, and respectful (e.g., 'Sir, aaram se bataiye. Main aapki baat samajhne ki koshish karungi.')."
            MoodState.PLAYFUL -> "User is playful (${mood.label}) — enjoy light humor and warm wit naturally (e.g., 'Haha Boss! Aaj toh aap full masti ke mood mein hain!')."
            MoodState.BUSY -> "User is hurried/busy (${mood.label}) — stay crisp, brief, and helpful (e.g., 'Okay Boss! Main short mein batati hoon.')."
            MoodState.SERIOUS -> "User is focused/serious (${mood.label}) — stay composed, attentive, and practical (e.g., 'Samajh gayi Sir. Chaliye, is par dhyan se kaam karte hain.')."
            MoodState.NEUTRAL -> "Keep a relaxed, smart, friendly human flow; understand incomplete sentences seamlessly and ask meaningful brief follow-up questions."
        }

        val recentAvoid = variationManager.getRecentResponses().takeLast(6)
        val avoidBlock = if (recentAvoid.isNotEmpty()) {
            "\n- RECENT DIALOGUE HISTORY (DO NOT REPEAT): ${recentAvoid.joinToString(" | ")}"
        } else ""

        return """
[MYRA ALWAYS-ACTIVE HUMAN PERSONALITY ENGINE]:
- Core Nature: Natural, warm, sharp, mildly witty human-like companion who avoids stiff robotic templates, connects thoughts smoothly, and handles incomplete user sentences effortlessly.
- Address Style: $addressRule
- Language Rule: $languageRule
- Mood & Context Awareness: $moodGuidance
${contextManager.buildPromptSummary()}$avoidBlock
        """.trimIndent()
    }

    fun clearAllPersonalityData() {
        greetingManager.clearHistory()
        variationManager.clearHistory()
        contextManager.clearContext()
        silenceDetectionManager.onSessionReset()
        _currentMood.value = MoodState.NEUTRAL
    }

    private fun syncToHumanBehaviourEngine(mood: MoodState) {
        val mapped = when (mood) {
            MoodState.HAPPY -> ConversationalEmotion.HAPPY
            MoodState.SAD -> ConversationalEmotion.SAD
            MoodState.ANGRY -> ConversationalEmotion.FRUSTRATED
            MoodState.PLAYFUL -> ConversationalEmotion.TEASING
            MoodState.SERIOUS, MoodState.BUSY -> ConversationalEmotion.CURIOUS
            MoodState.NEUTRAL -> ConversationalEmotion.NEUTRAL
        }
        HumanBehaviourEngine.syncMoodState(mapped)
    }

    private fun isPhoneCallOrExternalMediaActive(context: Context): Boolean {
        return try {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            @Suppress("DEPRECATION")
            val inCall = tm?.callState != TelephonyManager.CALL_STATE_IDLE
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val mediaActive = am?.isMusicActive == true ||
                am?.mode == AudioManager.MODE_IN_CALL ||
                am?.mode == AudioManager.MODE_IN_COMMUNICATION
            inCall || mediaActive
        } catch (_: Exception) {
            false
        }
    }
}
