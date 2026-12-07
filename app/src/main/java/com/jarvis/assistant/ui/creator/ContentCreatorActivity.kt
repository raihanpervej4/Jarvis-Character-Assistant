package com.jarvis.assistant.ui.creator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.ai.AiChatRequest
import com.jarvis.assistant.ai.AiProviderManager
import com.jarvis.assistant.ai.ModeManager
import com.jarvis.assistant.creator.CreatorImageGenerator
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.databinding.ActivityContentCreatorBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full Content Creator Mode Dashboard: YouTube, Instagram, Facebook, Telegram,
 * WhatsApp Channels & TikTok creator tools + real connected image generation.
 */
class ContentCreatorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityContentCreatorBinding
    private val prefs by lazy { JarvisApp.instance.preferences }
    private var lastBitmap: Bitmap? = null

    private val platforms = listOf(
        "YouTube",
        "Instagram",
        "Facebook",
        "Telegram",
        "WhatsApp Channels",
        "TikTok"
    )

    private val tools = listOf(
        "YouTube Creator (Complete Pack)",
        "Instagram Creator (Reels Pack)",
        "Facebook Creator (Reels & Page Pack)",
        "Thumbnail Generator (Idea + Visual)",
        "Cover Generator (Reels / Post)",
        "Title Generator",
        "Description Generator (SEO)",
        "Hashtag Generator",
        "Script Writer (Hook + Body + CTA)",
        "AI Video Prompt Generator"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityContentCreatorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.spinnerCreatorPlatform.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, platforms)
        binding.spinnerCreatorTool.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, tools)

        setupListeners()
    }

    private fun setupListeners() {
        binding.btnBackCreator.setOnClickListener { finish() }

        binding.btnActivateCreatorMode.setOnClickListener {
            ModeManager.switchMode(
                context = this,
                newMode = GeminiConstants.PERSONALITY_CONTENT_CREATOR,
                updateDefaultVoice = true,
                speakConfirmation = true,
                restartLiveSession = true
            )
            Toast.makeText(this, "Content Creator Mode activated!", Toast.LENGTH_SHORT).show()
        }

        binding.btnGenerateCreatorText.setOnClickListener { generateContentText() }
        binding.btnGenerateCreatorImage.setOnClickListener { generateVisualImage() }

        binding.btnCopyCreatorOutput.setOnClickListener {
            val txt = binding.tvCreatorOutput.text?.toString().orEmpty()
            if (txt.isNotBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Creator Output", txt))
                Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnSaveCreatorImage.setOnClickListener {
            val bmp = lastBitmap ?: return@setOnClickListener
            val saved = CreatorImageGenerator.saveBitmapToDownloads(this, bmp)
            Toast.makeText(this, if (saved != null) "Saved to $saved" else "Failed to save image", Toast.LENGTH_LONG).show()
        }
    }

    private fun generateContentText() {
        val platform = platforms.getOrElse(binding.spinnerCreatorPlatform.selectedItemPosition) { "YouTube" }
        val tool = tools.getOrElse(binding.spinnerCreatorTool.selectedItemPosition) { "YouTube Creator" }
        val topic = binding.etCreatorTopic.text?.toString()?.trim().orEmpty().ifBlank { "Trending AI Tech Showcase" }
        val lang = prefs.language.ifBlank { "Hindi" }

        binding.btnGenerateCreatorText.isEnabled = false
        binding.tvCreatorOutput.text = "Generating $tool for $platform via ${AiProviderManager.getActiveProviderDisplayName(prefs)}..."

        val prompt = """
You are MYRA Content Creator Mode (Created by Raihan Sir).
Target Platform: $platform
Selected Tool: $tool
Topic: $topic
Language: $lang

Generate a crisp, structured, high-performing creator package containing:
1. Viral Idea & First-3s Hook
2. Catchy Title(s)
3. SEO-Friendly Description / Caption
4. High-Reach Hashtags & Tags
5. Script / Story / Engagement CTA
6. Thumbnail Text & Layout + Complete AI Video Generation Prompt
        """.trimIndent()

        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                AiProviderManager.chat(
                    AiChatRequest(
                        systemPrompt = "You are a world-class Social Media Growth Strategist and Producer.",
                        userMessage = prompt,
                        stream = false
                    ),
                    prefs
                )
            }
            binding.btnGenerateCreatorText.isEnabled = true
            binding.tvCreatorOutput.text = if (res.success) res.text else "Error (${res.providerName}): ${res.errorMessage}"
        }
    }

    private fun generateVisualImage() {
        val platform = platforms.getOrElse(binding.spinnerCreatorPlatform.selectedItemPosition) { "YouTube" }
        val tool = tools.getOrElse(binding.spinnerCreatorTool.selectedItemPosition) { "Thumbnail Generator" }
        val topic = binding.etCreatorTopic.text?.toString()?.trim().orEmpty().ifBlank { "Futuristic AI Assistant Showcase" }

        binding.btnGenerateCreatorImage.isEnabled = false
        Toast.makeText(this, "Generating real visual via ${AiProviderManager.getActiveProviderDisplayName(prefs)}...", Toast.LENGTH_SHORT).show()

        val imagePrompt = "$tool design for $platform about: $topic. Bold composition, crisp lighting, ultra clean graphic aesthetic."
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                CreatorImageGenerator.generateImage(imagePrompt, prefs)
            }
            binding.btnGenerateCreatorImage.isEnabled = true
            if (res.success && res.bitmap != null) {
                lastBitmap = res.bitmap
                binding.cardGeneratedVisual.visibility = View.VISIBLE
                binding.ivCreatorGenerated.setImageBitmap(res.bitmap)
            } else {
                Toast.makeText(this@ContentCreatorActivity, res.errorMessage ?: "Image generation unavailable.", Toast.LENGTH_LONG).show()
            }
        }
    }
}
