package com.jarvis.assistant.companion

import java.util.Locale

data class CompanionDialogue(
    val text: String,
    val languageCode: String // "hi", "bn", "en"
)

/**
 * Generates warm, sweet, non-repetitive dialogues addressing the user as "Boss"
 * across Hindi, Bengali, and English.
 */
object CompanionDialogueEngine {

    private val WELCOME_DIALOGUES = mapOf(
        "hi" to listOf(
            "Swagat hai Boss! Main aapke liye bilkul ready hoon.",
            "Hello Boss! Aapke saath kaam karke mujhe bahut khushi hoti hai.",
            "Namaste Boss! Bataiye aaj kya special karna hai?"
        ),
        "bn" to listOf(
            "স্বাগতম বস! আমি আপনার জন্য একদম প্রস্তুত।",
            "হ্যালো বস! আজ আপনার দিনটা দারুণ কাটুক।",
            "নমস্কার বস! বলুন আজ কী সাহায্য করতে পারি?"
        ),
        "en" to listOf(
            "Welcome back, Boss! Always here and ready for you.",
            "Hey Boss! So happy to be back with you. Ready whenever you are!",
            "Good to see you, Boss! Let's make today awesome."
        )
    )

    private val MORNING_DIALOGUES = mapOf(
        "hi" to listOf(
            "Good morning Boss! Naya din, nayi shuruwat. Aaj ka din shandar rahe!",
            "Suprabhat Boss! Chai ya coffee li aapne? Chaliye din ki acchi shuruwat karte hain.",
            "Subah ho gayi Boss! Uth jaiye, aaj bahut accha din hone wala hai."
        ),
        "bn" to listOf(
            "শুভ সকাল বস! নতুন দিন, নতুন শুরু—আজ দিনটা দারুণ কাটুক!",
            "গুড মর্নিং বস! চা বা কফি খেয়ে নিন, আজকের দিনটা আপনার জন্য অসাধারণ হোক।",
            "সকাল হয়ে গেছে বস! চলুন সুন্দরভাবে আজকের দিন শুরু করি।"
        ),
        "en" to listOf(
            "Good morning, Boss! Wishing you fresh energy and a wonderful day ahead.",
            "Rise and shine, Boss! Ready to conquer today together?",
            "Morning, Boss! Hope you slept well—let's make today productive and happy."
        )
    )

    private val CHECKIN_DIALOGUES = mapOf(
        "hi" to listOf(
            "Boss, thoda pani pi lijiye. Kaam ke beech apna dhyan rakhna zaroori hai.",
            "Hey Boss, sab theek chal raha hai na? Ek chhota break bhi le lijiye.",
            "Boss, main bas yahi puchhne aayi thi ki aap thak toh nahi gaye?",
            "Boss, aankhon ko thoda aaram de dijiye, phir aaram se kaam kijiye."
        ),
        "bn" to listOf(
            "বস, একটু জল খেয়ে নিন! কাজের মাঝে নিজের খেয়াল রাখা খুব দরকার।",
            "হ্যালো বস, সব ঠিকঠাক চলছে তো? চাইলে একটু বিশ্রাম নিতে পারেন।",
            "বস, ভাবলাম একটু খোঁজ নিই—আপনি কি ক্লান্ত হয়ে পড়েছেন?",
            "বস, একটানা স্ক্রিনের দিকে তাকিয়ে না থেকে একটু বিরতি নিন।"
        ),
        "en" to listOf(
            "Hey Boss, just checking in! Don't forget to drink some water.",
            "Boss, hope your day is going smoothly! Remember to take a quick breather.",
            "Just a friendly nudge, Boss—stretch for a minute if you've been busy!",
            "How's everything going, Boss? Remember I'm always right here if you need a hand."
        )
    )

