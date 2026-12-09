package com.jarvis.assistant.personality

import java.util.Locale

enum class MoodState(val label: String) {
    HAPPY("Happy"),
    SAD("Sad or Upset"),
    ANGRY("Angry or Frustrated"),
    PLAYFUL("Playful"),
    BUSY("Busy or Hurried"),
    SERIOUS("Serious or Focused"),
    NEUTRAL("Calm & Natural")
}

/**
 * Assistant conversational response mood that directly shapes LLM replies,
 * startup greeting tone, and expressive delivery across the conversation.
 */
enum class AssistantMood(val label: String, val key: String) {
    AUTO("Auto Adaptive", "Auto"),
    FRIENDLY("Friendly", "Friendly"),
    FUNNY("Funny", "Funny"),
    SARCASTIC("Sarcastic", "Sarcastic"),
    SERIOUS("Serious", "Serious"),
    CARING("Caring", "Caring"),
    PLAYFUL("Playful", "Playful");

    companion object {
        fun fromKey(raw: String?): AssistantMood {
            val clean = raw?.trim().orEmpty()
            return values().firstOrNull {
                it.key.equals(clean, ignoreCase = true) || it.label.equals(clean, ignoreCase = true)
            } ?: AUTO
        }

        fun detectExplicitCue(userText: String): AssistantMood? {
            val lower = userText.trim().lowercase(Locale.ROOT)
            if (lower.isBlank()) return null
            return when {
                listOf("sarcastic", "sarcasm", "taunt", "tanz", "taana", "roast me")
                    .any { lower.contains(it) } -> SARCASTIC
                listOf("be funny", "funny mood", "make me laugh", "hasao", "joke sunao", "comedy mood")
                    .any { lower.contains(it) } -> FUNNY
                listOf("be serious", "serious mood", "serious ho jao", "no jokes", "focus mode", "kaam ki baat")
                    .any { lower.contains(it) } -> SERIOUS
                listOf("be caring", "caring mood", "comfort me", "pyar se", "apnapan", "take care")
                    .any { lower.contains(it) } -> CARING
                listOf("be playful", "playful mood", "masti mood", "chhedo", "naughty mood")
                    .any { lower.contains(it) } -> PLAYFUL
                listOf("be friendly", "friendly mood", "normal mood", "dost ki tarah")
                    .any { lower.contains(it) } -> FRIENDLY
                else -> null
            }
        }
    }
}

enum class ConversationLanguage(val code: String, val displayLabel: String) {
    HINGLISH("hi", "Hinglish"),
    BENGALI("bn", "Bengali"),
    ENGLISH("en", "English")
}

data class MoodAnalysis(
    val mood: MoodState,
    val confidence: Float,
    val language: ConversationLanguage,
    val adaptiveOpeningHint: String
)

/**
 * Analyzes conversational mood and active language from natural user cues
 * without assuming certainty or forcing artificial emotional reactions.
 */
class MoodContextAnalyzer {

    fun detectLanguage(userText: String, languagePreference: String = ""): ConversationLanguage {
        val text = userText.trim()
        val lower = text.lowercase(Locale.ROOT)
        val prefLower = languagePreference.trim().lowercase(Locale.ROOT)

        // 1. Explicit language switch cues in user utterance take highest priority
        val hasBengaliScript = text.any { ch -> ch in '\u0980'..'\u09FF' }
        val explicitBengaliRequest = lower.contains("bengali") || lower.contains("bangla") ||
            lower.contains("বাংলা")
        val romanBengaliCues = listOf(
            "kemon acho", "kemon achen", "ki korcho", "bhalo achi", "mon kharap",
            "tumi ", "ami ", "apni ", "amar ", "tomar ", "kotha bol", "bolo to",
            "parbo na", "theek ache", "khub bhalo", "darun"
        )
        if (hasBengaliScript || explicitBengaliRequest || romanBengaliCues.count { lower.contains(it) } >= 1) {
            return ConversationLanguage.BENGALI
        }

        val explicitEnglishRequest = lower.contains("speak in english") || lower.contains("in english")
        val explicitHindiRequest = lower.contains("hindi") || lower.contains("hinglish")
        if (explicitHindiRequest) return ConversationLanguage.HINGLISH
        if (explicitEnglishRequest) return ConversationLanguage.ENGLISH

        if (prefLower == "bengali" || prefLower == "bangla") return ConversationLanguage.BENGALI

        // Check if text is clearly English without Hinglish lexical tokens
        val hinglishTokens = listOf(
            "hai", "hain", "hoon", "ho ", "kya", "kaise", "kaisa", "batao", "bataiye",
            "karo", "karna", "raha", "rahi", "mera", "meri", "aap", "tum", "yaar",
            "bhai", "accha", "theek", "thik", "abhi", "chalo", "sun", "suno", "nahi",
            "haan", "ji ", "kaam", "aaj", "kal", "kyun", "bahut", "thoda", "soch"
        )
        val hasHinglishTokens = hinglishTokens.any { lower.contains(it) }
        val hasDevanagari = text.any { ch -> ch in '\u0900'..'\u097F' }

        if (hasDevanagari || hasHinglishTokens) {
            return ConversationLanguage.HINGLISH
        }

        if (prefLower == "english" || (text.isNotEmpty() && lower.split(Regex("\\s+")).size >= 3 &&
                listOf("please", "what", "how", "why", "can you", "tell me", "today", "work", "thanks", "thank you", "feeling")
                    .any { lower.contains(it) })
        ) {
            return ConversationLanguage.ENGLISH
        }

        // Default primary language: Hindi in English letters (Hinglish)
        return ConversationLanguage.HINGLISH
    }

