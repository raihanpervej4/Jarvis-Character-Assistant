package com.jarvis.assistant.hologram

import com.google.gson.Gson
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.preferences.AppPreferences

data class SavedHoloLayout(
    val layoutName: String,
    val objects: List<HologramObject>,
    val tools: List<InstalledHoloTool>
)

/**
 * Persists Holographic Workspace projects, installed hand tools, gesture sensitivity, and SFX volume.
 */
object HologramWorkspaceStore {

    private const val KEY_SAVED_PROJECT_JSON = "holo_saved_project_json"
    private const val KEY_GESTURE_SENSITIVITY = "holo_gesture_sensitivity"
    private const val KEY_SOUND_ENABLED = "holo_sound_enabled"
    private const val KEY_SOUND_VOLUME = "holo_sound_volume"

    private val gson = Gson()

    fun saveLayout(
        layoutName: String,
        objects: List<HologramObject>,
        tools: List<InstalledHoloTool>,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ) {
        val cleanObjects = objects.map { it.copy(customVertices = null) }
        val payload = SavedHoloLayout(layoutName, cleanObjects, tools)
        prefs.setPlainPref(KEY_SAVED_PROJECT_JSON, gson.toJson(payload))
    }

    fun loadLayout(prefs: AppPreferences = JarvisApp.instance.preferences): SavedHoloLayout? {
        val raw = prefs.getPlainPref(KEY_SAVED_PROJECT_JSON, "")
        if (raw.isBlank()) return null
        return try {
            gson.fromJson(raw, SavedHoloLayout::class.java)
        } catch (_: Exception) {
            null
        }
    }

    fun getPinchSensitivity(prefs: AppPreferences = JarvisApp.instance.preferences): Float {
        return prefs.getPlainPref(KEY_GESTURE_SENSITIVITY, "0.06").toFloatOrNull()?.coerceIn(0.03f, 0.12f) ?: 0.06f
    }

    fun setPinchSensitivity(value: Float, prefs: AppPreferences = JarvisApp.instance.preferences) {
        prefs.setPlainPref(KEY_GESTURE_SENSITIVITY, value.coerceIn(0.03f, 0.12f).toString())
    }

    fun isSoundEnabled(prefs: AppPreferences = JarvisApp.instance.preferences): Boolean {
        return prefs.getPlainPref(KEY_SOUND_ENABLED, "true") == "true"
    }

    fun setSoundEnabled(enabled: Boolean, prefs: AppPreferences = JarvisApp.instance.preferences) {
        prefs.setPlainPref(KEY_SOUND_ENABLED, enabled.toString())
    }

    fun getSoundVolume(prefs: AppPreferences = JarvisApp.instance.preferences): Float {
        return prefs.getPlainPref(KEY_SOUND_VOLUME, "0.7").toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.7f
    }

    fun setSoundVolume(vol: Float, prefs: AppPreferences = JarvisApp.instance.preferences) {
        prefs.setPlainPref(KEY_SOUND_VOLUME, vol.coerceIn(0f, 1f).toString())
    }
}