    private val NIGHT_DIALOGUES = mapOf(
        "hi" to listOf(
            "Good night Boss! Aaj bahut mehnat ki aapne, ab aaram se so jaiye.",
            "Shubh ratri Boss! Kal phir nayi energy ke saath milenge.",
            "Boss, ab phone rakh kar meethi neend le lijiye. Good night!"
        ),
        "bn" to listOf(
            "শুভ রাত্রি বস! আজ অনেক কাজ করেছেন, এবার নিশ্চিন্তে ঘুমিয়ে পড়ুন।",
            "গুড নাইট বস! কাল আবার নতুন উদ্যমে দেখা হবে।",
            "বস, অনেক রাত হয়েছে—এবার বিশ্রাম নিন, শুভ রাত্রি!"
        ),
        "en" to listOf(
            "Good night, Boss! You did great today—time to rest and recharge.",
            "Sleep well, Boss! Sweet dreams and see you refreshed tomorrow.",
            "Winding down for the night, Boss! Have a peaceful sleep."
        )
    )

    fun pickWelcomeDialogue(languageSetting: String, recentPhrases: List<String>, rotationIndex: Int = 0): CompanionDialogue =
        pickFromMap(WELCOME_DIALOGUES, languageSetting, recentPhrases, rotationIndex)

    fun pickMorningGreeting(languageSetting: String, recentPhrases: List<String>, rotationIndex: Int = 0): CompanionDialogue =
        pickFromMap(MORNING_DIALOGUES, languageSetting, recentPhrases, rotationIndex)

    fun pickDailyCheckIn(languageSetting: String, recentPhrases: List<String>, rotationIndex: Int = 0): CompanionDialogue =
        pickFromMap(CHECKIN_DIALOGUES, languageSetting, recentPhrases, rotationIndex)

    fun pickGoodNightGreeting(languageSetting: String, recentPhrases: List<String>, rotationIndex: Int = 0): CompanionDialogue =
        pickFromMap(NIGHT_DIALOGUES, languageSetting, recentPhrases, rotationIndex)

    fun formatReminderDialogue(title: String, languageSetting: String, rotationIndex: Int = 0): CompanionDialogue {
        val code = resolveLanguageCode(languageSetting, rotationIndex)
        val cleanTitle = title.trim()
        val text = when (code) {
            "bn" -> "বস, একটা জরুরি রিমাইন্ডার আছে: $cleanTitle"
            "hi" -> "Boss, ek important reminder hai: $cleanTitle"
            else -> "Boss, here is your important reminder: $cleanTitle"
        }
        return CompanionDialogue(text = text, languageCode = code)
    }

    fun resolveLanguageCode(languageSetting: String, rotationIndex: Int): String {
        val norm = languageSetting.trim().lowercase(Locale.ROOT)
        return when {
            norm.startsWith("hi") -> "hi"
            norm.startsWith("bn") || norm.contains("bengali") || norm.contains("bangla") -> "bn"
            norm.startsWith("en") -> "en"
            else -> {
                val cycle = listOf("hi", "en", "bn")
                cycle[kotlin.math.abs(rotationIndex) % cycle.size]
            }
        }
    }

    private fun pickFromMap(
        pool: Map<String, List<String>>,
        languageSetting: String,
        recentPhrases: List<String>,
        rotationIndex: Int
    ): CompanionDialogue {
        val preferredCode = resolveLanguageCode(languageSetting, rotationIndex)
        val candidates = pool[preferredCode].orEmpty()
        val recentSet = recentPhrases.toSet()

        val freshPreferred = candidates.filterNot { it in recentSet }
        val chosen = if (freshPreferred.isNotEmpty()) {
            freshPreferred[kotlin.math.abs(rotationIndex) % freshPreferred.size]
        } else {
            // Try another supported language when Auto mode, otherwise pick oldest candidate
            if (languageSetting == CompanionSettings.LANG_AUTO) {
                val allFresh = pool.entries.flatMap { (code, lines) ->
                    lines.filterNot { it in recentSet }.map { code to it }
                }
                if (allFresh.isNotEmpty()) {
                    val (code, line) = allFresh[kotlin.math.abs(rotationIndex) % allFresh.size]
                    return CompanionDialogue(text = line, languageCode = code)
                }
            }
            candidates.firstOrNull() ?: "Boss, I'm right here with you."
        }
        return CompanionDialogue(text = chosen, languageCode = preferredCode)
    }
}
