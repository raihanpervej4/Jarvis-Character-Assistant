package com.jarvis.assistant.personality

import java.util.concurrent.atomic.AtomicBoolean

enum class ActivationTrigger {
    APP_LAUNCH,
    START_BUTTON,
    WAKE_WORD
}

/**
 * Smart Rotating Startup & Wake-Word Greeting Manager:
 * - Speaks exactly ONE complete greeting per genuine app launch or wake-word activation.
 * - Maintains persistent greeting history across app restarts to avoid repeating recent lines.
 * - Uses local time-of-day and absence duration cleanly (never claims "Bahut din ho gaye"
 *   when the user just reopened the app moments ago).
 * - Deduplicates against Activity recreation, theme changes, and duplicate lifecycle callbacks.
 */
class GreetingManager(private val store: PersonalityStore) {

    private data class GreetingCandidate(
        val id: String,
        val text: String
    )

    companion object {
        private const val KEY_GREETING_IDS_HISTORY = "greeting_ids_history_v1"
        private const val KEY_LAST_ACTIVATION_MS = "greeting_last_activation_ms_v1"
        private const val KEY_LAST_GREETING_MS = "greeting_last_spoken_ms_v1"

        private const val LONG_ABSENCE_THRESHOLD_MS = 18L * 60L * 60L * 1000L // 18 hours
        private const val DUPLICATE_LAUNCH_COOLDOWN_MS = 25_000L
        private const val START_BUTTON_COOLDOWN_MS = 2_000L
        private const val WAKE_COOLDOWN_MS = 8_000L
        private const val HISTORY_SIZE = 7
        private const val DELIM = "|"

        private val HINGLISH_LONG_ABSENCE = listOf(
            GreetingCandidate("h_abs_1", "Hello Raihan Sir! Kaise ho aap? Bahut din ho gaye, aapse baat nahi hui!")
        )

        private val HINGLISH_MORNING = listOf(
            GreetingCandidate("h_morn_1", "Good Morning Sir! Aaj kya special karne wale hain?"),
            GreetingCandidate("h_morn_2", "Good Morning Raihan Sir! Naya din aur nayi energy—bataiye aaj ka kya plan hai?"),
            GreetingCandidate("h_morn_3", "Morning Boss! Aapka MYRA taiyaar hai. Chai-coffee ho gayi ya seedha kaam shuru karein?")
        )

        private val HINGLISH_AFTERNOON = listOf(
            GreetingCandidate("h_aft_1", "Arey Boss! Welcome back! Aaj ka din kaisa chal raha hai?"),
            GreetingCandidate("h_aft_2", "Hello Boss! Aapka MYRA taiyaar hai. Bataiye, aaj kya karna hai?"),
            GreetingCandidate("h_aft_3", "Hello Raihan Sir! Dopahar ka kaam kaisa chal raha hai? Koi help chahiye kya?")
        )

        private val HINGLISH_EVENING = listOf(
            GreetingCandidate("h_eve_1", "Good Evening Raihan Sir! Aaj ka din kaisa raha aapka?"),
            GreetingCandidate("h_eve_2", "Hello Boss! Aapka MYRA taiyaar hai. Shaam ko kya plan hai aaj?"),
            GreetingCandidate("h_eve_3", "Welcome back Raihan Sir! Chaliye, aaj kuch naya karte hain!")
        )

        private val HINGLISH_NIGHT = listOf(
            GreetingCandidate("h_ngt_1", "Arey Sir! Phir se aa gaye? Bataiye Boss, kya plan hai aaj?"),
            GreetingCandidate("h_ngt_2", "Hello Raihan Sir! Late night kaam chal raha hai ya bas thodi baat karni hai?"),
            GreetingCandidate("h_ngt_3", "Haanji Boss! Main bilkul taiyaar hoon. Bataiye abhi kya karna hai?")
        )

        private val HINGLISH_QUICK_RETURN = listOf(
            GreetingCandidate("h_ret_1", "Welcome back Raihan Sir! Chaliye, aaj kuch naya karte hain!"),
            GreetingCandidate("h_ret_2", "Arey Boss! Welcome back! Aaj ka din kaisa chal raha hai?"),
            GreetingCandidate("h_ret_3", "Hello Boss! Aapka MYRA taiyaar hai. Bataiye, aaj kya karna hai?"),
            GreetingCandidate("h_ret_4", "Arey Sir! Phir se aa gaye? Bataiye Boss, kya plan hai aaj?")
        )

        private val HINGLISH_WAKE = listOf(
            GreetingCandidate("h_wk_1", "Haanji Boss! Boliye, main bilkul sun rahi hoon!"),
            GreetingCandidate("h_wk_2", "Hello Raihan Sir! Aapne yaad kiya? Bataiye kya kaam hai!"),
            GreetingCandidate("h_wk_3", "Ji Boss! Aapka MYRA taiyaar hai, boliye!"),
            GreetingCandidate("h_wk_4", "Arey Sir! Phir se aa gaye? Bataiye Boss, kya plan hai aaj?")
        )

        private val BENGALI_GREETINGS = listOf(
            GreetingCandidate("bn_1", "হ্যালো রাইহান স্যার! কেমন আছেন? আজ কী স্পেশাল করতে চলেছেন?"),
            GreetingCandidate("bn_2", "আরে বস! ওয়েলকাম ব্যাক! আজকের দিনটা কেমন কাটছে?"),
            GreetingCandidate("bn_3", "হ্যালো বস! আপনার মাইরা একদম তৈরি। বলুন, এখন কী করতে হবে?"),
            GreetingCandidate("bn_4", "স্বাগতম রাইহান স্যার! চলুন, আজ নতুন কিছু করা যাক!")
        )

        private val ENGLISH_GREETINGS = listOf(
            GreetingCandidate("en_1", "Hello Raihan Sir! Good to see you back. What are we working on today?"),
            GreetingCandidate("en_2", "Hey Boss! Welcome back! How is your day going so far?"),
            GreetingCandidate("en_3", "Hello Boss! Your MYRA is ready. Tell me what you want to do first!"),
            GreetingCandidate("en_4", "Welcome back Raihan Sir! Let's build something awesome today!")
        )
    }

