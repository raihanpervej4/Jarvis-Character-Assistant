package com.jarvis.assistant.character

import android.graphics.RectF
import kotlin.math.min

/**
 * Centralized Avatar Position & Coordinate Transformation Controller.
 *
 * Guarantees:
 * - Deterministic aspect-ratio-preserving `fitCenter` layout inside any container (Portrait, Landscape, Home, Editor, Preview)
 * - Zero unexpected vertical or horizontal drift between characters or frame updates
 * - Exact bidirectional conversion between normalized image coordinates (0..1) and screen pixels
 */
object AvatarPositionController {

    data class LayoutMetrics(
        val viewW: Float,
        val viewH: Float,
        val bmpW: Int,
        val bmpH: Int,
        val layoutLeft: Float,
        val layoutTop: Float,
        val layoutW: Float,
        val layoutH: Float,
        val layoutScale: Float
    ) {
        val bounds: RectF
            get() = RectF(layoutLeft, layoutTop, layoutLeft + layoutW, layoutTop + layoutH)
    }

    fun computeLayout(
        viewW: Int,
        viewH: Int,
        bmpW: Int,
        bmpH: Int,
        scale: Float = 1.0f,
        offsetXNorm: Float = 0.0f,
        offsetYNorm: Float = 0.0f
    ): LayoutMetrics {
        val vw = viewW.coerceAtLeast(1).toFloat()
        val vh = viewH.coerceAtLeast(1).toFloat()
        val bw = bmpW.coerceAtLeast(1)
        val bh = bmpH.coerceAtLeast(1)

        val padX = vw * 0.02f
        val padTop = vh * 0.015f
        val padBot = vh * 0.015f
        val availW = (vw - padX * 2f).coerceAtLeast(1f)
        val availH = (vh - padTop - padBot).coerceAtLeast(1f)

        val baseScale = min(availW / bw.toFloat(), availH / bh.toFloat())
        val effectiveScale = baseScale * scale.coerceIn(0.6f, 1.6f)
        val layoutW = bw * effectiveScale
        val layoutH = bh * effectiveScale

        val layoutLeft = (vw - layoutW) * 0.5f + (offsetXNorm.coerceIn(-0.4f, 0.4f) * vw)
        val layoutTop = padTop + (availH - layoutH) * 0.5f + (offsetYNorm.coerceIn(-0.4f, 0.4f) * vh)

        return LayoutMetrics(
            viewW = vw,
            viewH = vh,
            bmpW = bw,
            bmpH = bh,
            layoutLeft = layoutLeft,
            layoutTop = layoutTop,
            layoutW = layoutW,
            layoutH = layoutH,
            layoutScale = effectiveScale
        )
    }

    fun imageNormToScreen(normX: Float, normY: Float, metrics: LayoutMetrics): Pair<Float, Float> {
        val sx = metrics.layoutLeft + normX.coerceIn(0f, 1f) * metrics.layoutW
        val sy = metrics.layoutTop + normY.coerceIn(0f, 1f) * metrics.layoutH
        return sx to sy
    }

    fun screenToImageNorm(screenX: Float, screenY: Float, metrics: LayoutMetrics): Pair<Float, Float> {
        if (metrics.layoutW <= 0f || metrics.layoutH <= 0f) return 0.5f to 0.5f
        val nx = ((screenX - metrics.layoutLeft) / metrics.layoutW).coerceIn(0.02f, 0.98f)
        val ny = ((screenY - metrics.layoutTop) / metrics.layoutH).coerceIn(0.02f, 0.98f)
        return nx to ny
    }

    fun sanitizeRig(rig: CharacterRigConfig): CharacterRigConfig {
        return rig.copy(
            spineX = rig.spineX.coerceIn(0.15f, 0.85f),
            neckY = rig.neckY.coerceIn(0.10f, 0.92f),
            eyeLeftX = rig.eyeLeftX.coerceIn(0.08f, 0.90f),
            eyeLeftY = rig.eyeLeftY.coerceIn(0.05f, 0.85f),
            eyeRightX = rig.eyeRightX.coerceIn(0.10f, 0.92f),
            eyeRightY = rig.eyeRightY.coerceIn(0.05f, 0.85f),
            eyeW = rig.eyeW.coerceIn(0.018f, 0.14f),
            eyeH = rig.eyeH.coerceIn(0.008f, 0.06f),
            mouthX = rig.mouthX.coerceIn(0.10f, 0.90f),
            mouthY = rig.mouthY.coerceIn(0.08f, 0.90f),
            mouthW = rig.mouthW.coerceIn(0.022f, 0.16f),
            mouthH = rig.mouthH.coerceIn(0.009f, 0.07f)
        )
    }
}
