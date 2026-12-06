package com.jarvis.assistant.ui.home

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.automation.agent.AgentTaskEngine
import com.jarvis.assistant.automation.agent.AgentTaskSnapshot
import com.jarvis.assistant.automation.agent.TaskStepStatus
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.databinding.FragmentHomeBinding
import com.jarvis.assistant.security.LicenseManager
import com.jarvis.assistant.ui.avatar.AvatarCharacterView.AvatarState
import com.jarvis.assistant.ui.effects.Ui3dEffects
import com.jarvis.assistant.ui.memory.MemoryActivity
import com.jarvis.assistant.ui.permission.PermissionActivity
import com.jarvis.assistant.ui.settings.ApiConnectionActivity
import com.jarvis.assistant.ui.settings.LicenseActivity
import com.jarvis.assistant.ui.vision.LiveCameraVisionActivity
import com.jarvis.assistant.ui.settings.HandsFreeActivity
import com.jarvis.assistant.ui.settings.OverlayAvatarActivity
import com.jarvis.assistant.ui.settings.PersonaActivity
import com.jarvis.assistant.ui.voice.VoiceEnrollmentActivity
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.vision.ScreenCaptureManager
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel get() = (requireActivity() as MainActivity).viewModel
    private val preferences by lazy { JarvisApp.instance.preferences }

    private var taskFallbackPanel: LinearLayout? = null
    private var taskFallbackText: TextView? = null
    private var currentActiveState = ConversationState.IDLE
    private var currentSessionOn = false
    private var currentMuted = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        createTaskFallbackPanel()

        // Top Bar Controls
        binding.btnTopMenu.setOnClickListener {
            showQuickMenuDialog()
        }

        binding.btnTopSettings.setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.TAB_SETTINGS)
        }

        // Character Stage Tap & Long-Press
        binding.avatarCharacterView.setOnClickListener {
            (activity as? MainActivity)?.handleMicOrOrbClick()
        }
        binding.avatarCharacterView.setOnLongClickListener {
            (activity as? MainActivity)?.handleHoldMicOrOrb()
            true
        }
        binding.characterUiStageView.setOnClickListener {
            binding.characterUiStageView.triggerSpecialAbility()
            (activity as? MainActivity)?.handleMicOrOrbClick()
        }
        binding.characterUiStageView.setOnLongClickListener {
            (activity as? MainActivity)?.handleHoldMicOrOrb()
            true
        }

        // Floating Hey Jarvis Card
        binding.cardHeyJarvis.setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.TAB_CHAT)
        }

        // 5-Action Glass Dock
        binding.btnDockChat.setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.TAB_CHAT)
        }

        binding.btnDockShare.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Live Vision & Share")
                .setItems(
                    arrayOf(
                        "Live Camera Vision (See Me & Objects)",
                        "Share Phone Screen"
                    )
                ) { _, which ->
                    when (which) {
                        0 -> startActivity(Intent(requireContext(), LiveCameraVisionActivity::class.java))
                        1 -> (activity as? MainActivity)?.toggleScreenShare()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnDockMic.setOnClickListener {
            (activity as? MainActivity)?.handleMicOrOrbClick()
        }
        binding.btnDockMic.setOnLongClickListener {
            (activity as? MainActivity)?.handleHoldMicOrOrb()
            true
        }

        binding.btnDockMute.setOnClickListener {
            if (!JarvisConversationService.isSessionOn.value) {
                (activity as? MainActivity)?.handleMicOrOrbClick()
            } else {
                viewModel.toggleMicMute()
            }
        }

        binding.btnDockStart.setOnClickListener {
            (activity as? MainActivity)?.startOrStopSession()
        }

        binding.btnDismissLiveError.setOnClickListener {
            hideLiveErrorOverlay {
                viewModel.clearLiveError()
            }
        }

        observeViewModel()
        applySavedHomeVisualUi()

        Ui3dEffects.attach3dPressEffect(
            binding.btnTopMenu,
            binding.btnTopSettings,
            binding.cardHeyJarvis,
            binding.btnDockChat,
            binding.btnDockShare,
            binding.btnDockMute,
            binding.btnDockStart,
            binding.btnDockMic
        )
        Ui3dEffects.animate3dEntrance(
            binding.cardHeyJarvis,
            binding.btnDockChat,
            binding.btnDockShare,
            binding.btnDockMute,
            binding.btnDockStart,
            binding.btnDockMic
        )
        Ui3dEffects.start3dFloat(binding.cardHeyJarvis)
    }

    private fun showQuickMenuDialog() {
        val items = arrayOf(
            "Live Camera Vision (See Me & Objects)",
            "License & Talk Time (${LicenseManager.formatRemainingLabel(preferences)})",
            "Saved Memories",
            "Conversation Language (${preferences.language.ifBlank { "Auto" }})",
            "Voice Enrollment (Owner ID)",
            "AI Persona & Voice",
            "API Connection",
            "Permissions & Accessibility",
            "Hands-Free & App Automation",
            "Floating Overlay Avatar"
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Jarvis Quick Menu")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(requireContext(), LiveCameraVisionActivity::class.java))
                    1 -> startActivity(Intent(requireContext(), LicenseActivity::class.java))
                    2 -> startActivity(Intent(requireContext(), MemoryActivity::class.java))
                    3 -> showLanguageDialog()
                    4 -> startActivity(Intent(requireContext(), VoiceEnrollmentActivity::class.java))
                    5 -> startActivity(Intent(requireContext(), PersonaActivity::class.java))
                    6 -> startActivity(Intent(requireContext(), ApiConnectionActivity::class.java))
                    7 -> startActivity(Intent(requireContext(), PermissionActivity::class.java))
                    8 -> startActivity(Intent(requireContext(), HandsFreeActivity::class.java))
                    9 -> startActivity(Intent(requireContext(), OverlayAvatarActivity::class.java))
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showLanguageDialog() {
        val languages = GeminiConstants.SUPPORTED_LANGUAGES.toTypedArray()
        val currentLang = preferences.language
        val currentIndex = languages.indexOfFirst { it.equals(currentLang, ignoreCase = true) }
            .let { if (it >= 0) it else 0 }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Select Conversation Language")
            .setSingleChoiceItems(languages, currentIndex) { dialog, which ->
                preferences.language = languages[which]
                Toast.makeText(requireContext(), "Language: ${languages[which]}", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AgentTaskEngine.taskState.collect { snapshot ->
                        renderTaskFallback(snapshot)
                    }
                }

                // Screen Share active state on Dock Share button
                launch {
                    val screenCapture = ScreenCaptureManager.getInstance()
                    combine(screenCapture.isSharing, screenCapture.hasReceivedFrame) { sharing, hasFrame ->
                        sharing to hasFrame
                    }.collect { (sharing, hasFrame) ->
                        val activeTint = when {
                            sharing && hasFrame -> Color.parseColor("#5B3DF5")
                            sharing -> Color.parseColor("#F59E0B")
                            else -> Color.parseColor("#16161D")
                        }
                        binding.ivDockShare.imageTintList = ColorStateList.valueOf(activeTint)
                        binding.tvDockShare.setTextColor(activeTint)
                        binding.tvDockShare.text = if (sharing) "Sharing" else "Share"
                    }
                }

                // Session, Mic Mute, Conversation State & Standby
                launch {
                    combine(
                        viewModel.isSessionOn,
                        viewModel.isMicMuted,
                        viewModel.conversationState,
                        JarvisConversationService.isStandby
                    ) { isOn, isMuted, state, isStandby ->
                        HomeStatusState(isOn, isMuted, state, isStandby)
                    }.collect { status ->
                        currentSessionOn = status.isOn
                        currentMuted = status.isMuted
                        currentActiveState = status.state

                        updateStartButton(status.isOn)
                        updateMuteButton(status.isMuted)
                        updateMicVisuals(status)
                        updateCharacterAndStatus(status)
                    }
                }

                // Dance mode synchronization for Dance-enabled UI Videos
                launch {
                    JarvisConversationService.isDanceModeActive.collect {
                        if (_binding != null && !isHidden) {
                            applySavedHomeVisualUi()
                        }
                    }
                }

                // Real-time Audio Spectral & Lip Sync feed
                launch {
                    viewModel.audioFrequency.collect { freq ->
                        binding.avatarCharacterView.setAudioData(
                            amp = freq.amplitude,
                            pitchHz = freq.pitchHz,
                            bass = freq.bass,
                            mid = freq.mid,
                            high = freq.high
                        )
                        binding.characterUiStageView.setAudioData(
                            amp = freq.amplitude,
                            bass = freq.bass
                        )
                        val waveLevel = if (currentActiveState == ConversationState.SPEAKING ||
                            currentActiveState == ConversationState.LISTENING
                        ) freq.amplitude else 0f
                        binding.audioWaveView.setLevel(waveLevel)

                        if (currentSessionOn && !currentMuted &&
                            (currentActiveState == ConversationState.SPEAKING || currentActiveState == ConversationState.LISTENING)
                        ) {
                            val pulse = 1f + (freq.amplitude * 0.14f)
                            binding.micGlowRing.scaleX = pulse
                            binding.micGlowRing.scaleY = pulse
                        } else {
                            binding.micGlowRing.scaleX = 1f
                            binding.micGlowRing.scaleY = 1f
                        }
                    }
                }

                // Live User Transcript & AI Assistant Response inside "Hey Jarvis" Card
                launch {
                    combine(
                        viewModel.liveUserTranscript,
                        viewModel.liveAssistantResponse,
                        viewModel.conversationState,
                        viewModel.isSessionOn
                    ) { userText, assistantText, state, isOn ->
                        BubbleTextState(userText.trim(), assistantText.trim(), state, isOn)
                    }.collect { bubble ->
                        when {
                            bubble.assistantText.isNotBlank() -> {
                                binding.tvBubbleTitle.text = "Hey Myra"
                                binding.tvBubbleSubtitle.text = bubble.assistantText
                            }
                            bubble.userText.isNotBlank() -> {
                                binding.tvBubbleTitle.text = "You"
                                binding.tvBubbleSubtitle.text = bubble.userText
                            }
                            !bubble.isOn -> {
                                binding.tvBubbleTitle.text = "Hey Myra"
                                binding.tvBubbleSubtitle.text = "How can I help you?"
                            }
                            bubble.state == ConversationState.LISTENING -> {
                                binding.tvBubbleTitle.text = "Hey Myra"
                                binding.tvBubbleSubtitle.text = "Listening to you..."
                            }
                            bubble.state == ConversationState.THINKING -> {
                                binding.tvBubbleTitle.text = "Hey Myra"
                                binding.tvBubbleSubtitle.text = "Thinking..."
                            }
                            bubble.state == ConversationState.SPEAKING -> {
                                binding.tvBubbleTitle.text = "Hey Myra"
                                binding.tvBubbleSubtitle.text = "Speaking..."
                            }
                            else -> {
                                binding.tvBubbleTitle.text = "Hey Myra"
                                binding.tvBubbleSubtitle.text = "How can I help you?"
                            }
                        }
                    }
                }

                // Error Recovery Card
                launch {
                    viewModel.liveError.collect { error ->
                        if (error == null) {
                            hideLiveErrorOverlay()
                        } else {
                            showLiveErrorOverlay()
                            binding.tvLiveErrorTitle.text = error.title
                            binding.tvLiveErrorMessage.text = error.message
                            binding.btnFixLiveError.text = error.actionText

                            when (error.errorCode) {
                                "API_KEY_INVALID", "API_KEY_MISSING" -> {
                                    binding.ivLiveErrorIcon.setImageResource(R.drawable.ic_warning)
                                    binding.ivLiveErrorIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#EF4444"))
                                    binding.tvLiveErrorTitle.setTextColor(Color.parseColor("#EF4444"))
                                    binding.btnFixLiveError.setOnClickListener {
                                        startActivity(Intent(requireContext(), ApiConnectionActivity::class.java))
                                    }
                                }
                                "ACCESSIBILITY_DISABLED" -> {
                                    binding.ivLiveErrorIcon.setImageResource(R.drawable.ic_settings_shield)
                                    binding.ivLiveErrorIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                                    binding.tvLiveErrorTitle.setTextColor(Color.parseColor("#F59E0B"))
                                    binding.btnFixLiveError.setOnClickListener {
                                        PermissionHelper.openAccessibilitySettings(requireContext())
                                    }
                                }
                                "PERMISSIONS_MISSING" -> {
                                    binding.ivLiveErrorIcon.setImageResource(R.drawable.ic_settings_shield)
                                    binding.ivLiveErrorIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                                    binding.tvLiveErrorTitle.setTextColor(Color.parseColor("#F59E0B"))
                                    binding.btnFixLiveError.setOnClickListener {
                                        startActivity(Intent(requireContext(), PermissionActivity::class.java))
                                    }
                                }
                                else -> {
                                    binding.ivLiveErrorIcon.setImageResource(R.drawable.ic_warning)
                                    binding.ivLiveErrorIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#EF4444"))
                                    binding.tvLiveErrorTitle.setTextColor(Color.parseColor("#EF4444"))
                                    binding.btnFixLiveError.setOnClickListener {
                                        (activity as? MainActivity)?.handleMicOrOrbClick()
                                    }
                                }
                            }
                        }
                    }
                }

                // Connection errors shown on subtitle
                launch {
                    viewModel.connectionStatus.collect { status ->
                        if (status.startsWith("ERROR")) {
                            binding.tvSubtitle.text = status
                            binding.tvSubtitle.setTextColor(Color.parseColor("#EF4444"))
                        }
                    }
                }
            }
        }
    }

    private fun updateStartButton(isOn: Boolean) {
        if (isOn) {
            binding.ivDockStart.setImageResource(R.drawable.ic_ref_stop)
            binding.ivDockStart.imageTintList = ColorStateList.valueOf(Color.parseColor("#5B3DF5"))
            binding.tvDockStart.text = "Stop"
            binding.tvDockStart.setTextColor(Color.parseColor("#5B3DF5"))
        } else {
            binding.ivDockStart.setImageResource(R.drawable.ic_ref_play)
            binding.ivDockStart.imageTintList = ColorStateList.valueOf(Color.parseColor("#16161D"))
            binding.tvDockStart.text = "Start"
            binding.tvDockStart.setTextColor(Color.parseColor("#16161D"))
        }
    }

    private fun updateMuteButton(isMuted: Boolean) {
        val color = if (isMuted) Color.parseColor("#EF4444") else Color.parseColor("#16161D")
        binding.ivDockMute.imageTintList = ColorStateList.valueOf(color)
        binding.tvDockMute.setTextColor(color)
        binding.tvDockMute.text = if (isMuted) "Unmute" else "Mute"
    }

    private fun updateMicVisuals(status: HomeStatusState) {
        when {
            !status.isOn -> {
                binding.btnDockMic.setBackgroundResource(R.drawable.bg_ref_mic_button)
                binding.ivDockMic.setImageResource(R.drawable.ic_mic_jarvis)
                binding.ivDockMic.imageTintList = ColorStateList.valueOf(Color.parseColor("#16161D"))
                binding.micGlowRing.alpha = 0.85f
            }
            status.isMuted -> {
                binding.btnDockMic.setBackgroundResource(R.drawable.bg_ref_mic_muted)
                binding.ivDockMic.setImageResource(R.drawable.ic_ref_mic_off)
                binding.ivDockMic.imageTintList = ColorStateList.valueOf(Color.WHITE)
                binding.micGlowRing.alpha = 0.35f
            }
            status.state == ConversationState.LISTENING || status.state == ConversationState.SPEAKING -> {
                binding.btnDockMic.setBackgroundResource(R.drawable.bg_ref_mic_active)
                binding.ivDockMic.setImageResource(R.drawable.ic_mic_jarvis)
                binding.ivDockMic.imageTintList = ColorStateList.valueOf(Color.WHITE)
                binding.micGlowRing.alpha = 1f
            }
            else -> {
                binding.btnDockMic.setBackgroundResource(R.drawable.bg_ref_mic_button)
                binding.ivDockMic.setImageResource(R.drawable.ic_mic_jarvis)
                binding.ivDockMic.imageTintList = ColorStateList.valueOf(Color.parseColor("#5B3DF5"))
                binding.micGlowRing.alpha = 0.9f
            }
        }
    }

    private fun updateCharacterAndStatus(status: HomeStatusState) {
        when {
            !status.isOn -> {
                binding.avatarCharacterView.setAvatarState(AvatarState.IDLE)
                binding.characterUiStageView.setState(AvatarState.IDLE)
                binding.audioWaveView.setState(false, 0f)
                binding.tvSubtitle.text = "Your AI Assistant"
                binding.tvSubtitle.setTextColor(Color.parseColor("#6B6D7A"))
            }
            status.isMuted -> {
                binding.avatarCharacterView.setAvatarState(AvatarState.IDLE)
                binding.characterUiStageView.setState(AvatarState.IDLE)
                binding.audioWaveView.setState(false, 0f)
                binding.tvSubtitle.text = "Microphone Muted"
                binding.tvSubtitle.setTextColor(Color.parseColor("#EF4444"))
            }
            status.isStandby -> {
                binding.avatarCharacterView.setAvatarState(AvatarState.IDLE)
                binding.characterUiStageView.setState(AvatarState.IDLE)
                binding.audioWaveView.setState(false, 0f)
                binding.tvSubtitle.text = "Standby • Say 'Hey Jarvis'"
                binding.tvSubtitle.setTextColor(Color.parseColor("#5B3DF5"))
            }
            status.state == ConversationState.LISTENING -> {
                binding.avatarCharacterView.setAvatarState(AvatarState.LISTENING)
                binding.characterUiStageView.setState(AvatarState.LISTENING)
                binding.audioWaveView.setState(true, 0.35f)
                binding.tvSubtitle.text = "Listening..."
                binding.tvSubtitle.setTextColor(Color.parseColor("#10B981"))
            }
            status.state == ConversationState.SPEAKING -> {
                binding.avatarCharacterView.setAvatarState(AvatarState.SPEAKING)
                binding.characterUiStageView.setState(AvatarState.SPEAKING)
                binding.audioWaveView.setState(true, 0.7f)
                binding.tvSubtitle.text = "Speaking..."
                binding.tvSubtitle.setTextColor(Color.parseColor("#5B3DF5"))
            }
            status.state == ConversationState.THINKING -> {
                binding.avatarCharacterView.setAvatarState(AvatarState.THINKING)
                binding.characterUiStageView.setState(AvatarState.THINKING)
                binding.audioWaveView.setState(true, 0.25f)
                binding.tvSubtitle.text = "Thinking..."
                binding.tvSubtitle.setTextColor(Color.parseColor("#F59E0B"))
            }
            else -> {
                binding.avatarCharacterView.setAvatarState(AvatarState.IDLE)
                binding.characterUiStageView.setState(AvatarState.IDLE)
                binding.audioWaveView.setState(false, 0f)
                binding.tvSubtitle.text = "Ready"
                binding.tvSubtitle.setTextColor(Color.parseColor("#10B981"))
            }
        }
    }

    private fun applySavedHomeVisualUi() {
        if (_binding == null) return
        val ctx = context ?: return
        val mode = preferences.activeHomeVisualMode
        when (mode) {
            com.jarvis.assistant.ui.design.HomeVisualMode.VIDEO -> {
                val videoItem = com.jarvis.assistant.ui.design.UiDesignRegistry.findVideoById(
                    ctx,
                    preferences.selectedVideoUiId
                )
                if (videoItem != null) {
                    binding.avatarCharacterView.setPaused(true)
                    binding.avatarCharacterView.visibility = View.GONE
                    binding.characterUiStageView.pauseAnimation()
                    binding.characterUiStageView.visibility = View.GONE

                    binding.videoUiBackgroundView.visibility = View.VISIBLE
                    binding.videoUiScrim.visibility = View.VISIBLE
                    val isDancingNow = JarvisConversationService.isDanceModeActive.value
                    val standStill = videoItem.danceModeSupport && !isDancingNow
                    val muted = if (videoItem.danceModeSupport) !isDancingNow else preferences.isVideoUiMuted
                    binding.videoUiBackgroundView.playVideoAsset(
                        assetPath = videoItem.videoAsset,
                        isMuted = muted,
                        pausedStillPose = standStill
                    )
                    return
                }
            }
            com.jarvis.assistant.ui.design.HomeVisualMode.CHARACTER -> {
                val charItem = com.jarvis.assistant.ui.design.UiDesignRegistry.findCharacterById(
                    ctx,
                    preferences.selectedCharacterUiId
                )
                if (charItem != null) {
                    binding.videoUiBackgroundView.pausePlayback()
                    binding.videoUiBackgroundView.visibility = View.GONE
                    binding.videoUiScrim.visibility = View.GONE
                    binding.avatarCharacterView.setPaused(true)
                    binding.avatarCharacterView.visibility = View.GONE

                    binding.characterUiStageView.visibility = View.VISIBLE
                    binding.characterUiStageView.loadCharacter(charItem)
                    binding.characterUiStageView.resumeAnimation()
                    return
                }
            }
        }
        // Default Jarvis animated character
        binding.videoUiBackgroundView.pausePlayback()
        binding.videoUiBackgroundView.visibility = View.GONE
        binding.videoUiScrim.visibility = View.GONE
        binding.characterUiStageView.pauseAnimation()
        binding.characterUiStageView.visibility = View.GONE
        binding.avatarCharacterView.visibility = View.VISIBLE
        binding.avatarCharacterView.setPaused(false)
    }

    fun setOrbTheme(themeKey: String, customHex: String?) {
        // HomeFragment matches the light frosted reference UI; theme changes apply to secondary screens.
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null && !isHidden) {
            applySavedHomeVisualUi()
            renderTaskFallback(AgentTaskEngine.taskState.value)
        }
    }

    override fun onPause() {
        super.onPause()
        if (_binding != null) {
            binding.avatarCharacterView.setPaused(true)
            binding.characterUiStageView.pauseAnimation()
            binding.videoUiBackgroundView.pausePlayback()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (_binding == null) return
        if (!hidden) {
            binding.root.visibility = View.VISIBLE
            applySavedHomeVisualUi()
        } else {
            binding.avatarCharacterView.setPaused(true)
            binding.characterUiStageView.pauseAnimation()
            binding.videoUiBackgroundView.pausePlayback()
            binding.root.visibility = View.GONE
        }
    }

    private fun showLiveErrorOverlay() {
        if (_binding == null) return
        val card = binding.cardLiveError
        if (card.visibility == View.VISIBLE && card.alpha == 1f) return
        card.alpha = 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        card.visibility = View.VISIBLE
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()
    }

    private fun hideLiveErrorOverlay(onEnd: (() -> Unit)? = null) {
        if (_binding == null) {
            onEnd?.invoke()
            return
        }
        val card = binding.cardLiveError
        if (card.visibility != View.VISIBLE) {
            onEnd?.invoke()
            return
        }
        card.animate()
            .alpha(0f)
            .scaleX(0.9f)
            .scaleY(0.9f)
            .setDuration(160)
            .withEndAction {
                if (_binding != null) card.visibility = View.GONE
                onEnd?.invoke()
            }
            .start()
    }

    private fun createTaskFallbackPanel() {
        val root = binding.root as? ConstraintLayout ?: return
        val panel = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(248, 249, 253))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.rgb(91, 61, 245))
            }
            elevation = dp(10).toFloat()
            visibility = View.GONE
        }
        panel.addView(TextView(requireContext()).apply {
            text = "JARVIS AGENT PROGRESS"
            textSize = 11f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(91, 61, 245))
        })
        val details = TextView(requireContext()).apply {
            textSize = 12f
            setTextColor(Color.rgb(22, 22, 29))
            maxLines = 4
            setPadding(0, dp(5), 0, dp(2))
        }
        panel.addView(details)
        panel.addView(Button(requireContext()).apply {
            text = "Enable floating overlay"
            isAllCaps = false
            setOnClickListener {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:${requireContext().packageName}")
                        )
                    )
                } catch (_: Exception) {
                    Toast.makeText(
                        requireContext(),
                        "Open Android Settings → Apps → JARVIS → Display over other apps.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }, LinearLayout.LayoutParams(-2, dp(42)))
        val params = ConstraintLayout.LayoutParams(0, -2).apply {
            startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            topMargin = dp(72)
            marginStart = dp(16)
            marginEnd = dp(16)
        }
        root.addView(panel, params)
        taskFallbackPanel = panel
        taskFallbackText = details
    }

    private fun renderTaskFallback(snapshot: AgentTaskSnapshot?) {
        val panel = taskFallbackPanel ?: return
        val show = snapshot != null && !Settings.canDrawOverlays(requireContext())
        panel.visibility = if (show) View.VISIBLE else View.GONE
        if (!show || snapshot == null) return
        val activeStep = snapshot.steps.firstOrNull { it.stepId == snapshot.currentStepId }?.title
            ?: snapshot.currentStatus
        val checklist = snapshot.steps.take(4).joinToString("\n") { step ->
            val mark = if (step.status == TaskStepStatus.COMPLETED) "✓" else "○"
            "$mark ${step.title}"
        }
        taskFallbackText?.text =
            "${snapshot.originalGoal}\n${snapshot.progressPercentage}% · ${snapshot.currentStatus.replace('_', ' ')}\nCurrent: $activeStep\n$checklist"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroyView() {
        if (_binding != null) {
            binding.videoUiBackgroundView.releasePlayer()
            binding.characterUiStageView.pauseAnimation()
        }
        super.onDestroyView()
        _binding = null
    }
}

private data class HomeStatusState(
    val isOn: Boolean,
    val isMuted: Boolean,
    val state: ConversationState,
    val isStandby: Boolean
)

private data class BubbleTextState(
    val userText: String,
    val assistantText: String,
    val state: ConversationState,
    val isOn: Boolean
)
