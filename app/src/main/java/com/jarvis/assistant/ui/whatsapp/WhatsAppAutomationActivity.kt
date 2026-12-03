package com.jarvis.assistant.ui.whatsapp

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.automation.whatsapp.AutomationServiceStatus
import com.jarvis.assistant.automation.whatsapp.AutomationSettings
import com.jarvis.assistant.data.whatsapp.AutomationLogEntity
import com.jarvis.assistant.data.whatsapp.ContactRuleEntity
import com.jarvis.assistant.data.whatsapp.SenderProfileEntity
import com.jarvis.assistant.data.whatsapp.WhatsAppMessageEntity
import com.jarvis.assistant.databinding.ActivityWhatsappAutomationBinding
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WhatsAppAutomationActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWhatsappAutomationBinding
    private val manager by lazy { JarvisApp.instance.whatsAppAutomationManager }
    private val settings by lazy { manager.settings }
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var suppressSwitchCallbacks = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityWhatsappAutomationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ThemeManager.applyDynamicBackground(binding.root)

        setupListeners()
        observeFlows()
    }

    override fun onResume() {
        super.onResume()
        manager.refreshStatusState()
        bindConfigControls()
        refreshAccessButtons()
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnNotificationAccess.setOnClickListener {
            PermissionHelper.openNotificationListenerSettings(this)
        }

        binding.btnBatteryOptimization.setOnClickListener {
            PermissionHelper.requestBatteryOptimization(this)
        }

        binding.switchWhatsAppAutomation.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            manager.setAutomationEnabled(isChecked)
            if (isChecked && !PermissionHelper.isNotificationListenerEnabled(this)) {
                Toast.makeText(this, "Grant Notification Access above so JARVIS can read WhatsApp messages.", Toast.LENGTH_LONG).show()
            }
        }

        binding.switchGeminiBrain.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            settings.isGeminiBrainEnabled = isChecked
        }

        binding.switchAutomaticReply.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            settings.isAutomaticReplyEnabled = isChecked
        }

        binding.switchVoiceAnnouncement.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            settings.isVoiceAnnouncementEnabled = isChecked
        }

        binding.switchReadIncoming.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            settings.isReadIncomingMessagesEnabled = isChecked
        }

        binding.switchAnnounceReplies.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            settings.isAnnounceRepliesEnabled = isChecked
        }

        binding.rowReplyLanguage.setOnClickListener { showLanguagePickerDialog() }

        binding.btnDelayMinus.setOnClickListener {
            settings.aiReplyDelaySeconds = (settings.aiReplyDelaySeconds - 1).coerceAtLeast(1)
            bindConfigControls()
        }

        binding.btnDelayPlus.setOnClickListener {
            settings.aiReplyDelaySeconds = (settings.aiReplyDelaySeconds + 1).coerceAtMost(30)
            bindConfigControls()
        }

        binding.btnMaxMsgsMinus.setOnClickListener {
            settings.maxMessagesPerConversation = (settings.maxMessagesPerConversation - 1).coerceAtLeast(1)
            bindConfigControls()
        }

        binding.btnMaxMsgsPlus.setOnClickListener {
            settings.maxMessagesPerConversation = (settings.maxMessagesPerConversation + 1).coerceAtMost(100)
            bindConfigControls()
        }

        binding.btnAddRule.setOnClickListener { showAddOrEditRuleDialog(null) }

        binding.btnSampleRules.setOnClickListener {
            lifecycleScope.launch {
                val added = manager.contactRuleEngine.installSampleRulesIfEmpty()
                val msg = if (added > 0) "Added $added sample personalized sender rules." else "Rules already exist. Tap '+ Add Rule' to create more."
                Toast.makeText(this@WhatsAppAutomationActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnClearAllMemory.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Clear Conversation Memory?")
                .setMessage("This removes stored contact history and per-contact instructions.")
                .setPositiveButton("Clear") { _, _ ->
                    lifecycleScope.launch { manager.conversationMemory.clearAllMemory() }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnClearLogs.setOnClickListener {
            lifecycleScope.launch { manager.conversationMemory.clearAllLogs() }
        }
    }

    private fun observeFlows() {
        lifecycleScope.launch {
            manager.status.collectLatest { snap ->
                binding.tvServiceStatusBadge.text = snap.status.label
                binding.tvServiceStatusDetail.text = snap.detail
                val green = snap.status in setOf(
                    AutomationServiceStatus.RUNNING,
                    AutomationServiceStatus.WAITING_FOR_NOTIFICATION,
                    AutomationServiceStatus.REPLY_SENT
                )
                val red = snap.status == AutomationServiceStatus.REPLY_FAILED
                when {
                    green -> {
                        binding.tvServiceStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge_green)
                        binding.tvServiceStatusBadge.setTextColor(Color.parseColor("#10B981"))
                    }
                    red -> {
                        binding.tvServiceStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge)
                        binding.tvServiceStatusBadge.setTextColor(ContextCompat.getColor(this@WhatsAppAutomationActivity, R.color.status_red))
                    }
                    else -> {
                        binding.tvServiceStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge)
                        binding.tvServiceStatusBadge.setTextColor(resolveThemeColor(R.attr.themeAccent))
                    }
                }
            }
        }

        lifecycleScope.launch {
            manager.contactRuleEngine.observeAllRules().collectLatest { rules ->
                renderRules(rules)
            }
        }

        lifecycleScope.launch {
            manager.conversationMemory.observeSenderProfiles().collectLatest { profiles ->
                renderProfiles(profiles)
            }
        }

        lifecycleScope.launch {
            manager.conversationMemory.observeRecentLogs(60).collectLatest { logs ->
                renderLogs(logs)
            }
        }
    }

    private fun bindConfigControls() {
        val cfg = settings.readConfig()
        suppressSwitchCallbacks = true
        binding.switchWhatsAppAutomation.isChecked = cfg.whatsAppAutomationEnabled
        binding.switchGeminiBrain.isChecked = cfg.geminiBrainEnabled
        binding.switchAutomaticReply.isChecked = cfg.automaticReplyEnabled
        binding.switchVoiceAnnouncement.isChecked = cfg.voiceAnnouncementEnabled
        binding.switchReadIncoming.isChecked = cfg.readIncomingMessagesEnabled
        binding.switchAnnounceReplies.isChecked = cfg.announceRepliesEnabled
        suppressSwitchCallbacks = false

        binding.tvReplyLanguageValue.text = if (cfg.replyLanguage == AutomationSettings.LANGUAGE_AUTOMATIC) {
            "Automatic (Detects sender's language)"
        } else {
            cfg.replyLanguage
        }
        binding.tvReplyDelayValue.text = "${cfg.aiReplyDelaySeconds}s"
        binding.tvMaxMsgsValue.text = "${cfg.maxMessagesPerConversation}"

        val hasApiKey = JarvisApp.instance.preferences.apiKey.isNotBlank()
        binding.tvGeminiKeyStatus.text = if (hasApiKey) {
            "Context-aware intelligent responses (API Key Ready)"
        } else {
            "Warning: Set Gemini API Key in Settings for AI replies"
        }
    }

    private fun refreshAccessButtons() {
        val notifOk = PermissionHelper.isNotificationListenerEnabled(this)
        binding.btnNotificationAccess.text = if (notifOk) "Notif Access ✓" else "Notification Access"
        binding.btnNotificationAccess.alpha = if (notifOk) 0.85f else 1.0f

        val batteryOk = PermissionHelper.hasBatteryOptimizationPermission(this)
        binding.btnBatteryOptimization.text = if (batteryOk) "Battery OK ✓" else "Battery Access"
        binding.btnBatteryOptimization.alpha = if (batteryOk) 0.85f else 1.0f
    }

    private fun showLanguagePickerDialog() {
        val options = AutomationSettings.SUPPORTED_REPLY_LANGUAGES.toTypedArray()
        val currentIdx = options.indexOfFirst { it.equals(settings.replyLanguage, ignoreCase = true) }
            .coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Reply Language")
            .setSingleChoiceItems(options, currentIdx) { dialog, which ->
                settings.replyLanguage = options[which]
                bindConfigControls()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderRules(rules: List<ContactRuleEntity>) {
        val container = binding.containerContactRules
        container.removeAllViews()
        if (rules.isEmpty()) {
            container.addView(emptyStateText("No personalized rules yet. Tap '+ Add Rule' or 'Sample' to create custom replies for specific contacts."))
            return
        }
        rules.forEachIndexed { idx, rule ->
            if (idx > 0) container.addView(dividerView())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(8), 0)
            }
            val title = TextView(this).apply {
                text = "${rule.contactPattern}  •  Priority ${rule.priority} (${rule.behaviorMode})"
                setTextColor(resolveThemeColor(R.attr.themeTextPrimary))
                textSize = 13.5f
                setTypeface(typeface, Typeface.BOLD)
            }
            val sub = TextView(this).apply {
                text = "If: \"${rule.triggerPattern}\" -> ${rule.responseTemplate.ifBlank { "(Do not reply)" }}"
                setTextColor(resolveThemeColor(R.attr.themeTextMuted))
                textSize = 12f
            }
            textCol.addView(title)
            textCol.addView(sub)
            textCol.setOnClickListener { showAddOrEditRuleDialog(rule) }

            val toggle = SwitchMaterial(this).apply {
                isChecked = rule.enabled
                setOnCheckedChangeListener { _, checked ->
                    lifecycleScope.launch { manager.contactRuleEngine.setRuleEnabled(rule.id, checked) }
                }
            }
            val delBtn = TextView(this).apply {
                text = "✕"
                setTextColor(ContextCompat.getColor(this@WhatsAppAutomationActivity, R.color.status_red))
                textSize = 15f
                setPadding(dp(10), dp(4), dp(4), dp(4))
                setOnClickListener {
                    lifecycleScope.launch { manager.contactRuleEngine.deleteRule(rule.id) }
                }
            }

            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(toggle)
            row.addView(delBtn)
            container.addView(row)
        }
    }

    private fun renderProfiles(profiles: List<SenderProfileEntity>) {
        val container = binding.containerConversationMemory
        container.removeAllViews()
        if (profiles.isEmpty()) {
            container.addView(emptyStateText("No contact conversations recorded yet."))
            return
        }
        profiles.forEachIndexed { idx, profile ->
            if (idx > 0) container.addView(dividerView())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(8), 0)
            }
            val nameTv = TextView(this).apply {
                text = "${profile.senderName} (${profile.preferredLanguage})"
                setTextColor(resolveThemeColor(R.attr.themeTextPrimary))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
            }
            val metaTv = TextView(this).apply {
                val instr = if (profile.customInstructions.isNotBlank()) " • Note: ${profile.customInstructions}" else ""
                text = "Auto-replies sent: ${profile.totalAutoRepliesSent}$instr"
                setTextColor(resolveThemeColor(R.attr.themeTextMuted))
                textSize = 11.5f
            }
            infoCol.addView(nameTv)
            infoCol.addView(metaTv)
            infoCol.setOnClickListener { showContactDetailDialog(profile) }

            val allowSwitch = SwitchMaterial(this).apply {
                isChecked = profile.autoReplyAllowed
                setOnCheckedChangeListener { _, allowed ->
                    lifecycleScope.launch {
                        manager.conversationMemory.setContactAutoReplyAllowed(
                            profile.conversationKey,
                            profile.senderName,
                            allowed
                        )
                    }
                }
            }
            row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(allowSwitch)
            container.addView(row)
        }
    }

    private fun renderLogs(logs: List<AutomationLogEntity>) {
        val container = binding.containerActivityLogs
        container.removeAllViews()
        if (logs.isEmpty()) {
            container.addView(emptyStateText("No automation activity recorded yet."))
            return
        }
        logs.take(35).forEachIndexed { idx, log ->
            if (idx > 0) container.addView(dividerView())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val header = TextView(this).apply {
                text = "[${timeFormat.format(Date(log.timestamp))}] ${log.eventType} • ${log.senderName.ifBlank { "System" }}"
                textSize = 11.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(
                    when (log.eventType) {
                        AutomationLogEntity.EVENT_REPLY_SENT -> Color.parseColor("#10B981")
                        AutomationLogEntity.EVENT_REPLY_FAILED, AutomationLogEntity.EVENT_SAFETY_SKIP -> ContextCompat.getColor(this@WhatsAppAutomationActivity, R.color.status_red)
                        else -> resolveThemeColor(R.attr.themeAccent)
                    }
                )
            }
            val body = TextView(this).apply {
                text = if (log.details.isNotBlank()) "${log.summary}\n${log.details}" else log.summary
                setTextColor(resolveThemeColor(R.attr.themeTextPrimary))
                textSize = 12f
            }
            row.addView(header)
            row.addView(body)
            container.addView(row)
        }
    }

    private fun showAddOrEditRuleDialog(existing: ContactRuleEntity?) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val etContact = EditText(this).apply {
            hint = "Sender Name or * (e.g. Rahul)"
            setText(existing?.contactPattern ?: "")
        }
        val etTrigger = EditText(this).apply {
            hint = "Incoming Trigger Message or *"
            setText(existing?.triggerPattern ?: "")
        }
        val modes = arrayOf(
            ContactRuleEntity.MODE_CUSTOM_REPLY,
            ContactRuleEntity.MODE_AI_INSTRUCTION,
            ContactRuleEntity.MODE_DO_NOT_REPLY
        )
        val spinnerMode = Spinner(this).apply {
            adapter = ArrayAdapter(this@WhatsAppAutomationActivity, android.R.layout.simple_spinner_dropdown_item, modes)
            setSelection(modes.indexOf(existing?.behaviorMode ?: ContactRuleEntity.MODE_CUSTOM_REPLY).coerceAtLeast(0))
        }
        val etReply = EditText(this).apply {
            hint = "Custom Reply or AI Instruction"
            setText(existing?.responseTemplate ?: "")
        }
        val etPriority = EditText(this).apply {
            hint = "Priority (higher = first, default 20)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText((existing?.priority ?: 20).toString())
        }
        layout.addView(etContact)
        layout.addView(etTrigger)
        layout.addView(spinnerMode)
        layout.addView(etReply)
        layout.addView(etPriority)

        MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "Add Personalized Rule" else "Edit Rule")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                val contact = etContact.text.toString().trim().ifBlank { "*" }
                val trigger = etTrigger.text.toString().trim().ifBlank { "*" }
                val mode = spinnerMode.selectedItem?.toString() ?: ContactRuleEntity.MODE_CUSTOM_REPLY
                val reply = etReply.text.toString().trim()
                val prio = etPriority.text.toString().trim().toIntOrNull() ?: 20
                lifecycleScope.launch {
                    val entity = (existing ?: ContactRuleEntity(contactPattern = contact, triggerPattern = trigger)).copy(
                        contactPattern = contact,
                        triggerPattern = trigger,
                        behaviorMode = mode,
                        responseTemplate = reply,
                        priority = prio
                    )
                    if (existing == null) manager.contactRuleEngine.addRule(entity)
                    else manager.contactRuleEngine.updateRule(entity)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showContactDetailDialog(profile: SenderProfileEntity) {
        lifecycleScope.launch {
            val msgs = manager.conversationMemory.getRecentConversationHistory(profile.conversationKey, 15)
            val historyText = if (msgs.isEmpty()) {
                "No recent messages."
            } else {
                msgs.joinToString("\n") { m ->
                    val prefix = if (m.direction == WhatsAppMessageEntity.DIRECTION_OUTGOING) "JARVIS" else m.senderName
                    "[$prefix]: ${m.messageText}"
                }
            }
            val etInstr = EditText(this@WhatsAppAutomationActivity).apply {
                hint = "Custom instructions for JARVIS when replying to ${profile.senderName}"
                setText(profile.customInstructions)
            }
            val wrapper = LinearLayout(this@WhatsAppAutomationActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), dp(4))
                val tvHist = TextView(this@WhatsAppAutomationActivity).apply {
                    text = historyText
                    setTextColor(resolveThemeColor(R.attr.themeTextMuted))
                    textSize = 12f
                    setPadding(0, 0, 0, dp(10))
                }
                addView(tvHist)
                addView(etInstr)
            }
            MaterialAlertDialogBuilder(this@WhatsAppAutomationActivity)
                .setTitle(profile.senderName)
                .setView(wrapper)
                .setPositiveButton("Save Note") { _, _ ->
                    lifecycleScope.launch {
                        manager.conversationMemory.updateSenderInstructions(
                            profile.conversationKey,
                            profile.senderName,
                            etInstr.text.toString()
                        )
                    }
                }
                .setNeutralButton("Clear Contact") { _, _ ->
                    lifecycleScope.launch {
                        manager.conversationMemory.clearConversation(profile.conversationKey)
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun emptyStateText(msg: String): TextView = TextView(this).apply {
        text = msg
        setTextColor(resolveThemeColor(R.attr.themeTextMuted))
        textSize = 12.5f
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun dividerView(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        setBackgroundColor(resolveThemeColor(R.attr.themeCardBorder))
    }

    private fun resolveThemeColor(attribute: Int): Int {
        val value = TypedValue()
        theme.resolveAttribute(attribute, value, true)
        return value.data
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
