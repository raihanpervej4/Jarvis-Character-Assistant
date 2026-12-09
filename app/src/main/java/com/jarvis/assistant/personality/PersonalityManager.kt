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

    private val _preferredMood = MutableStateFlow(AssistantMood.AUTO)
    val preferredMood: StateFlow<AssistantMood> = _preferredMood.asStateFlow()

    private val _activeResponseMood = MutableStateFlow(AssistantMood.FRIENDLY)
    val activeResponseMood: StateFlow<AssistantMood> = _activeResponseMood.asStateFlow()

    private val _activeSessionPersonality = MutableStateFlow(GeminiConstants.PERSONALITY_ASSISTANT)
    val activeSessionPersonality: StateFlow<String> = _activeSessionPersonality.asStateFlow()

    private val _isSessionActivated = MutableStateFlow(false)
    val isSessionActivated: StateFlow<Boolean> = _isSessionActivated.asStateFlow()

    @Volatile
    private var lastGreetingSessionToken: String = ""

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

    fun setPreferredMood(moodKeyOrLabel: String) {
        val parsed = AssistantMood.fromKey(moodKeyOrLabel)
        _preferredMood.value = parsed
        val resolved = if (parsed == AssistantMood.AUTO) {
            moodAnalyzer.resolveResponseMood(AssistantMood.AUTO, _currentMood.value)
        } else {
            parsed
        }
        _activeResponseMood.value = resolved
        syncResponseMoodToBehaviourEngine(resolved)
    }

    /**
     * Initializes Personality & Mood cleanly upon explicit START activation (button or wake-word)
     * and generates ONE natural, non-repeating personalized greeting ready for immediate TTS playback.
     */
    fun activateOnSessionStart(
        personality: String,
        moodPref: String = "Auto",
        userName: String = "",
        languagePref: String = "",
        wakeTriggered: Boolean = false,
        sessionToken: String = "${System.currentTimeMillis()}"
    ): String? {
        val cleanPersona = personality.ifBlank { GeminiConstants.PERSONALITY_ASSISTANT }
        _activeSessionPersonality.value = cleanPersona

        if (userName.isNotBlank()) {
            contextManager.setPreferredName(userName)
        }
        silenceDetectionManager.onSessionReset()

        val chosenPref = AssistantMood.fromKey(moodPref)
        _preferredMood.value = chosenPref
        val initialResponseMood = if (chosenPref != AssistantMood.AUTO) {
            chosenPref
        } else {
            defaultMoodForPersonality(cleanPersona)
        }
        _activeResponseMood.value = initialResponseMood
        _isSessionActivated.value = true
        syncResponseMoodToBehaviourEngine(initialResponseMood)

        // Never duplicate greeting for the same activation token (e.g. mic mute/unmute or listen cycle)
        if (lastGreetingSessionToken == sessionToken && sessionToken.isNotBlank()) {
            return null
        }
        lastGreetingSessionToken = sessionToken

        val lang = moodAnalyzer.detectLanguage("", languagePref)
        val trigger = if (wakeTriggered) ActivationTrigger.WAKE_WORD else ActivationTrigger.START_BUTTON
        val baseGreeting = greetingManager.nextGreetingIfAllowed(
            trigger = trigger,
            hourOfDay = hourProvider(),
            nowMs = timeProvider(),
            language = lang,
            isRecreatedLifecycle = false
        )

        val personalized = personalizeGreeting(
            baseGreeting = baseGreeting,
            personality = cleanPersona,
            mood = initialResponseMood,
            userName = userName.ifBlank { contextManager.getPreferredName() },
            language = lang
        )
        if (personalized.isNotBlank()) {
            variationManager.recordSpokenResponse(personalized)
            return personalized
        }
        return null
    }

    fun deactivateSession() {
        _isSessionActivated.value = false
        lastGreetingSessionToken = ""
        silenceDetectionManager.onSessionReset()
    }

    fun onSessionStarted() {
        silenceDetectionManager.onSessionReset()
        _isSessionActivated.value = true
    }

    fun onUserUtterance(userText: String, activeLanguagePref: String = ""): MoodAnalysis {
        val analysis = moodAnalyzer.analyze(userText, activeLanguagePref)
        _currentMood.value = analysis.mood
        AssistantMood.detectExplicitCue(userText)?.let { _preferredMood.value = it }
        val nextRespMood = moodAnalyzer.resolveResponseMood(_preferredMood.value, analysis.mood, userText)
        _activeResponseMood.value = nextRespMood
        contextManager.recordUserUtterance(userText, analysis)
        silenceDetectionManager.onUserSpoke()
        syncToHumanBehaviourEngine(analysis.mood, nextRespMood)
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
        val lockedPersona = if (_isSessionActivated.value && _activeSessionPersonality.value.isNotBlank()) {
            _activeSessionPersonality.value
        } else {
            activeModePersona.ifBlank { GeminiConstants.PERSONALITY_ASSISTANT }
        }
        val activeMood = _activeResponseMood.value
        val addressRule = if (lockedPersona == GeminiConstants.PERSONALITY_GIRLFRIEND ||
            lockedPersona == GeminiConstants.PERSONALITY_ANGRY_GF ||
            lockedPersona == GeminiConstants.PERSONALITY_BOYFRIEND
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

        val responseMoodDirective = moodAnalyzer.moodPromptDirective(activeMood)
        return """
[MYRA ALWAYS-ACTIVE HUMAN PERSONALITY ENGINE]:
- Locked Active Personality Throughout Session: $lockedPersona (maintain this exact personality steadily on every turn until changed by the user).
- Active Response Mood: $responseMoodDirective
- Core Nature: Natural, warm, sharp, mildly witty human-like companion who avoids stiff robotic templates, connects thoughts smoothly, and handles incomplete user sentences effortlessly.
- Address Style: $addressRule
- Language Rule: $languageRule
- User Context & Mood Awareness: $moodGuidance
${contextManager.buildPromptSummary()}$avoidBlock
        """.trimIndent()
    }

    private fun defaultMoodForPersonality(persona: String): AssistantMood {
        return when (persona) {
            GeminiConstants.PERSONALITY_ULTRA_ROAST -> AssistantMood.FUNNY
            GeminiConstants.PERSONALITY_ANGRY_GF -> AssistantMood.SARCASTIC
            GeminiConstants.PERSONALITY_GIRLFRIEND, GeminiConstants.PERSONALITY_BOYFRIEND -> AssistantMood.CARING
            GeminiConstants.PERSONALITY_TECHGPT_X, GeminiConstants.PERSONALITY_PROFESSIONAL, GeminiConstants.PERSONALITY_FOCUS -> AssistantMood.SERIOUS
            else -> AssistantMood.FRIENDLY
        }
    }

    private fun personalizeGreeting(
        baseGreeting: String?,
        personality: String,
        mood: AssistantMood,
        userName: String,
        language: ConversationLanguage
    ): String {
        val addr = userName.ifBlank { "Raihan Sir" }
        when (personality) {
            GeminiConstants.PERSONALITY_GIRLFRIEND -> {
                return when (language) {
                    ConversationLanguage.BENGALI -> "হ্যালো জান... আমি তোমারই অপেক্ষা করছিলাম। কেমন আছো এখন?"
                    ConversationLanguage.ENGLISH -> "Hey jaan... I was waiting for you. How are you feeling right now?"
                    ConversationLanguage.HINGLISH -> "Hello jaan... main kab se aapka wait kar rahi thi. Kaise ho abhi?"
                }
            }
            GeminiConstants.PERSONALITY_ANGRY_GF -> {
                return when (language) {
                    ConversationLanguage.BENGALI -> "আচ্ছা, অবশেষে মনে পড়লো আমার কথা? বলো, কী দরকার এখন?"
                    ConversationLanguage.ENGLISH -> "Oh look who finally decided to start talking. What's up?"
                    ConversationLanguage.HINGLISH -> "Accha, finally yaad aa gayi aapko? Bataiye kya kaam hai abhi?"
                }
            }
            GeminiConstants.PERSONALITY_ULTRA_ROAST -> {
                return when (language) {
                    ConversationLanguage.BENGALI -> "আরে বস $addr! আজ আবার কী ধামাকা করতে এলে? বলো, শুনি!"
                    else -> "Arey $addr Boss! Aaj phir kya naya kaand karne ka mood hai? Bolo jaldi!"
                }
            }
        }

        if (!baseGreeting.isNullOrBlank()) {
            return when (mood) {
                AssistantMood.FUNNY -> "$baseGreeting Aaj kaam karte hain ya thodi masti?"
                AssistantMood.SARCASTIC -> "Lo ji $addr aa gaye! Boliye Boss, aaj kaunsa impossible kaam karwana hai?"
                AssistantMood.SERIOUS -> "Hello $addr. System ready hai—bataiye aaj kis topic par kaam karna hai?"
                AssistantMood.CARING -> "Hello $addr, sab theek hai na? Aaram se bataiye, aaj main aapki kya madad karoon?"
                AssistantMood.PLAYFUL -> "Yay $addr! Chaliye shuru karte hain—aaj kuch interesting karte hain!"
                else -> baseGreeting
            }
        }
        return "Hello $addr! Aapka MYRA taiyaar hai, bataiye aaj kya karna hai?"
    }

    fun clearAllPersonalityData() {
        greetingManager.clearHistory()
        variationManager.clearHistory()
        contextManager.clearContext()
        silenceDetectionManager.onSessionReset()
        _currentMood.value = MoodState.NEUTRAL
        _preferredMood.value = AssistantMood.AUTO
        _activeResponseMood.value = AssistantMood.FRIENDLY
        _isSessionActivated.value = false
        lastGreetingSessionToken = ""
    }

    private fun syncResponseMoodToBehaviourEngine(mood: AssistantMood) {
        val mapped = when (mood) {
            AssistantMood.FRIENDLY -> ConversationalEmotion.HAPPY
            AssistantMood.FUNNY, AssistantMood.PLAYFUL, AssistantMood.SARCASTIC -> ConversationalEmotion.TEASING
            AssistantMood.SERIOUS -> ConversationalEmotion.CURIOUS
            AssistantMood.CARING -> ConversationalEmotion.SAD
            AssistantMood.AUTO -> ConversationalEmotion.NEUTRAL
        }
        HumanBehaviourEngine.syncMoodState(mapped)
    }

    private fun syncToHumanBehaviourEngine(mood: MoodState, responseMood: AssistantMood = _activeResponseMood.value) {
        val mapped = when (mood) {
            MoodState.HAPPY -> ConversationalEmotion.HAPPY
            MoodState.SAD -> ConversationalEmotion.SAD
            MoodState.ANGRY -> ConversationalEmotion.FRUSTRATED
            MoodState.PLAYFUL -> ConversationalEmotion.TEASING
            MoodState.SERIOUS, MoodState.BUSY -> ConversationalEmotion.CURIOUS
            MoodState.NEUTRAL -> when (responseMood) {
                AssistantMood.FUNNY, AssistantMood.PLAYFUL, AssistantMood.SARCASTIC -> ConversationalEmotion.TEASING
                AssistantMood.SERIOUS -> ConversationalEmotion.CURIOUS
                AssistantMood.CARING -> ConversationalEmotion.SAD
                else -> ConversationalEmotion.NEUTRAL
            }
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
