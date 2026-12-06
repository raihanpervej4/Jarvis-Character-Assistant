package com.jarvis.assistant.ui.effects

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * Tactile 3D UI helpers: spring press-depth on touch, staggered 3D card entrance,
 * and subtle 3D levitation for hero elements.
 */
object Ui3dEffects {

    @SuppressLint("ClickableViewAccessibility")
    fun attach3dPressEffect(vararg views: View) {
        val density = views.firstOrNull()?.resources?.displayMetrics?.density ?: 3f
        for (view in views) {
            view.cameraDistance = 9000f * density
            view.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.animate()
                            .scaleX(0.92f)
                            .scaleY(0.92f)
                            .rotationX(5f)
                            .translationY(3f * density)
                            .setDuration(90L)
                            .setInterpolator(DecelerateInterpolator())
                            .start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .rotationX(0f)
                            .translationY(0f)
                            .setDuration(220L)
                            .setInterpolator(OvershootInterpolator(1.6f))
                            .start()
                    }
                }
                false
            }
        }
    }

    fun animate3dEntrance(vararg views: View, startDelayMs: Long = 120L, stepDelayMs: Long = 55L) {
        views.forEachIndexed { index, view ->
            val density = view.resources.displayMetrics.density
            view.cameraDistance = 12000f * density
            view.alpha = 0f
            view.translationY = 34f * density
            view.rotationX = 16f
            view.scaleX = 0.94f
            view.scaleY = 0.94f
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .rotationX(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(startDelayMs + index * stepDelayMs)
                .setDuration(420L)
                .setInterpolator(OvershootInterpolator(1.1f))
                .start()
        }
    }

    fun start3dFloat(view: View): ObjectAnimator {
        val density = view.resources.displayMetrics.density
        view.cameraDistance = 14000f * density
        return ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, -3f * density, 3f * density),
            PropertyValuesHolder.ofFloat(View.ROTATION_X, -1.5f, 1.5f)
        ).apply {
            duration = 2800L
            repeatMode = ObjectAnimator.REVERSE
            repeatCount = ObjectAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            start()
        }
    }
}
