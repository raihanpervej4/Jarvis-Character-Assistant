package com.jarvis.assistant.ui.avatar

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import com.jarvis.assistant.audio.AudioFrequencyData
import com.jarvis.assistant.character.AvatarPositionController
import com.jarvis.assistant.character.CharacterCustomization
import com.jarvis.assistant.character.CharacterEngineState
import com.jarvis.assistant.character.CharacterExpression
import com.jarvis.assistant.character.CharacterRenderFormat
import com.jarvis.assistant.character.CharacterRigConfig
import com.jarvis.assistant.character.CharacterSourceType
import com.jarvis.assistant.character.CharacterTemplate
import com.jarvis.assistant.character.VideoCharacterMattingEngine
import com.jarvis.assistant.character.VisemeFrame
import java.io.File

/**
 * Unified Multi-Format Live Character Stage hosting BOTH:
 * - Rigged 2D Sprite Mesh Characters (`AvatarCharacterView`)
 * - Animated Motion-Loop Video Characters (`TextureView` + `MediaPlayer` muted cleanly)
 * layered seamlessly inside the glowing aura & sparkle canvas!
 */
class LiveCharacterStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr), TextureView.SurfaceTextureListener {

    val avatarView: AvatarCharacterView = AvatarCharacterView(context).apply {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }

