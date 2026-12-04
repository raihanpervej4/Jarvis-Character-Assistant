package com.jarvis.assistant.ui.effects

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.RoundedCorner
import android.view.View

/**
 * Hardware-accelerated 60fps flowing RGB Screen Edge Lighting view.
 * Draws layered luminous neon RGB ribbons hugging all 4 rounded edges of the display,
 * purely decorative and completely touch/focus-transparent.
 */
class RgbEdgeGlowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    private var presetKey: String = RgbEdgePalette.PRESET_RAINBOW
    private var modeKey: String = RgbEdgePalette.MODE_ALWAYS
    private var coreThicknessDp: Float = 4.5f
    private var intensity: Float = 0.90f
    private var speedMultiplier: Float = 1.0f

    private var voiceActive: Boolean = false
    private var targetAmplitude: Float = 0f
    private var smoothAmplitude: Float = 0f
    private var smoothVisibility: Float = 1f

    private var angleDeg: Float = 0f
    private var lastFrameNs: Long = 0L
    private var running: Boolean = false

    private var colors: IntArray = RgbEdgePalette.colorsForPreset(presetKey)
    private var shader: SweepGradient? = null
    private val shaderMatrix = Matrix()

    private val rectOuterBloom = RectF()
    private val rectMidGlow = RectF()
    private val rectSoftGlow = RectF()
    private val rectCore = RectF()

    private val paintOuterBloom = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paintMidGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paintSoftGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paintCore = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var cornerRadiusPx: Float = dp(28f)

    init {
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun applyConfig(
        enabled: Boolean,
        preset: String,
        mode: String,
        thicknessDp: Float,
        glowIntensity: Float,
        speed: Float
    ) {
        presetKey = preset
        modeKey = mode
        coreThicknessDp = thicknessDp.coerceIn(2f, 12f)
        intensity = glowIntensity.coerceIn(0.25f, 1.0f)
        speedMultiplier = speed.coerceIn(0.3f, 2.5f)
        colors = RgbEdgePalette.colorsForPreset(preset)
        rebuildShader(width, height)

        visibility = if (enabled) VISIBLE else GONE
        if (enabled && isAttachedToWindow) {
            startLoop()
        } else if (!enabled) {
            stopLoop()
        }
        invalidate()
    }

    fun setVoiceState(active: Boolean, amplitude: Float) {
        voiceActive = active
        targetAmplitude = if (active) amplitude.coerceIn(0f, 1f) else 0f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        detectScreenCornerRadius()
        if (visibility == VISIBLE) {
            startLoop()
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && this.visibility == VISIBLE) {
            startLoop()
        } else {
            stopLoop()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        detectScreenCornerRadius()
        rebuildShader(w, h)
    }

    private fun detectScreenCornerRadius() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val insets = rootWindowInsets
            val rc = insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)
                ?: insets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)
            if (rc != null && rc.radius > 0) {
                cornerRadiusPx = rc.radius.toFloat()
                return
            }
        }
        cornerRadiusPx = dp(26f)
    }

    private fun rebuildShader(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        shader = SweepGradient(w / 2f, h / 2f, colors, null)
        paintOuterBloom.shader = shader
        paintMidGlow.shader = shader
        paintSoftGlow.shader = shader
        paintCore.shader = shader
    }

    private fun startLoop() {
        if (running) return
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun stopLoop() {
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running || visibility != VISIBLE) return
        val dtSec = if (lastFrameNs == 0L) 0.016f else ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = frameTimeNanos

        smoothAmplitude += (targetAmplitude - smoothAmplitude) * (dtSec * 12f).coerceIn(0f, 1f)
        val wantVisibility = when (modeKey) {
            RgbEdgePalette.MODE_VOICE_ONLY -> if (voiceActive) 1f else 0f
            RgbEdgePalette.MODE_VOICE_REACTIVE -> if (voiceActive) 1f else 0.42f
            else -> 1f
        }
        smoothVisibility += (wantVisibility - smoothVisibility) * (dtSec * 6f).coerceIn(0f, 1f)

        val angularSpeed = 95f * speedMultiplier * (if (voiceActive) 1.55f + smoothAmplitude * 0.8f else 1f)
        angleDeg = (angleDeg + angularSpeed * dtSec) % 360f

        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(canvas: Canvas) {
        val grad = shader ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (smoothVisibility <= 0.02f) return

        shaderMatrix.setRotate(angleDeg, w / 2f, h / 2f)
        grad.setLocalMatrix(shaderMatrix)

        val reactiveBoost = 1f + (smoothAmplitude * 0.55f)
        val effectiveAlpha = (intensity * smoothVisibility * (if (voiceActive) 1.0f else 0.92f)).coerceIn(0f, 1f)

        val coreWidth = dp(coreThicknessDp) * (1f + smoothAmplitude * 0.35f)
        val softWidth = coreWidth * 2.4f * reactiveBoost
        val midWidth = coreWidth * 4.6f * reactiveBoost
        val outerWidth = coreWidth * 7.8f * reactiveBoost

        // Layer 1: Wide inward neon bloom
        paintOuterBloom.strokeWidth = outerWidth
        paintOuterBloom.alpha = (46f * effectiveAlpha).toInt().coerceIn(0, 255)
        val insetOuter = outerWidth * 0.32f
        rectOuterBloom.set(insetOuter, insetOuter, w - insetOuter, h - insetOuter)
        canvas.drawRoundRect(rectOuterBloom, cornerRadiusPx, cornerRadiusPx, paintOuterBloom)

        // Layer 2: Mid vivid glow
        paintMidGlow.strokeWidth = midWidth
        paintMidGlow.alpha = (88f * effectiveAlpha).toInt().coerceIn(0, 255)
        val insetMid = midWidth * 0.36f
        rectMidGlow.set(insetMid, insetMid, w - insetMid, h - insetMid)
        canvas.drawRoundRect(rectMidGlow, cornerRadiusPx, cornerRadiusPx, paintMidGlow)

        // Layer 3: Inner neon halo
        paintSoftGlow.strokeWidth = softWidth
        paintSoftGlow.alpha = (150f * effectiveAlpha).toInt().coerceIn(0, 255)
        val insetSoft = softWidth * 0.42f
        rectSoftGlow.set(insetSoft, insetSoft, w - insetSoft, h - insetSoft)
        canvas.drawRoundRect(rectSoftGlow, cornerRadiusPx, cornerRadiusPx, paintSoftGlow)

        // Layer 4: Crisp glowing RGB perimeter core
        paintCore.strokeWidth = coreWidth
        paintCore.alpha = (238f * effectiveAlpha).toInt().coerceIn(0, 255)
        val insetCore = coreWidth * 0.5f
        rectCore.set(insetCore, insetCore, w - insetCore, h - insetCore)
        canvas.drawRoundRect(rectCore, cornerRadiusPx, cornerRadiusPx, paintCore)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
