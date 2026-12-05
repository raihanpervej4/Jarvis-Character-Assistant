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
        CompanionBackgroundService.syncWithSettings(appContext, settings.isAutoSpeakingEnabled)
        refreshStatusOnly()
    }

    fun refreshStatusOnly() {
        val quiet = settings.isWithinQuietHours()
        val enabled = settings.isAutoSpeakingEnabled
        val label = when {
            !enabled -> "Paused (Auto Speaking OFF)"
            quiet -> "Quiet Hours Active"
            else -> "Active • Ready for Boss"
        }
        _status.value = _status.value.copy(
            active = enabled && !quiet,
            statusText = label,
            quietHoursNow = quiet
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
        if (welcomeSpokenInProcess) return
        if (!settings.isAutoSpeakingEnabled || !settings.isWelcomeEnabled) return
        if (settings.isWithinQuietHours()) {
            refreshStatusOnly()
            return
        }
        welcomeSpokenInProcess = true
        scope.launch {
            val dialogue = CompanionDialogueEngine.pickWelcomeDialogue(
                languageSetting = settings.companionLanguage,
                recentPhrases = settings.getRecentDialogues(),
                rotationIndex = nextRotation(),
                personality = activePersonality()
            )
            speakDialogue("welcome", dialogue)
        }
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
        refreshStatusOnly()
        if (!settings.isAutoSpeakingEnabled) return

        val nowCal = Calendar.getInstance()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(nowCal.time)
        val hour = nowCal.get(Calendar.HOUR_OF_DAY)
        val minute = nowCal.get(Calendar.MINUTE)
        val nowMs = nowCal.timeInMillis

        if (settings.isWithinQuietHours(nowCal)) {
            Log.d(TAG, "Skipping $triggerSource evaluation during Quiet Hours")
            return
        }

        // 1. Check Scheduled Important Reminders (highest priority)
        if (settings.isRemindersEnabled) {
            val reminders = settings.getReminders().toMutableList()
            var remindersChanged = false
            for (i in reminders.indices) {
                val r = reminders[i]
                if (!r.enabled || r.lastTriggeredDate == today) continue
                val targetMinutes = r.hour * 60 + r.minute
                val currentMinutes = hour * 60 + minute
                // Trigger within a 15-minute window so WorkManager or 1m ticker catches it reliably once
                if (currentMinutes in targetMinutes..(targetMinutes + 15)) {
                    val dialogue = CompanionDialogueEngine.formatReminderDialogue(
                        title = r.title,
                        languageSetting = settings.companionLanguage,
                        rotationIndex = nextRotation()
                    )
                    if (speakDialogue("reminder_${r.id}", dialogue) == SpeakResult.QUEUED) {
                        reminders[i] = r.copy(lastTriggeredDate = today)
                        remindersChanged = true
                        break
                    }
                }
            }
            if (remindersChanged) {
                settings.saveReminders(reminders)
                return
            }

            // Also surface saved Routine memory from MemoryBank once per afternoon if no custom reminder fired
            if (hour in 12..19 && settings.lastMemoryReminderDate != today) {
                val routineMem = memoryDao.getAllMemories()
                    .firstOrNull { it.category == MemoryEntity.CATEGORY_ROUTINES }
                if (routineMem != null && routineMem.value.isNotBlank()) {
                    val d = CompanionDialogueEngine.formatReminderDialogue(
                        title = routineMem.value,
                        languageSetting = settings.companionLanguage,
                        rotationIndex = nextRotation()
                    )
                    if (speakDialogue("memory_routine", d) == SpeakResult.QUEUED) {
                        settings.lastMemoryReminderDate = today
                        return
                    }
                }
            }
        }

        // 2. Morning Greeting (05:30 AM – 11:30 AM)
        if (settings.isMorningGreetingEnabled &&
            (hour in 6..10 || (hour == 5 && minute >= 30) || (hour == 11 && minute <= 30)) &&
            settings.lastMorningDate != today
        ) {
            val dialogue = CompanionDialogueEngine.pickMorningGreeting(
                languageSetting = settings.companionLanguage,
                recentPhrases = settings.getRecentDialogues(),
                rotationIndex = nextRotation(),
                personality = activePersonality()
            )
            if (speakDialogue("morning_$today", dialogue) == SpeakResult.QUEUED) {
                settings.lastMorningDate = today
                settings.lastCheckInAtMs = nowMs
                return
            }
        }

        // 3. Good-Night Greeting (21:30 PM – 23:59 PM)
        if (settings.isGoodNightEnabled &&
            ((hour == 21 && minute >= 30) || hour in 22..23) &&
            settings.lastGoodNightDate != today
        ) {
            val dialogue = CompanionDialogueEngine.pickGoodNightGreeting(
                languageSetting = settings.companionLanguage,
                recentPhrases = settings.getRecentDialogues(),
                rotationIndex = nextRotation(),
                personality = activePersonality()
            )
            if (speakDialogue("night_$today", dialogue) == SpeakResult.QUEUED) {
                settings.lastGoodNightDate = today
                settings.lastCheckInAtMs = nowMs
                return
            }
        }

        // 4. Friendly Daily Check-ins (active across waking hours whenever not in Quiet Hours)
        if (settings.isDailyCheckInEnabled && hour in 6..22) {
            val freqMs = settings.speakingFrequencyMinutes * 60_000L
            val lastCheck = settings.lastCheckInAtMs
            if (lastCheck == 0L || (nowMs - lastCheck) >= freqMs) {
                val dialogue = CompanionDialogueEngine.pickDailyCheckIn(
                    languageSetting = settings.companionLanguage,
                    recentPhrases = settings.getRecentDialogues(),
                    rotationIndex = nextRotation(),
                    personality = activePersonality()
                )
                if (speakDialogue("checkin_$nowMs", dialogue) == SpeakResult.QUEUED) {
                    settings.lastCheckInAtMs = nowMs
                }
            }
        }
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