    private val lock = Any()
    private val inProcessLaunchGreeted = AtomicBoolean(false)

    fun resetProcessLaunchFlagForTests() {
        inProcessLaunchGreeted.set(false)
    }

    /**
     * Picks ONE complete startup or wake-word greeting if lifecycle/cooldown guards allow.
     * Returns null if suppressed (e.g., Activity recreation, configuration change, or rapid duplicate trigger).
     */
    fun nextGreetingIfAllowed(
        trigger: ActivationTrigger,
        hourOfDay: Int,
        nowMs: Long,
        language: ConversationLanguage = ConversationLanguage.HINGLISH,
        isRecreatedLifecycle: Boolean = false
    ): String? {
        if (isRecreatedLifecycle) return null

        synchronized(lock) {
            val lastSpokenAt = store.getLong(KEY_LAST_GREETING_MS, 0L)

            if (trigger == ActivationTrigger.APP_LAUNCH) {
                if (inProcessLaunchGreeted.get()) return null
                if (lastSpokenAt > 0L && (nowMs - lastSpokenAt) < DUPLICATE_LAUNCH_COOLDOWN_MS) {
                    return null
                }
            } else if (trigger == ActivationTrigger.START_BUTTON) {
                if (lastSpokenAt > 0L && (nowMs - lastSpokenAt) < START_BUTTON_COOLDOWN_MS) {
                    return null
                }
            } else {
                if (lastSpokenAt > 0L && (nowMs - lastSpokenAt) < WAKE_COOLDOWN_MS) {
                    return null
                }
            }

            val previousActivationMs = store.getLong(KEY_LAST_ACTIVATION_MS, 0L)
            val elapsedSinceLastActivation = if (previousActivationMs > 0L) {
                (nowMs - previousActivationMs).coerceAtLeast(0L)
            } else {
                0L
            }
            val isLongAbsence = previousActivationMs > 0L && elapsedSinceLastActivation >= LONG_ABSENCE_THRESHOLD_MS

            val pool = buildCandidatePool(trigger, hourOfDay, isLongAbsence, language)
            val recentIds = getGreetingHistoryLocked()

            // Pick the oldest-used / unused candidate in priority order so greetings always rotate smoothly
            val selected = pool.minByOrNull { cand ->
                val idx = recentIds.indexOf(cand.id)
                if (idx == -1) -1 else idx // unused (-1) wins first; oldest used (0) comes next; most recent last
            } ?: pool.first()

            recordGreetingLocked(selected.id, nowMs)
            if (trigger == ActivationTrigger.APP_LAUNCH) {
                inProcessLaunchGreeted.set(true)
            }
            return selected.text
        }
    }

    fun getGreetingHistory(): List<String> = synchronized(lock) { getGreetingHistoryLocked() }

    fun clearHistory() {
        synchronized(lock) {
            store.putString(KEY_GREETING_IDS_HISTORY, "")
            store.putLong(KEY_LAST_ACTIVATION_MS, 0L)
            store.putLong(KEY_LAST_GREETING_MS, 0L)
            inProcessLaunchGreeted.set(false)
        }
    }

    private fun buildCandidatePool(
        trigger: ActivationTrigger,
        hourOfDay: Int,
        isLongAbsence: Boolean,
        language: ConversationLanguage
    ): List<GreetingCandidate> {
        if (language == ConversationLanguage.BENGALI) return BENGALI_GREETINGS
        if (language == ConversationLanguage.ENGLISH) return ENGLISH_GREETINGS

        if (trigger == ActivationTrigger.WAKE_WORD) {
            return HINGLISH_WAKE + HINGLISH_QUICK_RETURN
        }

        val timePool = when (hourOfDay) {
            in 5..11 -> HINGLISH_MORNING
            in 12..16 -> HINGLISH_AFTERNOON
            in 17..20 -> HINGLISH_EVENING
            else -> HINGLISH_NIGHT
        }

        return if (isLongAbsence) {
            HINGLISH_LONG_ABSENCE + timePool + HINGLISH_QUICK_RETURN
        } else {
            // Strictly exclude "Bahut din ho gaye" when user just came back recently
            timePool + HINGLISH_QUICK_RETURN
        }
    }

    private fun getGreetingHistoryLocked(): List<String> {
        val raw = store.getString(KEY_GREETING_IDS_HISTORY, "")
        if (raw.isBlank()) return emptyList()
        return raw.split(DELIM).filter { it.isNotBlank() }
    }

    private fun recordGreetingLocked(greetingId: String, nowMs: Long) {
        val updated = getGreetingHistoryLocked().filter { it != greetingId }.toMutableList()
        updated.add(greetingId)
        while (updated.size > HISTORY_SIZE) {
            updated.removeAt(0)
        }
        store.putString(KEY_GREETING_IDS_HISTORY, updated.joinToString(DELIM))
        store.putLong(KEY_LAST_ACTIVATION_MS, nowMs)
        store.putLong(KEY_LAST_GREETING_MS, nowMs)
    }
}
