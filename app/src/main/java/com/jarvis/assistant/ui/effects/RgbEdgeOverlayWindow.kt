package com.jarvis.assistant.ui.effects

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.util.PermissionHelper

/**
 * System-wide touch-transparent RGB Edge Glow window using SYSTEM_ALERT_WINDOW.
 * Strictly non-focusable & non-touchable so screen taps and soft keyboards pass through unimpeded.
 */
class RgbEdgeOverlayWindow(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val preferences = JarvisApp.instance.preferences
    private var edgeView: RgbEdgeGlowView? = null
    private var attached = false

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    fun sync(appInForeground: Boolean, voiceActive: Boolean, amplitude: Float) {
        val shouldShow = preferences.rgbEdgeLightEnabled &&
            preferences.rgbEdgeOverlayEnabled &&
            !appInForeground &&
            PermissionHelper.hasOverlayPermission(context)

        if (!shouldShow) {
            hide()
            return
        }

        if (!attached) {
            show()
        }
        edgeView?.apply {
            applyConfig(
                enabled = true,
                preset = preferences.rgbEdgePreset,
                mode = preferences.rgbEdgeMode,
                thicknessDp = preferences.rgbEdgeThicknessDp,
                glowIntensity = preferences.rgbEdgeIntensity,
                speed = preferences.rgbEdgeSpeed
            )
            setVoiceState(voiceActive, amplitude)
        }
    }

    fun setVoiceState(active: Boolean, amplitude: Float) {
        if (attached) {
            edgeView?.setVoiceState(active, amplitude)
        }
    }

    private fun show() {
        try {
            val view = edgeView ?: RgbEdgeGlowView(context).also { edgeView = it }
            if (!attached) {
                windowManager.addView(view, params)
                attached = true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to attach RGB edge overlay: ${e.message}")
        }
    }

    fun hide() {
        if (!attached) return
        try {
            edgeView?.let { windowManager.removeViewImmediate(it) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove RGB edge overlay: ${e.message}")
        } finally {
            attached = false
        }
    }

    companion object {
        private const val TAG = "RgbEdgeOverlayWindow"
    }
}
