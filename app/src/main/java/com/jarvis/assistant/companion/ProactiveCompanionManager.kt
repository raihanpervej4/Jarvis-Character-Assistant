package com.jarvis.assistant.companion

import android.content.Context
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.memory.MemoryDatabase
import com.jarvis.assistant.data.memory.MemoryEntity
import com.jarvis.assistant.data.model.GeminiConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class CompanionStatusSnapshot(
    val active: Boolean = true,
    val statusText: String = "Active",
    val lastSpokenText: String = "No proactive announcements yet",
    val lastSpokenAtMs: Long = 0L,
    val quietHoursNow: Boolean = false
)

/**
 * Coordinator for JARVIS Proactive Smart Companion:
 * - Startup welcome
 * - Morning & Good-Night greetings
 * - Friendly daily check-ins on customizable frequency
 * - Custom & memory-backed important reminders
 * - Non-repeating Indian female dialogues always addressing the user as "Boss"
 */
class ProactiveCompanionManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memoryDao = MemoryDatabase.getInstance(appContext).memoryDao()

    val settings = CompanionSettings(appContext)

    private val _status = MutableStateFlow(
        CompanionStatusSnapshot(
            active = settings.isAutoSpeakingEnabled,
            statusText = if (settings.isAutoSpeakingEnabled) "Active" else "Paused (Auto Speaking OFF)",
            quietHoursNow = settings.isWithinQuietHours()
        )
    )
    val status: StateFlow<CompanionStatusSnapshot> = _status.asStateFlow()

    @Volatile
    private var welcomeSpokenInProcess = false
    private var rotationCounter = (System.currentTimeMillis() / 1000L).toInt()

    fun syncBackgroundExecution() {
        CompanionCheckInWorker.schedule(appContext)
        CompanionBackgroundService.syncWithSettings(appContext, enabled = false)
        refreshStatusOnly()
    }

    fun refreshStatusOnly() {
        _status.value = _status.value.copy(
            active = false,
            statusText = "Disabled (User-Controlled Only)",
            quietHoursNow = settings.isWithinQuietHours()
        )
    }

    private fun activePersonality(): String {
        return try {
            JarvisApp.instance.preferences.personality
        } catch (_: Exception) {
            GeminiConstants.PERSONALITY_ASSISTANT
        }
    }

    fun announceStartupWelcomeIfAppropriate() {
        // Startup automatic welcome disabled: assistant responds only when user speaks or interacts.
        refreshStatusOnly()
    }

    fun speakSampleCheckInNow(): Boolean {
        val dialogue = CompanionDialogueEngine.pickDailyCheckIn(
            languageSetting = settings.companionLanguage,
            recentPhrases = settings.getRecentDialogues(),
            rotationIndex = nextRotation(),
            personality = activePersonality()
        )
        return speakDialogue("sample", dialogue, bypassQuiet = true) == SpeakResult.QUEUED
    }

    suspend fun evaluateProactiveSchedule(triggerSource: String = "ticker") {
        // Automatic check-ins, greetings, battery alerts, hydration/sleep/health reminders are disabled at source.
        refreshStatusOnly()
        return
    }

    private fun speakDialogue(
        tag: String,
        dialogue: CompanionDialogue,
        bypassQuiet: Boolean = false
    ): SpeakResult {
        if (!bypassQuiet && settings.isWithinQuietHours()) return SpeakResult.SKIPPED_DND
        val res = IndianFemaleVoiceSpeaker.speak(
            context = appContext,
            utteranceId = "companion_${tag}_${System.currentTimeMillis()}",
            text = dialogue.text,
            languageCode = dialogue.languageCode,
            allowOverMusic = false,
            respectDnd = !bypassQuiet
        )
        if (res == SpeakResult.QUEUED) {
            settings.recordSpokenDialogue(dialogue.text)
            _status.value = _status.value.copy(
                lastSpokenText = dialogue.text,
                lastSpokenAtMs = System.currentTimeMillis()
            )
            Log.i(TAG, "Companion spoke [$tag/${dialogue.languageCode}]: ${dialogue.text}")
        }
        return res
    }

    private fun nextRotation(): Int {
        rotationCounter++
        return rotationCounter
    }

    companion object {
        private const val TAG = "ProactiveCompanion"
    }
}
