package com.jarvis.assistant.ui.connectors

import android.graphics.Color
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.ai.AiConnectorConstants
import com.jarvis.assistant.ai.AiProviderManager
import com.jarvis.assistant.ai.AiProviderType
import com.jarvis.assistant.ai.OpenAiCompatibleClient
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.databinding.ActivityAiConnectorsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AI Connectors Settings screen allowing mutually-exclusive switching between
 * Google Gemini AI, FreeModel AI (https://freemodel.in/v1), and Custom OpenAI-Compatible APIs.
 */
class AiConnectorsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAiConnectorsBinding
    private val prefs by lazy { JarvisApp.instance.preferences }
    private var suppressSwitchEvents = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAiConnectorsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupGeminiSpinner()
        loadFields()
        refreshBrainBannerAndSwitches()
        setupListeners()
    }

    private fun setupGeminiSpinner() {
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            GeminiConstants.SUPPORTED_MODELS
        )
        binding.spinnerGeminiModel.adapter = adapter
        val idx = GeminiConstants.SUPPORTED_MODELS.indexOf(prefs.aiModel).coerceAtLeast(0)
        binding.spinnerGeminiModel.setSelection(idx)
    }

    private fun loadFields() {
        binding.etGeminiApiKey.setText(prefs.apiKey)
        binding.etFreeModelApiKey.setText(prefs.freeModelApiKey)
        binding.etFreeModelId.setText(prefs.freeModelId.ifBlank { "gpt-4o-mini" })
        binding.etCustomAiName.setText(prefs.customAiName)
        binding.etCustomAiBaseUrl.setText(prefs.customAiBaseUrl)
        binding.etCustomAiApiKey.setText(prefs.customAiApiKey)
        binding.etCustomAiModelId.setText(prefs.customAiModelId.ifBlank { "gpt-4o-mini" })
    }

    private fun saveDraftFields(): Boolean {
        val gemKey = binding.etGeminiApiKey.text?.toString()?.trim().orEmpty()
        if (gemKey.isNotEmpty() || prefs.apiKey.isNotEmpty()) {
            try { prefs.apiKey = gemKey } catch (_: Exception) {}
        }
        val selectedGemModel = GeminiConstants.SUPPORTED_MODELS.getOrElse(
            binding.spinnerGeminiModel.selectedItemPosition
        ) { GeminiConstants.DEFAULT_MODEL }
        prefs.aiModel = selectedGemModel

        prefs.freeModelApiKey = binding.etFreeModelApiKey.text?.toString()?.trim().orEmpty()
        prefs.freeModelId = binding.etFreeModelId.text?.toString()?.trim().orEmpty().ifBlank { "gpt-4o-mini" }

        prefs.customAiName = binding.etCustomAiName.text?.toString()?.trim().orEmpty().ifBlank { "Custom OpenAI API" }
        prefs.customAiBaseUrl = binding.etCustomAiBaseUrl.text?.toString()?.trim().orEmpty()
        prefs.customAiApiKey = binding.etCustomAiApiKey.text?.toString()?.trim().orEmpty()
        prefs.customAiModelId = binding.etCustomAiModelId.text?.toString()?.trim().orEmpty().ifBlank { "gpt-4o-mini" }
        return true
    }

    private fun refreshBrainBannerAndSwitches() {
        val active = AiProviderManager.getActiveProviderType(prefs)
        val caps = AiProviderManager.getActiveCapabilities(prefs)
        binding.tvActiveAiBrainName.text = AiProviderManager.getActiveProviderDisplayName(prefs)
        val capText = buildString {
            append("Model: ${AiProviderManager.getActiveModelDisplay(prefs)}")
            if (caps.supportsNativeLiveAudio) append(" • Live Audio, Vision & Tools")
            else append(" • Text / Streaming Chat + Voice TTS")
        }
        binding.tvActiveAiBrainCapabilities.text = capText

        suppressSwitchEvents = true
        binding.switchGeminiActive.isChecked = (active == AiProviderType.GEMINI)
        binding.switchFreeModelActive.isChecked = (active == AiProviderType.FREEMODEL)
        binding.switchCustomAiActive.isChecked = (active == AiProviderType.CUSTOM_OPENAI)
        suppressSwitchEvents = false
    }

    private fun activateProvider(target: AiProviderType) {
        saveDraftFields()
        when (target) {
            AiProviderType.GEMINI -> {
                if (prefs.apiKey.isBlank()) {
                    Toast.makeText(this, "Enter Google Gemini API Key first.", Toast.LENGTH_SHORT).show()
                    refreshBrainBannerAndSwitches()
                    return
                }
            }
            AiProviderType.FREEMODEL -> {
                if (prefs.freeModelApiKey.isBlank()) {
                    Toast.makeText(this, "Enter FreeModel API Key first.", Toast.LENGTH_SHORT).show()
                    refreshBrainBannerAndSwitches()
                    return
                }
            }
            AiProviderType.CUSTOM_OPENAI -> {
                if (OpenAiCompatibleClient.normalizeAndValidateBaseUrl(prefs.customAiBaseUrl) == null || prefs.customAiApiKey.isBlank()) {
                    Toast.makeText(this, "Enter valid Base URL (https://...) and API Key.", Toast.LENGTH_SHORT).show()
                    refreshBrainBannerAndSwitches()
                    return
                }
            }
        }

        // Strict mutual exclusion: only ONE AI Brain active at a time.
        AiProviderManager.setActiveProvider(target, prefs)
        refreshBrainBannerAndSwitches()
        JarvisConversationService.clearLiveError()
        if (JarvisConversationService.isSessionOn.value) {
            JarvisConversationService.restartSession()
        }
        Toast.makeText(this, "Activated ${AiProviderManager.getActiveProviderDisplayName(prefs)}", Toast.LENGTH_SHORT).show()
    }

    private fun setupListeners() {
        binding.btnBackAiConnectors.setOnClickListener { finish() }

        binding.switchGeminiActive.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchEvents) return@setOnCheckedChangeListener
            if (isChecked) activateProvider(AiProviderType.GEMINI) else refreshBrainBannerAndSwitches()
        }
        binding.switchFreeModelActive.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchEvents) return@setOnCheckedChangeListener
            if (isChecked) activateProvider(AiProviderType.FREEMODEL) else activateProvider(AiProviderType.GEMINI)
        }
        binding.switchCustomAiActive.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchEvents) return@setOnCheckedChangeListener
            if (isChecked) activateProvider(AiProviderType.CUSTOM_OPENAI) else activateProvider(AiProviderType.GEMINI)
        }

        binding.btnActivateGemini.setOnClickListener { activateProvider(AiProviderType.GEMINI) }
        binding.btnActivateFreeModel.setOnClickListener { activateProvider(AiProviderType.FREEMODEL) }
        binding.btnActivateCustomAi.setOnClickListener { activateProvider(AiProviderType.CUSTOM_OPENAI) }

        binding.btnTestGemini.setOnClickListener {
            saveDraftFields()
            binding.tvGeminiConnStatus.text = "Testing Gemini API..."
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { AiProviderManager.testGeminiConnection(prefs.apiKey) }
                binding.tvGeminiConnStatus.text = res.statusMessage
                binding.tvGeminiConnStatus.setTextColor(Color.parseColor(if (res.success) "#10B981" else "#F43F5E"))
            }
        }

        binding.btnTestFreeModel.setOnClickListener {
            saveDraftFields()
            binding.tvFreeModelStatus.text = "Testing https://freemodel.in/v1..."
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    OpenAiCompatibleClient.testConnection(
                        AiConnectorConstants.FREEMODEL_BASE_URL,
                        prefs.freeModelApiKey,
                        prefs.freeModelId
                    )
                }
                binding.tvFreeModelStatus.text = res.statusMessage
                binding.tvFreeModelStatus.setTextColor(Color.parseColor(if (res.success) "#10B981" else "#F43F5E"))
                if (res.success && res.discoveredModels.isNotEmpty() && binding.etFreeModelId.text.isNullOrBlank()) {
                    binding.etFreeModelId.setText(res.discoveredModels.first())
                }
            }
        }

        binding.btnTestCustomAi.setOnClickListener {
            saveDraftFields()
            binding.tvCustomAiStatus.text = "Testing custom endpoint..."
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    OpenAiCompatibleClient.testConnection(
                        prefs.customAiBaseUrl,
                        prefs.customAiApiKey,
                        prefs.customAiModelId
                    )
                }
                binding.tvCustomAiStatus.text = res.statusMessage
                binding.tvCustomAiStatus.setTextColor(Color.parseColor(if (res.success) "#10B981" else "#F43F5E"))
            }
        }
    }
}