    fun analyze(userText: String, languagePreference: String = ""): MoodAnalysis {
        val clean = userText.trim()
        val lower = clean.lowercase(Locale.ROOT)
        val lang = detectLanguage(clean, languagePreference)

        if (clean.isBlank()) {
            return MoodAnalysis(
                mood = MoodState.NEUTRAL,
                confidence = 0.5f,
                language = lang,
                adaptiveOpeningHint = adaptiveHintFor(MoodState.NEUTRAL, lang)
            )
        }

        val playfulMatches = countMatches(
            lower,
            listOf("haha", "hehe", "lol", "lmao", "mazak", "masti", "funny", "joke", "haso", "shaitaan", "nautanki")
        )
        val angryMatches = countMatches(
            lower,
            listOf("angry", "gussa", "frustrat", "irritat", "annoy", "bakwas", "dimag kharab", "bekar", "faltu", "pagal", "rag", "chid")
        )
        val sadMatches = countMatches(
            lower,
            listOf("sad", "udaas", "udas", "dukhi", "lonely", "akela", "mon kharap", "hurt", "rona", "cry", "upset", "mood off", "bura lag", "thak gaya", "thak gayi")
        )
        val busyMatches = countMatches(
            lower,
            listOf("busy", "jaldi", "hurry", "short mein", "quick", "time nahi", "meeting", "rush", "urgent", "fast", "kaam mein")
        )
        val happyMatches = countMatches(
            lower,
            listOf("khush", "happy", "awesome", "amazing", "badhiya", "zabardast", "mast", "bhalo", "darun", "great", "woohoo", "yay", "maza aa gaya", "jeet")
        )
        val seriousMatches = countMatches(
            lower,
            listOf("serious", "important", "problem", "issue", "error", "bug", "exam", "career", "project", "deadline", "tension", "dhyan se", "focus")
        )

        val scores = listOf(
            MoodState.PLAYFUL to playfulMatches,
            MoodState.ANGRY to angryMatches,
            MoodState.SAD to sadMatches,
            MoodState.BUSY to busyMatches,
            MoodState.HAPPY to happyMatches,
            MoodState.SERIOUS to seriousMatches
        )
        val top = scores.maxByOrNull { it.second }
        val (mood, conf) = if (top == null || top.second <= 0) {
            MoodState.NEUTRAL to 0.50f
        } else {
            val confidence = (0.58f + top.second * 0.14f).coerceAtMost(0.92f)
            top.first to confidence
        }

        return MoodAnalysis(
            mood = mood,
            confidence = conf,
            language = lang,
            adaptiveOpeningHint = adaptiveHintFor(mood, lang)
        )
    }

