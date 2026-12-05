package com.jarvis.assistant.ui.vision

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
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
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * Streams live Front or Rear camera frames at ~1 FPS directly into the active Gemini Live
 * voice session so JARVIS can see the user, objects, or surroundings and talk about them.
 */
class LiveCameraVisionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLiveCameraVisionBinding
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    private var useFrontCamera: Boolean = true
    private var lastFrameSentAtMs: Long = 0L
    private var announcedCameraReady: Boolean = false

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCameraWhenReady()
        } else {
            Toast.makeText(this, "Camera permission is required for Live Vision.", Toast.LENGTH_LONG).show()
            finish()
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

        ensureLiveVoiceSessionRunning()

        binding.btnCloseCameraVision.setOnClickListener { finish() }
        binding.btnCameraStop.setOnClickListener { finish() }

        binding.btnFlipCamera.setOnClickListener {
            useFrontCamera = !useFrontCamera
            closeCamera()
            startCameraWhenReady()
        }

        binding.btnAskWhatYouSee.setOnClickListener {
            JarvisConversationService.sendTextMessage(
                "Look at the live camera feed right now and tell me naturally what you see!"
            )
        }

        lifecycleScope.launch {
            JarvisConversationService.liveAssistantResponse.collect { text ->
                if (text.isNotBlank()) {
                    binding.tvCameraAssistantReply.text = text
                }
            }
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCameraWhenReady()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun ensureLiveVoiceSessionRunning() {
        if (!JarvisConversationService.isSessionOn.value) {
            val intent = Intent(this, JarvisConversationService::class.java).apply {
                action = JarvisConversationService.ACTION_START_CONVERSATION
            }
            ContextCompat.startForegroundService(this, intent)
        }
    }

    private fun startCameraWhenReady() {
        if (binding.textureCameraPreview.isAvailable) {
            openCamera()
        } else {
            binding.textureCameraPreview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    openCamera()
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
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

            binding.tvCameraVisionStatus.text = if (useFrontCamera) {
                "LIVE FRONT CAMERA • JARVIS SEES YOU"
            } else {
                "LIVE BACK CAMERA • JARVIS SEES EVERYTHING"
            }

            imageReader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener({ reader ->
                    val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                    try {
                        val now = System.currentTimeMillis()
                        if (now - lastFrameSentAtMs >= 1000L) {
                            lastFrameSentAtMs = now
                            val jpeg = yuv420ToJpeg(image)
                            if (jpeg != null) {
                                JarvisConversationService.sendCameraVisionFrame(jpeg)
                                if (!announcedCameraReady) {
                                    announcedCameraReady = true
                                    JarvisConversationService.injectSilentConversationContext(
                                        "[LIVE CAMERA ACTIVE] You can now see the user and objects in real time via their phone camera! React naturally in character whenever they show you something or ask what you see."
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

    private fun yuv420ToJpeg(image: android.media.Image): ByteArray? {
        return try {
            val w = image.width
            val h = image.height
            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]

            val ySize = yPlane.buffer.remaining()
            val uSize = uPlane.buffer.remaining()
            val vSize = vPlane.buffer.remaining()

            val nv21 = ByteArray(ySize + uSize + vSize)
            yPlane.buffer.get(nv21, 0, ySize)
            vPlane.buffer.get(nv21, ySize, vSize)
            uPlane.buffer.get(nv21, ySize + vSize, uSize)

            val yuv = YuvImage(nv21, ImageFormat.NV21, w, h, null)
            val out = ByteArrayOutputStream()
            yuv.compressToJpeg(Rect(0, 0, w, h), 65, out)
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun startCameraThread() {
        if (cameraThread == null) {
            cameraThread = HandlerThread("JarvisLiveCameraThread").also { it.start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }
    }

    private fun closeCamera() {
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

    override fun onDestroy() {
        closeCamera()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LiveCameraVision"
    }
}