    private val videoView: TextureView = TextureView(context).apply {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER)
        isOpaque = false
        visibility = View.GONE
    }

    private var mediaPlayer: MediaPlayer? = null
    private var videoSurface: Surface? = null
    private var videoWidth = 0
    private var videoHeight = 0
    private var currentTemplate: CharacterTemplate? = null
    private var currentCustom: CharacterCustomization = CharacterCustomization()
    private var isPaused = false
    private var stageSongVideoResId: Int? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var mattingGeneration = 0L
    private var currentCutoutKey: String = ""
    private var activeCutoutClip: VideoCharacterMattingEngine.MattedClip? = null
    private var cutoutFrameIndex = 0

    private val cutoutTickRunnable = object : Runnable {
        override fun run() {
            val clip = activeCutoutClip ?: return
            if (isPaused || !isAttachedToWindow || stageSongVideoResId != null) return
            if (currentTemplate?.renderFormat != CharacterRenderFormat.ANIMATED_VIDEO) return
            if (clip.frames.isNotEmpty()) {
                val frame = clip.frames[cutoutFrameIndex % clip.frames.size]
                avatarView.setVideoCutoutFrame(frame.bitmap, frame.rigOffsetX, frame.rigOffsetY)
                cutoutFrameIndex = (cutoutFrameIndex + 1) % clip.frames.size
            }
            val speed = currentCustom.animSpeed.coerceIn(0.4f, 2.0f)
            val delayMs = (clip.frameIntervalMs / speed).toLong().coerceIn(32L, 220L)
            mainHandler.postDelayed(this, delayMs)
        }
    }

    init {
        clipChildren = false
        clipToPadding = false
        addView(videoView)
        addView(avatarView)
        videoView.surfaceTextureListener = this
    }

    fun setMaxDecodeDimension(maxPx: Int) {
        avatarView.setMaxDecodeDimension(maxPx)
    }

    fun setTemplate(template: CharacterTemplate, forceReload: Boolean = false) {
        val prevId = currentTemplate?.id
        currentTemplate = template
        currentCustom = template.customization

        val isRawOverlay = stageSongVideoResId != null
        val isAnimatedVideoTpl = template.renderFormat == CharacterRenderFormat.ANIMATED_VIDEO

        if (isRawOverlay) {
            stopCutoutPlayback()
            avatarView.setSpriteDrawingEnabled(false)
            avatarView.setTemplate(template, forceReloadBitmap = forceReload)
            videoView.visibility = View.VISIBLE
            if (videoView.isAvailable && videoSurface != null) {
                startRawVideoPlayback(stageSongVideoResId!!)
            } else {
                applyVideoTransform()
            }
            return
        }

        // Never display raw TextureView video background (removes room walls & detached side figures cleanly)
        releaseMediaPlayer()
        videoView.visibility = View.GONE
        avatarView.setSpriteDrawingEnabled(true)

        if (isAnimatedVideoTpl) {
            val cutoutKey = "${template.id}|${template.files.idleFile}|${template.files.previewFile}"
            val alreadyLoaded = prevId == template.id && currentCutoutKey == cutoutKey && activeCutoutClip != null && !forceReload
            avatarView.setTemplate(template, forceReloadBitmap = forceReload)
            if (!alreadyLoaded) {
                startCutoutVideoPlayback(template, cutoutKey)
            } else {
                scheduleCutoutLoop()
            }
        } else {
            stopCutoutPlayback()
            avatarView.setTemplate(template, forceReloadBitmap = forceReload)
        }
    }

    fun setStageVideoOverlay(rawResId: Int?, startPositionMs: Int = 0) {
        if (stageSongVideoResId == rawResId) return
        stageSongVideoResId = rawResId
        if (rawResId != null) {
            stopCutoutPlayback()
            avatarView.setSpriteDrawingEnabled(false)
            videoView.visibility = View.VISIBLE
            if (videoView.isAvailable && videoSurface != null) {
                startRawVideoPlayback(rawResId, startPositionMs)
            }
        } else {
            val tpl = currentTemplate
            if (tpl != null) {
                setTemplate(tpl, forceReload = true)
            } else {
                releaseMediaPlayer()
                videoView.visibility = View.GONE
                avatarView.setSpriteDrawingEnabled(true)
            }
        }
    }

    fun applyCustomizationPreview(custom: CharacterCustomization) {
        currentCustom = custom
        avatarView.applyCustomizationPreview(custom)
        if (currentTemplate?.renderFormat == CharacterRenderFormat.ANIMATED_VIDEO) {
            applyVideoTransform()
            runCatching {
                mediaPlayer?.let { mp ->
                    if (mp.isPlaying) {
                        mp.playbackParams = PlaybackParams().setSpeed(custom.animSpeed.coerceIn(0.4f, 2.0f))
                    }
                }
            }
        }
    }

    fun setEngineState(engineState: CharacterEngineState) {
        val mapped = when (engineState) {
            CharacterEngineState.SPEAKING -> AvatarCharacterView.AvatarState.SPEAKING
            CharacterEngineState.LISTENING -> AvatarCharacterView.AvatarState.LISTENING
            CharacterEngineState.THINKING, CharacterEngineState.PROCESSING -> AvatarCharacterView.AvatarState.THINKING
            else -> AvatarCharacterView.AvatarState.IDLE
        }
        avatarView.setAvatarState(mapped)
    }

    fun setAvatarState(state: AvatarCharacterView.AvatarState) {
        avatarView.setAvatarState(state)
    }

    fun setExpression(exp: CharacterExpression) {
        avatarView.setExpression(exp)
    }

    fun setVisemeFrame(frame: VisemeFrame) {
        avatarView.setVisemeFrame(frame)
    }

    fun setAudioData(freq: AudioFrequencyData) {
        avatarView.setAudioData(freq.amplitude, freq.pitchHz, freq.bass, freq.mid, freq.high)
    }

    fun setPaused(paused: Boolean) {
        isPaused = paused
        avatarView.setPaused(paused)
        if (paused) {
            mainHandler.removeCallbacks(cutoutTickRunnable)
        } else if (activeCutoutClip != null && stageSongVideoResId == null) {
            scheduleCutoutLoop()
        }
        runCatching {
            val mp = mediaPlayer ?: return
            if (paused && mp.isPlaying) mp.pause()
            else if (!paused && !mp.isPlaying && stageSongVideoResId != null) {
                mp.start()
            }
        }
    }

    private fun startCutoutVideoPlayback(template: CharacterTemplate, cutoutKey: String) {
        stopCutoutPlayback()
        currentCutoutKey = cutoutKey
        val gen = ++mattingGeneration
        val appCtx = context.applicationContext
        Thread {
            val clip = VideoCharacterMattingEngine.loadOrExtractMattedFrames(
                context = appCtx,
                template = template,
                isCancelled = { mattingGeneration != gen },
                onPreviewFrameReady = { firstFrame ->
                    mainHandler.post {
                        if (mattingGeneration != gen || stageSongVideoResId != null) return@post
                        avatarView.setVideoCutoutFrame(firstFrame.bitmap, firstFrame.rigOffsetX, firstFrame.rigOffsetY)
                    }
                }
            )
            mainHandler.post {
                if (mattingGeneration != gen || stageSongVideoResId != null) return@post
                if (clip != null && clip.frames.isNotEmpty()) {
                    activeCutoutClip = clip
                    cutoutFrameIndex = 0
                    scheduleCutoutLoop()
                }
            }
        }.apply {
            name = "VideoMattingStage"
            isDaemon = true
            start()
        }
    }

    private fun scheduleCutoutLoop() {
        mainHandler.removeCallbacks(cutoutTickRunnable)
        if (!isPaused && isAttachedToWindow && activeCutoutClip != null && stageSongVideoResId == null) {
            mainHandler.post(cutoutTickRunnable)
        }
    }

    private fun stopCutoutPlayback() {
        mattingGeneration++
        currentCutoutKey = ""
        activeCutoutClip = null
        cutoutFrameIndex = 0
        mainHandler.removeCallbacks(cutoutTickRunnable)
        avatarView.setVideoCutoutFrame(null)
    }

    fun setManualCalibrationOverlay(enabled: Boolean) {
        avatarView.setManualCalibrationOverlay(enabled)
    }

    fun previewCalibratedRig(rig: CharacterRigConfig) {
        avatarView.previewCalibratedRig(rig)
    }

    fun getLayoutMetrics(): AvatarPositionController.LayoutMetrics? = avatarView.getCurrentLayoutMetrics()

    fun getCurrentTemplate(): CharacterTemplate? = currentTemplate

    private fun startRawVideoPlayback(rawResId: Int, seekMs: Int = 0) {
        releaseMediaPlayer()
        val surface = videoSurface ?: return
        try {
            val mp = MediaPlayer()
            context.resources.openRawResourceFd(rawResId).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setSurface(surface)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, vw, vh ->
                videoWidth = vw
                videoHeight = vh
                applyVideoTransform()
            }
            mp.setOnPreparedListener { player ->
                if (seekMs > 0) runCatching { player.seekTo(seekMs) }
                if (!isPaused) player.start()
            }
            mp.prepareAsync()
            mediaPlayer = mp
        } catch (_: Throwable) {
            stageSongVideoResId = null
            videoView.visibility = View.GONE
            avatarView.setSpriteDrawingEnabled(true)
        }
    }

    private fun startVideoPlayback(template: CharacterTemplate) {
        releaseMediaPlayer()
        val surface = videoSurface ?: return
        val fileName = template.files.idleFile.ifBlank { template.files.previewFile }
        if (fileName.isBlank()) return

        try {
            val mp = MediaPlayer()
            if (template.sourceType == CharacterSourceType.ASSET) {
                val assetPath = "${template.files.baseDirOrAssetFolder}/$fileName"
                context.assets.openFd(assetPath).use { afd ->
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            } else {
                val file = File(template.files.baseDirOrAssetFolder, fileName)
                mp.setDataSource(file.absolutePath)
            }
            mp.setSurface(surface)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, vw, vh ->
                videoWidth = vw
                videoHeight = vh
                applyVideoTransform()
            }
            mp.setOnPreparedListener { player ->
                runCatching {
                    player.playbackParams = PlaybackParams().setSpeed(currentCustom.animSpeed.coerceIn(0.4f, 2.0f))
                }
                if (!isPaused) player.start()
            }
            mp.prepareAsync()
            mediaPlayer = mp
        } catch (_: Throwable) {
            // Fall back cleanly to static frame sprite if codec unavailable
            videoView.visibility = View.GONE
            avatarView.setSpriteDrawingEnabled(true)
        }
    }

    private fun applyVideoTransform() {
        val viewW = videoView.width.toFloat()
        val viewH = videoView.height.toFloat()
        if (viewW <= 0f || viewH <= 0f || videoWidth <= 0 || videoHeight <= 0) return

        val fitScale = minOf(viewW / videoWidth, viewH / videoHeight) * currentCustom.scale.coerceIn(0.6f, 1.6f)
        val scaledW = videoWidth * fitScale
        val scaledH = videoHeight * fitScale

        val sx = scaledW / viewW
        val sy = scaledH / viewH
        val matrix = Matrix()
        matrix.setScale(sx, sy, viewW * 0.5f, viewH * 0.5f)
        matrix.postTranslate(currentCustom.offsetXNorm * viewW, currentCustom.offsetYNorm * viewH)
        videoView.setTransform(matrix)
    }

    private fun releaseMediaPlayer() {
        runCatching {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        }
        mediaPlayer = null
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        videoSurface = Surface(st)
        val rawRes = stageSongVideoResId
        if (rawRes != null) {
            startRawVideoPlayback(rawRes)
        }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        applyVideoTransform()
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        releaseMediaPlayer()
        videoSurface?.release()
        videoSurface = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isPaused && activeCutoutClip != null && stageSongVideoResId == null) {
            scheduleCutoutLoop()
        }
    }

    override fun onDetachedFromWindow() {
        stopCutoutPlayback()
        releaseMediaPlayer()
        super.onDetachedFromWindow()
    }
}
