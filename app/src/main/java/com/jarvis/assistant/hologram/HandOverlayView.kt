package com.jarvis.assistant.hologram

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/**
 * Transparent Tony Stark HUD overlay rendering tracked 21-landmark left/right hand skeletons,
 * circular HUD arcs, cursor target lock, and live installed hand tool indicators.
 */
class HandOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var frame: HandTrackingFrame = HandTrackingFrame(emptyList(), HandGesture.NONE)
    private var hudColor = Color.parseColor("#00E5FF")

    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AA00E5FF")
        strokeCap = Paint.Cap.ROUND
    }
    private val jointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val hudArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7738BDF8")
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0F2FE")
        isFakeBoldText = true
    }
    private val oval = RectF()

    private val handConnections = arrayOf(
        0 to 1, 1 to 2, 2 to 3, 3 to 4,
        0 to 5, 5 to 6, 6 to 7, 7 to 8,
        5 to 9, 9 to 10, 10 to 11, 11 to 12,
        9 to 13, 13 to 14, 14 to 15, 15 to 16,
        13 to 17, 0 to 17, 17 to 18, 18 to 19, 19 to 20
    )

    fun updateTracking(newFrame: HandTrackingFrame, accentHex: String = "#00E5FF") {
        frame = newFrame
        try { hudColor = Color.parseColor(accentHex) } catch (_: Exception) {}
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val tSec = SystemClock.uptimeMillis() * 0.001f

        // Subtle circular HUD corner calibration reticle
        hudArcPaint.color = Color.argb(95, Color.red(hudColor), Color.green(hudColor), Color.blue(hudColor))
        hudArcPaint.strokeWidth = 1.6f * density
        val r = minOf(w, h) * 0.34f
        oval.set(w * 0.5f - r, h * 0.5f - r, w * 0.5f + r, h * 0.5f + r)
        canvas.drawArc(oval, (tSec * 22f) % 360f, 55f, false, hudArcPaint)
        canvas.drawArc(oval, (tSec * 22f + 180f) % 360f, 55f, false, hudArcPaint)

        bonePaint.color = Color.argb(190, Color.red(hudColor), Color.green(hudColor), Color.blue(hudColor))
        bonePaint.strokeWidth = 2.2f * density
        textPaint.textSize = 11f * resources.displayMetrics.scaledDensity

        for (hand in frame.hands) {
            val pts = hand.landmarksNormalized
            if (pts.size < 21) continue
            for ((a, b) in handConnections) {
                canvas.drawLine(pts[a].first * w, pts[a].second * h, pts[b].first * w, pts[b].second * h, bonePaint)
            }
            for ((idx, pt) in pts.withIndex()) {
                val radius = if (idx == 4 || idx == 8) 5.5f * density else 3f * density
                canvas.drawCircle(pt.first * w, pt.second * h, radius, jointPaint)
            }

            // Target reticle around Index Tip (cursor)
            val ix = hand.indexTipX * w
            val iy = hand.indexTipY * h
            val ringR = if (hand.gesture == HandGesture.PINCH_GRAB) 16f * density else 22f * density
            hudArcPaint.strokeWidth = 2f * density
            hudArcPaint.color = if (hand.gesture == HandGesture.PINCH_GRAB) Color.parseColor("#FACC15") else hudColor
            canvas.drawCircle(ix, iy, ringR, hudArcPaint)
            canvas.drawText("${hand.handedness.uppercase()} • ${hand.gesture.label}", ix - 36f * density, iy - 28f * density, textPaint)
        }
    }
}
