package com.jarvis.assistant.ui.companion

import android.app.TimePickerDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.companion.CompanionReminder
import com.jarvis.assistant.companion.CompanionSettings
import com.jarvis.assistant.databinding.ActivitySmartCompanionBinding
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

class SmartCompanionActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySmartCompanionBinding
    private val manager by lazy { JarvisApp.instance.proactiveCompanionManager }
    private val settings by lazy { manager.settings }
    private var suppressCallbacks = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivitySmartCompanionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ThemeManager.applyDynamicBackground(binding.root)

        setupListeners()
        observeStatus()
    }

    override fun onResume() {
        super.onResume()
        manager.refreshStatusOnly()
        bindControls()
        renderReminders()
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnSpeakSampleNow.setOnClickListener {
            val spoke = manager.speakSampleCheckInNow()
            if (!spoke) {
                Toast.makeText(this, "Paused while a call, voice chat, or DND is active.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnBatteryPermission.setOnClickListener {
            PermissionHelper.requestBatteryOptimization(this)
        }

        binding.switchAutoSpeaking.setOnCheckedChangeListener { _, checked ->
            if (suppressCallbacks) return@setOnCheckedChangeListener
            if (checked) {
                Toast.makeText(this, "Automatic Smart Companion is disabled (User-Controlled Mode).", Toast.LENGTH_SHORT).show()
                suppressCallbacks = true
                binding.switchAutoSpeaking.isChecked = false
                suppressCallbacks = false
            }
            settings.isAutoSpeakingEnabled = false
            manager.syncBackgroundExecution()
        }

        binding.switchWelcome.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) settings.isWelcomeEnabled = checked
        }

        binding.switchMorningGreeting.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) settings.isMorningGreetingEnabled = checked
        }

        binding.switchDailyCheckIns.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) settings.isDailyCheckInEnabled = checked
        }

        binding.switchBatteryAlerts.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) settings.isBatteryAlertEnabled = checked
        }

        binding.switchReminders.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) settings.isRemindersEnabled = checked
        }

        binding.switchGoodNight.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) settings.isGoodNightEnabled = checked
        }

        binding.switchQuietHours.setOnCheckedChangeListener { _, checked ->
            if (suppressCallbacks) return@setOnCheckedChangeListener
            settings.isQuietHoursEnabled = checked
            manager.refreshStatusOnly()
            bindControls()
        }

        binding.rowCompanionLanguage.setOnClickListener { showLanguageDialog() }
        binding.rowSpeakingFrequency.setOnClickListener { showFrequencyDialog() }

        binding.btnQuietStart.setOnClickListener {
            TimePickerDialog(
                this,
                { _, h, m ->
                    settings.quietStartHour = h
                    settings.quietStartMinute = m
                    manager.refreshStatusOnly()
                    bindControls()
                },
                settings.quietStartHour,
                settings.quietStartMinute,
                true
            ).show()
        }

        binding.btnQuietEnd.setOnClickListener {
            TimePickerDialog(
                this,
                { _, h, m ->
                    settings.quietEndHour = h
                    settings.quietEndMinute = m
                    manager.refreshStatusOnly()
                    bindControls()
                },
                settings.quietEndHour,
                settings.quietEndMinute,
                true
            ).show()
        }

        binding.btnAddReminder.setOnClickListener { showAddReminderDialog() }
    }

    private fun observeStatus() {
        lifecycleScope.launch {
            manager.status.collectLatest { snap ->
                binding.tvCompanionBadge.text = snap.statusText
                binding.tvLastSpokenLine.text = snap.lastSpokenText
                if (snap.active) {
                    binding.tvCompanionBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge_green)
                    binding.tvCompanionBadge.setTextColor(Color.parseColor("#10B981"))
                } else {
                    binding.tvCompanionBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge)
                    binding.tvCompanionBadge.setTextColor(resolveThemeColor(R.attr.themeAccent))
                }
            }
        }
    }

    private fun bindControls() {
        val cfg = settings.readConfig()
        suppressCallbacks = true
        binding.switchAutoSpeaking.isChecked = cfg.autoSpeakingEnabled
        binding.switchWelcome.isChecked = cfg.welcomeEnabled
        binding.switchMorningGreeting.isChecked = cfg.morningGreetingEnabled
        binding.switchDailyCheckIns.isChecked = cfg.dailyCheckInEnabled
        binding.switchBatteryAlerts.isChecked = cfg.batteryAlertEnabled
        binding.switchReminders.isChecked = cfg.remindersEnabled
        binding.switchGoodNight.isChecked = cfg.goodNightEnabled
        binding.switchQuietHours.isChecked = cfg.quietHoursEnabled
        suppressCallbacks = false

        binding.tvLanguageValue.text = cfg.companionLanguage
        binding.tvFrequencyValue.text = formatFrequency(cfg.speakingFrequencyMinutes)

        val startStr = String.format(Locale.US, "%02d:%02d", cfg.quietStartHour, cfg.quietStartMinute)
        val endStr = String.format(Locale.US, "%02d:%02d", cfg.quietEndHour, cfg.quietEndMinute)
        binding.btnQuietStart.text = "Start: $startStr"
        binding.btnQuietEnd.text = "End: $endStr"
        binding.tvQuietHoursWindow.text = if (cfg.quietHoursEnabled) {
            "Active window: $startStr — $endStr"
        } else {
            "Quiet Hours disabled"
        }

        val batteryOk = PermissionHelper.hasBatteryOptimizationPermission(this)
        binding.btnBatteryPermission.text = if (batteryOk) "Background OK ✓" else "Allow Background"
    }

    private fun showLanguageDialog() {
        val items = CompanionSettings.SUPPORTED_LANGUAGES.toTypedArray()
        val idx = items.indexOfFirst { it.equals(settings.companionLanguage, ignoreCase = true) }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Companion Language")
            .setSingleChoiceItems(items, idx) { d, which ->
                settings.companionLanguage = items[which]
                bindControls()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showFrequencyDialog() {
        val mins = CompanionSettings.FREQUENCY_OPTIONS_MINUTES
        val labels = mins.map(::formatFrequency).toTypedArray()
        val idx = mins.indexOf(settings.speakingFrequencyMinutes).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Speaking Frequency")
            .setSingleChoiceItems(labels, idx) { d, which ->
                settings.speakingFrequencyMinutes = mins[which]
                bindControls()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddReminderDialog() {
        var pickedHour = 9
        var pickedMinute = 0
        val input = EditText(this).apply {
            hint = "Reminder text (e.g. Take medicine / Team meeting)"
        }
        val timeBtn = TextView(this).apply {
            text = "Time: 09:00 (Tap to change)"
            setTextColor(resolveThemeColor(R.attr.themeAccent))
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(4))
            setOnClickListener {
                TimePickerDialog(
                    this@SmartCompanionActivity,
                    { _, h, m ->
                        pickedHour = h
                        pickedMinute = m
                        text = String.format(Locale.US, "Time: %02d:%02d (Tap to change)", h, m)
                    },
                    pickedHour,
                    pickedMinute,
                    true
                ).show()
            }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(input)
            addView(timeBtn)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("New Important Reminder")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val title = input.text.toString().trim()
                if (title.isBlank()) return@setPositiveButton
                val list = settings.getReminders().toMutableList()
                list.add(
                    CompanionReminder(
                        id = UUID.randomUUID().toString().take(8),
                        title = title,
                        hour = pickedHour,
                        minute = pickedMinute,
                        enabled = true
                    )
                )
                settings.saveReminders(list)
                renderReminders()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderReminders() {
        val container = binding.containerReminders
        container.removeAllViews()
        val list = settings.getReminders()
        if (list.isEmpty()) {
            val tv = TextView(this).apply {
                text = "No scheduled reminders yet. Tap '+ Add Reminder' to schedule daily voice reminders for Boss."
                setTextColor(resolveThemeColor(R.attr.themeTextMuted))
                textSize = 12.5f
            }
            container.addView(tv)
            return
        }
        list.forEachIndexed { index, reminder ->
            if (index > 0) {
                container.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(resolveThemeColor(R.attr.themeCardBorder))
                })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(8), 0)
            }
            textCol.addView(TextView(this).apply {
                text = reminder.title
                setTextColor(resolveThemeColor(R.attr.themeTextPrimary))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
            })
            textCol.addView(TextView(this).apply {
                text = String.format(Locale.US, "Daily at %02d:%02d", reminder.hour, reminder.minute)
                setTextColor(resolveThemeColor(R.attr.themeTextMuted))
                textSize = 12f
            })

            val sw = SwitchMaterial(this).apply {
                isChecked = reminder.enabled
                setOnCheckedChangeListener { _, checked ->
                    val updated = settings.getReminders().map {
                        if (it.id == reminder.id) it.copy(enabled = checked) else it
                    }
                    settings.saveReminders(updated)
                }
            }
            val del = TextView(this).apply {
                text = "✕"
                setTextColor(ContextCompat.getColor(this@SmartCompanionActivity, R.color.status_red))
                textSize = 15f
                setPadding(dp(10), dp(4), dp(4), dp(4))
                setOnClickListener {
                    settings.saveReminders(settings.getReminders().filterNot { it.id == reminder.id })
                    renderReminders()
                }
            }
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(sw)
            row.addView(del)
            container.addView(row)
        }
    }

    private fun formatFrequency(minutes: Int): String = when {
        minutes < 60 -> "Every $minutes minutes"
        minutes == 60 -> "Every 1 hour"
        else -> "Every ${minutes / 60} hours"
    }

    private fun resolveThemeColor(attribute: Int): Int {
        val value = TypedValue()
        theme.resolveAttribute(attribute, value, true)
        return value.data
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
