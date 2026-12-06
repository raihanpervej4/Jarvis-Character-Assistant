package com.jarvis.assistant.ui.design

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import com.jarvis.assistant.ui.avatar.AvatarCharacterView.AvatarState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Hardware-accelerated animated renderer for custom CHARACTER UI selections.
 * Provides layered idle, breathing, floating, listening, thinking, speaking,
 * and special-ability aura animations without modifying the underlying image.
 */
class CharacterUiStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    private var currentItem: CharacterUiItem? = null
    private var animProfile = CharacterAnimProfile()
    private var bitmap: Bitmap? = null
    private var state: AvatarState = AvatarState.IDLE

    private var accentColor = Color.parseColor("#38BDF8")
    private var secondaryColor = Color.parseColor("#818CF8")

    private var smoothAmp = 0f
    private var targetAmp = 0f
    private var targetBass = 0f
    private var specialBurstStartMs = 0L

    private var isAttached = false
    private var choreographerPosted = false
    private var idleSkipToggle = false

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dstRect = RectF()
    private val ovalRect = RectF()

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun loadCharacter(item: CharacterUiItem) {
        if (currentItem?.id == item.id && bitmap != null) return
        currentItem = item
        animProfile = UiDesignRegistry.getAnimationProfile(context, item.animationProfile)
        accentColor = parseColorSafe(item.accentColor, Color.parseColor("#38BDF8"))
        secondaryColor = parseColorSafe(item.secondaryColor, Color.parseColor("#818CF8"))

        val appCtx = context.applicationContext
        val expectedId = item.id
        Thread {
            val bmp = UiDesignRegistry.loadCharacterBitmap(
                context = appCtx,
                assetPath = item.imageAsset,
                stripWhiteBackground = item.stripWhiteBackground,
                maxDimension = 1024
            )
            post {
                if (currentItem?.id == expectedId) {
                    bitmap = bmp
                    invalidate()
                }
            }
        }.apply {
            name = "CharacterUiLoader"
            isDaemon = true
            start()
        }
    }

    fun setState(newState: AvatarState) {
        if (state != newState) {
            state = newState
            if (newState == AvatarState.SPEAKING) {
                triggerSpecialAbility()
            }
            if (isAttached && visibility == VISIBLE) startLoop()
        }
    }

    fun setAudioData(amp: Float, bass: Float = amp) {
        targetAmp = amp.coerceIn(0f, 1f)
        targetBass = bass.coerceIn(0f, 1f)
    }

    fun triggerSpecialAbility() {
        specialBurstStartMs = SystemClock.uptimeMillis()
        if (isAttached && visibility == VISIBLE) startLoop()
    }

    fun pauseAnimation() = stopLoop()

    fun resumeAnimation() {
        if (isAttached && visibility == VISIBLE) startLoop()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isAttached = true
        if (visibility == VISIBLE) startLoop()
    }

    override fun onDetachedFromWindow() {
        isAttached = false
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttached) startLoop() else stopLoop()
    }

    private fun startLoop() {
        if (!choreographerPosted) {
            choreographerPosted = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun stopLoop() {
        if (choreographerPosted) {
            choreographerPosted = false
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!choreographerPosted || !isAttached || visibility != VISIBLE) {
            choreographerPosted = false
            return
        }
        val active = state != AvatarState.IDLE || specialBurstStartMs > 0L || smoothAmp > 0.02f
        if (!active) {
            idleSkipToggle = !idleSkipToggle
            if (idleSkipToggle) {
                Choreographer.getInstance().postFrameCallback(this)
                return
            }
        }
        smoothAmp += (targetAmp - smoothAmp) * 0.25f
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        val tSec = now * 0.001f
        val density = resources.displayMetrics.density

        val breathe = sin(tSec * 2.1f) * animProfile.breatheScale
        val floatY = sin(tSec * 1.45f) * animProfile.floatDp * density
        val speakBounce = if (state == AvatarState.SPEAKING) {
            sin(tSec * 13f) * animProfile.speakBounceDp * (0.35f + smoothAmp * 0.9f) * density
        } else 0f

        val cx = w * 0.5f
        val cy = h * 0.52f + floatY + speakBounce
        val auraRadius = min(w, h) * (0.44f + smoothAmp * 0.10f + sin(tSec * 2.4f) * 0.02f)

        val primaryAlpha = when (state) {
            AvatarState.SPEAKING -> 115
            AvatarState.LISTENING -> 95
            AvatarState.THINKING -> 85
            AvatarState.IDLE -> 55
        }
        auraPaint.shader = RadialGradient(
            cx,
            cy,
            auraRadius.coerceAtLeast(1f),
            intArrayOf(
                withAlpha(accentColor, primaryAlpha),
                withAlpha(secondaryColor, primaryAlpha / 2),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, auraRadius, auraPaint)

        // State-specific HUD / Anime aura rings behind character
        if (state == AvatarState.LISTENING || state == AvatarState.THINKING || state == AvatarState.SPEAKING) {
            val ringR = min(w, h) * 0.36f
            ovalRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
            ringPaint.strokeWidth = 2.6f * density
            ringPaint.color = withAlpha(if (state == AvatarState.THINKING) secondaryColor else accentColor, 175)
            val startDeg = (tSec * if (state == AvatarState.THINKING) 160f else 65f) % 360f
            val sweepDeg = if (state == AvatarState.SPEAKING) 140f + smoothAmp * 110f else 115f
            canvas.drawArc(ovalRect, startDeg, sweepDeg, false, ringPaint)
            canvas.drawArc(ovalRect, startDeg + 180f, sweepDeg * 0.7f, false, ringPaint)
        }

        // Character-specific floating aura particles
        if (animProfile.particles) {
            val count = if (state == AvatarState.SPEAKING) 10 else 6
            for (i in 0 until count) {
                val phase = tSec * (0.85f + (i % 3) * 0.25f) + i * (2f * PI.toFloat() / count)
                val px = cx + cos(phase * 1.15f) * (w * 0.30f)
                val py = cy + sin(phase * 0.85f) * (h * 0.30f)
                val pColor = if (i % 2 == 0) accentColor else secondaryColor
                particlePaint.color = withAlpha(pColor, if (state == AvatarState.SPEAKING) 200 else 115)
                canvas.drawCircle(px, py, (2.4f + (i % 2) * 1.3f) * density, particlePaint)
            }
        }

        // Special Ability Burst Ring
        if (specialBurstStartMs > 0L) {
            val elapsed = (now - specialBurstStartMs) / 950f
            if (elapsed >= 1f) {
                specialBurstStartMs = 0L
            } else {
                val burstR = min(w, h) * (0.18f + elapsed * 0.45f)
                ringPaint.strokeWidth = (4.5f * (1f - elapsed)) * density
                ringPaint.color = withAlpha(accentColor, ((1f - elapsed) * 230).toInt())
                canvas.drawCircle(cx, cy, burstR, ringPaint)
            }
        }

        val bmp = bitmap ?: return
        val availW = w * 0.90f
        val availH = h * 0.92f
        val fitScale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
        val stateZoom = when (state) {
            AvatarState.LISTENING -> 1.035f
            AvatarState.SPEAKING -> 1.02f + smoothAmp * 0.03f
            AvatarState.THINKING -> 0.99f
            AvatarState.IDLE -> 1f
        }
        val drawW = bmp.width * fitScale * (1f + breathe * 0.55f) * stateZoom
        val drawH = bmp.height * fitScale * (1f + breathe) * stateZoom
        val left = (w - drawW) * 0.5f
        val top = (h - drawH) * 0.5f + floatY + speakBounce

        canvas.save()
        val tilt = when (state) {
            AvatarState.LISTENING -> animProfile.listenTiltDeg * sin(tSec * 2.2f)
            AvatarState.SPEAKING -> 1.4f * sin(tSec * 6.5f) * (0.3f + smoothAmp)
            else -> 0.6f * sin(tSec * 0.9f)
        }
        canvas.rotate(tilt, cx, cy)
        dstRect.set(left, top, left + drawW, top + drawH)
        canvas.drawBitmap(bmp, null, dstRect, bitmapPaint)
        canvas.restore()
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int {
        return try { Color.parseColor(hex) } catch (_: Exception) { fallback }
    }
}
