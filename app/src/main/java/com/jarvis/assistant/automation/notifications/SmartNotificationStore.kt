package com.jarvis.assistant.automation.notifications

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SmartNotificationItem(
    val id: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val timestampMs: Long,
    val isRead: Boolean = false
)

/**
 * Temporarily and securely stores recent phone notifications using AES-256 EncryptedSharedPreferences
 * with automatic 24-hour expiry and duplicate suppression.
 */
class SmartNotificationStore(context: Context) {

    private val appContext = context.applicationContext
    private val gson = Gson()
    private val configPrefs: SharedPreferences =
        appContext.getSharedPreferences(PREF_CONFIG, Context.MODE_PRIVATE)

    private val securePrefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            PREF_SECURE_NOTIFS,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.e(TAG, "EncryptedSharedPreferences unavailable; falling back to private prefs", e)
        configPrefs
    }

    private val _notifications = MutableStateFlow(loadValidNotifications())
    val notifications: StateFlow<List<SmartNotificationItem>> = _notifications.asStateFlow()

    var isReaderEnabled: Boolean
        get() = configPrefs.getBoolean(KEY_READER_ENABLED, true)
        set(value) {
            configPrefs.edit().putBoolean(KEY_READER_ENABLED, value).apply()
        }

    @Synchronized
    fun recordNotification(item: SmartNotificationItem): Boolean {
        val now = System.currentTimeMillis()
        val current = loadValidNotifications(now).toMutableList()

        // Deduplicate identical notification re-posts within 90 seconds
        val duplicate = current.any { existing ->
            existing.packageName == item.packageName &&
                existing.title.equals(item.title, ignoreCase = true) &&
                existing.text.equals(item.text, ignoreCase = true) &&
                (now - existing.timestampMs) < 90_000L
        }
        if (duplicate) return false

        current.add(0, item)
        val trimmed = current.take(MAX_STORED_ITEMS)
        saveList(trimmed)
        return true
    }

    @Synchronized
    fun getRecentNotifications(onlyUnread: Boolean = false): List<SmartNotificationItem> {
        val list = loadValidNotifications()
        return if (onlyUnread) list.filter { !it.isRead } else list
    }

    @Synchronized
    fun markRead(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val idSet = ids.toSet()
        val updated = loadValidNotifications().map {
            if (it.id in idSet) it.copy(isRead = true) else it
        }
        saveList(updated)
    }

    @Synchronized
    fun markAllRead() {
        val updated = loadValidNotifications().map { it.copy(isRead = true) }
        saveList(updated)
    }

    @Synchronized
    fun clearHistory() {
        securePrefs.edit().remove(KEY_NOTIF_LIST_JSON).apply()
        _notifications.value = emptyList()
    }

    private fun loadValidNotifications(now: Long = System.currentTimeMillis()): List<SmartNotificationItem> {
        val raw = securePrefs.getString(KEY_NOTIF_LIST_JSON, null) ?: return emptyList()
        val list: List<SmartNotificationItem> = try {
            val type = object : TypeToken<List<SmartNotificationItem>>() {}.type
            gson.fromJson(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        val valid = list.filter { (now - it.timestampMs) <= TTL_24_HOURS_MS }
        if (valid.size != list.size) {
            saveList(valid)
        }
        return valid
    }

    private fun saveList(items: List<SmartNotificationItem>) {
        securePrefs.edit().putString(KEY_NOTIF_LIST_JSON, gson.toJson(items)).apply()
        _notifications.value = items
    }

    fun resolveFriendlyAppName(packageName: String): String {
        KNOWN_APP_NAMES[packageName]?.let { return it }
        return try {
            val pm = appContext.packageManager
            val ai = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(ai).toString().ifBlank { packageName }
        } catch (_: Exception) {
            packageName.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
        }
    }

    companion object {
        private const val TAG = "SmartNotifStore"
        private const val PREF_CONFIG = "jarvis_smart_notif_config"
        private const val PREF_SECURE_NOTIFS = "jarvis_smart_notif_secure"
        private const val KEY_READER_ENABLED = "smart_notif_reader_enabled"
        private const val KEY_NOTIF_LIST_JSON = "smart_notif_items_json"
        private const val MAX_STORED_ITEMS = 40
        private const val TTL_24_HOURS_MS = 24L * 60 * 60 * 1000L

        val KNOWN_APP_NAMES = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "com.instagram.android" to "Instagram",
            "com.instagram.lite" to "Instagram Lite",
            "org.telegram.messenger" to "Telegram",
            "org.telegram.plus" to "Telegram",
            "com.google.android.gm" to "Gmail",
            "com.facebook.orca" to "Messenger",
            "com.facebook.katana" to "Facebook",
            "com.google.android.apps.messaging" to "Messages",
            "com.twitter.android" to "X"
        )
    }
}
