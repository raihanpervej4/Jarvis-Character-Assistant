package com.jarvis.assistant.ui.vision

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.databinding.ActivityLiveCameraVisionBinding
import com.jarvis.assistant.security.LicenseManager
import com.jarvis.assistant.ui.settings.LicenseActivity
import com.jarvis.assistant.util.PermissionHelper
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Dedicated Real-Time Live Camera Vision Interface for MYRA:
 * - Front & Back camera preview + instant switching
 * - Explicit Start Vision / Stop Vision controls with Live Vision Active indicator
 * - Streams upright 1 FPS JPEG frames to Gemini Live Voice API ONLY while Vision is active
 * - Releases all Camera2 hardware resources immediately on Stop Vision, pause, or close
 * - Separates Camera & Microphone permissions cleanly from Accessibility service checks
 */
class LiveCameraVisionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLiveCameraVisionBinding
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    private var useFrontCamera: Boolean = true
    private var sensorOrientationDeg: Int = 270
    private var lastFrameSentAtMs: Long = 0L
    private var announcedCameraReady: Boolean = false

    @Volatile
    private var isVisionActive: Boolean = false

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val camGranted = grants[Manifest.permission.CAMERA] == true ||
            PermissionHelper.hasCameraPermission(this)
        if (camGranted) {
            ensureLiveVoiceSessionIfPermitted()
            startVision()
        } else {
            isVisionActive = false
            updateVisionStatusUi()
            Toast.makeText(this, "Camera permission is required for Live Vision.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLiveCameraVisionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = JarvisApp.instance.preferences
        if (!LicenseManager.hasAvailableTalkTime(prefs)) {
            Toast.makeText(this, LicenseManager.LIMIT_EXPIRED_SPEECH, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, LicenseActivity::class.java))
            finish()
            return
        }

        binding.btnCloseCameraVision.setOnClickListener {
            stopVision()
            finish()
        }

        binding.btnStartVision.setOnClickListener {
            requestPermissionsAndStartVision()
        }

        binding.btnStopVision.setOnClickListener {
            stopVision()
            binding.tvCameraAssistantReply.text = "Live Vision paused. Camera hardware released."
        }

        binding.btnFlipCamera.setOnClickListener {
            useFrontCamera = !useFrontCamera
            announcedCameraReady = false
            if (isVisionActive) {
                closeCameraOnly()
                openCameraWhenSurfaceReady()
            } else {
                updateVisionStatusUi()
            }
        }

        binding.btnAskWhatYouSee.setOnClickListener {
            if (!isVisionActive) {
                requestPermissionsAndStartVision()
                binding.tvCameraAssistantReply.text = "Starting Live Vision first—talk to MYRA as soon as preview opens!"
                return@setOnClickListener
            }
            if (!PermissionHelper.hasRecordAudioPermission(this)) {
                requestPermissionsAndStartVision()
                return@setOnClickListener
            }
            ensureLiveVoiceSessionIfPermitted()
            JarvisConversationService.sendTextMessage(
                "Look closely at the live camera feed right now and react naturally in character!"
            )
        }

        lifecycleScope.launch {
            JarvisConversationService.liveAssistantResponse.collect { text ->
                if (text.isNotBlank()) {
                    binding.tvCameraAssistantReply.text = text
                }
            }
        }

        binding.textureCameraPreview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                configurePreviewTransform(width, height)
                if (isVisionActive && cameraDevice == null) {
                    openCamera()
                }
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                configurePreviewTransform(width, height)
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                stopVision()
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }

        requestPermissionsAndStartVision()
    }

    private fun requestPermissionsAndStartVision() {
        val needed = buildList {
            if (!PermissionHelper.hasCameraPermission(this@LiveCameraVisionActivity)) {
                add(Manifest.permission.CAMERA)
            }
            if (!PermissionHelper.hasRecordAudioPermission(this@LiveCameraVisionActivity)) {
                add(Manifest.permission.RECORD_AUDIO)
            }
        }
        if (needed.isEmpty()) {
            ensureLiveVoiceSessionIfPermitted()
            startVision()
        } else {
            permissionsLauncher.launch(needed.toTypedArray())
        }
    }

    private fun ensureLiveVoiceSessionIfPermitted() {
        if (!PermissionHelper.hasRecordAudioPermission(this)) return
        if (!PermissionHelper.hasNotificationPermission(this)) return
        if (!JarvisConversationService.isSessionOn.value) {
            val intent = Intent(this, JarvisConversationService::class.java).apply {
                action = JarvisConversationService.ACTION_START_CONVERSATION
            }
            ContextCompat.startForegroundService(this, intent)
        }
    }

    private fun startVision() {
        if (!PermissionHelper.hasCameraPermission(this)) return
        if (isVisionActive && cameraDevice != null) return
        isVisionActive = true
        announcedCameraReady = false
        updateVisionStatusUi()
        openCameraWhenSurfaceReady()
    }

    private fun stopVision() {
        if (isVisionActive) {
            isVisionActive = false
            JarvisConversationService.injectSilentConversationContext(
                "[LIVE CAMERA STOPPED] Camera feed ended. Stop referencing live visual frames."
            )
        }
        closeCameraOnly()
        updateVisionStatusUi()
    }

    private fun updateVisionStatusUi() {
        if (!::binding.isInitialized) return
        val lensLabel = if (useFrontCamera) "FRONT CAMERA" else "BACK CAMERA"
        if (isVisionActive) {
            binding.viewVisionStatusDot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
            binding.tvCameraVisionStatus.text = "LIVE VISION ACTIVE • $lensLabel"
            binding.tvCameraVisionStatus.setTextColor(Color.parseColor("#10B981"))
            binding.btnStartVision.isEnabled = false
            binding.btnStopVision.isEnabled = true
        } else {
            binding.viewVisionStatusDot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#94A3B8"))
            binding.tvCameraVisionStatus.text = "VISION STOPPED • $lensLabel"
            binding.tvCameraVisionStatus.setTextColor(Color.parseColor("#94A3B8"))
            binding.btnStartVision.isEnabled = true
            binding.btnStopVision.isEnabled = false
        }
    }

    private fun openCameraWhenSurfaceReady() {
        if (!isVisionActive) return
        if (binding.textureCameraPreview.isAvailable) {
            openCamera()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (!isVisionActive || !PermissionHelper.hasCameraPermission(this)) return
        startCameraThread()
        val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            val desiredFacing = if (useFrontCamera) {
                CameraCharacteristics.LENS_FACING_FRONT
            } else {
                CameraCharacteristics.LENS_FACING_BACK
            }
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == desiredFacing
            } ?: manager.cameraIdList.firstOrNull() ?: return

            val chars = manager.getCameraCharacteristics(cameraId)
            sensorOrientationDeg = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            runOnUiThread {
                configurePreviewTransform(binding.textureCameraPreview.width, binding.textureCameraPreview.height)
                updateVisionStatusUi()
            }

            imageReader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener({ reader ->
                    val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                    try {
                        if (!isVisionActive || isFinishing || isDestroyed) return@setOnImageAvailableListener
                        val now = System.currentTimeMillis()
                        if (now - lastFrameSentAtMs >= 1000L) {
                            lastFrameSentAtMs = now
                            val jpeg = yuv420ToUprightJpeg(image, sensorOrientationDeg, useFrontCamera)
                            if (jpeg != null && isVisionActive) {
                                JarvisConversationService.sendCameraVisionFrame(jpeg)
                                if (!announcedCameraReady) {
                                    announcedCameraReady = true
                                    JarvisConversationService.injectSilentConversationContext(
                                        "[LIVE CAMERA VISION ACTIVE] You can now see the user, clothing, facial expressions, objects shown, and surroundings in real time! Respond naturally with warmth and playful humor whenever asked."
                                    )
                                }
                            }
                        }
                    } finally {
                        image.close()
                    }
                }, cameraHandler)
            }

            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (!isVisionActive || isFinishing || isDestroyed) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    createPreviewSession(camera)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    Log.e(TAG, "CameraDevice error=$error")
                }
            }, cameraHandler)
        } catch (e: Exception) {
            Log.e(TAG, "openCamera failed: ${e.message}", e)
            Toast.makeText(this, "Could not open camera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun createPreviewSession(camera: CameraDevice) {
        try {
            val st = binding.textureCameraPreview.surfaceTexture ?: return
            st.setDefaultBufferSize(640, 480)
            val previewSurface = Surface(st)
            val readerSurface = imageReader?.surface ?: return

            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                addTarget(readerSurface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }

            @Suppress("DEPRECATION")
            camera.createCaptureSession(
                listOf(previewSurface, readerSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (!isVisionActive || cameraDevice == null) {
                            runCatching { session.close() }
                            return
                        }
                        captureSession = session
                        runCatching {
                            session.setRepeatingRequest(builder.build(), null, cameraHandler)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        Log.w(TAG, "Camera preview config failed")
                    }
                },
                cameraHandler
            )
        } catch (e: Exception) {
            Log.e(TAG, "createPreviewSession failed: ${e.message}")
        }
    }

    private fun configurePreviewTransform(viewW: Int, viewH: Int) {
        if (viewW <= 0 || viewH <= 0) return
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, viewW.toFloat(), viewH.toFloat())
        // Camera buffer default 640x480 landscape -> rotated 90/270 in portrait => 480x640 effective aspect
        val bufferRect = RectF(0f, 0f, 480f, 640f)
        val centerX = viewRect.centerX()
        val centerY = viewRect.centerY()
        bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
        matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
        val scale = max(viewH.toFloat() / 640f, viewW.toFloat() / 480f)
        matrix.postScale(scale, scale, centerX, centerY)
        binding.textureCameraPreview.setTransform(matrix)
    }

    /**
     * Stride-safe YUV_420_888 -> NV21 conversion and upright rotation so Gemini AI receives
     * clean, non-corrupted, upright frames from any Android Camera2 device.
     */
    private fun yuv420ToUprightJpeg(
        image: Image,
        sensorDeg: Int,
        mirrorFront: Boolean
    ): ByteArray? {
        return try {
            val width = image.width
            val height = image.height
            val nv21 = yuv420ToNv21StrideSafe(image, width, height)

            val yuv = YuvImage(nv21, ImageFormat.NV21, width, height, null)
            val rawOut = ByteArrayOutputStream()
            yuv.compressToJpeg(Rect(0, 0, width, height), 72, rawOut)
            val rawBytes = rawOut.toByteArray()

            if (sensorDeg == 0 && !mirrorFront) return rawBytes

            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return rawBytes
            val m = Matrix().apply {
                postRotate(sensorDeg.toFloat())
                if (mirrorFront) {
                    postScale(-1f, 1f)
                }
            }
            val oriented = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (oriented !== bmp) bmp.recycle()

            val finalOut = ByteArrayOutputStream()
            oriented.compress(Bitmap.CompressFormat.JPEG, 72, finalOut)
            oriented.recycle()
            finalOut.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun yuv420ToNv21StrideSafe(image: Image, width: Int, height: Int): ByteArray {
        val nv21 = ByteArray(width * height * 3 / 2)
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        var outPos = 0
        for (row in 0 until height) {
            yBuf.position(row * yRowStride)
            yBuf.get(nv21, outPos, width)
            outPos += width
        }

        val chromaRowStride = vPlane.rowStride
        val chromaPixelStride = vPlane.pixelStride
        val halfH = height / 2
        val halfW = width / 2

        for (row in 0 until halfH) {
            for (col in 0 until halfW) {
                val vuOffset = row * chromaRowStride + col * chromaPixelStride
                val uOffset = row * uPlane.rowStride + col * uPlane.pixelStride
                nv21[outPos++] = vBuf.get(vuOffset)
                nv21[outPos++] = uBuf.get(uOffset)
            }
        }
        return nv21
    }

    private fun startCameraThread() {
        if (cameraThread == null) {
            cameraThread = HandlerThread("JarvisLiveCameraThread").also { it.start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }
    }

    private fun closeCameraOnly() {
        runCatching { captureSession?.stopRepeating() }
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { cameraThread?.quitSafely() }
        cameraThread = null
        cameraHandler = null
    }

    override fun onPause() {
        // Release camera hardware when leaving foreground so camera is never held secretly
        closeCameraOnly()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (isVisionActive && cameraDevice == null && PermissionHelper.hasCameraPermission(this)) {
            openCameraWhenSurfaceReady()
        }
    }

    override fun onStop() {
        closeCameraOnly()
        super.onStop()
    }

    override fun onDestroy() {
        stopVision()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LiveCameraVision"
    }
}
