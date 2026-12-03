package com.jarvis.assistant.ui.avatar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

/**
 * Compact 5-bar reactive voice waveform inside the "Hey Jarvis" glass pill orb.
 */
class AudioWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private var targetLevel = 0f
    private var smoothLevel = 0f
    private var isActive = false
    private val restRatios = floatArrayOf(0.32f, 0.56f, 0.82f, 0.56f, 0.32f)

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            smoothLevel += (targetLevel - smoothLevel) * 0.35f
            invalidate()
            if (isActive || smoothLevel > 0.02f) {
                postDelayed(this, 33L)
            }
        }
    }

    fun setState(active: Boolean, level: Float) {
        targetLevel = if (active) level.coerceIn(0.12f, 1f) else 0f
        if (active != isActive) {
            isActive = active
            removeCallbacks(tickRunnable)
            if (active || smoothLevel > 0.02f) {
                post(tickRunnable)
            } else {
                invalidate()
            }
        }
    }

    fun setLevel(level: Float) {
        targetLevel = level.coerceIn(0f, 1f)
        if (!isActive && targetLevel > 0.03f) {
            isActive = true
            removeCallbacks(tickRunnable)
            post(tickRunnable)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            barPaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(Color.parseColor("#5478F8"), Color.parseColor("#6D48F7")),
                null,
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val barCount = 5
        val barW = w * 0.105f
        val gap = (w - barCount * barW) / (barCount + 1)
        val t = SystemClock.uptimeMillis() / 1000f
        val maxH = h * 0.72f
        val minH = h * 0.22f

        for (i in 0 until barCount) {
            val wave = if (isActive || smoothLevel > 0.02f) {
                val mod = 0.5f + 0.5f * sin(t * 9.5f + i * 1.25f)
                (restRatios[i] * 0.45f + smoothLevel * (0.45f + 0.55f * mod)).coerceIn(0.22f, 1f)
            } else {
                restRatios[i]
            }
            val barH = minH + (maxH - minH) * wave
            val left = gap + i * (barW + gap)
            val top = (h - barH) * 0.5f
            rect.set(left, top, left + barW, top + barH)
            canvas.drawRoundRect(rect, barW * 0.5f, barW * 0.5f, barPaint)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        super.onDetachedFromWindow()
    }
}
