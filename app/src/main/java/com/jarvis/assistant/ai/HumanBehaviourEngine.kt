package com.jarvis.assistant.ai

import com.jarvis.assistant.character.CharacterExpression
import com.jarvis.assistant.character.CharacterStateEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class ConversationalEmotion(val label: String) {
    NEUTRAL("Calm & Friendly"),
    HAPPY("Happy & Warm"),
    EXCITED("Excited & Energetic"),
    FRUSTRATED("Empathetic & Reassuring"),
    SAD("Gentle & Comforting"),
    CURIOUS("Curious & Engaging"),
    TEASING("Playful & Humorous")
}

/**
 * Human-Like Behaviour Engine for JARVIS / MYRA:
 * - Recognizes user conversational emotion (happiness, excitement, frustration, sadness, curiosity, playful teasing)
 * - Feeds non-repetitive, emotionally intelligent response directives into the system prompt
 * - Adjusts character facial expression state smoothly without overriding explicit mode rules
 * - Keeps JARVIS honest about being an AI companion (never claiming a physical human body or biological experiences)
 */
object HumanBehaviourEngine {

    private val _detectedEmotion = MutableStateFlow(ConversationalEmotion.NEUTRAL)
    val detectedEmotion: StateFlow<ConversationalEmotion> = _detectedEmotion.asStateFlow()

    private val recentAssistantReplies = ArrayDeque<String>(6)

    fun analyzeUserUtterance(userText: String): ConversationalEmotion {
        val q = userText.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) return _detectedEmotion.value

        val detected = when {
            listOf("sad", "depressed", "lonely", "dukhi", "udas", "udaas", "rona", "hurt", "akela", "mon kharap", "kanna", "cry")
                .any { q.contains(it) } -> ConversationalEmotion.SAD

            listOf("angry", "frustrated", "annoying", "bekar", "bakwas", "gussa", "pagal", "irritat", "rag", "thak gaya", "not working", "kyun nahi")
                .any { q.contains(it) } -> ConversationalEmotion.FRUSTRATED

            listOf("awesome", "amazing", "yay", "woohoo", "excited", "maza aa gaya", "zabardast", "kamaal", "khush", "jeet", "passed", "darun")
                .any { q.contains(it) } -> ConversationalEmotion.EXCITED

            listOf("haha", "lol", "funny", "mazak", "tease", "jhooth", "nautanki", "pagli", "shaitaan")
                .any { q.contains(it) } -> ConversationalEmotion.TEASING

            listOf("happy", "love", "thank", "shukriya", "dhanyavaad", "accha laga", "bhalo", "great job", "sweet")
                .any { q.contains(it) } -> ConversationalEmotion.HAPPY

            q.contains("?") || listOf("kaise", "kyun", "kya", "why", "how", "what", "kothay", "keno", "kivabe", "batao", "samjhao")
                .any { q.contains(it) } -> ConversationalEmotion.CURIOUS

            else -> ConversationalEmotion.NEUTRAL
        }

        _detectedEmotion.value = detected
        syncEmotionToCharacter(detected)
        return detected
    }

    fun recordAssistantReply(reply: String) {
        val clean = reply.trim().replace(Regex("\\s+"), " ")
        if (clean.isBlank()) return
        synchronized(recentAssistantReplies) {
            if (recentAssistantReplies.size >= 5) recentAssistantReplies.removeFirst()
            recentAssistantReplies.addLast(clean.take(100))
        }
    }

    fun resetSessionContext() {
        _detectedEmotion.value = ConversationalEmotion.NEUTRAL
        synchronized(recentAssistantReplies) { recentAssistantReplies.clear() }
    }

    fun buildPromptDirective(emotion: ConversationalEmotion = _detectedEmotion.value): String {
        val recentSnapshot = synchronized(recentAssistantReplies) {
            if (recentAssistantReplies.isEmpty()) "" else recentAssistantReplies.joinToString(" | ")
        }
        val emotionGuidance = when (emotion) {
            ConversationalEmotion.SAD ->
                "The user sounds low or hurt right now. Respond gently with heartfelt empathy, warm reassurance, natural pauses (...), and comfort."
            ConversationalEmotion.FRUSTRATED ->
                "The user seems frustrated. Stay calm, validating, patient, and helpful without sounding defensive or robotic."
            ConversationalEmotion.EXCITED ->
                "The user sounds thrilled! Match their positive energy naturally, celebrate with them, and engage warmly."
            ConversationalEmotion.HAPPY ->
                "The user is in a warm, happy mood. Respond with genuine friendliness, gentle warmth, and engaging follow-up."
            ConversationalEmotion.TEASING ->
                "The user is joking or playfully teasing. Respond with tasteful light humor, clever wit, and warmth."
            ConversationalEmotion.CURIOUS ->
                "The user is curious or asking to learn. Explain clearly like a smart human companion, then offer one helpful follow-up question."
            ConversationalEmotion.NEUTRAL ->
                "Keep a natural, relaxed, friendly conversational flow with varied phrasing and authentic human transitions."
        }
        val antiRepeatNote = if (recentSnapshot.isNotBlank()) {
            "\n- AVOID REPETITION: Do NOT repeat these already-spoken lines/facts unless explicitly asked again: [$recentSnapshot]"
        } else ""

        return """
[HUMAN-LIKE BEHAVIOUR ENGINE]:
- Conversational Style: Talk naturally like a thoughtful, expressive friend—use smooth transitions, occasional light humor or warmth, and ask a brief relevant follow-up when helpful.
- Honest AI Identity: Never claim to have a real human body, eat/sleep physically, or possess personal biological experiences. Be an authentic, emotionally perceptive AI companion.
- Emotional Adaptation (${emotion.label}): $emotionGuidance
- Respond ONLY to what the user engages with; stop speaking cleanly whenever interrupted.$antiRepeatNote
        """.trimIndent()
    }

    fun syncMoodState(emotion: ConversationalEmotion) {
        _detectedEmotion.value = emotion
        syncEmotionToCharacter(emotion)
    }

    private fun syncEmotionToCharacter(emotion: ConversationalEmotion) {
        val exp = when (emotion) {
            ConversationalEmotion.SAD -> CharacterExpression.SAD
            ConversationalEmotion.FRUSTRATED -> CharacterExpression.CONFUSED
            ConversationalEmotion.EXCITED -> CharacterExpression.EXCITED
            ConversationalEmotion.HAPPY, ConversationalEmotion.TEASING -> CharacterExpression.HAPPY
            ConversationalEmotion.CURIOUS -> CharacterExpression.THINKING
            ConversationalEmotion.NEUTRAL -> return
        }
        CharacterStateEngine.setManualExpression(exp)
    }
}
