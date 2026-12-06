package com.jarvis.assistant.ui.design

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.AttributeSet
import android.util.Log
import android.view.Surface
import android.view.TextureView

/**
 * Lifecycle-aware, aspect-preserving looping MP4 background player for UI Design Studio
 * and the Assistant Home Screen (`VIDEO UI`).
 */
class VideoUiBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : TextureView(context, attrs, defStyleAttr), TextureView.SurfaceTextureListener {

    companion object {
        private const val TAG = "VideoUiBackgroundView"
    }

    private var mediaPlayer: MediaPlayer? = null
    private var activeSurface: Surface? = null
    private var currentAssetPath: String = ""
    private var muted: Boolean = true
    private var stayPausedStillPose: Boolean = false
    private var isPrepared: Boolean = false
    private var videoW: Int = 0
    private var videoH: Int = 0

    init {
        surfaceTextureListener = this
    }

    fun playVideoAsset(assetPath: String, isMuted: Boolean, pausedStillPose: Boolean = false) {
        muted = isMuted
        stayPausedStillPose = pausedStillPose
        if (currentAssetPath == assetPath && mediaPlayer != null) {
            applyMute()
            if (isPrepared) {
                try {
                    if (stayPausedStillPose) {
                        if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
                        mediaPlayer?.seekTo(0)
                    } else if (mediaPlayer?.isPlaying == false && isAvailable) {
                        mediaPlayer?.start()
                    }
                } catch (_: Exception) {}
            }
            return
        }
        currentAssetPath = assetPath
        if (isAvailable && surfaceTexture != null) {
            preparePlayer(surfaceTexture!!)
        }
    }

    fun setStillPose(pausedStill: Boolean, isMuted: Boolean) {
        stayPausedStillPose = pausedStill
        muted = isMuted
        applyMute()
        if (!isPrepared) return
        try {
            if (pausedStill) {
                if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
                mediaPlayer?.seekTo(0)
            } else if (mediaPlayer?.isPlaying == false && isAvailable) {
                mediaPlayer?.start()
            }
        } catch (_: Exception) {}
    }

    fun setMuted(isMuted: Boolean) {
        muted = isMuted
        applyMute()
    }

    fun pausePlayback() {
        try {
            if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
        } catch (_: Exception) {}
    }

    fun resumePlayback() {
        try {
            if (stayPausedStillPose) {
                if (isPrepared) {
                    mediaPlayer?.seekTo(0)
                    if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
                }
                return
            }
            if (mediaPlayer != null && mediaPlayer?.isPlaying == false && isAvailable && isPrepared) {
                mediaPlayer?.start()
            } else if (mediaPlayer == null && currentAssetPath.isNotBlank() && isAvailable && surfaceTexture != null) {
                preparePlayer(surfaceTexture!!)
            }
        } catch (_: Exception) {}
    }

    fun releasePlayer() {
        isPrepared = false
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        try {
            activeSurface?.release()
        } catch (_: Exception) {}
        activeSurface = null
    }

    private fun applyMute() {
        val vol = if (muted) 0f else 1f
        try {
            mediaPlayer?.setVolume(vol, vol)
        } catch (_: Exception) {}
    }

    private fun preparePlayer(surfaceTexture: SurfaceTexture) {
        if (currentAssetPath.isBlank()) return
        releasePlayer()
        val surface = Surface(surfaceTexture)
        activeSurface = surface

        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            var dataSourceReady = false
            try {
                context.assets.openFd(currentAssetPath).use { afd ->
                    player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    dataSourceReady = true
                }
            } catch (_: Exception) {
                val cached = UiDesignRegistry.ensureCachedVideoFile(context, currentAssetPath)
                if (cached != null && cached.exists()) {
                    player.setDataSource(cached.absolutePath)
                    dataSourceReady = true
                }
            }
            if (!dataSourceReady) {
                releasePlayer()
                return
            }

            player.setSurface(surface)
            player.isLooping = true
            player.setOnVideoSizeChangedListener { _, vw, vh ->
                videoW = vw
                videoH = vh
                updateCenterCropTransform()
            }
            player.setOnPreparedListener { mp ->
                if (mp === mediaPlayer) {
                    isPrepared = true
                    applyMute()
                    updateCenterCropTransform()
                    mp.seekTo(0)
                    if (!stayPausedStillPose) {
                        mp.start()
                    }
                }
            }
            player.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "MediaPlayer error what=$what extra=$extra")
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to prepare VideoUi asset '$currentAssetPath': ${e.message}")
            releasePlayer()
        }
    }

    private fun updateCenterCropTransform() {
        val viewW = width.toFloat()
        val viewH = height.toFloat()
        if (viewW <= 0f || viewH <= 0f || videoW <= 0 || videoH <= 0) return

        val viewRatio = viewW / viewH
        val videoRatio = videoW.toFloat() / videoH.toFloat()
        val scaleX: Float
        val scaleY: Float
        if (videoRatio > viewRatio) {
            scaleX = videoRatio / viewRatio
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewRatio / videoRatio
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewW * 0.5f, viewH * 0.5f)
        setTransform(matrix)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (currentAssetPath.isNotBlank()) {
            preparePlayer(surface)
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        updateCenterCropTransform()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        releasePlayer()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
}