    fun adaptiveHintFor(mood: MoodState, language: ConversationLanguage): String {
        return when (language) {
            ConversationLanguage.BENGALI -> when (mood) {
                MoodState.HAPPY -> "বাহ বস! আজ তো আপনাকে দারুণ খুশি লাগছে!"
                MoodState.SAD -> "কী হয়েছে রাইহান স্যার? বলতে চাইলে বলুন, আমি মন দিয়ে শুনছি।"
                MoodState.ANGRY -> "স্যার, একটু শান্ত হয়ে বলুন। আমি আপনার কথাটা ঠিকমতো বোঝার চেষ্টা করছি।"
                MoodState.PLAYFUL -> "হাহা বস! আজ তো দেখছি পুরো মস্তির মুডে আছেন!"
                MoodState.BUSY -> "ঠিক আছে বস! আমি একদম সংক্ষেপে বলছি।"
                MoodState.SERIOUS -> "বুঝতে পেরেছি স্যার। চলুন, এটা মনোযোগ দিয়ে সমাধান করি।"
                MoodState.NEUTRAL -> "বলুন বস, আমি শুনছি।"
            }
            ConversationLanguage.ENGLISH -> when (mood) {
                MoodState.HAPPY -> "Whoa Boss! You sound genuinely cheerful today!"
                MoodState.SAD -> "What happened Raihan Sir? If you feel like sharing, I'm right here listening."
                MoodState.ANGRY -> "Take a breath Sir, tell me calmly. I want to understand what's bothering you."
                MoodState.PLAYFUL -> "Haha Boss! Sounds like you're in a fun mood today!"
                MoodState.BUSY -> "Got it Boss! Keeping this quick and to the point."
                MoodState.SERIOUS -> "Understood Sir. Let's focus carefully on this together."
                MoodState.NEUTRAL -> "Go ahead Boss, I'm listening."
            }
            ConversationLanguage.HINGLISH -> when (mood) {
                MoodState.HAPPY -> "Wah Boss! Aaj toh aap bahut khush lag rahe hain!"
                MoodState.SAD -> "Kya hua Raihan Sir? Agar batana chahein toh main sun rahi hoon."
                MoodState.ANGRY -> "Sir, aaram se bataiye. Main aapki baat samajhne ki koshish karungi."
                MoodState.PLAYFUL -> "Haha Boss! Aaj toh aap full masti ke mood mein hain!"
                MoodState.BUSY -> "Okay Boss! Main short mein batati hoon."
                MoodState.SERIOUS -> "Samajh gayi Sir. Chaliye, is par dhyan se kaam karte hain."
                MoodState.NEUTRAL -> "Haanji Boss, bataiye."
            }
        }
    }

    /**
     * Resolves the active AI response mood across the 6 core moods
     * (Friendly, Funny, Sarcastic, Serious, Caring, Playful).
     */
    fun resolveResponseMood(
        configuredMood: AssistantMood,
        detectedUserMood: MoodState,
        userText: String = ""
    ): AssistantMood {
        AssistantMood.detectExplicitCue(userText)?.let { return it }
        if (configuredMood != AssistantMood.AUTO) return configuredMood

        val lower = userText.lowercase(Locale.ROOT)
        return when (detectedUserMood) {
            MoodState.SAD, MoodState.ANGRY -> AssistantMood.CARING
            MoodState.PLAYFUL -> if (listOf("kya yaar", "wah", "genuinely", "dram", "nautanki", "bakwas").any { lower.contains(it) }) {
                AssistantMood.SARCASTIC
            } else {
                AssistantMood.PLAYFUL
            }
            MoodState.HAPPY -> if (listOf("haha", "lol", "joke", "maza", "funny").any { lower.contains(it) }) {
                AssistantMood.FUNNY
            } else {
                AssistantMood.FRIENDLY
            }
            MoodState.SERIOUS, MoodState.BUSY -> AssistantMood.SERIOUS
            MoodState.NEUTRAL -> AssistantMood.FRIENDLY
        }
    }

    fun moodPromptDirective(mood: AssistantMood): String {
        return when (mood) {
            AssistantMood.FRIENDLY ->
                "MOOD = FRIENDLY: Be genuinely warm, welcoming, upbeat, and approachable like a close, supportive friend. Use conversational ease and natural warmth."
            AssistantMood.FUNNY ->
                "MOOD = FUNNY: Bring effortless humor, clever punchlines, spontaneous relatable jokes, and upbeat comic timing into your reply while still answering the user clearly."
            AssistantMood.SARCASTIC ->
                "MOOD = SARCASTIC: Deliver sharp, dry, witty sarcasm, playful eye-roll humor, and clever teasing comebacks while staying respectful and still helpful."
            AssistantMood.SERIOUS ->
                "MOOD = SERIOUS: Stay calm, composed, grounded, analytical, and laser-focused. Skip fluff or jokes and give thoughtful, clear, structured answers."
            AssistantMood.CARING ->
                "MOOD = CARING: Be deeply gentle, nurturing, attentive, and emotionally supportive. Check on their comfort with genuine softness, warmth, and reassurance."
            AssistantMood.PLAYFUL ->
                "MOOD = PLAYFUL: Keep the vibe lively, charmingly teasing, spontaneous, and light-hearted with playful banter and bright energy."
            AssistantMood.AUTO ->
                "MOOD = ADAPTIVE FRIENDLY: Match conversational context warmly and naturally."
        }
    }

    private fun countMatches(text: String, keywords: List<String>): Int {
        var hits = 0
        for (kw in keywords) {
            if (text.contains(kw)) hits++
        }
        return hits
    }
}
