package com.jarvis.assistant.ui.notifications

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.automation.notifications.SmartNotificationItem
import com.jarvis.assistant.databinding.ActivitySmartNotificationReaderBinding
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SmartNotificationReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySmartNotificationReaderBinding
    private val manager by lazy { JarvisApp.instance.smartNotificationReaderManager }
    private val store by lazy { manager.store }
    private val timeFormat = SimpleDateFormat("MMM dd • h:mm a", Locale.getDefault())
    private var suppressCallback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivitySmartNotificationReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ThemeManager.applyDynamicBackground(binding.root)

        setupListeners()
        observeHistory()
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnNotificationAccess.setOnClickListener {
            PermissionHelper.openNotificationListenerSettings(this)
        }

        binding.btnReadLatestNow.setOnClickListener {
            val resp = manager.handleVoiceRequest("summary", userUtterance = "kya notification aaya hai")
            manager.speakInIndianFemaleVoice(resp.spokenText, resp.languageCode)
            Toast.makeText(this, resp.spokenText, Toast.LENGTH_SHORT).show()
        }

        binding.switchReaderEnabled.setOnCheckedChangeListener { _, checked ->
            if (suppressCallback) return@setOnCheckedChangeListener
            store.isReaderEnabled = checked
            refreshState()
        }

        binding.btnClearHistory.setOnClickListener {
            store.clearHistory()
            Toast.makeText(this, "Notification history cleared.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun observeHistory() {
        lifecycleScope.launch {
            store.notifications.collectLatest { items ->
                renderHistory(items)
            }
        }
    }

    private fun refreshState() {
        val enabled = store.isReaderEnabled
        val listenerGranted = PermissionHelper.isNotificationListenerEnabled(this)

        suppressCallback = true
        binding.switchReaderEnabled.isChecked = enabled
        suppressCallback = false

        when {
            !enabled -> {
                binding.tvReaderStatusBadge.text = "Paused"
                binding.tvReaderStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge)
                binding.tvReaderStatusBadge.setTextColor(resolveThemeColor(R.attr.themeAccent))
                binding.tvReaderStatusDetail.text = "Smart Notification Reader is turned OFF."
            }
            listenerGranted -> {
                binding.tvReaderStatusBadge.text = "Active"
                binding.tvReaderStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge_green)
                binding.tvReaderStatusBadge.setTextColor(Color.parseColor("#10B981"))
                binding.tvReaderStatusDetail.text = "Monitoring WhatsApp, Instagram, Telegram, Gmail & other apps privately. Will only read aloud when Boss asks."
            }
            else -> {
                binding.tvReaderStatusBadge.text = "Permission Needed"
                binding.tvReaderStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge)
                binding.tvReaderStatusBadge.setTextColor(Color.parseColor("#F59E0B"))
                binding.tvReaderStatusDetail.text = "Tap 'Notification Access' above so JARVIS can capture incoming notifications securely."
            }
        }

        binding.btnNotificationAccess.text = if (listenerGranted) "Notif Access ✓" else "Notification Access"
    }

    private fun renderHistory(items: List<SmartNotificationItem>) {
        val container = binding.containerNotificationHistory
        container.removeAllViews()
        if (items.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No recent notifications stored. Say \"Jarvis, kya notification aaya hai?\" anytime."
                setTextColor(resolveThemeColor(R.attr.themeTextMuted))
                textSize = 12.5f
            }
            container.addView(empty)
            return
        }

        items.forEachIndexed { idx, item ->
            if (idx > 0) {
                container.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(resolveThemeColor(R.attr.themeCardBorder))
                })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val head = TextView(this).apply {
                val badge = if (item.isRead) "READ" else "NEW"
                text = "${item.appName}  •  ${timeFormat.format(Date(item.timestampMs))}  •  [$badge]"
                textSize = 11.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (item.isRead) resolveThemeColor(R.attr.themeTextMuted) else Color.parseColor("#10B981"))
            }
            val title = TextView(this).apply {
                text = item.title
                setTextColor(resolveThemeColor(R.attr.themeTextPrimary))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
            }
            val body = TextView(this).apply {
                text = item.text
                setTextColor(resolveThemeColor(R.attr.themeTextMuted))
                textSize = 12.5f
            }
            row.addView(head)
            row.addView(title)
            row.addView(body)
            container.addView(row)
        }
    }

    private fun resolveThemeColor(attribute: Int): Int {
        val value = TypedValue()
        theme.resolveAttribute(attribute, value, true)
        return value.data
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
