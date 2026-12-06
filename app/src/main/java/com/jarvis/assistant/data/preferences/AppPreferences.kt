package com.jarvis.assistant.data.preferences

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.data.model.GeminiConstants

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val secureApiPrefs: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            ENCRYPTED_API_PREF_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.e(TAG, "Secure API-key storage could not be initialized", e)
        null
    }
    private val gson = Gson()

    init {
        migrateApiKeyToEncryptedStorage()
        val current = prefs.getString(KEY_MODEL, null)
        if (current == null || current !in GeminiConstants.SUPPORTED_MODELS) {
            prefs.edit().putString(KEY_MODEL, GeminiConstants.DEFAULT_MODEL).apply()
        }
    }

    companion object {
        private const val PREF_NAME = "jarvis_prefs"
        private const val ENCRYPTED_API_PREF_NAME = "jarvis_secure_api_prefs"
        private const val TAG = "AppPreferences"
        private const val KEY_API_KEY = "key_api_key"
        private const val KEY_MODEL = "key_model"
        private const val KEY_VOICE = "key_voice"
        private const val KEY_STAGE_VOICE_SELECTED = "key_stage_voice_selected"
        private const val KEY_PERSONALITY = "key_personality"
        private const val KEY_USER_NAME = "key_user_name"
        private const val KEY_MIC_MUTED = "key_mic_muted"
        private const val KEY_CHAT_HISTORY = "key_chat_history"
        private const val KEY_FAVORITE_SONG = "key_favorite_song"
        private const val KEY_FAVORITE_APP = "key_favorite_app"
        private const val KEY_SONG_COUNTS = "key_song_counts"
        private const val KEY_USER_BIRTHDAY = "key_user_birthday"
        private const val KEY_USER_LOCATION = "key_user_location"
        private const val KEY_USER_AGE = "key_user_age"
        private const val KEY_DAILY_ROUTINE = "key_daily_routine"
        private const val KEY_OWNER_VOICE_ENABLED = "key_owner_voice_enabled"
        private const val KEY_OWNER_VOICE_PROFILE = "key_owner_voice_profile"
        private const val KEY_OWNER_VOICE_SAMPLES = "key_owner_voice_samples"
        private const val KEY_OWNER_VOICE_THRESHOLD = "key_owner_voice_threshold"
        private const val KEY_OWNER_VOICE_SAMPLE_COUNT = "key_owner_voice_sample_count"
        private const val KEY_LANGUAGE = "key_language"
        private const val KEY_SILENT_EXECUTION_MODE = "key_silent_execution_mode"
        private const val KEY_TASK_OVERLAY_ENABLED = "key_task_overlay_enabled"
        private const val KEY_TASK_OVERLAY_AVATAR = "key_task_overlay_avatar"
        private const val KEY_TASK_OVERLAY_MODE = "key_task_overlay_mode"
        private const val KEY_TASK_OVERLAY_EDGE = "key_task_overlay_edge"
        private const val KEY_TASK_OVERLAY_FREE_POSITION = "key_task_overlay_free_position"
        private const val KEY_TASK_OVERLAY_X = "key_task_overlay_x"
        private const val KEY_TASK_OVERLAY_Y = "key_task_overlay_y"
        private const val KEY_APP_THEME = "key_app_theme"
        private const val KEY_CUSTOM_THEME_COLOR = "key_custom_theme_color"
        private const val KEY_ORB_ANIMATION = "key_orb_animation"
        private const val KEY_ORB_SPEED = "key_orb_speed"
        private const val KEY_ORB_GLOW = "key_orb_glow"
        private const val KEY_ORB_SCALE = "key_orb_scale"
        private const val KEY_ORB_HUE = "key_orb_hue"
        private const val KEY_CUSTOM_ENDPOINT = "key_custom_endpoint"
        private const val KEY_INSTAGRAM_ACCESS_TOKEN = "key_instagram_access_token"
        private const val KEY_INSTAGRAM_USER_ID = "key_instagram_user_id"
        private const val KEY_INSTAGRAM_USERNAME = "key_instagram_username"
        private const val KEY_INSTAGRAM_AUTOMATION_ENABLED = "key_instagram_automation_enabled"
        private const val KEY_ELEVENLABS_ENABLED = "key_elevenlabs_enabled"
        private const val KEY_ELEVENLABS_API_KEY = "key_elevenlabs_api_key"
        private const val KEY_ELEVENLABS_VOICE_ID = "key_elevenlabs_voice_id"
        private const val KEY_ELEVENLABS_VOICE_NAME = "key_elevenlabs_voice_name"
        private const val KEY_ELEVENLABS_MODEL_ID = "key_elevenlabs_model_id"
        private const val KEY_ELEVENLABS_LIVE_ENABLED = "key_elevenlabs_live_enabled"
        private const val KEY_LICENSE_REMAINING_MS = "key_license_remaining_ms"
        private const val KEY_LICENSE_LIFETIME_UNLOCKED = "key_license_lifetime_unlocked"
        private const val KEY_LICENSE_USED_KEYS = "key_license_used_keys"
        private const val KEY_HOME_VISUAL_MODE = "key_home_visual_mode"
        private const val KEY_SELECTED_CHARACTER_UI_ID = "key_selected_character_ui_id"
        private const val KEY_SELECTED_VIDEO_UI_ID = "key_selected_video_ui_id"
        private const val KEY_VIDEO_UI_MUTED = "key_video_ui_muted"
        private const val KEY_STRANGER_LOCK_ENABLED = "key_stranger_lock_enabled"
        private const val KEY_ACTIVE_AI_PROVIDER = "key_active_ai_provider"
        private const val KEY_FREEMODEL_API_KEY = "key_freemodel_api_key"
        private const val KEY_FREEMODEL_MODEL_ID = "key_freemodel_model_id"
        private const val KEY_CUSTOM_AI_NAME = "key_custom_ai_name"
        private const val KEY_CUSTOM_AI_BASE_URL = "key_custom_ai_base_url"
        private const val KEY_CUSTOM_AI_API_KEY = "key_custom_ai_api_key"
        private const val KEY_CUSTOM_AI_MODEL_ID = "key_custom_ai_model_id"
        private const val KEY_CUSTOM_AI_FORMAT = "key_custom_ai_format"
        private const val KEY_RGB_EDGE_ENABLED = "key_rgb_edge_enabled"
        private const val KEY_RGB_EDGE_OVERLAY = "key_rgb_edge_overlay"
        private const val KEY_RGB_EDGE_MODE = "key_rgb_edge_mode"
        private const val KEY_RGB_EDGE_PRESET = "key_rgb_edge_preset"
        private const val KEY_RGB_EDGE_THICKNESS = "key_rgb_edge_thickness"
        private const val KEY_RGB_EDGE_INTENSITY = "key_rgb_edge_intensity"
        private const val KEY_RGB_EDGE_SPEED = "key_rgb_edge_speed"
    }

    var isOwnerVoiceEnabled: Boolean
        get() = prefs.getBoolean(KEY_OWNER_VOICE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_OWNER_VOICE_ENABLED, value).apply()

    var isStrangerLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_STRANGER_LOCK_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_STRANGER_LOCK_ENABLED, value).apply()

    var ownerVoiceThreshold: Float
        get() {
            val stored = prefs.getFloat(KEY_OWNER_VOICE_THRESHOLD, 0.70f)
            // Auto-migrate older builds that saved overly strict 0.50f threshold
            return if (stored < 0.60f) 0.70f else stored
        }
        set(value) = prefs.edit().putFloat(KEY_OWNER_VOICE_THRESHOLD, value).apply()

    var ownerVoiceSampleCount: Int
        get() = prefs.getInt(KEY_OWNER_VOICE_SAMPLE_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_OWNER_VOICE_SAMPLE_COUNT, value).apply()

    fun hasOwnerVoiceProfile(): Boolean {
        val str = prefs.getString(KEY_OWNER_VOICE_PROFILE, null)
        return !str.isNullOrBlank()
    }

    fun getOwnerVoiceProfile(): FloatArray? {
        val json = prefs.getString(KEY_OWNER_VOICE_PROFILE, null) ?: return null
        return try {
            val arr = org.json.JSONArray(json)
            FloatArray(arr.length()) { i -> arr.getDouble(i).toFloat() }
        } catch (e: Exception) {
            null
        }
    }

    fun getOwnerVoiceSamples(): List<FloatArray> {
        val json = prefs.getString(KEY_OWNER_VOICE_SAMPLES, null) ?: return emptyList()
        return try {
            val root = org.json.JSONArray(json)
            val list = mutableListOf<FloatArray>()
            for (i in 0 until root.length()) {
                val arr = root.getJSONArray(i)
                val vec = FloatArray(arr.length()) { j -> arr.getDouble(j).toFloat() }
                if (vec.isNotEmpty()) list.add(vec)
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveOwnerVoiceProfile(masterProfile: FloatArray, sampleVectors: List<FloatArray>) {
        val masterArr = org.json.JSONArray()
        for (v in masterProfile) {
            masterArr.put(v.toDouble())
        }

        val samplesArr = org.json.JSONArray()
        for (vec in sampleVectors) {
            val arr = org.json.JSONArray()
            for (v in vec) {
                arr.put(v.toDouble())
            }
            samplesArr.put(arr)
        }

        prefs.edit()
            .putString(KEY_OWNER_VOICE_PROFILE, masterArr.toString())
            .putString(KEY_OWNER_VOICE_SAMPLES, samplesArr.toString())
            .putInt(KEY_OWNER_VOICE_SAMPLE_COUNT, sampleVectors.size)
            .putBoolean(KEY_OWNER_VOICE_ENABLED, true)
            .apply()
    }

    fun saveOwnerVoiceProfile(profile: FloatArray, sampleCount: Int) {
        val arr = org.json.JSONArray()
        for (v in profile) {
            arr.put(v.toDouble())
        }
        prefs.edit()
            .putString(KEY_OWNER_VOICE_PROFILE, arr.toString())
            .putInt(KEY_OWNER_VOICE_SAMPLE_COUNT, sampleCount)
            .putBoolean(KEY_OWNER_VOICE_ENABLED, true)
            .apply()
    }

    fun clearOwnerVoiceProfile() {
        prefs.edit()
            .remove(KEY_OWNER_VOICE_PROFILE)
            .remove(KEY_OWNER_VOICE_SAMPLES)
            .remove(KEY_OWNER_VOICE_SAMPLE_COUNT)
            .putBoolean(KEY_OWNER_VOICE_ENABLED, false)
            .apply()
    }

    var apiKey: String
        get() = secureApiPrefs?.getString(KEY_API_KEY, "")?.trim() ?: ""
        set(value) {
            val secure = checkNotNull(secureApiPrefs) { "Secure API-key storage is unavailable on this device." }
            val clean = value.trim()
            val saved = if (clean.isEmpty()) secure.edit().remove(KEY_API_KEY).commit()
            else secure.edit().putString(KEY_API_KEY, clean).commit()
            check(saved) { "Could not save API key to encrypted storage." }
        }

    val canStoreApiKeySecurely: Boolean get() = secureApiPrefs != null

    var instagramAccessToken: String
        get() {
            val saved = secureApiPrefs?.getString(KEY_INSTAGRAM_ACCESS_TOKEN, "")?.trim().orEmpty()
            return if (saved.isNotBlank()) saved else com.jarvis.assistant.BuildConfig.DEFAULT_INSTAGRAM_TOKEN.trim()
        }
        set(value) {
            val clean = value.trim()
            val secure = secureApiPrefs ?: return
            if (clean.isEmpty()) secure.edit().remove(KEY_INSTAGRAM_ACCESS_TOKEN).apply()
            else secure.edit().putString(KEY_INSTAGRAM_ACCESS_TOKEN, clean).apply()
        }

    var instagramUserId: String
        get() = prefs.getString(KEY_INSTAGRAM_USER_ID, "")?.trim() ?: ""
        set(value) = prefs.edit().putString(KEY_INSTAGRAM_USER_ID, value.trim()).apply()

    var instagramUsername: String
        get() = prefs.getString(KEY_INSTAGRAM_USERNAME, "")?.trim() ?: ""
        set(value) = prefs.edit().putString(KEY_INSTAGRAM_USERNAME, value.trim()).apply()

    var isInstagramAutomationEnabled: Boolean
        get() = prefs.getBoolean(KEY_INSTAGRAM_AUTOMATION_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_INSTAGRAM_AUTOMATION_ENABLED, value).apply()

    fun getSecureCredential(key: String): String =
        secureApiPrefs?.getString(key, "")?.trim() ?: ""

    fun setSecureCredential(key: String, value: String): Boolean {
        val secure = secureApiPrefs ?: return false
        val clean = value.trim()
        return if (clean.isEmpty()) secure.edit().remove(key).commit()
        else secure.edit().putString(key, clean).commit()
    }

    fun getPlainPref(key: String, default: String = ""): String =
        prefs.getString(key, default) ?: default

    fun setPlainPref(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    var activeAiProvider: String
        get() = prefs.getString(KEY_ACTIVE_AI_PROVIDER, "GEMINI") ?: "GEMINI"
        set(value) = prefs.edit().putString(KEY_ACTIVE_AI_PROVIDER, value).apply()

    var freeModelApiKey: String
        get() = getSecureCredential(KEY_FREEMODEL_API_KEY)
        set(value) { setSecureCredential(KEY_FREEMODEL_API_KEY, value) }

    var freeModelId: String
        get() = prefs.getString(KEY_FREEMODEL_MODEL_ID, "gpt-4o-mini") ?: "gpt-4o-mini"
        set(value) = prefs.edit().putString(KEY_FREEMODEL_MODEL_ID, value.trim()).apply()

    var customAiName: String
        get() = prefs.getString(KEY_CUSTOM_AI_NAME, "Custom OpenAI API") ?: "Custom OpenAI API"
        set(value) = prefs.edit().putString(KEY_CUSTOM_AI_NAME, value.trim()).apply()

    var customAiBaseUrl: String
        get() = prefs.getString(KEY_CUSTOM_AI_BASE_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CUSTOM_AI_BASE_URL, value.trim()).apply()

    var customAiApiKey: String
        get() = getSecureCredential(KEY_CUSTOM_AI_API_KEY)
        set(value) { setSecureCredential(KEY_CUSTOM_AI_API_KEY, value) }

    var customAiModelId: String
        get() = prefs.getString(KEY_CUSTOM_AI_MODEL_ID, "gpt-4o-mini") ?: "gpt-4o-mini"
        set(value) = prefs.edit().putString(KEY_CUSTOM_AI_MODEL_ID, value.trim()).apply()

    var customAiFormat: String
        get() = prefs.getString(KEY_CUSTOM_AI_FORMAT, "OpenAI Chat Completions") ?: "OpenAI Chat Completions"
        set(value) = prefs.edit().putString(KEY_CUSTOM_AI_FORMAT, value).apply()

    private fun migrateApiKeyToEncryptedStorage() {
        val legacyKey = prefs.getString(KEY_API_KEY, null)?.trim().orEmpty()
        if (legacyKey.isEmpty()) return
        val secure = secureApiPrefs ?: run {
            prefs.edit().remove(KEY_API_KEY).commit()
            return
        }
        try {
            val existing = secure.getString(KEY_API_KEY, null)
            if (existing.isNullOrEmpty()) {
                check(secure.edit().putString(KEY_API_KEY, legacyKey).commit())
            }
            if (!secure.getString(KEY_API_KEY, null).isNullOrEmpty()) prefs.edit().remove(KEY_API_KEY).commit()
        } catch (e: Exception) {
            Log.e(TAG, "Legacy API-key migration to encrypted storage failed", e)
        }
    }

    var aiModel: String
        get() {
            val stored = prefs.getString(KEY_MODEL, GeminiConstants.DEFAULT_MODEL) ?: GeminiConstants.DEFAULT_MODEL
            if (stored !in GeminiConstants.SUPPORTED_MODELS) {
                prefs.edit().putString(KEY_MODEL, GeminiConstants.DEFAULT_MODEL).apply()
                return GeminiConstants.DEFAULT_MODEL
            }
            return stored
        }
        set(value) {
            val toSave = if (value in GeminiConstants.SUPPORTED_MODELS) value else GeminiConstants.DEFAULT_MODEL
            prefs.edit().putString(KEY_MODEL, toSave).apply()
        }

    var language: String
        get() {
            val stored = prefs.getString(KEY_LANGUAGE, GeminiConstants.DEFAULT_LANGUAGE) ?: GeminiConstants.DEFAULT_LANGUAGE
            return if (stored.contains("Auto", ignoreCase = true)) "Auto" else stored
        }
        set(value) {
            val clean = if (value.contains("Auto", ignoreCase = true)) "Auto" else value.trim()
            prefs.edit().putString(KEY_LANGUAGE, clean).apply()
        }

    var voice: String
        get() = prefs.getString(KEY_VOICE, GeminiConstants.DEFAULT_VOICE) ?: GeminiConstants.DEFAULT_VOICE
        set(value) = prefs.edit().putString(KEY_VOICE, value).apply()

    var personality: String
        get() = prefs.getString(KEY_PERSONALITY, GeminiConstants.PERSONALITY_ASSISTANT) ?: GeminiConstants.PERSONALITY_ASSISTANT
        set(value) = prefs.edit().putString(KEY_PERSONALITY, value).apply()

    var userName: String
        get() {
            val name = prefs.getString(KEY_USER_NAME, "") ?: ""
            return if (name.isBlank() || name == "Salaam") "Raihan Official 7" else name
        }
        set(value) {
            prefs.edit().putString(KEY_USER_NAME, value.trim()).commit()
        }

    var appTheme: String
        get() {
            val stored = prefs.getString(KEY_APP_THEME, "sunset") ?: "sunset"
            return when (stored) {
                "light", "pearl_white" -> "light"
                "dark", "midnight_onyx", "cyberpunk_neon", "emerald_obsidian" -> "dark"
                "red" -> "red"
                "sunset", "rose_gold" -> "sunset"
                "custom" -> "custom"
                else -> "light"
            }
        }
        set(value) = prefs.edit().putString(KEY_APP_THEME, value).apply()

    var customThemeColor: String
        get() = prefs.getString(KEY_CUSTOM_THEME_COLOR, "#FFFFFF") ?: "#FFFFFF"
        set(value) = prefs.edit().putString(KEY_CUSTOM_THEME_COLOR, value.trim()).apply()

    var orbAnimation: String
        get() {
            val valid = listOf("holographic_plasma", "cosmic_pulsar", "quantum_core", "cyber_ring", "siri_glow")
            val stored = prefs.getString(KEY_ORB_ANIMATION, "holographic_plasma") ?: "holographic_plasma"
            return if (stored in valid) stored else "holographic_plasma"
        }
        set(value) = prefs.edit().putString(KEY_ORB_ANIMATION, value).apply()

    var orbSpeed: Float
        get() = prefs.getFloat(KEY_ORB_SPEED, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_ORB_SPEED, value).apply()

    var orbGlow: Float
        get() = prefs.getFloat(KEY_ORB_GLOW, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_ORB_GLOW, value).apply()

    var orbScale: Float
        get() = prefs.getFloat(KEY_ORB_SCALE, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_ORB_SCALE, value).apply()

    var orbHue: Float
        get() = prefs.getFloat(KEY_ORB_HUE, -1f)
        set(value) = prefs.edit().putFloat(KEY_ORB_HUE, value).apply()

    var customEndpoint: String
        get() = prefs.getString(KEY_CUSTOM_ENDPOINT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CUSTOM_ENDPOINT, value.trim()).apply()

    var userBirthday: String
        get() = prefs.getString(KEY_USER_BIRTHDAY, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_USER_BIRTHDAY, value.trim()).commit()
        }

    var userLocation: String
        get() = prefs.getString(KEY_USER_LOCATION, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_USER_LOCATION, value.trim()).commit()
        }

    var userAge: String
        get() = prefs.getString(KEY_USER_AGE, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_USER_AGE, value.trim()).commit()
        }

    var dailyRoutine: String
        get() = prefs.getString(KEY_DAILY_ROUTINE, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_DAILY_ROUTINE, value.trim()).commit()
        }

    var favoriteSong: String
        get() = prefs.getString(KEY_FAVORITE_SONG, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_FAVORITE_SONG, value.trim()).commit()
        }

    var favoriteApp: String
        get() = prefs.getString(KEY_FAVORITE_APP, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_FAVORITE_APP, value.trim()).commit()
        }

    var isMicMuted: Boolean
        get() = prefs.getBoolean(KEY_MIC_MUTED, false)
        set(value) = prefs.edit().putBoolean(KEY_MIC_MUTED, value).apply()

    var isSilentExecutionMode: Boolean
        get() = prefs.getBoolean(KEY_SILENT_EXECUTION_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_SILENT_EXECUTION_MODE, value).apply()

    var isTaskOverlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_TASK_OVERLAY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_TASK_OVERLAY_ENABLED, value).apply()

    var taskOverlayAvatar: String
        get() = prefs.getString(KEY_TASK_OVERLAY_AVATAR, "ghost") ?: "ghost"
        set(value) {
            val available = listOf("alien", "blob", "cat", "circle", "cloud", "droid", "drop", "flower", "ghost", "hexagon", "mech", "pebble", "pill", "puddle", "square", "star", "triangle")
            prefs.edit().putString(KEY_TASK_OVERLAY_AVATAR, value.takeIf { it in available } ?: "ghost").apply()
        }

    /** always keeps the avatar visible while the service is alive; working limits it to active tasks. */
    var taskOverlayMode: String
        get() = prefs.getString(KEY_TASK_OVERLAY_MODE, "always") ?: "always"
        set(value) = prefs.edit().putString(KEY_TASK_OVERLAY_MODE, if (value == "working") "working" else "always").apply()

    /** Preferred dock edge. Dragging the overlay updates this to the closest edge. */
    var taskOverlayEdge: String
        get() = prefs.getString(KEY_TASK_OVERLAY_EDGE, "right") ?: "right"
        set(value) = prefs.edit().putString(KEY_TASK_OVERLAY_EDGE, value.takeIf { it in setOf("left", "right", "top", "bottom") } ?: "right").apply()

    var taskOverlayFreePosition: Boolean
        get() = prefs.getBoolean(KEY_TASK_OVERLAY_FREE_POSITION, false)
        set(value) = prefs.edit().putBoolean(KEY_TASK_OVERLAY_FREE_POSITION, value).apply()

    var taskOverlayX: Int
        get() = prefs.getInt(KEY_TASK_OVERLAY_X, -1)
        set(value) = prefs.edit().putInt(KEY_TASK_OVERLAY_X, value.coerceAtLeast(0)).apply()

    var taskOverlayY: Int
        get() = prefs.getInt(KEY_TASK_OVERLAY_Y, -1)
        set(value) = prefs.edit().putInt(KEY_TASK_OVERLAY_Y, value.coerceAtLeast(0)).apply()

    fun getSongPlayCounts(): MutableMap<String, Int> {
        val json = prefs.getString(KEY_SONG_COUNTS, null) ?: return mutableMapOf()
        return try {
            val type = object : TypeToken<MutableMap<String, Int>>() {}.type
            gson.fromJson(json, type) ?: mutableMapOf()
        } catch (e: Exception) {
            mutableMapOf()
        }
    }

    fun recordSongPlay(rawSong: String): String {
        val cleanSong = rawSong.trim()
        if (cleanSong.isBlank()) return favoriteSong

        val counts = getSongPlayCounts()
        val currentCount = counts.getOrDefault(cleanSong.lowercase(), 0) + 1
        counts[cleanSong.lowercase()] = currentCount

        // Update stored JSON
        prefs.edit().putString(KEY_SONG_COUNTS, gson.toJson(counts)).apply()

        // Auto-promote to favorite song if played at least 2 times, or if favoriteSong is empty
        val currentFav = favoriteSong
        if (currentFav.isBlank() || currentCount >= 2) {
            // Find most played song
            val topSong = counts.maxByOrNull { it.value }?.key
            if (!topSong.isNullOrBlank()) {
                favoriteSong = cleanSong
            }
        }
        return favoriteSong
    }

    fun loadChatHistory(): List<ChatTurn> {
        val json = prefs.getString(KEY_CHAT_HISTORY, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<ChatTurn>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveChatHistory(history: List<ChatTurn>) {
        val json = gson.toJson(history)
        prefs.edit().putString(KEY_CHAT_HISTORY, json).apply()
    }

    fun clearChatHistory() {
        prefs.edit().remove(KEY_CHAT_HISTORY).apply()
    }

    var elevenLabsEnabled: Boolean
        get() = prefs.getBoolean(
            KEY_ELEVENLABS_ENABLED,
            com.jarvis.assistant.BuildConfig.DEFAULT_ELEVENLABS_API_KEY.isNotBlank()
        )
        set(value) = prefs.edit().putBoolean(KEY_ELEVENLABS_ENABLED, value).apply()

    var elevenLabsApiKey: String
        get() = prefs.getString(KEY_ELEVENLABS_API_KEY, "")
            ?.ifBlank { com.jarvis.assistant.BuildConfig.DEFAULT_ELEVENLABS_API_KEY }
            ?: com.jarvis.assistant.BuildConfig.DEFAULT_ELEVENLABS_API_KEY
        set(value) = prefs.edit().putString(KEY_ELEVENLABS_API_KEY, value.trim()).apply()

    var elevenLabsVoiceId: String
        get() {
            val defaultId = com.jarvis.assistant.BuildConfig.DEFAULT_ELEVENLABS_VOICE_ID.ifBlank { "NS2XUDKoFptzsjBWNOWe" }
            return prefs.getString(KEY_ELEVENLABS_VOICE_ID, defaultId)?.ifBlank { defaultId } ?: defaultId
        }
        set(value) = prefs.edit().putString(KEY_ELEVENLABS_VOICE_ID, value.trim()).apply()

    var elevenLabsVoiceName: String
        get() = prefs.getString(KEY_ELEVENLABS_VOICE_NAME, "Custom Boss Voice") ?: "Custom Boss Voice"
        set(value) = prefs.edit().putString(KEY_ELEVENLABS_VOICE_NAME, value.trim()).apply()

    var elevenLabsModelId: String
        get() = prefs.getString(KEY_ELEVENLABS_MODEL_ID, "eleven_multilingual_v2")
            ?.ifBlank { "eleven_multilingual_v2" } ?: "eleven_multilingual_v2"
        set(value) = prefs.edit().putString(KEY_ELEVENLABS_MODEL_ID, value.trim()).apply()

    var elevenLabsLiveEnabled: Boolean
        get() = prefs.getBoolean(KEY_ELEVENLABS_LIVE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ELEVENLABS_LIVE_ENABLED, value).apply()

    fun isElevenLabsReady(): Boolean =
        elevenLabsEnabled && elevenLabsApiKey.isNotBlank() && elevenLabsVoiceId.isNotBlank()

    var rgbEdgeLightEnabled: Boolean
        get() = prefs.getBoolean(KEY_RGB_EDGE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_RGB_EDGE_ENABLED, value).apply()

    var rgbEdgeOverlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_RGB_EDGE_OVERLAY, false)
        set(value) = prefs.edit().putBoolean(KEY_RGB_EDGE_OVERLAY, value).apply()

    var rgbEdgeMode: String
        get() = prefs.getString(KEY_RGB_EDGE_MODE, "always") ?: "always"
        set(value) = prefs.edit().putString(KEY_RGB_EDGE_MODE, value).apply()

    var rgbEdgePreset: String
        get() = prefs.getString(KEY_RGB_EDGE_PRESET, "rainbow") ?: "rainbow"
        set(value) = prefs.edit().putString(KEY_RGB_EDGE_PRESET, value).apply()

    var rgbEdgeThicknessDp: Float
        get() = prefs.getFloat(KEY_RGB_EDGE_THICKNESS, 4.5f).coerceIn(2f, 12f)
        set(value) = prefs.edit().putFloat(KEY_RGB_EDGE_THICKNESS, value.coerceIn(2f, 12f)).apply()

    var rgbEdgeIntensity: Float
        get() = prefs.getFloat(KEY_RGB_EDGE_INTENSITY, 0.90f).coerceIn(0.25f, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_RGB_EDGE_INTENSITY, value.coerceIn(0.25f, 1.0f)).apply()

    var rgbEdgeSpeed: Float
        get() = prefs.getFloat(KEY_RGB_EDGE_SPEED, 1.0f).coerceIn(0.3f, 2.5f)
        set(value) = prefs.edit().putFloat(KEY_RGB_EDGE_SPEED, value.coerceIn(0.3f, 2.5f)).apply()

    var licenseRemainingMillis: Long
        get() = prefs.getLong(KEY_LICENSE_REMAINING_MS, 60_000L).coerceAtLeast(0L)
        set(value) = prefs.edit().putLong(KEY_LICENSE_REMAINING_MS, value.coerceAtLeast(0L)).apply()

    var isLifetimeLicenseUnlocked: Boolean
        get() = prefs.getBoolean(KEY_LICENSE_LIFETIME_UNLOCKED, false)
        set(value) = prefs.edit().putBoolean(KEY_LICENSE_LIFETIME_UNLOCKED, value).apply()

    var isStageVoiceSelected: Boolean
        get() = prefs.getBoolean(KEY_STAGE_VOICE_SELECTED, false)
        set(value) = prefs.edit().putBoolean(KEY_STAGE_VOICE_SELECTED, value).apply()

    var activeHomeVisualMode: String
        get() = prefs.getString(KEY_HOME_VISUAL_MODE, "default") ?: "default"
        set(value) = prefs.edit().putString(KEY_HOME_VISUAL_MODE, value).apply()

    var selectedCharacterUiId: String
        get() = prefs.getString(KEY_SELECTED_CHARACTER_UI_ID, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SELECTED_CHARACTER_UI_ID, value).apply()

    var selectedVideoUiId: String
        get() = prefs.getString(KEY_SELECTED_VIDEO_UI_ID, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SELECTED_VIDEO_UI_ID, value).apply()

    var isVideoUiMuted: Boolean
        get() = prefs.getBoolean(KEY_VIDEO_UI_MUTED, true)
        set(value) = prefs.edit().putBoolean(KEY_VIDEO_UI_MUTED, value).apply()

    fun getUsedLicenseKeys(): Set<String> =
        prefs.getStringSet(KEY_LICENSE_USED_KEYS, emptySet())?.toSet() ?: emptySet()

    fun addUsedLicenseKey(key: String) {
        val updated = getUsedLicenseKeys().toMutableSet()
        updated.add(key.trim().uppercase(java.util.Locale.ROOT))
        prefs.edit().putStringSet(KEY_LICENSE_USED_KEYS, updated).apply()
    }
}
