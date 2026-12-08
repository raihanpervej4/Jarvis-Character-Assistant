package com.jarvis.assistant.ui.templates

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.R
import com.jarvis.assistant.character.AvatarPositionController
import com.jarvis.assistant.character.CharacterBitmapLoader
import com.jarvis.assistant.character.CharacterCustomization
import com.jarvis.assistant.character.CharacterEngineState
import com.jarvis.assistant.character.CharacterExpression
import com.jarvis.assistant.character.CharacterRepository
import com.jarvis.assistant.character.CharacterRigConfig
import com.jarvis.assistant.character.CharacterTemplate
import com.jarvis.assistant.character.UniversalFaceLandmarkDetector
import com.jarvis.assistant.character.VisemeLipSyncEngine
import com.jarvis.assistant.databinding.ActivityCharacterEditorBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import java.io.File
import java.util.Locale

class CharacterEditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_CHARACTER_ID = "extra_character_id"
        private val AURA_COLORS = listOf(
            "#3B82F6" to "Neon Blue",
            "#8B5CF6" to "Violet",
            "#10B981" to "Emerald",
            "#EF4444" to "Crimson",
            "#F59E0B" to "Amber",
            "#EC4899" to "Rose"
        )
    }

    private lateinit var binding: ActivityCharacterEditorBinding
    private lateinit var template: CharacterTemplate
    private lateinit var editing: CharacterCustomization
    private var lipSyncTestJob: Job? = null
    private var isCalibratingMouth = false

    private val changePreviewLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val dir = File(filesDir, "char_custom_previews").apply { mkdirs() }
            val out = File(dir, "preview_${template.id}_${System.currentTimeMillis()}.png")
            contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
            lifecycleScope.launch {
                val detected = withContext(Dispatchers.IO) {
                    val bmp = CharacterBitmapLoader.decodeFileForAnalysis(out, 720) ?: return@withContext null
                    val res = UniversalFaceLandmarkDetector.detectOrCached(bmp, template.id)
                    res
                }
                editing = if (detected != null) {
                    editing.copy(
                        customPreviewPath = out.absolutePath,
                        calibratedRig = detected.rig,
                        calibratedImageKey = detected.imageSignature,
                        calibrationSource = detected.sourceMethod
                    )
                } else {
                    editing.copy(customPreviewPath = out.absolutePath)
                }
                val updatedTemplate = template.copy(customization = editing)
                template = updatedTemplate
                binding.stageEditorPreview.setTemplate(updatedTemplate, forceReload = true)
                Toast.makeText(
                    this@CharacterEditorActivity,
                    if (detected != null) "Image updated & face landmarks auto-detected!" else "Preview image updated cleanly.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Failed to read image.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCharacterEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val charId = intent.getStringExtra(EXTRA_CHARACTER_ID) ?: "myra_default"
        val catalog = CharacterRepository.refreshCatalog(this)
        val found = catalog.firstOrNull { it.id == charId } ?: catalog.firstOrNull()
        if (found == null) {
            finish()
            return
        }
        template = found
        editing = found.customization

        binding.btnBackEditor.setOnClickListener { finish() }
        binding.tvEditorFormatInfo.text = "${found.renderFormat.name.replace('_', ' ')} • Created by Raihan Sir"

        binding.stageEditorPreview.setTemplate(found)
        binding.stageEditorPreview.setEngineState(CharacterEngineState.IDLE)

        configureCapabilitiesVisibility()
        bindValuesToUi()
        bindListeners()
    }

    override fun onDestroy() {
        lipSyncTestJob?.cancel()
        super.onDestroy()
    }

    private fun configureCapabilitiesVisibility() {
        val cap = template.capabilities
        binding.groupScale.visibility = if (cap.supportsScaleEdit) View.VISIBLE else View.GONE
        binding.groupPosition.visibility = if (cap.supportsPositionEdit) View.VISIBLE else View.GONE
        binding.groupSpeed.visibility = if (cap.supportsSpeedEdit) View.VISIBLE else View.GONE
        binding.groupTransition.visibility = if (cap.supportsTransitionEdit) View.VISIBLE else View.GONE

        binding.groupLipSyncRig.visibility = if (cap.supportsLipSync) View.VISIBLE else View.GONE
        binding.btnTestSpeak.visibility = if (cap.supportsLipSync) View.VISIBLE else View.GONE
        binding.btnCalibrateMouth.visibility = if (cap.supportsLipSync) View.VISIBLE else View.GONE
        binding.switchBlinking.visibility = if (cap.supportsBlinking) View.VISIBLE else View.GONE
        binding.switchGaze.visibility = if (cap.supportsGaze) View.VISIBLE else View.GONE
        binding.switchHairPhysics.visibility = if (cap.supportsHairPhysics) View.VISIBLE else View.GONE
        binding.switchClothPhysics.visibility = if (cap.supportsClothPhysics) View.VISIBLE else View.GONE

        binding.cardExpressions.visibility = if (cap.supportedExpressions.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun bindValuesToUi() {
        binding.etEditorCharName.setText(editing.customName.ifBlank { template.defaultName })

        binding.seekScale.progress = (((editing.scale - 0.6f) / 1.0f) * 100f).toInt().coerceIn(0, 100)
        binding.seekPosX.progress = (((editing.offsetXNorm + 0.4f) / 0.8f) * 100f).toInt().coerceIn(0, 100)
        binding.seekPosY.progress = (((editing.offsetYNorm + 0.4f) / 0.8f) * 100f).toInt().coerceIn(0, 100)
        binding.seekSpeed.progress = (((editing.animSpeed - 0.4f) / 1.8f) * 100f).toInt().coerceIn(0, 100)
        binding.seekTransitionMs.progress = (((editing.transitionMs - 60f) / 540f) * 100f).toInt().coerceIn(0, 100)

        binding.seekIdleIntensity.progress = ((editing.idleIntensity / 1.6f) * 100f).toInt().coerceIn(0, 100)
        binding.seekSpeakingIntensity.progress = ((editing.speakingIntensity / 1.6f) * 100f).toInt().coerceIn(0, 100)
        binding.seekListeningIntensity.progress = ((editing.listeningIntensity / 1.6f) * 100f).toInt().coerceIn(0, 100)
        binding.seekLipSyncSens.progress = (((editing.lipSyncSensitivity - 0.4f) / 1.6f) * 100f).toInt().coerceIn(0, 100)
        binding.seekAuraIntensity.progress = ((editing.auraIntensity / 1.5f) * 100f).toInt().coerceIn(0, 100)

        binding.switchLipSync.isChecked = editing.lipSyncEnabled
        binding.switchBlinking.isChecked = editing.blinkingEnabled
        binding.switchGaze.isChecked = editing.gazeEnabled
        binding.switchHairPhysics.isChecked = editing.hairPhysicsEnabled
        binding.switchClothPhysics.isChecked = editing.clothPhysicsEnabled
        binding.switchParticles.isChecked = editing.particlesEnabled

        refreshLabels()
        buildExpressionChips()
        buildAuraColorChips()
    }

    private fun refreshLabels() {
        binding.tvScaleLabel.text = String.format(Locale.US, "Character Scale: %.2fx", editing.scale)
        binding.tvPosXLabel.text = String.format(Locale.US, "Horizontal Offset X: %+d%%", (editing.offsetXNorm * 100).toInt())
        binding.tvPosYLabel.text = String.format(Locale.US, "Vertical Offset Y: %+d%%", (editing.offsetYNorm * 100).toInt())
        binding.tvSpeedLabel.text = String.format(Locale.US, "Animation Speed: %.2fx", editing.animSpeed)
        binding.tvTransitionLabel.text = "State Transition Smoothing: ${editing.transitionMs}ms"
        binding.tvIdleIntensityLabel.text = "Idle Breathing & Sway: ${(editing.idleIntensity * 100).toInt()}%"
        binding.tvSpeakingIntensityLabel.text = "Speaking Motion Intensity: ${(editing.speakingIntensity * 100).toInt()}%"
        binding.tvListeningIntensityLabel.text = "Listening Posture Intensity: ${(editing.listeningIntensity * 100).toInt()}%"
        binding.tvLipSyncSensLabel.text = String.format(Locale.US, "Lip-Sync Articulation Gain: %.2fx", editing.lipSyncSensitivity)
        binding.tvAuraIntensityLabel.text = "Aura Glow Intensity: ${(editing.auraIntensity * 100).toInt()}%"
    }

    private fun pushLivePreview() {
        refreshLabels()
        binding.stageEditorPreview.applyCustomizationPreview(editing)
    }

    private fun buildExpressionChips() {
        binding.llExpressionChips.removeAllViews()
        for (exp in template.capabilities.supportedExpressions) {
            val chip = TextView(this).apply {
                text = exp.displayName
                textSize = 11.5f
                val selected = editing.preferredExpression == exp
                setBackgroundResource(if (selected) R.drawable.bg_connector_chip_active else R.drawable.bg_connector_chip_idle)
                setTextColor(Color.parseColor(if (selected) "#FFFFFF" else "#334155"))
                setPadding(26, 12, 26, 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 12, 0) }
                setOnClickListener {
                    editing = editing.copy(preferredExpression = exp)
                    binding.stageEditorPreview.setExpression(exp)
                    buildExpressionChips()
                }
            }
            binding.llExpressionChips.addView(chip)
        }
    }

    private fun buildAuraColorChips() {
        binding.llAuraColors.removeAllViews()
        for ((hex, label) in AURA_COLORS) {
            val chip = TextView(this).apply {
                text = label
                textSize = 11.5f
                val selected = editing.auraColorHex.equals(hex, ignoreCase = true)
                setBackgroundResource(if (selected) R.drawable.bg_connector_chip_active else R.drawable.bg_connector_chip_idle)
                setTextColor(Color.parseColor(if (selected) "#FFFFFF" else hex))
                setPadding(24, 12, 24, 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 12, 0) }
                setOnClickListener {
                    editing = editing.copy(auraColorHex = hex)
                    pushLivePreview()
                    buildAuraColorChips()
                }
            }
            binding.llAuraColors.addView(chip)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindListeners() {
        fun onSeek(bar: SeekBar, onChanged: (Int) -> Unit) {
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        onChanged(progress)
                        pushLivePreview()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }

        binding.etEditorCharName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                editing = editing.copy(customName = s?.toString()?.trim().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnChangePreviewImage.setOnClickListener {
            changePreviewLauncher.launch(arrayOf("image/png", "image/jpeg", "image/webp"))
        }

        onSeek(binding.seekScale) { p -> editing = editing.copy(scale = 0.6f + (p / 100f) * 1.0f) }
        onSeek(binding.seekPosX) { p -> editing = editing.copy(offsetXNorm = -0.4f + (p / 100f) * 0.8f) }
        onSeek(binding.seekPosY) { p -> editing = editing.copy(offsetYNorm = -0.4f + (p / 100f) * 0.8f) }
        onSeek(binding.seekSpeed) { p -> editing = editing.copy(animSpeed = 0.4f + (p / 100f) * 1.8f) }
        onSeek(binding.seekTransitionMs) { p -> editing = editing.copy(transitionMs = (60 + (p / 100f) * 540f).toInt()) }
        onSeek(binding.seekIdleIntensity) { p -> editing = editing.copy(idleIntensity = (p / 100f) * 1.6f) }
        onSeek(binding.seekSpeakingIntensity) { p -> editing = editing.copy(speakingIntensity = (p / 100f) * 1.6f) }
        onSeek(binding.seekListeningIntensity) { p -> editing = editing.copy(listeningIntensity = (p / 100f) * 1.6f) }
        onSeek(binding.seekLipSyncSens) { p -> editing = editing.copy(lipSyncSensitivity = 0.4f + (p / 100f) * 1.6f) }
        onSeek(binding.seekAuraIntensity) { p -> editing = editing.copy(auraIntensity = (p / 100f) * 1.5f) }

        binding.switchLipSync.setOnCheckedChangeListener { _, checked -> editing = editing.copy(lipSyncEnabled = checked); pushLivePreview() }
        binding.switchBlinking.setOnCheckedChangeListener { _, checked -> editing = editing.copy(blinkingEnabled = checked); pushLivePreview() }
        binding.switchGaze.setOnCheckedChangeListener { _, checked -> editing = editing.copy(gazeEnabled = checked); pushLivePreview() }
        binding.switchHairPhysics.setOnCheckedChangeListener { _, checked -> editing = editing.copy(hairPhysicsEnabled = checked); pushLivePreview() }
        binding.switchClothPhysics.setOnCheckedChangeListener { _, checked -> editing = editing.copy(clothPhysicsEnabled = checked); pushLivePreview() }
        binding.switchParticles.setOnCheckedChangeListener { _, checked -> editing = editing.copy(particlesEnabled = checked); pushLivePreview() }

        fun selectStateBtn(activeBtn: View) {
            listOf(binding.btnTestIdle, binding.btnTestListen, binding.btnTestThink, binding.btnTestSpeak).forEach { v ->
                val isSelected = v === activeBtn
                v.setBackgroundResource(if (isSelected) R.drawable.bg_connector_chip_active else R.drawable.bg_connector_chip_idle)
                v.setTextColor(Color.parseColor(if (isSelected) "#FFFFFF" else "#334155"))
            }
        }

        binding.btnTestIdle.setOnClickListener {
            lipSyncTestJob?.cancel()
            selectStateBtn(binding.btnTestIdle)
            binding.stageEditorPreview.setEngineState(CharacterEngineState.IDLE)
            binding.stageEditorPreview.setExpression(editing.preferredExpression)
        }
        binding.btnTestListen.setOnClickListener {
            lipSyncTestJob?.cancel()
            selectStateBtn(binding.btnTestListen)
            binding.stageEditorPreview.setEngineState(CharacterEngineState.LISTENING)
            binding.stageEditorPreview.setExpression(CharacterExpression.LISTENING)
        }
        binding.btnTestThink.setOnClickListener {
            lipSyncTestJob?.cancel()
            selectStateBtn(binding.btnTestThink)
            binding.stageEditorPreview.setEngineState(CharacterEngineState.THINKING)
            binding.stageEditorPreview.setExpression(CharacterExpression.THINKING)
        }
        binding.btnTestSpeak.setOnClickListener {
            lipSyncTestJob?.cancel()
            selectStateBtn(binding.btnTestSpeak)
            val text = "Hello Boss! Main MYRA AI Live Companion hoon, aur yeh real time audio viseme animation chal rahi hai!"
            val dur = 3500L
            val timeline = VisemeLipSyncEngine.buildTextVisemeTimeline(text, dur)
            binding.stageEditorPreview.setEngineState(CharacterEngineState.SPEAKING)
            binding.stageEditorPreview.setExpression(CharacterExpression.HAPPY)
            lipSyncTestJob = lifecycleScope.launch {
                val startAt = System.currentTimeMillis()
                while (isActive) {
                    val elapsed = System.currentTimeMillis() - startAt
                    if (elapsed >= dur) break
                    binding.stageEditorPreview.setVisemeFrame(VisemeLipSyncEngine.sampleTimelineAt(timeline, elapsed))
                    delay(30L)
                }
                binding.stageEditorPreview.setEngineState(CharacterEngineState.IDLE)
                binding.stageEditorPreview.setExpression(editing.preferredExpression)
                selectStateBtn(binding.btnTestIdle)
            }
        }

        binding.btnAutoDetectFace.setOnClickListener {
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    val bmp = CharacterBitmapLoader.loadSpriteBitmap(
                        context = applicationContext,
                        template = template.copy(customization = editing),
                        removeWhiteBackground = true,
                        maxDimensionPx = 720
                    ) ?: return@withContext null
                    UniversalFaceLandmarkDetector.detectOrCached(bmp, template.id)
                }
                if (res != null) {
                    editing = editing.copy(
                        calibratedRig = res.rig,
                        calibratedImageKey = res.imageSignature,
                        calibrationSource = res.sourceMethod
                    )
                    template = template.copy(customization = editing)
                    binding.stageEditorPreview.previewCalibratedRig(res.rig)
                    binding.stageEditorPreview.setManualCalibrationOverlay(true)
                    isCalibratingMouth = true
                    binding.btnCalibrateMouth.setBackgroundResource(R.drawable.bg_connector_chip_active)
                    binding.btnCalibrateMouth.setTextColor(Color.WHITE)
                    Toast.makeText(
                        this@CharacterEditorActivity,
                        "Auto-detected face (${res.sourceMethod}). Tap mouth to fine-tune or Save!",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(this@CharacterEditorActivity, "Could not analyze image pixels.", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnCalibrateMouth.setOnClickListener {
            isCalibratingMouth = !isCalibratingMouth
            binding.stageEditorPreview.setManualCalibrationOverlay(isCalibratingMouth)
            binding.btnCalibrateMouth.setBackgroundResource(
                if (isCalibratingMouth) R.drawable.bg_connector_chip_active else R.drawable.bg_connector_chip_idle
            )
            binding.btnCalibrateMouth.setTextColor(
                Color.parseColor(if (isCalibratingMouth) "#FFFFFF" else "#334155")
            )
            if (isCalibratingMouth) {
                Toast.makeText(
                    this,
                    "Calibration ON: Tap directly on character's mouth in preview.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        binding.stageEditorPreview.setOnTouchListener { _, event ->
            if (!isCalibratingMouth) return@setOnTouchListener false
            if (event.action == MotionEvent.ACTION_UP) {
                val metrics = binding.stageEditorPreview.getLayoutMetrics() ?: return@setOnTouchListener true
                val (nx, ny) = AvatarPositionController.screenToImageNorm(event.x, event.y, metrics)
                val baseRig = editing.calibratedRig ?: template.rig
                val adjustedRig: CharacterRigConfig = AvatarPositionController.sanitizeRig(
                    baseRig.copy(
                        mouthX = nx,
                        mouthY = ny,
                        spineX = nx,
                        neckY = max(baseRig.neckY, ny + 0.03f).coerceIn(0.10f, 0.92f)
                    )
                )
                editing = editing.copy(
                    calibratedRig = adjustedRig,
                    calibrationSource = "manual"
                )
                template = template.copy(customization = editing)
                binding.stageEditorPreview.previewCalibratedRig(adjustedRig)
                Toast.makeText(
                    this,
                    "Mouth set (${(nx * 100).toInt()}%, ${(ny * 100).toInt()}%) — Tap Save to apply.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            true
        }

        binding.btnResetEditor.setOnClickListener {
            val resetTpl = CharacterRepository.resetCustomization(this, template.id)
            if (resetTpl != null) {
                template = resetTpl
                editing = resetTpl.customization
                binding.stageEditorPreview.setTemplate(resetTpl, forceReload = true)
                bindValuesToUi()
                Toast.makeText(this, "Reset to default rig configuration.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnSaveOnly.setOnClickListener {
            CharacterRepository.saveCustomization(this, template.id, editing)
            Toast.makeText(this, "Saved edits for ${editing.customName.ifBlank { template.defaultName }}.", Toast.LENGTH_SHORT).show()
            finish()
        }

        binding.btnSaveAndApply.setOnClickListener {
            CharacterRepository.saveCustomization(this, template.id, editing)
            CharacterRepository.selectCharacter(this, template.id)
            Toast.makeText(this, "Applied '${editing.customName.ifBlank { template.defaultName }}' to Home!", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
