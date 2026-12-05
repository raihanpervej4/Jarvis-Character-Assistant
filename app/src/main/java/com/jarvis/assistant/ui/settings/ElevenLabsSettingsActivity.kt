package com.jarvis.assistant.ui.settings

import android.graphics.Color
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.audio.ElevenLabsVoiceEngine
import com.jarvis.assistant.audio.SpeechCoordinator
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.databinding.ActivityElevenlabsSettingsBinding
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ElevenLabsSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityElevenlabsSettingsBinding
    private val preferences by lazy { JarvisApp.instance.preferences }

    private val models = listOf(
        "eleven_multilingual_v2",
        "eleven_flash_v2_5",
        "eleven_turbo_v2_5"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityElevenlabsSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ThemeManager.applyDynamicBackground(binding.root)

        binding.btnBackElevenLabs.setOnClickListener { finish() }

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, models).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        binding.spinnerElevenLabsModel.adapter = adapter

        bindCurrentValues()
        setupActions()
    }

    private fun bindCurrentValues() {
        binding.switchElevenLabsEnabled.isChecked = preferences.elevenLabsEnabled
        binding.switchElevenLabsLive.isChecked = preferences.elevenLabsLiveEnabled
        binding.etElevenLabsApiKey.setText(preferences.elevenLabsApiKey)
        binding.etElevenLabsVoiceId.setText(preferences.elevenLabsVoiceId)
        binding.tvSelectedVoiceName.text = "Selected Voice: ${preferences.elevenLabsVoiceName.ifBlank { preferences.elevenLabsVoiceId }}"
        val idx = models.indexOf(preferences.elevenLabsModelId).coerceAtLeast(0)
        binding.spinnerElevenLabsModel.setSelection(idx)
        refreshBadge()
    }

    private fun saveInputsToPrefs(): Boolean {
        val enabled = binding.switchElevenLabsEnabled.isChecked
        val live = binding.switchElevenLabsLive.isChecked
        val apiKey = binding.etElevenLabsApiKey.text?.toString()?.trim().orEmpty()
        val voiceId = binding.etElevenLabsVoiceId.text?.toString()?.trim().orEmpty()
        val model = models.getOrElse(binding.spinnerElevenLabsModel.selectedItemPosition) { "eleven_multilingual_v2" }

        if (enabled && apiKey.isBlank()) {
            Toast.makeText(this, "Please enter your ElevenLabs API Key first.", Toast.LENGTH_SHORT).show()
            return false
        }
        val prevVoiceId = preferences.elevenLabsVoiceId
        val prevLive = preferences.elevenLabsLiveEnabled
        val prevEnabled = preferences.elevenLabsEnabled

        SpeechCoordinator.stopAll()
        SpeechCoordinator.resetDedup()

        preferences.elevenLabsEnabled = enabled
        preferences.elevenLabsLiveEnabled = live
        preferences.elevenLabsApiKey = apiKey
        if (voiceId.isNotBlank()) {
            preferences.elevenLabsVoiceId = voiceId
            if (!voiceId.equals(prevVoiceId, ignoreCase = true) && binding.tvSelectedVoiceName.text?.contains(voiceId) != true) {
                val presetMatch = ElevenLabsVoiceEngine.BUILTIN_FREE_PRESETS.firstOrNull {
                    it.voiceId.equals(voiceId, ignoreCase = true)
                }
                preferences.elevenLabsVoiceName = presetMatch?.name ?: "Custom (${voiceId.take(8)})"
                binding.tvSelectedVoiceName.text = "Selected Voice: ${preferences.elevenLabsVoiceName}"
            }
        }
        preferences.elevenLabsModelId = model
        refreshBadge()
        if (JarvisConversationService.isSessionOn.value && (prevLive != live || prevEnabled != enabled || !voiceId.equals(prevVoiceId, ignoreCase = true))) {
            JarvisConversationService.restartSession()
        }
        return true
    }

    private fun refreshBadge() {
        val ready = preferences.isElevenLabsReady()
        if (ready) {
            binding.tvElevenLabsStatusBadge.text = "ACTIVE"
            binding.tvElevenLabsStatusBadge.setTextColor(Color.parseColor("#10B981"))
            binding.tvElevenLabsStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge_green)
        } else {
            binding.tvElevenLabsStatusBadge.text = if (preferences.elevenLabsEnabled) "NO KEY" else "OFF"
            binding.tvElevenLabsStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge)
        }
    }

    private fun setupActions() {
        binding.btnSaveElevenLabs.setOnClickListener {
            if (saveInputsToPrefs()) {
                Toast.makeText(this, "ElevenLabs voice settings saved.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnFetchVoices.setOnClickListener {
            val apiKey = binding.etElevenLabsApiKey.text?.toString()?.trim().orEmpty()
            if (apiKey.isBlank()) {
                Toast.makeText(this, "Enter your ElevenLabs API key first to load your voices.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            binding.btnFetchVoices.isEnabled = false
            binding.btnFetchVoices.text = "Loading voices..."
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    ElevenLabsVoiceEngine.fetchAccountVoices(apiKey)
                }
                binding.btnFetchVoices.isEnabled = true
                binding.btnFetchVoices.text = "Load My Voices from ElevenLabs"
                result.onSuccess { voices ->
                    if (voices.isEmpty()) {
                        Toast.makeText(this@ElevenLabsSettingsActivity, "No voices found on this account.", Toast.LENGTH_SHORT).show()
                        return@onSuccess
                    }
                    val labels = voices.map { "${it.name} (${it.category})" }.toTypedArray()
                    showVoicePickerDialog("Select ElevenLabs Voice", voices, labels)
                }.onFailure { err ->
                    val presets = ElevenLabsVoiceEngine.BUILTIN_FREE_PRESETS
                    val labels = presets.map { it.name }.toTypedArray()
                    Toast.makeText(
                        this@ElevenLabsSettingsActivity,
                        "Key lacks voices_read (${err.message}). Showing Free Plan preset voices:",
                        Toast.LENGTH_LONG
                    ).show()
                    showVoicePickerDialog("Select Free Preset Voice (or enter custom ID)", presets, labels)
                }
            }
        }

        binding.btnTestElevenLabsVoice.setOnClickListener {
            if (!saveInputsToPrefs()) return@setOnClickListener
            if (!preferences.isElevenLabsReady()) {
                Toast.makeText(this, "Turn ON ElevenLabs and enter API Key + Voice ID first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            binding.btnTestElevenLabsVoice.isEnabled = false
            binding.btnTestElevenLabsVoice.text = "Synthesizing..."
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    ElevenLabsVoiceEngine.speakBlocking(
                        context = this@ElevenLabsSettingsActivity,
                        text = "Hello Boss! Main aapki ElevenLabs custom voice hoon, aur ab main bilkul aapke style mein baat kar sakti hoon!",
                        allowOverMusic = true,
                        respectDnd = false,
                        bypassCallGuard = true
                    )
                }
                binding.btnTestElevenLabsVoice.isEnabled = true
                binding.btnTestElevenLabsVoice.text = "Test Custom Voice Now"
                if (!ok) {
                    val detail = ElevenLabsVoiceEngine.lastErrorMessage ?: "Check API key, plan voice limit, or internet."
                    Toast.makeText(this@ElevenLabsSettingsActivity, "ElevenLabs failed: $detail", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showVoicePickerDialog(
        title: String,
        voices: List<com.jarvis.assistant.audio.ElevenLabsVoiceItem>,
        labels: Array<String>
    ) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setItems(labels) { _, which ->
                val picked = voices[which]
                binding.etElevenLabsVoiceId.setText(picked.voiceId)
                preferences.elevenLabsVoiceId = picked.voiceId
                preferences.elevenLabsVoiceName = picked.name
                binding.tvSelectedVoiceName.text = "Selected Voice: ${picked.name}"
                Toast.makeText(this, "Selected ${picked.name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
