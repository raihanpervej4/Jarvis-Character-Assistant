package com.jarvis.assistant.ui.avatar

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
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
import com.jarvis.assistant.character.AvatarPositionController
import com.jarvis.assistant.character.CharacterBitmapLoader
import com.jarvis.assistant.character.CharacterCapabilities
import com.jarvis.assistant.character.CharacterCustomization
import com.jarvis.assistant.character.CharacterExpression
import com.jarvis.assistant.character.CharacterRepository
import com.jarvis.assistant.character.CharacterRigConfig
import com.jarvis.assistant.character.CharacterTemplate
import com.jarvis.assistant.character.MouthViseme
import com.jarvis.assistant.character.UniversalFaceLandmarkDetector
import com.jarvis.assistant.character.UniversalHumanMotionController
import com.jarvis.assistant.character.VisemeFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hardware-accelerated Live AI Character Renderer supporting:
 * - Dynamic per-character rigged 2D skeletal/mesh deformation (breathing, head bob, hair breeze, cloth sway)
 * - 15-shape Viseme & audio-synchronized facial lip-sync (never continues moving once speech stops)
 * - Capability-aware blinking, micro-gaze & 8 facial expressions
 * - Real-time Neon Blue/Purple voice-reactive luminous halo & floating sparkle particles
 * - Low-RAM & background battery-saving frame lifecycle management
 */
class AvatarCharacterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    enum class AvatarState { IDLE, LISTENING, THINKING, SPEAKING }

    private class SparkleParticle {
        var nx = Random.nextFloat()
        var ny = Random.nextFloat()
        var vx = (Random.nextFloat() - 0.5f) * 0.015f
        var vy = -(0.025f + Random.nextFloat() * 0.045f)
        var size = 2.5f + Random.nextFloat() * 4.5f
        var phase = Random.nextFloat() * 6.28f
        var warm = Random.nextBoolean()
    }

    companion object {
        private const val MESH_COLS = 24
        private const val MESH_ROWS = 36
        private const val PARTICLE_COUNT = 16
    }

    private var activeTemplate: CharacterTemplate? = null
    private var rig: CharacterRigConfig = CharacterRigConfig(
        spineX = 0.623f, neckY = 0.165f,
        eyeLeftX = 0.588f, eyeLeftY = 0.0933f,
        eyeRightX = 0.660f, eyeRightY = 0.0933f,
        eyeW = 0.034f, eyeH = 0.0095f,
        mouthX = 0.626f, mouthY = 0.1274f,
        mouthW = 0.042f, mouthH = 0.0138f
    )
    private var capabilities: CharacterCapabilities = CharacterCapabilities()
    private var customization: CharacterCustomization = CharacterCustomization()

    private var bitmap: Bitmap? = null
    private var bmpW = 0
    private var bmpH = 0
    private var skinColor = Color.rgb(245, 212, 188)
    private var leftEyeSkinColor = Color.rgb(245, 212, 188)
    private var rightEyeSkinColor = Color.rgb(245, 212, 188)
    private var isVideoCutoutMode = false
    private var videoCutoutHeadDx = 0f
    private var videoCutoutHeadDy = 0f
    private var loadingKey: String = ""

    private var state: AvatarState = AvatarState.IDLE
    private var expression: CharacterExpression = CharacterExpression.NEUTRAL
    private var isAnimPaused = false
    private var isAttached = false
    private var choreographerPosted = false
    private var spriteDrawingEnabled = true
    private var maxDecodeDimPx = 1150
    private val isLowRamDevice: Boolean by lazy {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am?.isLowRamDevice == true
    }

    // Incoming audio + viseme targets
    @Volatile private var targetAmp = 0f
    @Volatile private var targetBass = 0f
    @Volatile private var targetMid = 0f
    @Volatile private var targetHigh = 0f
    @Volatile private var targetPitch = 180f
    @Volatile private var targetViseme: MouthViseme = MouthViseme.SIL
    @Volatile private var targetVisemeIntensity = 0f

    // Smoothed animation state
    private var smoothAmp = 0f
    private var smoothBass = 0f
    private var smoothMid = 0f
    private var smoothHigh = 0f
    private var mouthOpen = 0f
    private var mouthSpread = 0.5f
    private var mouthRound = 0f
    private var eyebrowLift = 0f
    private var blushAlpha = 0f
    private var browFurrow = 0f
    private var speechPeakEnv = 0.45f
    private var speechFloorEnv = 0.04f

    // Blink & gaze
    private var blinkProgress = 0f
    private var blinkStartMs = 0L
    private var nextBlinkMs = SystemClock.uptimeMillis() + 2400L
    private var doubleBlinkPending = false
    private var gazeX = 0f
    private var gazeY = 0f
    private var targetGazeX = 0f
    private var targetGazeY = 0f
    private var nextGazeMs = SystemClock.uptimeMillis() + 1800L

    // Kinematics
    private var headTiltDeg = 0f
    private var headShiftX = 0f
    private var headShiftY = 0f
    private var simTimeSec = 0f
    private var lastFrameMs = 0L
    private var idleThrottleToggle = false

    private var humanMotionProfile = UniversalHumanMotionController.profileForTemplate(null, rig)
    private val motionSample = UniversalHumanMotionController.MotionSample()

    // Mesh & Paint objects (zero allocations inside onDraw)
    private val vertCount = (MESH_COLS + 1) * (MESH_ROWS + 1)
    private val baseVerts = FloatArray(vertCount * 2)
    private val drawVerts = FloatArray(vertCount * 2)
    private var layoutScale = 1f
    private var layoutLeft = 0f
    private var layoutTop = 0f
    private var layoutW = 0f
    private var layoutH = 0f
    private var lastLayoutMetrics: AvatarPositionController.LayoutMetrics? = null
    private var showCalibrationOverlay = false

    private val calibPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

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
        color = Color.argb(180, 255, 255, 255)
    }
    private val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val particles = Array(PARTICLE_COUNT) { SparkleParticle() }
    private val headMatrix = Matrix()
    private val tempRect = RectF()
    private val tempPath = Path()
    private val tempPath2 = Path()

    private var cachedAuraCx = -1f
    private var cachedAuraCy = -1f
    private var cachedAuraR = -1f
    private var cachedAuraColor = 0
    private var cachedAuraAlpha = -1

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        // Load default template automatically if none explicitly pushed yet
        post {
            if (activeTemplate == null) {
                val tpl = CharacterRepository.getSelectedTemplate(context)
                if (tpl != null) setTemplate(tpl)
            }
        }
    }

    fun setSpriteDrawingEnabled(enabled: Boolean) {
        if (spriteDrawingEnabled != enabled) {
            spriteDrawingEnabled = enabled
            invalidate()
        }
    }

    fun setMaxDecodeDimension(maxPx: Int) {
        maxDecodeDimPx = maxPx.coerceIn(256, 1400)
    }

    fun setTemplate(template: CharacterTemplate, forceReloadBitmap: Boolean = false) {
        val prev = activeTemplate
        val templateChanged = prev != null && prev.id != template.id
        activeTemplate = template
        rig = AvatarPositionController.sanitizeRig(template.effectiveRig)
        capabilities = template.capabilities
        customization = template.customization
        humanMotionProfile = UniversalHumanMotionController.profileForTemplate(template, rig)

        if (templateChanged) {
            isVideoCutoutMode = false
            videoCutoutHeadDx = 0f
            videoCutoutHeadDy = 0f
            headTiltDeg = 0f
            headShiftX = 0f
            headShiftY = 0f
            mouthOpen = 0f
            blinkProgress = 0f
        }

        val newKey = "${template.id}|${template.files.spriteFile}|${template.files.previewFile}|${template.customization.customPreviewPath}|${template.customization.calibratedImageKey}"
        if (forceReloadBitmap || prev == null || loadingKey != newKey || bitmap == null) {
            if (templateChanged || forceReloadBitmap) {
                // Clear stale sprite dimensions & pixels so old character never flashes under new character's rig
                bitmap = null
                bmpW = 0
                bmpH = 0
                updateLayoutBounds(width, height)
            }
            loadingKey = newKey
            loadBitmapForTemplate(template)
        } else {
            bitmap?.let { sampleFaceColors(it, rig) }
            updateLayoutBounds(width, height)
            invalidate()
        }
    }

    /**
     * Feeds a background-matted transparent video frame (e.g. character_06 Furina dance cutout)
     * directly into the unified stage renderer so blinking & lip-sync track the isolated figure.
     */
    fun setVideoCutoutFrame(frameBmp: Bitmap?, headDxNorm: Float = 0f, headDyNorm: Float = 0f) {
        if (frameBmp == null || frameBmp.isRecycled) {
            if (isVideoCutoutMode) {
                isVideoCutoutMode = false
                videoCutoutHeadDx = 0f
                videoCutoutHeadDy = 0f
                invalidate()
            }
            return
        }
        val sizeChanged = bmpW != frameBmp.width || bmpH != frameBmp.height || !isVideoCutoutMode
        bitmap = frameBmp
        bmpW = frameBmp.width
        bmpH = frameBmp.height
        isVideoCutoutMode = true
        videoCutoutHeadDx = headDxNorm.coerceIn(-0.18f, 0.18f)
        videoCutoutHeadDy = headDyNorm.coerceIn(-0.15f, 0.15f)
        if (sizeChanged) {
            updateLayoutBounds(width, height)
            sampleFaceColors(frameBmp, rig)
        }
        invalidate()
    }

    fun setManualCalibrationOverlay(enabled: Boolean) {
        if (showCalibrationOverlay != enabled) {
            showCalibrationOverlay = enabled
            invalidate()
        }
    }

    fun previewCalibratedRig(newRig: CharacterRigConfig) {
        rig = AvatarPositionController.sanitizeRig(newRig)
        humanMotionProfile = UniversalHumanMotionController.profileForTemplate(activeTemplate, rig)
        bitmap?.let { sampleFaceColors(it, rig) }
        invalidate()
    }

    fun getCurrentLayoutMetrics(): AvatarPositionController.LayoutMetrics? = lastLayoutMetrics

    fun applyCustomizationPreview(custom: CharacterCustomization) {
        customization = custom
        humanMotionProfile = UniversalHumanMotionController.profileForTemplate(activeTemplate?.copy(customization = custom), rig)
        updateLayoutBounds(width, height)
        invalidate()
    }

    private fun loadBitmapForTemplate(template: CharacterTemplate) {
        val appCtx = context.applicationContext
        val expectedKey = loadingKey
        Thread {
            val loaded = CharacterBitmapLoader.loadSpriteBitmap(
                context = appCtx,
                template = template,
                removeWhiteBackground = true,
                maxDimensionPx = maxDecodeDimPx
            )
            if (loaded != null) {
                val resolvedRig = if (template.customization.calibratedRig != null) {
                    AvatarPositionController.sanitizeRig(template.customization.calibratedRig)
                } else if (template.customization.customPreviewPath.isNotBlank()) {
                    UniversalFaceLandmarkDetector.detectOrCached(loaded, template.id).rig
                } else {
                    AvatarPositionController.sanitizeRig(template.effectiveRig)
                }
                val resolvedProfile = UniversalHumanMotionController.profileForTemplate(template, resolvedRig)
                val sampledMouth = sampleRegionSkinColor(loaded, resolvedRig.mouthX, resolvedRig.mouthY, 0, Color.rgb(245, 212, 188))
                val sampledLeftEye = sampleRegionSkinColor(loaded, resolvedRig.eyeLeftX, resolvedRig.eyeLeftY - maxOf(0.014f, resolvedRig.eyeH * 1.15f), 0, sampledMouth)
                val sampledRightEye = sampleRegionSkinColor(loaded, resolvedRig.eyeRightX, resolvedRig.eyeRightY - maxOf(0.014f, resolvedRig.eyeH * 1.15f), 0, sampledMouth)
                post {
                    if (loadingKey != expectedKey) return@post
                    bitmap = loaded
                    bmpW = loaded.width
                    bmpH = loaded.height
                    rig = resolvedRig
                    humanMotionProfile = resolvedProfile
                    skinColor = sampledMouth
                    leftEyeSkinColor = sampledLeftEye
                    rightEyeSkinColor = sampledRightEye
                    skinPaint.color = sampledMouth
                    updateLayoutBounds(width, height)
                    invalidate()
                }
            }
        }.apply {
            name = "CharacterBitmapLoader"
            isDaemon = true
            start()
        }
    }

    private fun sampleFaceColors(bmp: Bitmap, rigCfg: CharacterRigConfig) {
        val mouthTone = sampleRegionSkinColor(bmp, rigCfg.mouthX, rigCfg.mouthY, 0, Color.rgb(245, 212, 188))
        skinColor = mouthTone
        skinPaint.color = mouthTone
        val eyelidDy = maxOf(0.014f, rigCfg.eyeH * 1.15f)
        leftEyeSkinColor = sampleRegionSkinColor(bmp, rigCfg.eyeLeftX, rigCfg.eyeLeftY - eyelidDy, 0, mouthTone)
        rightEyeSkinColor = sampleRegionSkinColor(bmp, rigCfg.eyeRightX, rigCfg.eyeRightY - eyelidDy, 0, mouthTone)
    }

    private fun sampleRegionSkinColor(bmp: Bitmap, normX: Float, normY: Float, innerSkipPx: Int, fallback: Int): Int {
        val cx = (normX.coerceIn(0f, 1f) * bmp.width).toInt().coerceIn(0, bmp.width - 1)
        val cy = (normY.coerceIn(0f, 1f) * bmp.height).toInt().coerceIn(0, bmp.height - 1)
        var rSum = 0; var gSum = 0; var bSum = 0; var cnt = 0
        for (dy in -10..12) {
            for (dx in -12..12) {
                if (innerSkipPx >= 0 && abs(dx) <= 3 + innerSkipPx && abs(dy) <= 2 + innerSkipPx) continue
                val px = (cx + dx).coerceIn(0, bmp.width - 1)
                val py = (cy + dy).coerceIn(0, bmp.height - 1)
                val p = bmp.getPixel(px, py)
                val a = Color.alpha(p)
                val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
                val nearBlack = r < 18 && g < 18 && b < 18
                val nearWhite = r > 246 && g > 246 && b > 246
                if (a > 200 && !nearBlack && !nearWhite) {
                    rSum += r; gSum += g; bSum += b; cnt++
                }
            }
        }
        return if (cnt > 0) Color.rgb(rSum / cnt, gSum / cnt, bSum / cnt) else fallback
    }

    fun setAvatarState(newState: AvatarState) {
        if (state != newState) {
            state = newState
            if (newState != AvatarState.SPEAKING) {
                targetAmp = 0f
                targetBass = 0f
                targetMid = 0f
                targetHigh = 0f
                targetViseme = MouthViseme.SIL
                targetVisemeIntensity = 0f
            }
        }
    }

    fun setExpression(newExp: CharacterExpression) {
        val supported = capabilities.supportedExpressions
        expression = if (supported.isEmpty()) {
            CharacterExpression.NEUTRAL
        } else if (newExp in supported) {
            newExp
        } else {
            CharacterExpression.NEUTRAL.takeIf { it in supported } ?: supported.first()
        }
    }

    fun setVisemeFrame(frame: VisemeFrame) {
        if (!capabilities.supportsLipSync || !customization.lipSyncEnabled) {
            targetViseme = MouthViseme.SIL
            targetVisemeIntensity = 0f
            return
        }
        targetViseme = frame.viseme
        targetVisemeIntensity = frame.intensity.coerceIn(0f, 1f)
        targetAmp = max(targetAmp * 0.4f, frame.intensity).coerceIn(0f, 1f)
        targetBass = frame.bass.coerceIn(0f, 1f)
        targetMid = frame.mid.coerceIn(0f, 1f)
        targetHigh = frame.high.coerceIn(0f, 1f)
        if (frame.pitchHz > 0f) targetPitch = frame.pitchHz
    }

    fun setAudioData(amp: Float, pitchHz: Float, bass: Float, mid: Float, high: Float) {
        val cleanAmp = amp.coerceIn(0f, 1f)
        // Never allow silent mic/stream idle packets to clobber active TTS/MP3 viseme lip movement
        if (cleanAmp < 0.02f && targetViseme != MouthViseme.SIL && targetVisemeIntensity > 0.02f) {
            return
        }
        targetAmp = cleanAmp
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
        if (visibility == VISIBLE && windowVisibility == VISIBLE && isAttached && !isAnimPaused) {
            startLoop()
        } else {
            stopLoop()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && this.visibility == VISIBLE && isAttached && !isAnimPaused) {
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
        if (!choreographerPosted || !isAttached || isAnimPaused || visibility != VISIBLE || windowVisibility != VISIBLE) {
            choreographerPosted = false
            return
        }
        val isActive = state != AvatarState.IDLE || blinkStartMs != 0L || mouthOpen > 0.004f || smoothAmp > 0.004f || showCalibrationOverlay
        if (!isActive && isLowRamDevice) {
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
        if (viewW <= 0 || viewH <= 0) return
        val effectiveW = if (bmpW > 0) bmpW else viewW
        val effectiveH = if (bmpH > 0) bmpH else viewH

        val metrics = AvatarPositionController.computeLayout(
            viewW = viewW,
            viewH = viewH,
            bmpW = effectiveW,
            bmpH = effectiveH,
            scale = customization.scale,
            offsetXNorm = customization.offsetXNorm,
            offsetYNorm = customization.offsetYNorm
        )
        lastLayoutMetrics = metrics
        layoutScale = metrics.layoutScale
        layoutW = metrics.layoutW
        layoutH = metrics.layoutH
        layoutLeft = metrics.layoutLeft
        layoutTop = metrics.layoutTop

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
        cachedAuraCx = -1f
    }

    private fun sampleMeshPoint(nx: Float, ny: Float): Pair<Float, Float> {
        val fx = nx.coerceIn(0f, 1f) * MESH_COLS
        val fy = ny.coerceIn(0f, 1f) * MESH_ROWS
        val c0 = fx.toInt().coerceIn(0, MESH_COLS - 1)
        val r0 = fy.toInt().coerceIn(0, MESH_ROWS - 1)
        val c1 = c0 + 1
        val r1 = r0 + 1
        val tx = (fx - c0).coerceIn(0f, 1f)
        val ty = (fy - r0).coerceIn(0f, 1f)

        val stride = MESH_COLS + 1
        val i00 = (r0 * stride + c0) * 2
        val i10 = (r0 * stride + c1) * 2
        val i01 = (r1 * stride + c0) * 2
        val i11 = (r1 * stride + c1) * 2

        val topX = drawVerts[i00] + (drawVerts[i10] - drawVerts[i00]) * tx
        val botX = drawVerts[i01] + (drawVerts[i11] - drawVerts[i01]) * tx
        val px = topX + (botX - topX) * ty

        val topY = drawVerts[i00 + 1] + (drawVerts[i10 + 1] - drawVerts[i00 + 1]) * tx
        val botY = drawVerts[i01 + 1] + (drawVerts[i11 + 1] - drawVerts[i01 + 1]) * tx
        val py = topY + (botY - topY) * ty
        return px to py
    }

    private fun stepSimulation() {
        val now = SystemClock.uptimeMillis()
        val rawDt = ((now - lastFrameMs).coerceIn(8L, 64L)) / 1000f
        lastFrameMs = now
        val dt = rawDt * customization.animSpeed.coerceIn(0.4f, 2.2f)
        simTimeSec += dt
        val t = simTimeSec

        val transitionFactor = (rawDt * (1000f / customization.transitionMs.coerceIn(60, 600))).coerceIn(0.12f, 0.85f)

        // 1. Audio + Viseme smoothing
        val isSpeaking = state == AvatarState.SPEAKING
        val lipAllowed = capabilities.supportsLipSync && customization.lipSyncEnabled
        val tgtAmp = if (isSpeaking) targetAmp else if (state == AvatarState.LISTENING) targetAmp * 0.12f else 0f
        val atk = if (tgtAmp > smoothAmp) min(0.85f, transitionFactor * 1.4f) else transitionFactor * 0.85f
        smoothAmp += (tgtAmp - smoothAmp) * atk
        smoothBass += ((if (isSpeaking) targetBass else 0f) - smoothBass) * 0.45f
        smoothMid += ((if (isSpeaking) targetMid else 0f) - smoothMid) * 0.48f
        smoothHigh += ((if (isSpeaking) targetHigh else 0f) - smoothHigh) * 0.50f

        val tgtMouthOpen = if (isSpeaking && lipAllowed) {
            if (targetViseme != MouthViseme.SIL && targetVisemeIntensity > 0.02f) {
                (targetViseme.openAmount * (0.54f + targetVisemeIntensity * 0.62f) * customization.lipSyncSensitivity)
                    .coerceIn(0.10f, 1.0f)
            } else {
                if (smoothAmp > speechPeakEnv) speechPeakEnv += (smoothAmp - speechPeakEnv) * 0.28f
                else speechPeakEnv = max(0.28f, speechPeakEnv * 0.992f)
                if (smoothAmp < speechFloorEnv) speechFloorEnv += (smoothAmp - speechFloorEnv) * 0.25f
                else speechFloorEnv += (smoothAmp - speechFloorEnv) * 0.025f
                val span = max(0.14f, speechPeakEnv - speechFloorEnv * 0.6f)
                val normAmp = ((smoothAmp - speechFloorEnv * 0.45f) / span).coerceIn(0f, 1.05f)
                val vowelBoost = (smoothMid * 0.45f + smoothBass * 0.35f - smoothHigh * 0.24f).coerceIn(-0.20f, 0.32f)
                val raw = (normAmp * 0.84f + vowelBoost) * customization.lipSyncSensitivity
                // Keep natural speech articulation alive throughout SPEAKING state even on soft TTS/PCM passages;
                // closes cleanly to 0f the instant state transitions out of SPEAKING.
                val cadenceFloor = 0.12f + 0.14f * abs(sin(t * 11.5f))
                if (smoothAmp >= 0.015f) max(raw, cadenceFloor).coerceIn(0f, 0.98f) else cadenceFloor
            }
        } else {
            speechPeakEnv = 0.45f
            speechFloorEnv = 0.04f
            0f
        }
        mouthOpen += (tgtMouthOpen - mouthOpen) * (if (tgtMouthOpen > mouthOpen) 0.72f else 0.58f)

        val tgtSpread = if (isSpeaking && lipAllowed) {
            if (targetViseme != MouthViseme.SIL) targetViseme.widthSpread
            else (0.45f + smoothHigh * 0.55f - smoothBass * 0.30f).coerceIn(0.18f, 1f)
        } else 0.5f
        mouthSpread += (tgtSpread - mouthSpread) * 0.36f

        val tgtRound = if (isSpeaking && lipAllowed) {
            if (targetViseme != MouthViseme.SIL) targetViseme.roundness
            else (smoothBass * 0.65f - smoothHigh * 0.45f).coerceIn(0f, 0.9f)
        } else 0f
        mouthRound += (tgtRound - mouthRound) * 0.34f

        // 2. Expressions -> Eyebrows & Blush
        val expBrowBoost = when (expression) {
            CharacterExpression.SURPRISED -> 0.85f
            CharacterExpression.EXCITED -> 0.68f
            CharacterExpression.HAPPY -> 0.40f
            CharacterExpression.LISTENING -> 0.30f
            CharacterExpression.CONFUSED -> 0.25f
            CharacterExpression.THINKING -> -0.15f
            CharacterExpression.SAD -> -0.25f
            CharacterExpression.NEUTRAL -> 0f
        }
        val tgtBrow = when (state) {
            AvatarState.SPEAKING -> (smoothAmp * 0.55f + ((targetPitch - 170f) / 600f).coerceIn(0f, 0.4f) + expBrowBoost * 0.4f).coerceIn(-0.3f, 1f)
            AvatarState.LISTENING -> (0.24f + 0.08f * sin(t * 1.8f) + expBrowBoost * 0.3f)
            AvatarState.THINKING -> -0.12f + 0.12f * sin(t * 2.2f)
            AvatarState.IDLE -> expBrowBoost * 0.65f
        }
        eyebrowLift += (tgtBrow - eyebrowLift) * 0.16f

        val tgtBlush = when (expression) {
            CharacterExpression.HAPPY -> 0.70f
            CharacterExpression.EXCITED -> 0.95f
            else -> 0f
        }
        blushAlpha += (tgtBlush - blushAlpha) * 0.10f

        val tgtFurrow = when (expression) {
            CharacterExpression.THINKING, CharacterExpression.CONFUSED -> 0.75f
            CharacterExpression.SAD -> 0.90f
            else -> 0f
        }
        browFurrow += (tgtFurrow - browFurrow) * 0.12f

        // 3. Natural Blinking (strictly gated by capability & customization toggle)
        if (capabilities.supportsBlinking && customization.blinkingEnabled) {
            if (now >= nextBlinkMs && blinkStartMs == 0L) blinkStartMs = now
            if (blinkStartMs != 0L) {
                val p = (now - blinkStartMs).toFloat() / 165f
                if (p >= 1f) {
                    blinkProgress = 0f
                    blinkStartMs = 0L
                    if (!doubleBlinkPending && Random.nextFloat() < 0.16f) {
                        doubleBlinkPending = true
                        nextBlinkMs = now + 130L
                    } else {
                        doubleBlinkPending = false
                        nextBlinkMs = now + 2200L + Random.nextLong(2900L)
                    }
                } else {
                    blinkProgress = if (p < 0.38f) (p / 0.38f) else max(0f, 1f - (p - 0.38f) / 0.62f)
                }
            }
        } else {
            blinkProgress = 0f
            blinkStartMs = 0L
        }

        // 4. Micro-Gaze (strictly gated by capability & customization toggle)
        if (capabilities.supportsGaze && customization.gazeEnabled) {
            if (now >= nextGazeMs) {
                when (state) {
                    AvatarState.SPEAKING -> {
                        targetGazeX = (Random.nextFloat() - 0.5f) * 0.45f
                        targetGazeY = (Random.nextFloat() - 0.5f) * 0.24f
                        nextGazeMs = now + 1300L + Random.nextLong(1500L)
                    }
                    AvatarState.THINKING -> {
                        targetGazeX = if (Random.nextBoolean()) 0.72f else -0.62f
                        targetGazeY = -0.58f
                        nextGazeMs = now + 1000L + Random.nextLong(1000L)
                    }
                    AvatarState.LISTENING -> {
                        targetGazeX = (Random.nextFloat() - 0.5f) * 0.25f
                        targetGazeY = -0.08f
                        nextGazeMs = now + 1800L + Random.nextLong(2000L)
                    }
                    AvatarState.IDLE -> {
                        targetGazeX = (Random.nextFloat() - 0.5f) * 0.80f
                        targetGazeY = (Random.nextFloat() - 0.5f) * 0.38f
                        nextGazeMs = now + 2100L + Random.nextLong(2400L)
                    }
                }
            }
            val gazeLerp = min(1f, rawDt * 8f)
            gazeX += (targetGazeX - gazeX) * gazeLerp
            gazeY += (targetGazeY - gazeY) * gazeLerp
        } else {
            gazeX = 0f
            gazeY = 0f
        }

        // 5. Biomechanical natural human kinematics (replaces unnatural wobbling/shaking/stretching)
        val stateScale = when (state) {
            AvatarState.SPEAKING -> customization.speakingIntensity
            AvatarState.LISTENING -> customization.listeningIntensity
            AvatarState.THINKING -> 1f
            AvatarState.IDLE -> customization.idleIntensity
        }.coerceIn(0f, 1.5f)

        val motionMode = when (state) {
            AvatarState.SPEAKING -> UniversalHumanMotionController.MotionMode.SPEAKING
            AvatarState.LISTENING -> UniversalHumanMotionController.MotionMode.LISTENING
            AvatarState.THINKING -> UniversalHumanMotionController.MotionMode.THINKING
            AvatarState.IDLE -> UniversalHumanMotionController.MotionMode.IDLE
        }

        UniversalHumanMotionController.sampleKinematics(
            timeSec = t,
            mode = motionMode,
            profile = humanMotionProfile,
            stateIntensity = stateScale,
            speechSmoothAmp = smoothAmp,
            speechSmoothBass = smoothBass,
            out = motionSample
        )

        val headDamp = min(1f, rawDt * 4.8f)
        headTiltDeg += (motionSample.targetHeadTiltDeg - headTiltDeg) * headDamp
        headShiftX += ((motionSample.targetHeadShiftXNorm * layoutW) - headShiftX) * headDamp
        headShiftY += ((motionSample.targetHeadShiftYNorm * layoutH) - headShiftY) * headDamp

        // 6. Advance floating sparkle particles
        if (customization.particlesEnabled && !isLowRamDevice) {
            for (p in particles) {
                p.ny += p.vy * rawDt * (1f + smoothAmp * 1.2f)
                p.nx += p.vx * rawDt + sin(t * 1.8f + p.phase) * 0.00045f
                if (p.ny < 0.05f || p.nx < 0.04f || p.nx > 0.96f) {
                    p.ny = 0.78f + Random.nextFloat() * 0.18f
                    p.nx = 0.22f + Random.nextFloat() * 0.56f
                }
            }
        }

        // 7. Deform mesh vertices cleanly for static portraits; live cutout frames carry their own dance motion
        if (spriteDrawingEnabled) {
            if (isVideoCutoutMode) {
                headTiltDeg = 0f
                headShiftX = 0f
                headShiftY = 0f
                System.arraycopy(baseVerts, 0, drawVerts, 0, drawVerts.size)
            } else {
                deformMesh()
            }
        }
    }

    private fun deformMesh() {
        if (layoutW <= 0f || layoutH <= 0f) return
        val w = layoutW
        val h = layoutH
        val spineX = rig.spineX
        val neckY = rig.neckY
        val profile = humanMotionProfile
        val pivotX = layoutLeft + spineX * w
        val pivotY = layoutTop + neckY * h
        val rad = headTiltDeg * (PI.toFloat() / 180f)
        val cosR = cos(rad)
        val sinR = sin(rad)

        val weightShiftPx = motionSample.weightShiftNorm * w
        val chestLiftPx = motionSample.chestLiftNorm * h
        val shoulderLiftPx = motionSample.shoulderLiftNorm * h
        val armRelaxPx = motionSample.armRelaxNorm * w
        val breezeFactor = motionSample.laminarBreezeFactor

        var idx = 0
        for (r in 0..MESH_ROWS) {
            val fy = r.toFloat() / MESH_ROWS
            val footPin = 1f - smoothStep(profile.anchorFootBottomNorm - 0.14f, profile.anchorFootBottomNorm, fy)

            // Smooth anatomical weight masks (no sharp creases, no liquid waves)
            val headWeight = 1f - smoothStep(neckY - 0.025f, neckY + 0.032f, fy)
            val chestWeightY = smoothStep(neckY - 0.01f, neckY + 0.055f, fy) *
                (1f - smoothStep(neckY + 0.26f, neckY + 0.44f, fy)) * footPin
            val shoulderWeightY = smoothStep(neckY - 0.01f, neckY + 0.045f, fy) *
                (1f - smoothStep(neckY + 0.10f, neckY + 0.20f, fy)) * footPin
            val armWeightY = smoothStep(neckY + 0.12f, neckY + 0.24f, fy) *
                (1f - smoothStep(neckY + 0.42f, neckY + 0.62f, fy)) * footPin

            val hairTipY = smoothStep(0.03f, neckY + 0.06f, fy) *
                (1f - smoothStep(neckY + 0.08f, neckY + 0.18f, fy))
            val clothHemY = smoothStep(neckY + 0.14f, neckY + 0.34f, fy) * footPin

            // Monotonic standing weight shift from anchored feet upward
            val rowWeightShiftX = weightShiftPx * (1f - fy * 0.88f) * footPin

            for (c in 0..MESH_COLS) {
                val fx = c.toFloat() / MESH_COLS
                val bx = baseVerts[idx]
                val by = baseVerts[idx + 1]
                val distFromSpine = abs(fx - spineX)
                val side = if (fx < spineX) -1f else 1f

                var dx = rowWeightShiftX
                var dy = 0f

                // 1. Rigid cervical head poise rotation around neck pivot
                if (headWeight > 0.001f) {
                    val rx = bx - pivotX
                    val ry = by - pivotY
                    val rotDx = (rx * cosR - ry * sinR) - rx + headShiftX
                    val rotDy = (rx * sinR + ry * cosR) - ry + headShiftY
                    dx += rotDx * headWeight
                    dy += rotDy * headWeight
                }

                // 2. Natural upper chest & gentle bilateral shoulder inhale rise (zero horizontal rubber stretching)
                if (chestWeightY > 0.001f) {
                    val coreChestMask = 1f - smoothStep(0.08f, 0.22f, distFromSpine)
                    dy += chestLiftPx * chestWeightY * coreChestMask
                }
                if (shoulderWeightY > 0.001f) {
                    val shoulderBandMask = smoothStep(0.04f, 0.11f, distFromSpine) * (1f - smoothStep(0.22f, 0.34f, distFromSpine))
                    dy += shoulderLiftPx * shoulderWeightY * shoulderBandMask
                }

                // 3. Minimal arm hang settle synchronized softly with breath (only where structure has outer arms)
                if (profile.armRelaxPendulumNorm > 0f && armWeightY > 0.001f) {
                    val armMask = smoothStep(0.14f, 0.23f, distFromSpine)
                    dx += armRelaxPx * side * armWeightY * armMask
                }

                // 4. Coherent laminar hair/cloth tip drape (zero spatial sine ripples / zero jelly effect)
                if (profile.supportsHairFlow && hairTipY > 0.001f) {
                    val outerHairMask = smoothStep(0.06f, 0.16f, distFromSpine)
                    dx += breezeFactor * (profile.hairTipSwayMaxNorm * w) * hairTipY * outerHairMask
                }
                if (profile.supportsClothDrape && clothHemY > 0.001f) {
                    val hemMask = smoothStep(0.10f, 0.24f, distFromSpine)
                    val hemLen = 0.25f + 0.75f * smoothStep(neckY + 0.20f, 0.84f, fy)
                    dx += breezeFactor * (profile.clothHemSwayMaxNorm * w) * clothHemY * hemMask * hemLen
                }

                drawVerts[idx] = bx + dx
                drawVerts[idx + 1] = by + dy
                idx += 2
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val wF = width.toFloat()
        val hF = height.toFloat()
        if (wF <= 0f || hF <= 0f) return

        // 1. Soft Neon Blue / Purple / Character Aura behind Character Stage
        drawLuminousAura(canvas, wF, hF)

        // 2. Rigged 2D Sprite Pass (if this template renders mesh sprite)
        if (spriteDrawingEnabled) {
            val bmp = bitmap
            if (bmp != null && !bmp.isRecycled && layoutW > 0f && layoutH > 0f) {
                val footY = layoutTop + layoutH * 0.965f
                val footCx = layoutLeft + layoutW * rig.spineX
                val shadowRx = layoutW * 0.24f
                val shadowRy = layoutH * 0.014f
                shadowPaint.shader = RadialGradient(
                    footCx, footY, shadowRx,
                    intArrayOf(Color.argb(42, 24, 30, 56), Color.argb(0, 24, 30, 56)),
                    floatArrayOf(0.15f, 1f),
                    Shader.TileMode.CLAMP
                )
                tempRect.set(footCx - shadowRx, footY - shadowRy, footCx + shadowRx, footY + shadowRy)
                canvas.drawOval(tempRect, shadowPaint)

                canvas.drawBitmapMesh(bmp, MESH_COLS, MESH_ROWS, drawVerts, 0, null, 0, bitmapPaint)

                // sampleMeshPoint(...) already returns vertices transformed by deformMesh() (headTiltDeg + headShift).
                // Drawing facial overlays directly without concatenating headMatrix eliminates double-transform drift.
                drawFacialOverlays(canvas)
            }
        }

        // 3. Subtle Floating Light Particles & Sparkles
        if (customization.particlesEnabled && !isLowRamDevice) {
            drawParticles(canvas, wF, hF)
        }
    }

    private fun drawLuminousAura(canvas: Canvas, wF: Float, hF: Float) {
        val intensity = customization.auraIntensity.coerceIn(0f, 1.5f)
        if (intensity <= 0.03f) return

        val baseColor = when (state) {
            AvatarState.LISTENING -> Color.parseColor("#10B981")
            AvatarState.THINKING -> Color.parseColor("#8B5CF6")
            AvatarState.SPEAKING -> parseSafeColor(customization.auraColorHex, Color.parseColor("#3B82F6"))
            AvatarState.IDLE -> parseSafeColor(customization.auraColorHex, Color.parseColor("#6366F1"))
        }

        val cx = wF * 0.5f + customization.offsetXNorm * wF
        val cy = hF * 0.44f + customization.offsetYNorm * hF
        val breath = sin(simTimeSec * 1.5f) * 0.05f
        val reactive = if (state == AvatarState.SPEAKING) smoothAmp * 0.18f else if (state == AvatarState.LISTENING) 0.07f else 0f
        val r = min(wF, hF) * (0.44f + breath + reactive)
        val alphaCenter = ((42 + (smoothAmp * 52f).toInt()) * intensity).toInt().coerceIn(0, 120)

        if (cachedAuraCx != cx || cachedAuraCy != cy || abs(cachedAuraR - r) > 4f || cachedAuraColor != baseColor || abs(cachedAuraAlpha - alphaCenter) > 4) {
            cachedAuraCx = cx
            cachedAuraCy = cy
            cachedAuraR = r
            cachedAuraColor = baseColor
            cachedAuraAlpha = alphaCenter
            val secondary = Color.parseColor("#A855F7")
            auraPaint.shader = RadialGradient(
                cx, cy, max(12f, r),
                intArrayOf(
                    Color.argb(alphaCenter, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor)),
                    Color.argb((alphaCenter * 0.55f).toInt(), Color.red(secondary), Color.green(secondary), Color.blue(secondary)),
                    Color.argb(0, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r, auraPaint)
    }

    private fun drawParticles(canvas: Canvas, wF: Float, hF: Float) {
        val baseColor = parseSafeColor(customization.auraColorHex, Color.parseColor("#3B82F6"))
        for (p in particles) {
            val shimmer = (0.35f + 0.65f * abs(sin(simTimeSec * 2.2f + p.phase)))
            val reactBoost = if (state == AvatarState.SPEAKING) 1f + smoothAmp * 0.6f else 1f
            val alpha = (shimmer * 145 * customization.auraIntensity * reactBoost).toInt().coerceIn(0, 210)
            if (alpha <= 5) continue
            particlePaint.color = if (p.warm) {
                Color.argb(alpha, 168, 85, 247)
            } else {
                Color.argb(alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
            }
            val px = p.nx * wF
            val py = p.ny * hF
            canvas.drawCircle(px, py, p.size * (0.8f + shimmer * 0.4f), particlePaint)
        }
    }

    private fun drawFacialOverlays(canvas: Canvas) {
        val ew = rig.eyeW * layoutW
        val eh = rig.eyeH * layoutH
        val dx = if (isVideoCutoutMode) videoCutoutHeadDx else 0f
        val dy = if (isVideoCutoutMode) videoCutoutHeadDy else 0f
        val (lx, ly) = sampleMeshPoint(rig.eyeLeftX + dx, rig.eyeLeftY + dy)
        val (rx, ry) = sampleMeshPoint(rig.eyeRightX + dx, rig.eyeRightY + dy)

        drawSingleEye(canvas, lx, ly, ew, eh, isLeft = true)
        drawSingleEye(canvas, rx, ry, ew, eh, isLeft = false)

        if (blushAlpha > 0.04f) {
            blushPaint.color = Color.argb((blushAlpha * 75).toInt().coerceIn(0, 85), 244, 114, 148)
            val cw = ew * 0.68f
            val ch = eh * 0.55f
            tempRect.set(lx - cw * 0.5f, ly + eh * 1.45f, lx + cw * 0.5f, ly + eh * 1.45f + ch)
            canvas.drawOval(tempRect, blushPaint)
            tempRect.set(rx - cw * 0.5f, ry + eh * 1.45f, rx + cw * 0.5f, ry + eh * 1.45f + ch)
            canvas.drawOval(tempRect, blushPaint)
        }

        if (rig.hasMouthOverlay && capabilities.supportsLipSync && customization.lipSyncEnabled) {
            drawMouthLipSync(canvas, dx, dy)
        }

        if (showCalibrationOverlay) {
            val (mx, my) = sampleMeshPoint(rig.mouthX + dx, rig.mouthY + dy)
            val rEye = max(5f, ew * 0.35f)
            calibPaint.color = Color.argb(230, 6, 182, 212)
            calibPaint.strokeWidth = max(2f, layoutW * 0.004f)
            canvas.drawCircle(lx, ly, rEye, calibPaint)
            canvas.drawCircle(rx, ry, rEye, calibPaint)

            val crossR = max(10f, rig.mouthW * layoutW * 0.55f)
            calibPaint.color = Color.argb(245, 16, 185, 129)
            calibPaint.strokeWidth = max(2.5f, layoutW * 0.005f)
            canvas.drawCircle(mx, my, crossR, calibPaint)
            canvas.drawLine(mx - crossR * 1.45f, my, mx + crossR * 1.45f, my, calibPaint)
            canvas.drawLine(mx, my - crossR * 1.45f, mx, my + crossR * 1.45f, calibPaint)
        }
    }

    private fun drawSingleEye(canvas: Canvas, cx: Float, cy: Float, ew: Float, eh: Float, isLeft: Boolean) {
        canvas.save()
        if (abs(headTiltDeg) > 0.05f) {
            canvas.rotate(headTiltDeg, cx, cy)
        }
        if (capabilities.supportsGaze && customization.gazeEnabled && blinkProgress < 0.7f && (abs(gazeX) > 0.02f || abs(gazeY) > 0.02f)) {
            val gx = cx + gazeX * ew * 0.09f
            val gy = cy + gazeY * eh * 0.16f
            canvas.drawCircle(gx, gy, ew * 0.11f, irisPaint)
            canvas.drawCircle(gx - ew * 0.045f, gy - eh * 0.12f, ew * 0.042f, eyeHighlightPaint)
        }

        val browShift = eyebrowLift - browFurrow * 0.35f
        if (abs(browShift) > 0.06f) {
            val browY = cy - eh * 1.4f - browShift * eh * 0.25f
            val tilt = browFurrow * eh * 0.22f * (if (isLeft) -1f else 1f)
            lashPaint.color = Color.argb(min(75, (abs(browShift) * 65).toInt()), 65, 45, 38)
            lashPaint.strokeWidth = max(1.1f, layoutW * 0.0024f)
            canvas.drawLine(cx - ew * 0.42f, browY - tilt, cx + ew * 0.42f, browY + tilt, lashPaint)
        }

        if (capabilities.supportsBlinking && customization.blinkingEnabled && blinkProgress > 0.02f) {
            val topY = cy - eh * 0.56f
            val coverH = eh * 1.46f * blinkProgress
            tempRect.set(cx - ew * 0.50f, topY, cx + ew * 0.50f, topY + coverH)
            skinPaint.color = if (isLeft) leftEyeSkinColor else rightEyeSkinColor
            canvas.drawRoundRect(tempRect, ew * 0.38f, eh * 0.42f, skinPaint)

            val lashY = topY + coverH
            lashPaint.color = Color.argb((195 + (blinkProgress * 45).toInt()).coerceIn(0, 240), 34, 24, 22)
            lashPaint.strokeWidth = max(1.25f, layoutW * 0.0036f)
            tempPath.reset()
            tempPath.moveTo(cx - ew * 0.48f, lashY - eh * 0.10f * (1f - blinkProgress))
            tempPath.quadTo(cx, lashY + eh * 0.22f * blinkProgress, cx + ew * 0.48f, lashY - eh * 0.08f * (1f - blinkProgress))
            canvas.drawPath(tempPath, lashPaint)
        }
        canvas.restore()
    }

    private fun drawMouthLipSync(canvas: Canvas, dxNorm: Float = 0f, dyNorm: Float = 0f) {
        if (mouthOpen < 0.03f) return

        val (mx, my) = sampleMeshPoint(rig.mouthX + dxNorm, rig.mouthY + dyNorm)

        canvas.save()
        if (abs(headTiltDeg) > 0.05f) {
            canvas.rotate(headTiltDeg, mx, my)
        }

        val widthScale = (0.72f + mouthSpread * 0.52f - mouthRound * 0.32f).coerceIn(0.46f, 1.15f)
        val mw = (rig.mouthW * layoutW * widthScale).coerceIn(layoutW * 0.018f, rig.mouthW * layoutW * 1.15f)
        val mh = (rig.mouthH * layoutH * (0.24f + mouthOpen * 0.94f)).coerceIn(layoutH * 0.005f, rig.mouthH * layoutH * 1.55f)

        skinPaint.color = skinColor
        val maskW = rig.mouthW * layoutW * 0.72f
        val maskH = rig.mouthH * layoutH * 0.60f
        tempRect.set(mx - maskW * 0.92f, my - maskH * 0.68f, mx + maskW * 0.96f, my + maskH * 0.65f + mh * 0.40f)
        canvas.drawOval(tempRect, skinPaint)

        if (mouthOpen > 0.25f) {
            mouthFillPaint.color = Color.argb((mouthOpen * 45).toInt().coerceIn(0, 52), 165, 118, 92)
            tempRect.set(mx - mw * 0.36f, my + mh * 0.85f, mx + mw * 0.36f, my + mh * 1.12f)
            canvas.drawOval(tempRect, mouthFillPaint)
        }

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

        canvas.save()
        canvas.clipPath(tempPath)
        if (targetViseme.teethVisible || mouthOpen > 0.18f) {
            mouthFillPaint.color = Color.rgb(246, 241, 236)
            tempRect.set(
                mx - mw * 0.42f,
                topLipY - mh * 0.08f,
                mx + mw * 0.42f,
                topLipY + mh * (0.28f + 0.08f * mouthSpread)
            )
            canvas.drawRoundRect(tempRect, mw * 0.08f, mh * 0.12f, mouthFillPaint)
        }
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
        canvas.restore()
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun parseSafeColor(hex: String, fallback: Int): Int {
        return try {
            Color.parseColor(hex.trim())
        } catch (_: Exception) {
            fallback
        }
    }
}
