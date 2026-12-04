package com.jarvis.assistant.ui.settings

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.ActivityRgbEdgeLightBinding
import com.jarvis.assistant.ui.effects.RgbEdgePalette
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager

class RgbEdgeLightActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRgbEdgeLightBinding
    private val preferences by lazy { JarvisApp.instance.preferences }
    private var suppressCallbacks = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityRgbEdgeLightBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ThemeManager.applyDynamicBackground(binding.root)

        binding.btnBackRgbEdge.setOnClickListener { finish() }
        setupControls()
        bindValues()
    }

    private fun setupControls() {
        val presetLabels = RgbEdgePalette.ALL_PRESETS.map { it.second }
        binding.spinnerRgbPreset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, presetLabels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        val modeLabels = RgbEdgePalette.ALL_MODES.map { it.second }
        binding.spinnerRgbMode.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, modeLabels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        binding.switchRgbEdgeEnabled.setOnCheckedChangeListener { _, checked ->
            if (suppressCallbacks) return@setOnCheckedChangeListener
            preferences.rgbEdgeLightEnabled = checked
            refreshPreviewAndBadge()
        }

        binding.switchRgbOverlay.setOnCheckedChangeListener { _, checked ->
            if (suppressCallbacks) return@setOnCheckedChangeListener
            if (checked && !PermissionHelper.hasOverlayPermission(this)) {
                suppressCallbacks = true
                binding.switchRgbOverlay.isChecked = false
                suppressCallbacks = false
                Toast.makeText(this, "Please grant Display over other apps first.", Toast.LENGTH_LONG).show()
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
                return@setOnCheckedChangeListener
            }
            preferences.rgbEdgeOverlayEnabled = checked
            refreshPreviewAndBadge()
        }

        binding.spinnerRgbPreset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressCallbacks) return
                preferences.rgbEdgePreset = RgbEdgePalette.ALL_PRESETS[position].first
                refreshPreviewAndBadge()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.spinnerRgbMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressCallbacks) return
                preferences.rgbEdgeMode = RgbEdgePalette.ALL_MODES[position].first
                refreshPreviewAndBadge()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.seekRgbThickness.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                preferences.rgbEdgeThicknessDp = 2f + (progress / 10f)
                refreshPreviewAndBadge()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.seekRgbIntensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                preferences.rgbEdgeIntensity = 0.25f + (progress / 100f)
                refreshPreviewAndBadge()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.seekRgbSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                preferences.rgbEdgeSpeed = 0.4f + (progress / 10f)
                refreshPreviewAndBadge()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun bindValues() {
        suppressCallbacks = true
        binding.switchRgbEdgeEnabled.isChecked = preferences.rgbEdgeLightEnabled
        binding.switchRgbOverlay.isChecked = preferences.rgbEdgeOverlayEnabled && PermissionHelper.hasOverlayPermission(this)
        binding.spinnerRgbPreset.setSelection(
            RgbEdgePalette.ALL_PRESETS.indexOfFirst { it.first == preferences.rgbEdgePreset }.coerceAtLeast(0)
        )
        binding.spinnerRgbMode.setSelection(
            RgbEdgePalette.ALL_MODES.indexOfFirst { it.first == preferences.rgbEdgeMode }.coerceAtLeast(0)
        )
        binding.seekRgbThickness.progress = ((preferences.rgbEdgeThicknessDp - 2f) * 10f).toInt().coerceIn(0, 80)
        binding.seekRgbIntensity.progress = ((preferences.rgbEdgeIntensity - 0.25f) * 100f).toInt().coerceIn(0, 75)
        binding.seekRgbSpeed.progress = ((preferences.rgbEdgeSpeed - 0.4f) * 10f).toInt().coerceIn(0, 21)
        suppressCallbacks = false
        refreshPreviewAndBadge()
    }

    private fun refreshPreviewAndBadge() {
        val enabled = preferences.rgbEdgeLightEnabled
        binding.tvThicknessLabel.text = String.format("Edge Thickness: %.1f dp", preferences.rgbEdgeThicknessDp)
        binding.tvIntensityLabel.text = "Glow Brightness: ${(preferences.rgbEdgeIntensity * 100).toInt()}%"
        binding.tvSpeedLabel.text = String.format("Rotation Speed: %.1fx", preferences.rgbEdgeSpeed)

        if (enabled) {
            binding.tvRgbStatusBadge.text = "ON"
            binding.tvRgbStatusBadge.setTextColor(Color.parseColor("#10B981"))
            binding.tvRgbStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge_green)
        } else {
            binding.tvRgbStatusBadge.text = "OFF"
            binding.tvRgbStatusBadge.setBackgroundResource(R.drawable.bg_jarvis_status_badge)
        }

        binding.rgbPreviewEdge.applyConfig(
            enabled = enabled,
            preset = preferences.rgbEdgePreset,
            mode = preferences.rgbEdgeMode,
            thicknessDp = preferences.rgbEdgeThicknessDp,
            glowIntensity = preferences.rgbEdgeIntensity,
            speed = preferences.rgbEdgeSpeed
        )
        binding.rgbPreviewEdge.setVoiceState(active = true, amplitude = 0.55f)
    }
}
