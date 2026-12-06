package com.jarvis.assistant.ui.effects

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Fullscreen 3D holographic startup intro overlay that plays briefly when the app opens.
 */
class IntroSplash3dView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var dismissed = false

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B8D4FF")
        textAlign = Paint.Align.CENTER
    }
    private val ringMatrix = Matrix()

    init {
        setBackgroundColor(Color.parseColor("#EE090D1A"))
        isClickable = true
        setOnClickListener { dismissNow() }
    }

    fun playIntro() {
        if (dismissed) return
        visibility = VISIBLE
        alpha = 1f
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1450L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                if (progress > 0.78f) {
                    alpha = ((1f - progress) / 0.22f).coerceIn(0f, 1f)
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    dismissed = true
                    visibility = GONE
                }
            })
            start()
        }
    }

    fun dismissNow() {
        if (dismissed) return
        dismissed = true
        animator?.cancel()
        animate().alpha(0f).setDuration(180L).withEndAction {
            visibility = GONE
        }.start()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.46f
        val baseR = min(width, height) * 0.19f
        if (baseR <= 0f) return

        val scale = 0.55f + 0.55f * sin(min(progress * 1.4f, 1f) * Math.PI * 0.5).toFloat()
        val orbR = baseR * 0.56f * scale

        corePaint.shader = RadialGradient(
            cx - orbR * 0.22f,
            cy - orbR * 0.22f,
            orbR.coerceAtLeast(1f),
            intArrayOf(
                Color.parseColor("#FFFFFFFF"),
                Color.parseColor("#FF60A5FA"),
                Color.parseColor("#FF2563EB"),
                Color.parseColor("#001E3A8A")
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, orbR, corePaint)

        // Three 3D tilted holographic orbital rings
        val ringColors = intArrayOf(
            Color.parseColor("#CC38BDF8"),
            Color.parseColor("#AA818CF8"),
            Color.parseColor("#99F472B6")
        )
        for (i in 0 until 3) {
            val radius = baseR * (0.85f + i * 0.24f) * scale
            val spin = progress * (320f + i * 110f) * if (i % 2 == 0) 1f else -1f
            val tiltY = 0.38f + 0.14f * cos((progress * 6.28f + i).toDouble()).toFloat()

            canvas.save()
            ringMatrix.reset()
            ringMatrix.postScale(1f, tiltY, cx, cy)
            ringMatrix.postRotate(spin * 0.28f + i * 52f, cx, cy)
            canvas.concat(ringMatrix)

            ringPaint.color = ringColors[i]
            ringPaint.strokeWidth = (3.5f - i * 0.6f) * resources.displayMetrics.density
            canvas.drawCircle(cx, cy, radius, ringPaint)
            canvas.restore()
        }

        val textAlpha = ((progress - 0.15f) / 0.35f).coerceIn(0f, 1f)
        titlePaint.alpha = (textAlpha * 255).toInt()
        titlePaint.textSize = 26f * resources.displayMetrics.scaledDensity
        subtitlePaint.alpha = (textAlpha * 230).toInt()
        subtitlePaint.textSize = 13f * resources.displayMetrics.scaledDensity

        val textY = cy + baseR * 1.48f
        canvas.drawText("MASTER AI", cx, textY, titlePaint)
        canvas.drawText("3D NEURAL INTERFACE READY", cx, textY + 24f * resources.displayMetrics.density, subtitlePaint)
    }
}
