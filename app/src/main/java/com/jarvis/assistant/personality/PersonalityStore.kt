package com.jarvis.assistant.personality

import android.content.Context
import android.content.SharedPreferences

/**
 * Abstraction for persistent local storage of MYRA's personality state,
 * greeting history, dialogue variation history, and conversation context.
 */
interface PersonalityStore {
    fun getString(key: String, default: String = ""): String
    fun putString(key: String, value: String)
    fun getLong(key: String, default: Long = 0L): Long
    fun putLong(key: String, value: Long)
    fun getInt(key: String, default: Int = 0): Int
    fun putInt(key: String, value: Int)
    fun getBoolean(key: String, default: Boolean = false): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun clearAll()
}

class SharedPrefsPersonalityStore(context: Context) : PersonalityStore {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREF_NAME = "myra_personality_prefs"
    }

    override fun getString(key: String, default: String): String =
        prefs.getString(key, default) ?: default

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun getLong(key: String, default: Long): Long =
        prefs.getLong(key, default)

    override fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    override fun getInt(key: String, default: Int): Int =
        prefs.getInt(key, default)

    override fun putInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }

    override fun getBoolean(key: String, default: Boolean): Boolean =
        prefs.getBoolean(key, default)

    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    override fun clearAll() {
        prefs.edit().clear().apply()
    }
}

/**
 * Pure JVM storage implementation for unit tests and restart simulations.
 */
class InMemoryPersonalityStore : PersonalityStore {
    private val data = LinkedHashMap<String, Any>()

    override fun getString(key: String, default: String): String =
        data[key] as? String ?: default

    override fun putString(key: String, value: String) {
        data[key] = value
    }

    override fun getLong(key: String, default: Long): Long =
        (data[key] as? Number)?.toLong() ?: default

    override fun putLong(key: String, value: Long) {
        data[key] = value
    }

    override fun getInt(key: String, default: Int): Int =
        (data[key] as? Number)?.toInt() ?: default

    override fun putInt(key: String, value: Int) {
        data[key] = value
    }

    override fun getBoolean(key: String, default: Boolean): Boolean =
        data[key] as? Boolean ?: default

    override fun putBoolean(key: String, value: Boolean) {
        data[key] = value
    }

    override fun clearAll() {
        data.clear()
    }
}
