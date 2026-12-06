package com.jarvis.assistant.ui.chat

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker
import com.jarvis.assistant.databinding.FragmentChatBinding
import com.jarvis.assistant.network.GeminiMediaChatAnalyzer
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.ui.home.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChatFragment : Fragment() {

    private var _binding: FragmentChatBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel get() = (requireActivity() as MainActivity).viewModel

    private var pendingAttachmentUri: Uri? = null
    private var pendingAttachmentLabel: String = ""
    private var isAnalyzingMedia: Boolean = false

    private val pickVideoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            attachMediaUri(uri, "Video")
        }
    }

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            attachMediaUri(uri, "Photo")
        }
    }

    private val chatAdapter = JarvisChatAdapter(
        onEditUserMessage = { text ->
            binding.etMessageInput.setText(text)
            binding.etMessageInput.setSelection(text.length)
            focusAndShowKeyboard()
        }
    )

    private fun focusAndShowKeyboard() {
        binding.etMessageInput.requestFocus()
        binding.etMessageInput.post {
            val imm = context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(binding.etMessageInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChatBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(binding.root)

        binding.rvChatMessages.layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = true
        }
        binding.rvChatMessages.adapter = chatAdapter

        binding.btnSendMessage.setOnClickListener {
            sendMessage()
        }

        binding.cardInputContainer.setOnClickListener {
            focusAndShowKeyboard()
        }

        binding.btnChatNew.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("New Conversation")
                .setMessage("Start a new conversation and clear current history?")
                .setPositiveButton("New Chat") { _, _ ->
                    JarvisApp.instance.chatRepository.clearHistory()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnChatMenu.setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.TAB_HOME)
        }

        binding.chipPersona.setOnClickListener {
            val activePersona = JarvisApp.instance.preferences.personality
            Toast.makeText(requireContext(), "Persona: $activePersona", Toast.LENGTH_SHORT).show()
        }

        binding.chipMode.setOnClickListener {
            Toast.makeText(requireContext(), "Mode: Code, Vision & Voice", Toast.LENGTH_SHORT).show()
        }

        binding.chipUploadVideo.setOnClickListener {
            pickVideoLauncher.launch("video/*")
        }

        binding.btnAttach.setOnClickListener {
            showAttachmentChooser()
        }

        binding.btnRemoveAttachment.setOnClickListener {
            clearPendingAttachment()
        }

        observeChatTurns()
    }

    private fun showAttachmentChooser() {
        val options = arrayOf(
            "Upload Video (JARVIS Watches & Talks)",
            "Upload Photo (JARVIS Sees & Talks)"
        )
        AlertDialog.Builder(requireContext())
            .setTitle("Send Media to JARVIS")
            .setItems(options) { _, which ->
                if (which == 0) {
                    pickVideoLauncher.launch("video/*")
                } else {
                    pickImageLauncher.launch("image/*")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun attachMediaUri(uri: Uri, kindLabel: String) {
        val displayName = queryDisplayName(uri) ?: "$kindLabel selected"
        pendingAttachmentUri = uri
        pendingAttachmentLabel = "$kindLabel: $displayName"
        if (_binding != null) {
            binding.layoutAttachmentPreview.visibility = View.VISIBLE
            binding.tvAttachmentLabel.text = "$pendingAttachmentLabel • Ready to send"
            binding.etMessageInput.hint = "Ask about this $kindLabel (or tap Send directly)..."
            focusAndShowKeyboard()
        }
    }

    private fun clearPendingAttachment() {
        pendingAttachmentUri = null
        pendingAttachmentLabel = ""
        if (_binding != null) {
            binding.layoutAttachmentPreview.visibility = View.GONE
            binding.tvAttachmentLabel.text = ""
            binding.etMessageInput.hint = "Message Jarvis"
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            requireContext().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    private fun sendMessage() {
        val attachmentUri = pendingAttachmentUri
        val text = binding.etMessageInput.text?.toString()?.trim() ?: ""

        if (attachmentUri != null) {
            if (isAnalyzingMedia) return
            sendMediaMessage(attachmentUri, pendingAttachmentLabel, text)
            return
        }

        if (text.isBlank()) return

        binding.etMessageInput.text?.clear()
        val app = JarvisApp.instance
        val activeProvider = com.jarvis.assistant.ai.AiProviderManager.getActiveProviderType(app.preferences)
        val useLiveWebSocket = (activeProvider == com.jarvis.assistant.ai.AiProviderType.GEMINI) &&
            JarvisConversationService.isServiceRunning() &&
            JarvisConversationService.isSessionOn.value

        if (useLiveWebSocket) {
            JarvisConversationService.sendTextMessage(text)
            return
        }

        // Route via centralized Universal AI Provider Manager (FreeModel, Custom OpenAI, or Gemini REST)
        val providerLabel = com.jarvis.assistant.ai.AiProviderManager.getActiveProviderDisplayName(app.preferences)
        val appCtx = requireContext().applicationContext
        binding.btnSendMessage.isEnabled = false
        binding.tvChatSubtitle.text = "$providerLabel • Thinking..."
        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                val mem = app.memoryManager.getSystemPromptContext()
                val sysPrompt = com.jarvis.assistant.util.PromptGenerator.generateSystemPrompt(
                    personality = app.preferences.personality,
                    userName = app.preferences.userName,
                    memoryContext = mem,
                    language = app.preferences.language,
                    voice = app.preferences.voice
                )
                val history = app.chatRepository.chatHistory.value
                    .takeLast(6)
                    .map { it.userText to it.jarvisText }
                com.jarvis.assistant.ai.AiProviderManager.chat(
                    com.jarvis.assistant.ai.AiChatRequest(
                        systemPrompt = sysPrompt,
                        userMessage = text,
                        history = history,
                        stream = true
                    ),
                    app.preferences
                )
            }
            if (_binding != null) {
                binding.btnSendMessage.isEnabled = true
                binding.tvChatSubtitle.text = "MYRA • $providerLabel • ${res.modelId}"
            }
            if (res.success) {
                app.chatRepository.addTurn(text, res.text)
                app.memoryManager.addShortTermTurn(text, res.text)
                IndianFemaleVoiceSpeaker.speak(
                    context = appCtx,
                    utteranceId = "ai_chat_${System.currentTimeMillis()}",
                    text = res.text,
                    languageCode = if (app.preferences.language.equals("English", true)) "en" else "hi",
                    allowOverMusic = true,
                    respectDnd = false,
                    bypassBusyGuard = true
                )
            } else {
                val err = res.errorMessage ?: "Connection failed"
                Toast.makeText(appCtx, "$providerLabel Error: $err", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun sendMediaMessage(uri: Uri, label: String, question: String) {
        val appCtx = requireContext().applicationContext
        val userDisplay = if (question.isNotBlank()) "[$label] $question" else "[$label] Watch everything & talk about it"

        isAnalyzingMedia = true
        clearPendingAttachment()
        binding.etMessageInput.text?.clear()
        binding.btnSendMessage.isEnabled = false
        binding.tvChatSubtitle.text = "Watching video & listening..."

        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                GeminiMediaChatAnalyzer.analyzeUri(
                    context = appCtx,
                    uri = uri,
                    userQuestion = question,
                    onProgress = { stepText ->
                        activity?.runOnUiThread {
                            if (_binding != null) {
                                binding.tvChatSubtitle.text = stepText
                            }
                        }
                    }
                )
            }

            if (_binding != null) {
                binding.btnSendMessage.isEnabled = true
                binding.tvChatSubtitle.text = "Jarvis • Gemini Live • Active"
            }
            isAnalyzingMedia = false

            if (result.success) {
                val app = JarvisApp.instance
                app.chatRepository.addTurn(userDisplay, result.replyText)
                app.memoryManager.addShortTermTurn(userDisplay, result.replyText)
                withContext(Dispatchers.IO) {
                    app.memoryManager.savePermanentFact(
                        "Uploaded ${result.mediaKind} (${result.fileName}): ${result.replyText.take(280)}",
                        com.jarvis.assistant.data.memory.MemoryEntity.CATEGORY_NOTES
                    )
                }
                JarvisConversationService.injectSilentConversationContext(
                    "User just shared a ${result.mediaKind} named '${result.fileName}' in Chat. Question: '$question'. What you observed and replied: ${result.replyText}"
                )
                IndianFemaleVoiceSpeaker.speak(
                    context = appCtx,
                    utteranceId = "media_reply_${System.currentTimeMillis()}",
                    text = result.replyText,
                    languageCode = "hi",
                    allowOverMusic = true,
                    respectDnd = false,
                    bypassBusyGuard = true
                )
            } else {
                val errMsg = result.errorMessage ?: "Could not process media."
                Toast.makeText(appCtx, errMsg, Toast.LENGTH_LONG).show()
                JarvisApp.instance.chatRepository.addTurn(userDisplay, "Error: $errMsg")
            }
        }
    }

    private fun observeChatTurns() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.chatTurns.collect { turns ->
                    chatAdapter.submitList(turns) {
                        if (turns.isNotEmpty()) {
                            binding.rvChatMessages.smoothScrollToPosition(turns.size - 1)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(binding.root)
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) {
            binding.root.visibility = View.VISIBLE
            com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(binding.root)
        } else if (hidden && _binding != null) {
            binding.root.visibility = View.GONE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
