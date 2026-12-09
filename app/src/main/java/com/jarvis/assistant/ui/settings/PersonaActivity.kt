package com.jarvis.assistant.ui.settings

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import android.text.Editable
import android.text.TextWatcher
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.databinding.ActivityPersonaBinding
import com.jarvis.assistant.util.ThemeManager

class PersonaActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPersonaBinding
    private val preferences by lazy { JarvisApp.instance.preferences }

    private var currentSelectedPersona = GeminiConstants.PERSONALITY_ASSISTANT

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityPersonaBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ThemeManager.applyDynamicBackground(binding.root)

        setupUI()
        loadInitialState()
        setupListeners()
    }

    private fun setupUI() {
        binding.btnBack.setOnClickListener {
            finish()
        }
    }

    private fun loadInitialState() {
        val current = preferences.personality
        val initialPersona = when (current) {
            GeminiConstants.PERSONALITY_GIRLFRIEND -> GeminiConstants.PERSONALITY_GIRLFRIEND
            GeminiConstants.PERSONALITY_ANGRY_GF -> GeminiConstants.PERSONALITY_ANGRY_GF
            GeminiConstants.PERSONALITY_BOYFRIEND -> GeminiConstants.PERSONALITY_BOYFRIEND
            GeminiConstants.PERSONALITY_CONTENT_CREATOR -> GeminiConstants.PERSONALITY_CONTENT_CREATOR
            GeminiConstants.PERSONALITY_ULTRA_ROAST -> GeminiConstants.PERSONALITY_ULTRA_ROAST
            GeminiConstants.PERSONALITY_TECHGPT_X -> GeminiConstants.PERSONALITY_TECHGPT_X
            else -> GeminiConstants.PERSONALITY_ASSISTANT
        }
        selectPersona(initialPersona, updateVoiceDefault = false)

        binding.etUserName.setText(preferences.userName.ifBlank { "Raihan Official 7" })

        if (preferences.isEmotionalCryingVoiceSelected) {
            binding.rbVoiceEmotionalCrying.isChecked = true
        } else if (preferences.isSukunaVoiceSelected) {
            binding.rbVoiceSukuna.isChecked = true
        } else if (preferences.isStageVoiceSelected) {
            binding.rbVoiceRichaStage.isChecked = true
        } else {
            selectVoice(preferences.voice)
        }
        updatePersonaPreview()
        selectMoodRadio(preferences.assistantMood)
        binding.scrollPersona.post { binding.scrollPersona.scrollTo(0, 0) }
    }

    private fun selectMoodRadio(moodKey: String) {
        when (com.jarvis.assistant.personality.AssistantMood.fromKey(moodKey)) {
            com.jarvis.assistant.personality.AssistantMood.FRIENDLY -> binding.rbMoodFriendly.isChecked = true
            com.jarvis.assistant.personality.AssistantMood.FUNNY -> binding.rbMoodFunny.isChecked = true
            com.jarvis.assistant.personality.AssistantMood.SARCASTIC -> binding.rbMoodSarcastic.isChecked = true
            com.jarvis.assistant.personality.AssistantMood.SERIOUS -> binding.rbMoodSerious.isChecked = true
            com.jarvis.assistant.personality.AssistantMood.CARING -> binding.rbMoodCaring.isChecked = true
            com.jarvis.assistant.personality.AssistantMood.PLAYFUL -> binding.rbMoodPlayful.isChecked = true
            else -> binding.rbMoodAuto.isChecked = true
        }
    }

    private fun getSelectedMoodKey(): String {
        return when {
            binding.rbMoodFriendly.isChecked -> "Friendly"
            binding.rbMoodFunny.isChecked -> "Funny"
            binding.rbMoodSarcastic.isChecked -> "Sarcastic"
            binding.rbMoodSerious.isChecked -> "Serious"
            binding.rbMoodCaring.isChecked -> "Caring"
            binding.rbMoodPlayful.isChecked -> "Playful"
            else -> "Auto"
        }
    }

    private fun setupListeners() {
        binding.etUserName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updatePersonaPreview()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.cardPersonaJarvis.setOnClickListener {
            selectPersona(GeminiConstants.PERSONALITY_ASSISTANT, updateVoiceDefault = true)
        }

        binding.cardPersonaGirlfriend.setOnClickListener {
            selectPersona(GeminiConstants.PERSONALITY_GIRLFRIEND, updateVoiceDefault = true)
        }

        binding.cardPersonaAngryGf.setOnClickListener {
            selectPersona(GeminiConstants.PERSONALITY_ANGRY_GF, updateVoiceDefault = true)
        }

        binding.cardPersonaBoyfriend.setOnClickListener {
            selectPersona(GeminiConstants.PERSONALITY_BOYFRIEND, updateVoiceDefault = true)
        }

        binding.cardPersonaTechGpt.setOnClickListener {
            selectPersona(GeminiConstants.PERSONALITY_TECHGPT_X, updateVoiceDefault = true)
        }

        binding.cardPersonaContentCreator.setOnClickListener {
            selectPersona(GeminiConstants.PERSONALITY_CONTENT_CREATOR, updateVoiceDefault = true)
        }

        binding.cardPersonaUltraRoast.setOnClickListener {
            selectPersona(GeminiConstants.PERSONALITY_ULTRA_ROAST, updateVoiceDefault = true)
        }

        binding.rgVoiceGroup.setOnCheckedChangeListener { _, _ ->
            updatePersonaPreview()
        }

        binding.btnPreviewEmotionalCrying.setOnClickListener {
            binding.btnPreviewSukuna.text = "▶ Preview Sukuna Voice"
            com.jarvis.assistant.audio.EmotionalVoicePreviewPlayer.togglePreview(
                context = this,
                rawResId = com.jarvis.assistant.R.raw.voice_preview_emotional_crying,
                onStateChanged = { playing ->
                    binding.btnPreviewEmotionalCrying.text = if (playing) {
                        "■ Stop Preview (Playing...)"
                    } else {
                        "▶ Preview Emotional Female Voice"
                    }
                },
                onError = { err ->
                    Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                }
            )
        }

        binding.btnPreviewSukuna.setOnClickListener {
            binding.btnPreviewEmotionalCrying.text = "▶ Preview Emotional Female Voice"
            com.jarvis.assistant.audio.EmotionalVoicePreviewPlayer.togglePreview(
                context = this,
                rawResId = com.jarvis.assistant.R.raw.voice_preview_sukuna,
                onStateChanged = { playing ->
                    binding.btnPreviewSukuna.text = if (playing) {
                        "■ Stop Preview (Playing...)"
                    } else {
                        "▶ Preview Sukuna Voice"
                    }
                },
                onError = { err ->
                    Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                }
            )
        }

        binding.btnActivatePersona.setOnClickListener {
            saveAndActivate()
        }
    }

    private fun selectPersona(personaKey: String, updateVoiceDefault: Boolean) {
        currentSelectedPersona = personaKey

        binding.rbSelectJarvis.isChecked = (personaKey == GeminiConstants.PERSONALITY_ASSISTANT)
        binding.rbSelectGirlfriend.isChecked = (personaKey == GeminiConstants.PERSONALITY_GIRLFRIEND)
        binding.rbSelectAngryGf.isChecked = (personaKey == GeminiConstants.PERSONALITY_ANGRY_GF)
        binding.rbSelectBoyfriend.isChecked = (personaKey == GeminiConstants.PERSONALITY_BOYFRIEND)
        binding.rbSelectTechGpt.isChecked = (personaKey == GeminiConstants.PERSONALITY_TECHGPT_X)
        binding.rbSelectContentCreator.isChecked = (personaKey == GeminiConstants.PERSONALITY_CONTENT_CREATOR)
        binding.rbSelectUltraRoast.isChecked = (personaKey == GeminiConstants.PERSONALITY_ULTRA_ROAST)

        if (updateVoiceDefault) {
            when (personaKey) {
                GeminiConstants.PERSONALITY_GIRLFRIEND -> selectVoice("Aoede")
                GeminiConstants.PERSONALITY_ANGRY_GF,
                GeminiConstants.PERSONALITY_BOYFRIEND -> selectVoice("Fenrir")
                GeminiConstants.PERSONALITY_CONTENT_CREATOR,
                GeminiConstants.PERSONALITY_ULTRA_ROAST,
                GeminiConstants.PERSONALITY_TECHGPT_X -> selectVoice("Puck")
                else -> selectVoice("Charon")
            }
        }
        if (::binding.isInitialized) updatePersonaPreview()
    }

    private fun updatePersonaPreview() {
        if (!::binding.isInitialized) return
        val persona = when (currentSelectedPersona) {
            GeminiConstants.PERSONALITY_GIRLFRIEND -> "Pari"
            GeminiConstants.PERSONALITY_ANGRY_GF -> "Kabir (Angry Mode)"
            GeminiConstants.PERSONALITY_BOYFRIEND -> "Kabir"
            GeminiConstants.PERSONALITY_CONTENT_CREATOR -> "Content Creator"
            GeminiConstants.PERSONALITY_ULTRA_ROAST -> "Ultra Roast Mode"
            GeminiConstants.PERSONALITY_TECHGPT_X -> "Raihan Official 7"
            else -> "Jarvis Pro"
        }
        val operator = binding.etUserName.text?.toString()?.trim().takeUnless { it.isNullOrBlank() } ?: "Raihan Official 7"
        val voiceLabel = when {
            binding.rbVoiceEmotionalCrying.isChecked -> com.jarvis.assistant.audio.ElevenLabsVoiceEngine.EMOTIONAL_CRYING_VOICE_NAME
            binding.rbVoiceSukuna.isChecked -> com.jarvis.assistant.audio.ElevenLabsVoiceEngine.SUKUNA_VOICE_NAME
            binding.rbVoiceRichaStage.isChecked -> "Richa (Stage)"
            binding.rbVoiceMyra.isChecked -> "Myra (Feeling)"
            else -> getSelectedVoice()
        }
        binding.tvPersonaPreview.text = "$persona · $voiceLabel"
        binding.tvPersonaGreeting.text = "Ready to help, $operator."
    }

    private fun selectVoice(voiceName: String) {
        when (voiceName.lowercase()) {
            "emotional_crying", "crying", "anika" -> binding.rbVoiceEmotionalCrying.isChecked = true
            "sukuna" -> binding.rbVoiceSukuna.isChecked = true
            "richa_stage", "richa" -> binding.rbVoiceRichaStage.isChecked = true
            "myra", "leda" -> binding.rbVoiceMyra.isChecked = true
            "aoede" -> binding.rbVoiceAoede.isChecked = true
            "kore" -> binding.rbVoiceKore.isChecked = true
            "fenrir" -> binding.rbVoiceFenrir.isChecked = true
            "puck" -> binding.rbVoicePuck.isChecked = true
            "charon" -> binding.rbVoiceCharon.isChecked = true
            else -> binding.rbVoicePuck.isChecked = true
        }
    }

    private fun getSelectedVoice(): String {
        return when {
            binding.rbVoiceEmotionalCrying.isChecked -> "Aoede"
            binding.rbVoiceSukuna.isChecked -> "Fenrir"
            binding.rbVoiceRichaStage.isChecked -> "Aoede"
            binding.rbVoiceMyra.isChecked -> "Leda"
            binding.rbVoiceAoede.isChecked -> "Aoede"
            binding.rbVoiceKore.isChecked -> "Kore"
            binding.rbVoiceFenrir.isChecked -> "Fenrir"
            binding.rbVoiceCharon.isChecked -> "Charon"
            else -> "Puck"
        }
    }

    private fun saveAndActivate() {
        val userName = binding.etUserName.text?.toString()?.trim()
        if (!userName.isNullOrBlank()) {
            preferences.userName = userName
        } else {
            preferences.userName = "Raihan Official 7"
        }

        com.jarvis.assistant.audio.EmotionalVoicePreviewPlayer.stop()
        val voice = getSelectedVoice()
        val isCryingSelected = binding.rbVoiceEmotionalCrying.isChecked
        val isSukunaSelected = binding.rbVoiceSukuna.isChecked
        preferences.isEmotionalCryingVoiceSelected = isCryingSelected
        preferences.isSukunaVoiceSelected = isSukunaSelected
        preferences.isStageVoiceSelected = binding.rbVoiceRichaStage.isChecked

        if (isCryingSelected && preferences.elevenLabsApiKey.isNotBlank()) {
            preferences.elevenLabsEnabled = true
            preferences.elevenLabsLiveEnabled = true
            preferences.elevenLabsVoiceId = com.jarvis.assistant.audio.ElevenLabsVoiceEngine.EMOTIONAL_CRYING_VOICE_ID
            preferences.elevenLabsVoiceName = com.jarvis.assistant.audio.ElevenLabsVoiceEngine.EMOTIONAL_CRYING_VOICE_NAME
            Thread {
                runCatching {
                    val resolvedId = com.jarvis.assistant.audio.ElevenLabsVoiceEngine.resolveOrCloneEmotionalCryingVoice(
                        applicationContext,
                        preferences.elevenLabsApiKey
                    )
                    preferences.elevenLabsVoiceId = resolvedId
                }
            }.start()
        } else if (isSukunaSelected && preferences.elevenLabsApiKey.isNotBlank()) {
            preferences.elevenLabsEnabled = true
            preferences.elevenLabsLiveEnabled = true
            preferences.elevenLabsVoiceId = com.jarvis.assistant.audio.ElevenLabsVoiceEngine.SUKUNA_VOICE_ID
            preferences.elevenLabsVoiceName = com.jarvis.assistant.audio.ElevenLabsVoiceEngine.SUKUNA_VOICE_NAME
            Thread {
                runCatching {
                    val resolvedId = com.jarvis.assistant.audio.ElevenLabsVoiceEngine.resolveOrCloneSukunaVoice(
                        applicationContext,
                        preferences.elevenLabsApiKey
                    )
                    preferences.elevenLabsVoiceId = resolvedId
                }
            }.start()
        } else if (!isCryingSelected && !isSukunaSelected) {
            preferences.elevenLabsLiveEnabled = false
        }

        val selectedMoodKey = getSelectedMoodKey()
        preferences.assistantMood = selectedMoodKey
        JarvisApp.instance.personalityManager.setPreferredMood(selectedMoodKey)

        // Strictly isolate conversation context, update mode + chosen voice, and restart running session immediately.
        com.jarvis.assistant.ai.ModeManager.switchMode(
            context = this,
            newMode = currentSelectedPersona,
            updateDefaultVoice = false,
            speakConfirmation = false,
            restartLiveSession = true
        )
        preferences.voice = voice

        val personaDisplayName = when (currentSelectedPersona) {
            GeminiConstants.PERSONALITY_GIRLFRIEND -> "Pari (Girlfriend Mode)"
            GeminiConstants.PERSONALITY_ANGRY_GF -> "Kabir (Angry Male Mode)"
            GeminiConstants.PERSONALITY_BOYFRIEND -> "Kabir (Boyfriend Mode)"
            GeminiConstants.PERSONALITY_CONTENT_CREATOR -> "MYRA Content Creator Mode"
            GeminiConstants.PERSONALITY_ULTRA_ROAST -> "MYRA Ultra Roast Mode"
            GeminiConstants.PERSONALITY_TECHGPT_X -> "Raihan Official 7 Neural Core"
            else -> "Jarvis Pro"
        }

        val chosenVoiceLabel = when {
            isCryingSelected -> com.jarvis.assistant.audio.ElevenLabsVoiceEngine.EMOTIONAL_CRYING_VOICE_NAME
            isSukunaSelected -> com.jarvis.assistant.audio.ElevenLabsVoiceEngine.SUKUNA_VOICE_NAME
            else -> voice
        }

        Toast.makeText(
            this,
            "Activated: $personaDisplayName ($chosenVoiceLabel)",
            Toast.LENGTH_LONG
        ).show()

        finish()
    }

    override fun onPause() {
        super.onPause()
        com.jarvis.assistant.audio.EmotionalVoicePreviewPlayer.stop()
    }

    override fun onDestroy() {
        com.jarvis.assistant.audio.EmotionalVoicePreviewPlayer.stop()
        super.onDestroy()
    }
}
