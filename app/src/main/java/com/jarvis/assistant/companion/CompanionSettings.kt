package com.jarvis.assistant.companion

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

data class CompanionReminder(
    val id: String,
    val title: String,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean = true,
    val lastTriggeredDate: String = ""
)

data class CompanionConfig(
    val autoSpeakingEnabled: Boolean = true,
    val companionLanguage: String = CompanionSettings.LANG_AUTO,
    val welcomeEnabled: Boolean = true,
    val morningGreetingEnabled: Boolean = true,
    val dailyCheckInEnabled: Boolean = true,
    val batteryAlertEnabled: Boolean = true,
    val remindersEnabled: Boolean = true,
    val goodNightEnabled: Boolean = true,
    val speakingFrequencyMinutes: Int = 10,
    val quietHoursEnabled: Boolean = true,
    val quietStartHour: Int = 23,
    val quietStartMinute: Int = 0,
    val quietEndHour: Int = 6,
    val quietEndMinute: Int = 30
)

/**
 * Persistent settings, quiet-hours calculation, reminder storage, and dialogue deduplication state
 * for JARVIS Proactive Smart Companion.
 */
class CompanionSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    private val _config = MutableStateFlow(readConfig())
    val config: StateFlow<CompanionConfig> = _config.asStateFlow()

    var isAutoSpeakingEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SPEAKING, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_SPEAKING, value).apply(); publish() }

    var companionLanguage: String
        get() = prefs.getString(KEY_LANGUAGE, LANG_AUTO)?.ifBlank { LANG_AUTO } ?: LANG_AUTO
        set(value) { prefs.edit().putString(KEY_LANGUAGE, value.trim().ifBlank { LANG_AUTO }).apply(); publish() }

    var isWelcomeEnabled: Boolean
        get() = prefs.getBoolean(KEY_WELCOME, true)
        set(value) { prefs.edit().putBoolean(KEY_WELCOME, value).apply(); publish() }

    var isMorningGreetingEnabled: Boolean
        get() = prefs.getBoolean(KEY_MORNING, true)
        set(value) { prefs.edit().putBoolean(KEY_MORNING, value).apply(); publish() }

    var isDailyCheckInEnabled: Boolean
        get() = prefs.getBoolean(KEY_CHECK_IN, true)
        set(value) { prefs.edit().putBoolean(KEY_CHECK_IN, value).apply(); publish() }

    var isBatteryAlertEnabled: Boolean
        get() = prefs.getBoolean(KEY_BATTERY_ALERT, true)
        set(value) { prefs.edit().putBoolean(KEY_BATTERY_ALERT, value).apply(); publish() }

    var isRemindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_REMINDERS, true)
        set(value) { prefs.edit().putBoolean(KEY_REMINDERS, value).apply(); publish() }

    var isGoodNightEnabled: Boolean
        get() = prefs.getBoolean(KEY_GOOD_NIGHT, true)
        set(value) { prefs.edit().putBoolean(KEY_GOOD_NIGHT, value).apply(); publish() }

    var speakingFrequencyMinutes: Int
        get() = prefs.getInt(KEY_FREQUENCY_MIN, 10).coerceIn(2, 360)
        set(value) { prefs.edit().putInt(KEY_FREQUENCY_MIN, value.coerceIn(2, 360)).apply(); publish() }

    var isQuietHoursEnabled: Boolean
        get() = prefs.getBoolean(KEY_QUIET_ENABLED, true)
        set(value) { prefs.edit().putBoolean(KEY_QUIET_ENABLED, value).apply(); publish() }

    var quietStartHour: Int
        get() = prefs.getInt(KEY_QUIET_START_H, 23).coerceIn(0, 23)
        set(value) { prefs.edit().putInt(KEY_QUIET_START_H, value.coerceIn(0, 23)).apply(); publish() }

    var quietStartMinute: Int
        get() = prefs.getInt(KEY_QUIET_START_M, 0).coerceIn(0, 59)
        set(value) { prefs.edit().putInt(KEY_QUIET_START_M, value.coerceIn(0, 59)).apply(); publish() }

    var quietEndHour: Int
        get() = prefs.getInt(KEY_QUIET_END_H, 6).coerceIn(0, 23)
        set(value) { prefs.edit().putInt(KEY_QUIET_END_H, value.coerceIn(0, 23)).apply(); publish() }

    var quietEndMinute: Int
        get() = prefs.getInt(KEY_QUIET_END_M, 30).coerceIn(0, 59)
        set(value) { prefs.edit().putInt(KEY_QUIET_END_M, value.coerceIn(0, 59)).apply(); publish() }

    var lastMorningDate: String
        get() = prefs.getString(KEY_LAST_MORNING_DATE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_MORNING_DATE, value).apply()

    var lastGoodNightDate: String
        get() = prefs.getString(KEY_LAST_NIGHT_DATE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_NIGHT_DATE, value).apply()

    var lastCheckInAtMs: Long
        get() = prefs.getLong(KEY_LAST_CHECKIN_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_CHECKIN_MS, value).apply()

    var lastMemoryReminderDate: String
        get() = prefs.getString(KEY_LAST_MEMORY_REMINDER_DATE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_MEMORY_REMINDER_DATE, value).apply()

    fun getRecentDialogues(): List<String> {
        val json = prefs.getString(KEY_RECENT_DIALOGUES, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun recordSpokenDialogue(phrase: String) {
        val updated = (getRecentDialogues() + phrase).distinct().takeLast(24)
        prefs.edit().putString(KEY_RECENT_DIALOGUES, gson.toJson(updated)).apply()
    }

    fun getReminders(): List<CompanionReminder> {
        val json = prefs.getString(KEY_REMINDERS_JSON, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<CompanionReminder>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveReminders(list: List<CompanionReminder>) {
        prefs.edit().putString(KEY_REMINDERS_JSON, gson.toJson(list)).apply()
        publish()
    }

    fun isWithinQuietHours(now: Calendar = Calendar.getInstance()): Boolean {
        if (!isQuietHoursEnabled) return false
        val minuteOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val start = quietStartHour * 60 + quietStartMinute
        val end = quietEndHour * 60 + quietEndMinute
        return isMinuteInQuietWindow(minuteOfDay, start, end)
    }

    fun readConfig(): CompanionConfig = CompanionConfig(
        autoSpeakingEnabled = isAutoSpeakingEnabled,
        companionLanguage = companionLanguage,
        welcomeEnabled = isWelcomeEnabled,
        morningGreetingEnabled = isMorningGreetingEnabled,
        dailyCheckInEnabled = isDailyCheckInEnabled,
        batteryAlertEnabled = isBatteryAlertEnabled,
        remindersEnabled = isRemindersEnabled,
        goodNightEnabled = isGoodNightEnabled,
        speakingFrequencyMinutes = speakingFrequencyMinutes,
        quietHoursEnabled = isQuietHoursEnabled,
        quietStartHour = quietStartHour,
        quietStartMinute = quietStartMinute,
        quietEndHour = quietEndHour,
        quietEndMinute = quietEndMinute
    )

    private fun publish() {
        _config.value = readConfig()
    }

    companion object {
        private const val PREF_NAME = "jarvis_proactive_companion_prefs"
        private const val KEY_AUTO_SPEAKING = "comp_auto_speaking"
        private const val KEY_LANGUAGE = "comp_language"
        private const val KEY_WELCOME = "comp_welcome"
        private const val KEY_MORNING = "comp_morning"
        private const val KEY_CHECK_IN = "comp_checkin"
        private const val KEY_BATTERY_ALERT = "comp_battery"
        private const val KEY_REMINDERS = "comp_reminders"
        private const val KEY_GOOD_NIGHT = "comp_good_night"
        private const val KEY_FREQUENCY_MIN = "comp_frequency_min"
        private const val KEY_QUIET_ENABLED = "comp_quiet_enabled"
        private const val KEY_QUIET_START_H = "comp_quiet_start_h"
        private const val KEY_QUIET_START_M = "comp_quiet_start_m"
        private const val KEY_QUIET_END_H = "comp_quiet_end_h"
        private const val KEY_QUIET_END_M = "comp_quiet_end_m"
        private const val KEY_LAST_MORNING_DATE = "comp_last_morning_date"
        private const val KEY_LAST_NIGHT_DATE = "comp_last_night_date"
        private const val KEY_LAST_CHECKIN_MS = "comp_last_checkin_ms"
        private const val KEY_LAST_MEMORY_REMINDER_DATE = "comp_last_mem_rem_date"
        private const val KEY_RECENT_DIALOGUES = "comp_recent_dialogues"
        private const val KEY_REMINDERS_JSON = "comp_reminders_json"

        const val LANG_AUTO = "Auto (HI + BN + EN)"
        val SUPPORTED_LANGUAGES = listOf(LANG_AUTO, "Hindi", "Bengali", "English")
        val FREQUENCY_OPTIONS_MINUTES = listOf(2, 5, 10, 15, 30, 60, 120, 180)

        fun isMinuteInQuietWindow(minuteOfDay: Int, startMinute: Int, endMinute: Int): Boolean {
            return if (startMinute <= endMinute) {
                minuteOfDay in startMinute until endMinute
            } else {
                minuteOfDay >= startMinute || minuteOfDay < endMinute
            }
        }
    }
}
