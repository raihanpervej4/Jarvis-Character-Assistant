package com.jarvis.assistant.ui.hologram

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.databinding.ActivityHologramWorkspaceBinding
import com.jarvis.assistant.hologram.HandGesture
import com.jarvis.assistant.hologram.HandGestureClassifier
import com.jarvis.assistant.hologram.HandOverlayView
import com.jarvis.assistant.hologram.HologramEventBus
import com.jarvis.assistant.hologram.HologramMaterial
import com.jarvis.assistant.hologram.HologramMeshType
import com.jarvis.assistant.hologram.HologramObject
import com.jarvis.assistant.hologram.HologramRenderer
import com.jarvis.assistant.hologram.HologramSoundEngine
import com.jarvis.assistant.hologram.HologramVoiceAction
import com.jarvis.assistant.hologram.HologramWorkspaceStore
import com.jarvis.assistant.hologram.InstalledHoloTool
import com.jarvis.assistant.hologram.ObjMeshParser
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * MYRA – Tony Stark Inspired 3D Holographic Workspace.
 * Combines real-time OpenGL ES 3D rendering, CameraX + MediaPipe 21-landmark Hand Tracking,
 * multi-gesture 3D manipulation, Live Tool Installer, Sound Synthesizer, .OBJ Import, and Voice Control.
 */
class HologramWorkspaceActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "HologramWorkspace"
    }

    private lateinit var binding: ActivityHologramWorkspaceBinding
    private val renderer = HologramRenderer()
    private val classifier = HandGestureClassifier()
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var handLandmarker: HandLandmarker? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var activeTintHex = "#00E5FF"
    private var prevSpan = 0f
    private var prevAngle = 0f
    private var hasPrevAngle = false
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private val colors = listOf("#00E5FF", "#3B82F6", "#FACC15", "#F43F5E", "#10B981", "#A855F7")
    private var colorIdx = 0

    private val requestCamLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCameraAndTracker()
        else Toast.makeText(this, "Camera permission is required for hand-tracking gestures.", Toast.LENGTH_LONG).show()
    }

    private val openObjLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val verts = contentResolver.openInputStream(uri)?.use { ObjMeshParser.parseToNormalizedLines(it) }
            if (verts != null && verts.isNotEmpty()) {
                val obj = HologramObject(
                    id = UUID.randomUUID().toString(),
                    name = "Imported OBJ",
                    meshType = HologramMeshType.CUSTOM_OBJ,
                    colorHex = activeTintHex,
                    layer = renderer.activeLayer,
                    customVertices = verts
                )
                renderer.objects.add(obj)
                renderer.selectedObjectId = obj.id
                HologramSoundEngine.playCreateObject()
                updateTelemetry("Imported .OBJ (${verts.size / 6} edges)")
            } else {
                Toast.makeText(this, "No valid 3D geometry found in file.", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to load .OBJ: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHologramWorkspaceBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = JarvisApp.instance.preferences
        classifier.pinchThresholdNormalized = HologramWorkspaceStore.getPinchSensitivity(prefs)
        HologramSoundEngine.enabled = HologramWorkspaceStore.isSoundEnabled(prefs)
        HologramSoundEngine.volume = HologramWorkspaceStore.getSoundVolume(prefs)
        HologramSoundEngine.playActivation()

        binding.glHologramSurface.setEGLContextClientVersion(2)
        binding.glHologramSurface.setRenderer(renderer)
        binding.glHologramSurface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

        val saved = HologramWorkspaceStore.loadLayout(prefs)
        if (saved != null && saved.objects.isNotEmpty()) {
            renderer.objects.addAll(saved.objects)
            renderer.installedTools.addAll(saved.tools)
            renderer.selectedObjectId = saved.objects.first().id
        } else {
            val dummy = HologramObject(
                id = "human_default",
                name = "Mark-VII 3D Dummy",
                meshType = HologramMeshType.HUMAN_DUMMY,
                layer = 1
            )
            val reactor = HologramObject(
                id = "reactor_default",
                name = "Arc Reactor",
                meshType = HologramMeshType.ARC_REACTOR,
                x = 1.45f,
                scale = 0.55f,
                layer = 2
            )
            renderer.objects.add(dummy)
            renderer.objects.add(reactor)
            renderer.selectedObjectId = dummy.id
        }

        setupControls()
        setupTouchFallback()
        collectVoiceActions()
        initHandLandmarker()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCameraAndTracker()
        } else {
            requestCamLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun setupControls() {
        binding.btnHoloClose.setOnClickListener { finish() }

        binding.btnHoloDummy.setOnClickListener {
            addObject(HologramMeshType.HUMAN_DUMMY, "3D Human Dummy")
        }
        binding.btnHoloReactor.setOnClickListener {
            addObject(HologramMeshType.ARC_REACTOR, "Arc Reactor Core")
        }
        binding.btnHoloImportObj.setOnClickListener {
            openObjLauncher.launch(arrayOf("*/*"))
        }
        binding.btnHoloMaterial.setOnClickListener {
            val obj = selectedObj() ?: return@setOnClickListener
            val mats = HologramMaterial.values()
            obj.material = mats[(obj.material.ordinal + 1) % mats.size]
            HologramSoundEngine.playSelect()
            updateTelemetry("${obj.name} • Material: ${obj.material.name}")
        }
        binding.btnHoloColor.setOnClickListener {
            colorIdx = (colorIdx + 1) % colors.size
            activeTintHex = colors[colorIdx]
            selectedObj()?.colorHex = activeTintHex
            HologramSoundEngine.playGestureClick()
            updateTelemetry("Hologram Color: $activeTintHex")
        }
        binding.btnHoloLayer.setOnClickListener {
            renderer.activeLayer = if (renderer.activeLayer >= 3) 1 else renderer.activeLayer + 1
            binding.btnHoloLayer.text = "Layer ${renderer.activeLayer}"
            val firstOnLayer = renderer.objects.firstOrNull { it.layer == renderer.activeLayer }
            if (firstOnLayer != null) renderer.selectedObjectId = firstOnLayer.id
            HologramSoundEngine.playGestureClick()
            updateTelemetry("Switched to Layer ${renderer.activeLayer}")
        }
        binding.btnHoloInstallTool.setOnClickListener { showToolInstallerDialog() }
        binding.btnHoloSaveProject.setOnClickListener { saveProject() }
        binding.btnHoloSettings.setOnClickListener { showWorkspaceSettingsDialog() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouchFallback() {
        binding.handHudOverlay.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = ev.x
                    lastTouchY = ev.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - lastTouchX
                    val dy = ev.y - lastTouchY
                    lastTouchX = ev.x
                    lastTouchY = ev.y
                    selectedObj()?.let {
                        it.rotY += dx * 0.35f
                        it.rotX += dy * 0.35f
                    }
                }
            }
            true
        }
    }

    private fun collectVoiceActions() {
        lifecycleScope.launch {
            HologramEventBus.actions.collect { action ->
                when (action) {
                    is HologramVoiceAction.CreateModel -> {
                        val type = if (action.modelKind.contains("human", true) || action.modelKind.contains("dummy", true)) {
                            HologramMeshType.HUMAN_DUMMY
                        } else if (action.modelKind.contains("reactor", true)) {
                            HologramMeshType.ARC_REACTOR
                        } else HologramMeshType.CUBE_CORE
                        addObject(type, "Voice ${type.name}")
                    }
                    is HologramVoiceAction.RotateObject -> {
                        selectedObj()?.let { it.rotY += action.degY }
                        HologramSoundEngine.playGestureClick()
                    }
                    is HologramVoiceAction.ZoomObject -> {
                        selectedObj()?.let { it.scale = (it.scale * action.factor).coerceIn(0.35f, 3.0f) }
                        HologramSoundEngine.playGestureClick()
                    }
                    is HologramVoiceAction.MoveObject -> {
                        selectedObj()?.let {
                            it.x = (it.x + action.dx).coerceIn(-1.6f, 1.6f)
                            it.y = (it.y + action.dy).coerceIn(-0.9f, 0.9f)
                        }
                        HologramSoundEngine.playGestureClick()
                    }
                    is HologramVoiceAction.ChangeColor -> {
                        activeTintHex = action.colorHex
                        selectedObj()?.colorHex = action.colorHex
                        HologramSoundEngine.playGestureClick()
                    }
                    is HologramVoiceAction.InstallTool -> installTool(action.toolName)
                    is HologramVoiceAction.SaveProject -> saveProject()
                }
            }
        }
    }

    private fun initHandLandmarker() {
        try {
            val opts = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
                .setNumHands(2)
                .setMinHandDetectionConfidence(0.5f)
                .setMinHandPresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setRunningMode(RunningMode.IMAGE)
                .build()
            handLandmarker = HandLandmarker.createFromOptions(this, opts)
            updateTelemetry("Layer ${renderer.activeLayer} • Hand Landmarker Ready • Created by Raihan Sir")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize HandLandmarker: ${e.message}", e)
            updateTelemetry("Hand tracker load failed: ${e.message}")
        }
    }

    private fun startCameraAndTracker() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(binding.previewHoloCamera.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                    analyzeCameraFrame(imageProxy)
                }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
            } catch (e: Exception) {
                Log.e(TAG, "CameraX bind error: ${e.message}", e)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeCameraFrame(imageProxy: ImageProxy) {
        val landmarker = handLandmarker
        if (landmarker == null) {
            imageProxy.close()
            return
        }
        try {
            val rawBmp = imageProxy.toBitmap()
            val rotDeg = imageProxy.imageInfo.rotationDegrees.toFloat()
            val frameBmp = if (rotDeg != 0f) {
                val m = Matrix().apply { postRotate(rotDeg) }
                Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, m, true)
            } else rawBmp

            val mpImage = BitmapImageBuilder(frameBmp).build()
            val result = landmarker.detect(mpImage)
            val tracked = classifier.classify(result)
            binding.handHudOverlay.updateTracking(tracked, activeTintHex)
            applyHandGestureToScene(tracked)
            if (frameBmp !== rawBmp) frameBmp.recycle()
        } catch (_: Exception) {
        } finally {
            imageProxy.close()
        }
    }

    private fun applyHandGestureToScene(frame: com.jarvis.assistant.hologram.HandTrackingFrame) {
        val obj = selectedObj()
        when (frame.combinedGesture) {
            HandGesture.TWO_HAND_SCALE -> {
                if (prevSpan > 0.01f && frame.twoHandSpan > 0.01f && obj != null) {
                    val ratio = (frame.twoHandSpan / prevSpan).coerceIn(0.85f, 1.15f)
                    obj.scale = (obj.scale * ratio).coerceIn(0.35f, 3.0f)
                }
                prevSpan = frame.twoHandSpan
            }
            HandGesture.PINCH_GRAB -> {
                prevSpan = 0f
                val h = frame.hands.firstOrNull() ?: return
                if (obj != null) {
                    obj.x = ((h.indexTipX - 0.5f) * 2.8f).coerceIn(-1.6f, 1.6f)
                    obj.y = ((0.5f - h.indexTipY) * 1.8f).coerceIn(-0.9f, 0.9f)
                }
            }
            HandGesture.HAND_ROTATE -> {
                prevSpan = 0f
                val h = frame.hands.firstOrNull() ?: return
                if (hasPrevAngle && obj != null) {
                    val delta = h.wristAngleDeg - prevAngle
                    if (abs(delta) < 35f) obj.rotY += delta * 1.4f
                }
                prevAngle = h.wristAngleDeg
                hasPrevAngle = true
            }
            HandGesture.OPEN_PALM -> {
                prevSpan = 0f
                hasPrevAngle = false
                runOnUiThread { binding.layoutHoloControls.visibility = View.VISIBLE }
            }
            HandGesture.FIST_RELEASE -> {
                prevSpan = 0f
                hasPrevAngle = false
            }
            HandGesture.SWIPE_RIGHT -> {
                renderer.activeLayer = if (renderer.activeLayer >= 3) 1 else renderer.activeLayer + 1
                HologramSoundEngine.playGestureClick()
            }
            HandGesture.SWIPE_LEFT -> {
                renderer.activeLayer = if (renderer.activeLayer <= 1) 3 else renderer.activeLayer - 1
                HologramSoundEngine.playGestureClick()
            }
            else -> {
                prevSpan = 0f
                hasPrevAngle = false
            }
        }
    }

    private fun addObject(type: HologramMeshType, title: String) {
        val obj = HologramObject(
            id = UUID.randomUUID().toString(),
            name = title,
            meshType = type,
            colorHex = activeTintHex,
            layer = renderer.activeLayer
        )
        renderer.objects.add(obj)
        renderer.selectedObjectId = obj.id
        HologramSoundEngine.playCreateObject()
        updateTelemetry("Added $title on Layer ${renderer.activeLayer}")
    }

    private fun installTool(rawToolName: String) {
        val cleanName = rawToolName.ifBlank { "Hologram Scanner" }
        val tool = InstalledHoloTool(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            kind = cleanName.lowercase(),
            layer = renderer.activeLayer
        )
        renderer.installedTools.add(tool)
        if (cleanName.contains("scan", true)) {
            renderer.scannerActive = true
            HologramSoundEngine.playScan()
        } else {
            addObject(HologramMeshType.CUBE_CORE, cleanName)
        }
        updateTelemetry("Live Tool Installed: $cleanName")
    }

    private fun showToolInstallerDialog() {
        val tools = arrayOf(
            "Laser Hologram Scanner",
            "3D Engineering Cube Tool",
            "Arc Reactor Energy Core",
            "Armored Dummy Rig",
            "Clear Active Layer Tools"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("Live Hologram Tool Installer")
            .setItems(tools) { _, which ->
                when (which) {
                    4 -> {
                        renderer.installedTools.removeAll { it.layer == renderer.activeLayer }
                        renderer.scannerActive = false
                        HologramSoundEngine.playShutdown()
                    }
                    3 -> addObject(HologramMeshType.HUMAN_DUMMY, "Dummy Tool")
                    2 -> addObject(HologramMeshType.ARC_REACTOR, "Arc Reactor Tool")
                    1 -> installTool("3D Engineering Cube Tool")
                    else -> installTool("Laser Hologram Scanner")
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun saveProject() {
        HologramWorkspaceStore.saveLayout(
            "Default Hologram Project",
            renderer.objects.toList(),
            renderer.installedTools.toList()
        )
        HologramSoundEngine.playSelect()
        Toast.makeText(this, "Hologram Project Saved!", Toast.LENGTH_SHORT).show()
    }

    private fun showWorkspaceSettingsDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val switchSound = Switch(this).apply {
            text = "Hologram Sound Effects"
            isChecked = HologramSoundEngine.enabled
        }
        val tvSens = TextView(this).apply {
            text = "Pinch Gesture Sensitivity"
            setPadding(0, 18, 0, 6)
        }
        val seekSens = SeekBar(this).apply {
            max = 90
            progress = ((classifier.pinchThresholdNormalized - 0.03f) / 0.09f * 90f).toInt().coerceIn(0, 90)
        }
        layout.addView(switchSound)
        layout.addView(tvSens)
        layout.addView(seekSens)

        MaterialAlertDialogBuilder(this)
            .setTitle("Hologram Gesture & Audio Settings")
            .setView(layout)
            .setPositiveButton("Apply") { _, _ ->
                HologramSoundEngine.enabled = switchSound.isChecked
                HologramWorkspaceStore.setSoundEnabled(switchSound.isChecked)
                val newSens = 0.03f + (seekSens.progress / 90f) * 0.09f
                classifier.pinchThresholdNormalized = newSens
                HologramWorkspaceStore.setPinchSensitivity(newSens)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun selectedObj(): HologramObject? {
        return renderer.objects.firstOrNull { it.id == renderer.selectedObjectId }
            ?: renderer.objects.firstOrNull { it.layer == renderer.activeLayer }
    }

    private fun updateTelemetry(msg: String) {
        runOnUiThread {
            if (!isDestroyed) binding.tvHoloTelemetry.text = msg
        }
    }

    override fun onResume() {
        super.onResume()
        binding.glHologramSurface.onResume()
    }

    override fun onPause() {
        binding.glHologramSurface.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        HologramSoundEngine.playShutdown()
        try { cameraProvider?.unbindAll() } catch (_: Exception) {}
        try { handLandmarker?.close() } catch (_: Exception) {}
        cameraExecutor.shutdownNow()
        super.onDestroy()
    }
}
