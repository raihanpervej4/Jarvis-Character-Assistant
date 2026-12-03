package com.jarvis.assistant.ui.avatar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hardware-accelerated talking AI character renderer using a single drawBitmapMesh pass
 * combined with synchronized head-bone facial animation (lip-sync, blinking, micro-gaze,
 * eyebrow expressions, breathing, hair breeze, and coat/clothing movement).
 */
class AvatarCharacterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    enum class AvatarState { IDLE, LISTENING, THINKING, SPEAKING }

    companion object {
        private const val ASSET_PATH = "hud/character.png"

        // Mesh subdivisions (24x36 = 925 vertices; 1 single GPU draw call)
        private const val MESH_COLS = 24
        private const val MESH_ROWS = 36

        // Exact normalized coordinates verified visually on character.png (592x1024)
        private const val SPINE_X = 0.623f
        private const val NECK_Y = 0.165f
        private const val EYE_L_X = 0.588f
        private const val EYE_L_Y = 0.0933f
        private const val EYE_R_X = 0.660f
        private const val EYE_R_Y = 0.0933f
        private const val EYE_W = 0.034f
        private const val EYE_H = 0.0095f
        private const val MOUTH_X = 0.626f
        private const val MOUTH_Y = 0.1274f
        private const val MOUTH_W = 0.042f
        private const val MOUTH_H = 0.0138f
    }

    private var bitmap: Bitmap? = null
    private var bmpW = 0
    private var bmpH = 0
    private var skinColor = Color.rgb(245, 212, 188)
    private var skinShadowColor = Color.rgb(228, 188, 160)
    private var isLoadingBitmap = false

    private var state: AvatarState = AvatarState.IDLE
    private var isAnimPaused = false
    private var isAttached = false
    private var choreographerPosted = false

    // Incoming audio targets (thread-safe volatile fields from UI thread)
    private var targetAmp = 0f
    private var targetBass = 0f
    private var targetMid = 0f
    private var targetHigh = 0f
    private var targetPitch = 180f

    // Smoothed animation state
    private var smoothAmp = 0f
    private var smoothBass = 0f
    private var smoothMid = 0f
    private var smoothHigh = 0f
    private var mouthOpen = 0f
    private var mouthSpread = 0.5f
    private var mouthRound = 0f
    private var eyebrowLift = 0f
    private var speechPeakEnv = 0.45f
    private var speechFloorEnv = 0.04f

    // Blink & gaze state
    private var blinkProgress = 0f
    private var blinkStartMs = 0L
    private var nextBlinkMs = SystemClock.uptimeMillis() + 2400L
    private var doubleBlinkPending = false
    private var gazeX = 0f
    private var gazeY = 0f
    private var targetGazeX = 0f
    private var targetGazeY = 0f
    private var nextGazeMs = SystemClock.uptimeMillis() + 1800L

    // Head kinematics
    private var headTiltDeg = 0f
    private var headShiftX = 0f
    private var headShiftY = 0f
    private var lastFrameMs = 0L
    private var idleThrottleToggle = false

    // Pre-allocated mesh & drawing objects (zero allocations in onDraw)
    private val vertCount = (MESH_COLS + 1) * (MESH_ROWS + 1)
    private val baseVerts = FloatArray(vertCount * 2)
    private val drawVerts = FloatArray(vertCount * 2)
    private var layoutScale = 1f
    private var layoutLeft = 0f
    private var layoutTop = 0f
    private var layoutW = 0f
    private var layoutH = 0f

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val skinPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mouthFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val mouthStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val lashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(235, 36, 26, 24)
    }
    private val irisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(185, 22, 20, 24)
    }
    private val eyeHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(175, 255, 255, 255)
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val headMatrix = Matrix()
    private val tempRect = RectF()
    private val tempPath = Path()
    private val tempPath2 = Path()

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        loadCharacterBitmapAsync()
    }

    private fun loadCharacterBitmapAsync() {
        if (isLoadingBitmap || bitmap != null) return
        isLoadingBitmap = true
        val appCtx = context.applicationContext
        Thread {
            try {
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val loaded = appCtx.assets.open(ASSET_PATH).use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                if (loaded != null) {
                    val sampledSkin = sampleSkinColor(loaded)
                    val sampledShadow = darkenColor(sampledSkin, 0.90f)
                    post {
                        bitmap = loaded
                        bmpW = loaded.width
                        bmpH = loaded.height
                        skinColor = sampledSkin
                        skinShadowColor = sampledShadow
                        skinPaint.color = sampledSkin
                        isLoadingBitmap = false
                        updateLayoutBounds(width, height)
                        invalidate()
                    }
                } else {
                    isLoadingBitmap = false
                }
            } catch (_: Exception) {
                isLoadingBitmap = false
            }
        }.apply {
            name = "AvatarSpriteLoader"
            isDaemon = true
            start()
        }
    }

    private fun sampleSkinColor(bmp: Bitmap): Int {
        // Sample clean cheek skin right below nose / between eyes
        val sx = (0.605f * bmp.width).toInt().coerceIn(0, bmp.width - 1)
        val sy = (0.116f * bmp.height).toInt().coerceIn(0, bmp.height - 1)
        var rSum = 0; var gSum = 0; var bSum = 0; var cnt = 0
        for (dy in -2..2) {
            for (dx in -4..4) {
                val px = (sx + dx).coerceIn(0, bmp.width - 1)
                val py = (sy + dy).coerceIn(0, bmp.height - 1)
                val p = bmp.getPixel(px, py)
                val a = Color.alpha(p)
                val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
                if (a > 230 && r > 180 && g > 140 && b > 120) {
                    rSum += r; gSum += g; bSum += b; cnt++
                }
            }
        }
        return if (cnt > 0) Color.rgb(rSum / cnt, gSum / cnt, bSum / cnt)
        else Color.rgb(245, 212, 188)
    }

    private fun darkenColor(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    fun setAvatarState(newState: AvatarState) {
        if (state != newState) {
            state = newState
            if (newState != AvatarState.SPEAKING) {
                targetAmp = 0f
                targetBass = 0f
                targetMid = 0f
                targetHigh = 0f
            }
        }
    }

    fun setAudioData(amp: Float, pitchHz: Float, bass: Float, mid: Float, high: Float) {
        targetAmp = amp.coerceIn(0f, 1f)
        targetPitch = pitchHz.coerceIn(80f, 3500f)
        targetBass = bass.coerceIn(0f, 1f)
        targetMid = mid.coerceIn(0f, 1f)
        targetHigh = high.coerceIn(0f, 1f)
    }

    fun setPaused(paused: Boolean) {
        isAnimPaused = paused
        if (paused) {
            stopLoop()
        } else if (isAttached && visibility == VISIBLE) {
            startLoop()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isAttached = true
        if (!isAnimPaused && visibility == VISIBLE) startLoop()
    }

    override fun onDetachedFromWindow() {
        isAttached = false
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttached && !isAnimPaused) {
            startLoop()
        } else {
            stopLoop()
        }
    }

    private fun startLoop() {
        if (!choreographerPosted) {
            choreographerPosted = true
            lastFrameMs = SystemClock.uptimeMillis()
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
        if (!choreographerPosted || !isAttached || isAnimPaused || visibility != VISIBLE) {
            choreographerPosted = false
            return
        }
        // Throttle calm idle to ~30fps to save CPU/battery on limited devices;
        // run full 60fps whenever speaking, listening, thinking, or blinking.
        val isActive = state != AvatarState.IDLE || blinkStartMs != 0L || mouthOpen > 0.02f || smoothAmp > 0.02f
        if (!isActive) {
            idleThrottleToggle = !idleThrottleToggle
            if (idleThrottleToggle) {
                Choreographer.getInstance().postFrameCallback(this)
                return
            }
        }
        stepSimulation()
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateLayoutBounds(w, h)
    }

    private fun updateLayoutBounds(viewW: Int, viewH: Int) {
        if (viewW <= 0 || viewH <= 0 || bmpW <= 0 || bmpH <= 0) return
        val padX = viewW * 0.02f
        val padTop = viewH * 0.01f
        val padBot = viewH * 0.015f
        val availW = (viewW - padX * 2f).coerceAtLeast(1f)
        val availH = (viewH - padTop - padBot).coerceAtLeast(1f)

        layoutScale = min(availW / bmpW.toFloat(), availH / bmpH.toFloat())
        layoutW = bmpW * layoutScale
        layoutH = bmpH * layoutScale

        // Center visually around the character's spine (0.615 is slightly right of 0.50 because coat flares left)
        // Blend between geometric center and spine center so character looks balanced & boots never clip.
        val geometricLeft = (viewW - layoutW) * 0.5f
        val spineShift = (0.5f - SPINE_X) * layoutW * 0.35f
        layoutLeft = (geometricLeft + spineShift).coerceIn(padX, (viewW - layoutW - padX).coerceAtLeast(padX))
        layoutTop = padTop + (availH - layoutH)

        var idx = 0
        for (r in 0..MESH_ROWS) {
            val fy = r.toFloat() / MESH_ROWS
            val py = layoutTop + fy * layoutH
            for (c in 0..MESH_COLS) {
                val fx = c.toFloat() / MESH_COLS
                val px = layoutLeft + fx * layoutW
                baseVerts[idx] = px
                baseVerts[idx + 1] = py
                drawVerts[idx] = px
                drawVerts[idx + 1] = py
                idx += 2
            }
        }
    }

    private fun stepSimulation() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(8L, 64L)) / 1000f
        lastFrameMs = now
        val t = now / 1000f

        // 1. Audio smoothing (responsive attack, natural release)
        val isSpeaking = state == AvatarState.SPEAKING
        val tgtAmp = if (isSpeaking) targetAmp else if (state == AvatarState.LISTENING) targetAmp * 0.15f else 0f
        val atk = if (tgtAmp > smoothAmp) 0.58f else 0.32f
        smoothAmp += (tgtAmp - smoothAmp) * atk
        smoothBass += ((if (isSpeaking) targetBass else 0f) - smoothBass) * 0.42f
        smoothMid += ((if (isSpeaking) targetMid else 0f) - smoothMid) * 0.45f
        smoothHigh += ((if (isSpeaking) targetHigh else 0f) - smoothHigh) * 0.48f

        // 2. Lip-sync kinematics with adaptive speech envelope so syllables articulate instead of clamping at 1.0
        val speechOpenTarget = if (isSpeaking) {
            if (smoothAmp > speechPeakEnv) {
                speechPeakEnv += (smoothAmp - speechPeakEnv) * 0.22f
            } else {
                speechPeakEnv = max(0.32f, speechPeakEnv * 0.992f)
            }
            if (smoothAmp < speechFloorEnv) {
                speechFloorEnv += (smoothAmp - speechFloorEnv) * 0.25f
            } else {
                speechFloorEnv += (smoothAmp - speechFloorEnv) * 0.025f
            }
            val span = max(0.18f, speechPeakEnv - speechFloorEnv * 0.6f)
            val normAmp = ((smoothAmp - speechFloorEnv * 0.55f) / span).coerceIn(0f, 1.1f)
            // Consonants/sibilants (high > bass) close jaw slightly; open vowels drop jaw smoothly
            val vowelBoost = (smoothMid * 0.45f + smoothBass * 0.35f - smoothHigh * 0.28f).coerceIn(-0.22f, 0.32f)
            val rawOpen = (normAmp * 0.78f + vowelBoost).coerceIn(0f, 0.96f)
            if (smoothAmp < 0.045f) 0f else rawOpen
        } else {
            speechPeakEnv = 0.45f
            speechFloorEnv = 0.04f
            0f
        }
        mouthOpen += (speechOpenTarget - mouthOpen) * (if (speechOpenTarget > mouthOpen) 0.72f else 0.54f)

        val targetSpread = if (isSpeaking) {
            (0.45f + smoothHigh * 0.55f - smoothBass * 0.32f).coerceIn(0.15f, 1f)
        } else 0.5f
        mouthSpread += (targetSpread - mouthSpread) * 0.32f

        val targetRound = if (isSpeaking) {
            (smoothBass * 0.65f - smoothHigh * 0.45f).coerceIn(0f, 0.85f)
        } else 0f
        mouthRound += (targetRound - mouthRound) * 0.30f

        // Eyebrow micro-lift on stressed syllables or attentive listening
        val tgtBrow = when (state) {
            AvatarState.SPEAKING -> (smoothAmp * 0.6f + ((targetPitch - 170f) / 600f).coerceIn(0f, 0.5f)).coerceIn(0f, 1f)
            AvatarState.LISTENING -> 0.25f + 0.08f * sin(t * 1.8f)
            AvatarState.THINKING -> 0.15f * sin(t * 2.5f)
            AvatarState.IDLE -> 0f
        }
        eyebrowLift += (tgtBrow - eyebrowLift) * 0.15f

        // 3. Natural randomized blinking (with occasional double-blink)
        if (now >= nextBlinkMs && blinkStartMs == 0L) {
            blinkStartMs = now
        }
        if (blinkStartMs != 0L) {
            val elapsed = (now - blinkStartMs).toFloat()
            val blinkDur = 165f
            val p = elapsed / blinkDur
            if (p >= 1f) {
                blinkProgress = 0f
                blinkStartMs = 0L
                if (!doubleBlinkPending && Random.nextFloat() < 0.16f) {
                    doubleBlinkPending = true
                    nextBlinkMs = now + 130L
                } else {
                    doubleBlinkPending = false
                    nextBlinkMs = now + 2300L + Random.nextLong(2900L)
                }
            } else {
                // Fast close (first 38%), softer open (remaining 62%)
                blinkProgress = if (p < 0.38f) (p / 0.38f) else max(0f, 1f - (p - 0.38f) / 0.62f)
            }
        }

        // 4. Natural eye gaze micro-movements
        if (now >= nextGazeMs) {
            when (state) {
                AvatarState.SPEAKING -> {
                    // Focus attentively near user with tiny conversational eye shifts
                    targetGazeX = (Random.nextFloat() - 0.5f) * 0.45f
                    targetGazeY = (Random.nextFloat() - 0.5f) * 0.25f
                    nextGazeMs = now + 1400L + Random.nextLong(1600L)
                }
                AvatarState.THINKING -> {
                    targetGazeX = if (Random.nextBoolean()) 0.7f else -0.6f
                    targetGazeY = -0.55f
                    nextGazeMs = now + 1100L + Random.nextLong(1000L)
                }
                AvatarState.LISTENING -> {
                    targetGazeX = (Random.nextFloat() - 0.5f) * 0.3f
                    targetGazeY = -0.1f
                    nextGazeMs = now + 1800L + Random.nextLong(2000L)
                }
                AvatarState.IDLE -> {
                    targetGazeX = (Random.nextFloat() - 0.5f) * 0.8f
                    targetGazeY = (Random.nextFloat() - 0.5f) * 0.4f
                    nextGazeMs = now + 2200L + Random.nextLong(2600L)
                }
            }
        }
        val gazeLerp = min(1f, dt * 8f)
        gazeX += (targetGazeX - gazeX) * gazeLerp
        gazeY += (targetGazeY - gazeY) * gazeLerp

        // 5. Head & body kinematics
        val tgtTilt = when (state) {
            AvatarState.SPEAKING -> 1.4f * sin(t * 2.1f) + 1.8f * smoothBass * sin(t * 5.2f)
            AvatarState.LISTENING -> 2.1f * sin(t * 0.7f) + 1.1f
            AvatarState.THINKING -> -2.4f + 0.9f * sin(t * 1.2f)
            AvatarState.IDLE -> 0.85f * sin(t * 0.65f)
        }
        val tgtShiftX = when (state) {
            AvatarState.SPEAKING -> (0.8f * sin(t * 1.4f) + 0.7f * smoothMid * sin(t * 3.8f)) * (layoutW * 0.0028f)
            AvatarState.LISTENING -> 0.5f * sin(t * 0.7f) * (layoutW * 0.002f)
            else -> 0.4f * sin(t * 0.55f) * (layoutW * 0.0018f)
        }
        val breathPhase = sin(t * (if (isSpeaking) 1.85f else 1.45f))
        val tgtShiftY = (breathPhase * (if (isSpeaking) 1.5f else 1.1f) - (if (isSpeaking) smoothBass * 2.2f else 0f)) * (layoutH * 0.0011f)

        val headLerp = min(1f, dt * 7f)
        headTiltDeg += (tgtTilt - headTiltDeg) * headLerp
        headShiftX += (tgtShiftX - headShiftX) * headLerp
        headShiftY += (tgtShiftY - headShiftY) * headLerp

        // 6. Deform mesh vertices (hair breeze, coat sway, breathing, head rotation/nod)
        deformMesh(t, breathPhase)
    }

    private fun deformMesh(t: Float, breathPhase: Float) {
        if (layoutW <= 0f || layoutH <= 0f) return
        val w = layoutW
        val h = layoutH
        val pivotX = layoutLeft + SPINE_X * w
        val pivotY = layoutTop + NECK_Y * h
        val rad = headTiltDeg * (PI.toFloat() / 180f)
        val cosR = cos(rad)
        val sinR = sin(rad)

        val speakBoost = if (state == AvatarState.SPEAKING) 1f + smoothAmp * 0.45f else 1f

        var idx = 0
        for (r in 0..MESH_ROWS) {
            val fy = r.toFloat() / MESH_ROWS
            // Smooth head influence: 1.0 above y=0.145, fades cleanly to 0 across neck 0.145..0.188
            val headWeight = 1f - smoothStep(0.145f, 0.188f, fy)
            // Breathing & subtle upper-body sway: peaks at chest/shoulders (0.17..0.38), fades to 0 by ankles (0.82)
            val upperBodyWeight = smoothStep(0.14f, 0.22f, fy) * (1f - smoothStep(0.62f, 0.84f, fy))
            // Hair zone (0.02..0.195)
            val hairWeightY = smoothStep(0.015f, 0.055f, fy) * (1f - smoothStep(0.155f, 0.205f, fy))
            // Coat / loose fabric zone (0.14..0.81)
            val coatWeightY = smoothStep(0.135f, 0.23f, fy) * (1f - smoothStep(0.76f, 0.83f, fy))
            val coatLengthFactor = 0.28f + 0.72f * smoothStep(0.15f, 0.78f, fy)

            for (c in 0..MESH_COLS) {
                val fx = c.toFloat() / MESH_COLS
                val bx = baseVerts[idx]
                val by = baseVerts[idx + 1]

                var dx = 0f
                var dy = 0f

                // A. Head bone rotation & translation
                if (headWeight > 0.001f) {
                    val rx = bx - pivotX
                    val ry = by - pivotY
                    val rotDx = (rx * cosR - ry * sinR) - rx + headShiftX
                    val rotDy = (rx * sinR + ry * cosR) - ry + headShiftY
                    dx += rotDx * headWeight
                    dy += rotDy * headWeight
                }

                // B. Subtle breathing + shoulder/body motion (keeps boots firmly planted)
                if (upperBodyWeight > 0.001f) {
                    val distFromSpine = fx - SPINE_X
                    val swayX = sin(t * 0.85f) * (w * 0.0045f) * speakBoost
                    val chestExpandX = distFromSpine * breathPhase * (w * 0.0065f)
                    val shoulderLiftY = -breathPhase * (h * 0.0022f) * (if (state == AvatarState.SPEAKING) 1.25f else 1f)
                    dx += (swayX + chestExpandX) * upperBodyWeight
                    dy += shoulderLiftY * upperBodyWeight
                }

                // C. Gentle hair breeze (outer wavy strands move naturally without distorting face features)
                if (hairWeightY > 0.001f) {
                    val faceDist = abs(fx - SPINE_X)
                    // Keep face core (|fx - 0.615| < 0.045) completely crisp; sway outer hair strands
                    val hairEdge = smoothStep(0.042f, 0.115f, faceDist)
                    if (hairEdge > 0.001f) {
                        val tipBoost = 0.45f + 0.55f * smoothStep(0.06f, 0.17f, fy)
                        val breeze = (sin(t * 1.45f + fy * 11.5f + fx * 4.2f) * 0.68f +
                                sin(t * 2.55f + fy * 17.0f) * 0.32f) * speakBoost
                        dx += breeze * (w * 0.0075f) * hairWeightY * hairEdge * tipBoost
                        dy += cos(t * 1.3f + fx * 8f) * (h * 0.0015f) * hairWeightY * hairEdge
                    }
                }

                // D. Loose coat / fabric breeze (left and right coat tails sway organically)
                if (coatWeightY > 0.001f) {
                    val distFromSpine = abs(fx - SPINE_X)
                    val side = if (fx < SPINE_X) -1f else 1f
                    // Keep central torso/legs anchored; animate flaring coat panels outward from |dx| > 0.115
                    val fabricEdge = smoothStep(0.115f, 0.25f, distFromSpine)
                    if (fabricEdge > 0.001f) {
                        val wave = sin(t * 1.18f + fy * 5.2f + fx * 3.5f) * 0.70f +
                                sin(t * 2.05f + fy * 8.8f - side * 0.7f) * 0.30f
                        dx += wave * (w * 0.017f) * coatWeightY * coatLengthFactor * fabricEdge * speakBoost
                        dy += sin(t * 1.05f + fx * 9.0f + fy * 3.0f) * (h * 0.0032f) * coatWeightY * fabricEdge
                    }
                }

                drawVerts[idx] = bx + dx
                drawVerts[idx + 1] = by + dy
                idx += 2
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (layoutW <= 0f || layoutH <= 0f) return

        // Soft floor contact shadow directly under the character's boots
        val footY = layoutTop + layoutH * 0.978f
        val footCx = layoutLeft + layoutW * 0.60f
        val shadowRx = layoutW * 0.24f
        val shadowRy = layoutH * 0.014f
        shadowPaint.shader = RadialGradient(
            footCx, footY, shadowRx,
            intArrayOf(Color.argb(38, 28, 30, 48), Color.argb(0, 28, 30, 48)),
            floatArrayOf(0.15f, 1f),
            Shader.TileMode.CLAMP
        )
        tempRect.set(footCx - shadowRx, footY - shadowRy, footCx + shadowRx, footY + shadowRy)
        canvas.drawOval(tempRect, shadowPaint)

        // 1. Draw full character mesh in 1 GPU call
        canvas.drawBitmapMesh(bmp, MESH_COLS, MESH_ROWS, drawVerts, 0, null, 0, bitmapPaint)

        // 2. Apply exact head-bone transform so eyes, eyelids, brows & mouth stay locked to the face
        val pivotX = layoutLeft + SPINE_X * layoutW
        val pivotY = layoutTop + NECK_Y * layoutH
        headMatrix.reset()
        headMatrix.postRotate(headTiltDeg, pivotX, pivotY)
        headMatrix.postTranslate(headShiftX, headShiftY)

        canvas.save()
        canvas.concat(headMatrix)
        drawEyesAndBrows(canvas)
        drawMouthLipSync(canvas)
        canvas.restore()
    }

    private fun drawEyesAndBrows(canvas: Canvas) {
        val ew = EYE_W * layoutW
        val eh = EYE_H * layoutH

        drawSingleEye(canvas, layoutLeft + EYE_L_X * layoutW, layoutTop + EYE_L_Y * layoutH, ew, eh)
        drawSingleEye(canvas, layoutLeft + EYE_R_X * layoutW, layoutTop + EYE_R_Y * layoutH, ew, eh)
    }

    private fun drawSingleEye(canvas: Canvas, cx: Float, cy: Float, ew: Float, eh: Float) {
        // Subtle natural iris micro-gaze offset inside sclera
        if (blinkProgress < 0.7f && (abs(gazeX) > 0.02f || abs(gazeY) > 0.02f)) {
            val gx = cx + gazeX * ew * 0.09f
            val gy = cy + gazeY * eh * 0.16f
            canvas.drawCircle(gx, gy, ew * 0.12f, irisPaint)
            canvas.drawCircle(gx - ew * 0.05f, gy - eh * 0.14f, ew * 0.045f, eyeHighlightPaint)
        }

        // Subtle eyebrow expression lift (soft shadow/highlight above eye without painting over lines)
        if (eyebrowLift > 0.08f) {
            val browY = cy - eh * 1.45f - eyebrowLift * eh * 0.25f
            lashPaint.color = Color.argb((eyebrowLift * 55).toInt().coerceIn(0, 65), 75, 55, 42)
            lashPaint.strokeWidth = max(1f, layoutW * 0.0022f)
            canvas.drawLine(cx - ew * 0.42f, browY, cx + ew * 0.42f, browY - eh * 0.08f, lashPaint)
        }

        // Blink / half-blink eyelid cover clipped tightly inside eye opening (avoids hair overlap)
        if (blinkProgress > 0.02f) {
            val topY = cy - eh * 0.52f
            val coverH = eh * 1.48f * blinkProgress
            tempRect.set(cx - ew * 0.48f, topY, cx + ew * 0.48f, topY + coverH)
            skinPaint.color = skinColor
            canvas.drawRoundRect(tempRect, ew * 0.35f, eh * 0.38f, skinPaint)

            // Crisp curved upper eyelash contour descending as eyelid closes
            val lashY = topY + coverH
            lashPaint.color = Color.argb(235, 34, 24, 22)
            lashPaint.strokeWidth = max(1.3f, layoutW * 0.0038f)
            tempPath.reset()
            tempPath.moveTo(cx - ew * 0.48f, lashY - eh * 0.10f * (1f - blinkProgress))
            tempPath.quadTo(cx, lashY + eh * 0.20f * blinkProgress, cx + ew * 0.48f, lashY - eh * 0.08f * (1f - blinkProgress))
            canvas.drawPath(tempPath, lashPaint)
        }
    }

    private fun drawMouthLipSync(canvas: Canvas) {
        if (mouthOpen < 0.03f) return

        val mx = layoutLeft + MOUTH_X * layoutW
        val my = layoutTop + MOUTH_Y * layoutH

        // Dynamic mouth dimensions driven by spectral bands (bass -> jaw drop, high -> lip width)
        val widthScale = (0.72f + mouthSpread * 0.52f - mouthRound * 0.30f).coerceIn(0.50f, 1.22f)
        val mw = MOUTH_W * layoutW * widthScale
        val mh = MOUTH_H * layoutH * (0.24f + mouthOpen * 0.92f)

        // 1. Softly cover the static smile line & upturned right corner completely with skin tone
        skinPaint.color = skinColor
        val maskW = MOUTH_W * layoutW * 0.72f
        val maskH = MOUTH_H * layoutH * 0.62f
        tempRect.set(mx - maskW * 0.92f, my - maskH * 0.70f, mx + maskW * 1.08f, my + maskH * 0.65f + mh * 0.40f)
        canvas.drawOval(tempRect, skinPaint)

        // Subtle chin drop shadow when jaw opens wide
        if (mouthOpen > 0.25f) {
            mouthFillPaint.color = Color.argb((mouthOpen * 45).toInt().coerceIn(0, 52), 165, 118, 92)
            tempRect.set(mx - mw * 0.36f, my + mh * 0.85f, mx + mw * 0.36f, my + mh * 1.12f)
            canvas.drawOval(tempRect, mouthFillPaint)
        }

        // 2. Inner dark mouth cavity
        val topLipY = my - mh * 0.16f
        val botLipY = my + mh * 0.84f
        val midY = (topLipY + botLipY) * 0.5f

        tempPath.reset()
        tempPath.moveTo(mx - mw * 0.5f, midY - mh * 0.06f)
        tempPath.quadTo(mx, topLipY - mh * 0.15f, mx + mw * 0.5f, midY - mh * 0.06f)
        tempPath.quadTo(mx, botLipY + mh * 0.15f, mx - mw * 0.5f, midY - mh * 0.06f)
        tempPath.close()

        mouthFillPaint.color = Color.rgb(66, 22, 24)
        canvas.drawPath(tempPath, mouthFillPaint)

        // 3. Clip inside mouth cavity for teeth & tongue
        canvas.save()
        canvas.clipPath(tempPath)

        // Upper teeth row (visible on open speech & 'ee'/'s' spread)
        if (mouthOpen > 0.18f) {
            mouthFillPaint.color = Color.rgb(246, 241, 236)
            tempRect.set(
                mx - mw * 0.42f,
                topLipY - mh * 0.08f,
                mx + mw * 0.42f,
                topLipY + mh * (0.28f + 0.08f * mouthSpread)
            )
            canvas.drawRoundRect(tempRect, mw * 0.08f, mh * 0.12f, mouthFillPaint)
        }

        // Soft curved tongue on lower floor when open > 0.28
        if (mouthOpen > 0.28f) {
            mouthFillPaint.color = Color.rgb(192, 92, 94)
            tempRect.set(
                mx - mw * 0.32f,
                botLipY - mh * 0.46f,
                mx + mw * 0.32f,
                botLipY + mh * 0.20f
            )
            canvas.drawOval(tempRect, mouthFillPaint)
        }
        canvas.restore()

        // 4. Crisp anime cel-shaded lip contour
        mouthStrokePaint.color = Color.argb(230, 48, 28, 24)
        mouthStrokePaint.strokeWidth = max(1.2f, layoutW * 0.0032f)
        tempPath2.reset()
        tempPath2.moveTo(mx - mw * 0.5f, midY - mh * 0.08f)
        tempPath2.quadTo(mx, topLipY - mh * 0.18f, mx + mw * 0.5f, midY - mh * 0.08f)
        canvas.drawPath(tempPath2, mouthStrokePaint)

        mouthStrokePaint.color = Color.argb(170, 88, 52, 44)
        mouthStrokePaint.strokeWidth = max(1.0f, layoutW * 0.0024f)
        tempPath2.reset()
        tempPath2.moveTo(mx - mw * 0.36f, midY + mh * 0.14f)
        tempPath2.quadTo(mx, botLipY + mh * 0.14f, mx + mw * 0.36f, midY + mh * 0.14f)
        canvas.drawPath(tempPath2, mouthStrokePaint)
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
