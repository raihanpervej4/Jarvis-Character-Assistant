package com.jarvis.assistant.personality

/**
 * Permanent Smart Silence Detection Manager.
 *
 * Always active during an ongoing voice session without spinning extra timers or draining battery:
 * - Never interrupts the user, ongoing TTS/ElevenLabs/Gemini audio, calls, or media playback
 * - Respects quiet/silence commands immediately
 * - Applies contextual delays (short pause if an incomplete thought was spoken, longer natural delay otherwise)
 * - Caps proactive follow-ups per silent stretch and avoids repeating prior prompts
 */
class SilenceDetectionManager(
    private val contextManager: ConversationContextManager,
    private val variationManager: DialogueVariationManager
) {

    companion object {
        private const val INCOMPLETE_THOUGHT_DELAY_MS = 7_500L
        private const val FIRST_SILENCE_DELAY_MS = 12_500L
        private const val SECOND_SILENCE_DELAY_MS = 26_000L
        private const val MAX_FOLLOWUPS_PER_STRETCH = 2
    }

    private var followUpCountInStretch = 0
    private var lastFollowUpSentAtMs = 0L

    fun onSessionReset() {
        followUpCountInStretch = 0
        lastFollowUpSentAtMs = 0L
    }

    fun onUserSpoke() {
        followUpCountInStretch = 0
    }

    fun evaluateFollowUp(
        nowMs: Long,
        lastUserSpeechMs: Long,
        lastAssistantPlaybackEndMs: Long,
        isSessionOn: Boolean,
        isMicMuted: Boolean,
        isUserCurrentlySpeaking: Boolean,
        isAssistantSpeaking: Boolean,
        isAutonomousTaskRunning: Boolean,
        isPhoneCallActive: Boolean,
        isExternalMediaPlaying: Boolean,
        userRequestedQuiet: Boolean,
        mood: MoodState
    ): String? {
        if (!isSessionOn || isMicMuted || isUserCurrentlySpeaking || isAssistantSpeaking) return null
        if (isAutonomousTaskRunning || isPhoneCallActive || isExternalMediaPlaying) return null
        if (userRequestedQuiet || contextManager.isQuietRequested()) return null
        if (followUpCountInStretch >= MAX_FOLLOWUPS_PER_STRETCH) return null

        val lastActivityMs = maxOf(lastUserSpeechMs, maxOf(lastAssistantPlaybackEndMs, lastFollowUpSentAtMs))
        val elapsedQuietMs = (nowMs - lastActivityMs).coerceAtLeast(0L)

        val requiredDelayMs = when {
            followUpCountInStretch == 0 && contextManager.isLastUtteranceIncomplete() -> INCOMPLETE_THOUGHT_DELAY_MS
            followUpCountInStretch == 0 -> FIRST_SILENCE_DELAY_MS
            else -> SECOND_SILENCE_DELAY_MS
        }
        if (elapsedQuietMs < requiredDelayMs) return null

        val lang = contextManager.getPreferredLanguage()
        val topic = contextManager.getCurrentTopic()
        val incomplete = contextManager.isLastUtteranceIncomplete()
        val candidates = buildFollowUpCandidates(lang, mood, topic, incomplete)
        val picked = variationManager.selectNonRepeating(candidates)

        followUpCountInStretch++
        lastFollowUpSentAtMs = nowMs
        return picked
    }

    private fun buildFollowUpCandidates(
        language: ConversationLanguage,
        mood: MoodState,
        topic: String,
        incompleteThought: Boolean
    ): List<String> {
        return when (language) {
            ConversationLanguage.BENGALI -> buildList {
                if (incompleteThought) {
                    add("রাইহান স্যার, আগে বলুন—আমি মন দিয়ে শুনছি।")
                    add("বস, আপনি কিছু বলছিলেন... পুরোটা বলুন না!")
                }
                if (topic.isNotBlank()) {
                    add("বস, $topic নিয়ে কী ভাবছেন বলুন?")
                }
                if (mood == MoodState.SAD || mood == MoodState.SERIOUS) {
                    add("সব ঠিক আছে তো বস? কিছু বলতে চাইলে বলুন, আমি আছি।")
                }
                add("বস, কী ভাবছেন বলুন তো?")
                add("রাইহান স্যার, আমি শুনছি—যখন ইচ্ছা বলুন।")
            }
            ConversationLanguage.ENGLISH -> buildList {
                if (incompleteThought) {
                    add("Go ahead Raihan Sir, I'm listening—what were you about to say?")
                    add("Finish that thought whenever you're ready, Boss.")
                }
                if (topic.isNotBlank()) {
                    add("Boss, what are you thinking about regarding $topic?")
                }
                if (mood == MoodState.SAD || mood == MoodState.SERIOUS) {
                    add("Everything okay, Boss? I'm right here if you want to talk it through.")
                }
                add("Boss, what's on your mind right now?")
                add("Hey Boss, thinking of starting something new?")
            }
            ConversationLanguage.HINGLISH -> buildList {
                if (incompleteThought) {
                    add("Raihan Sir, aage bataiye, main sun rahi hoon.")
                    add("Boliye Boss, aap kuch kehne wale the na?")
                }
                if (topic.isNotBlank()) {
                    add("Boss, $topic ke baare mein kya soch rahe hain aap?")
                }
                when (mood) {
                    MoodState.SAD -> add("Sab theek hai na Boss? Agar share karna ho toh main sun rahi hoon.")
                    MoodState.ANGRY -> add("Aaram se soch lijiye Sir, jab mann kare tab bataiye.")
                    MoodState.SERIOUS -> add("Sab theek hai na Boss?")
                    else -> Unit
                }
                add("Boss, kya soch rahe hain aap?")
                add("Arey Boss, kuch naya soch rahe hain kya?")
                add("Raihan Sir, aage bataiye, main sun rahi hoon.")
                add("Sab theek hai na Boss?")
            }
        }
    }
}
