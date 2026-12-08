package com.jarvis.assistant.character

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Universal Natural Human Idle & Expressive Motion Controller.
 *
 * Replaces artificial water/jelly grid waves and layered sinusoidal wobbles with
 * biomechanically grounded posture kinematics adapted to each character's actual
 * rig proportions (full-body, medium portrait, close-up bust, or video template):
 *
 * - Asymmetric human respiratory waveform (gentle inhale -> brief crest -> slow exhale -> calm rest pause)
 * - Subtle clavicle/ribcage lift without horizontal texture stretching
 * - Micro standing weight shift anchored cleanly at the feet/bottom edge
 * - Rigid cervical head articulation around `(spineX, neckY)` (zero shear or liquid wobble)
 * - Coherent low-amplitude laminar tip motion for optional hair/coat hems (zero spatial ripple waves)
 */
object UniversalHumanMotionController {

    enum class FramingArchetype {
        FULL_BODY,
        MEDIUM_PORTRAIT,
        CLOSEUP_BUST
    }

    enum class MotionMode {
        IDLE,
        LISTENING,
        THINKING,
        SPEAKING
    }

    data class HumanMotionProfile(
        val archetype: FramingArchetype,
        val weightShiftMaxNorm: Float,
        val breathChestRiseNorm: Float,
        val breathShoulderRiseNorm: Float,
        val armRelaxPendulumNorm: Float,
        val headTiltMaxDeg: Float,
        val headShiftXMaxNorm: Float,
        val headNodMaxNorm: Float,
        val hairTipSwayMaxNorm: Float,
        val clothHemSwayMaxNorm: Float,
        val supportsHairFlow: Boolean,
        val supportsClothDrape: Boolean,
        val anchorFootBottomNorm: Float
    )

    class MotionSample(
        var breath01: Float = 0f,
        var breathSigned: Float = 0f,
        var weightShiftNorm: Float = 0f,
        var targetHeadTiltDeg: Float = 0f,
        var targetHeadShiftXNorm: Float = 0f,
        var targetHeadShiftYNorm: Float = 0f,
        var chestLiftNorm: Float = 0f,
        var shoulderLiftNorm: Float = 0f,
        var armRelaxNorm: Float = 0f,
        var laminarBreezeFactor: Float = 0f
    )

    fun classifyArchetype(rig: CharacterRigConfig): FramingArchetype {
        val neckY = rig.neckY.coerceIn(0.08f, 0.90f)
        return when {
            neckY <= 0.21f -> FramingArchetype.FULL_BODY
            neckY <= 0.33f -> FramingArchetype.MEDIUM_PORTRAIT
            else -> FramingArchetype.CLOSEUP_BUST
        }
    }

    fun profileForTemplate(
        template: CharacterTemplate?,
        resolvedRig: CharacterRigConfig
    ): HumanMotionProfile {
        val rig = AvatarPositionController.sanitizeRig(resolvedRig)
        val archetype = classifyArchetype(rig)
        val caps = template?.capabilities
        val custom = template?.customization

        val hairAllowed = rig.hasHairPhysics &&
            (caps?.supportsHairPhysics ?: true) &&
            (custom?.hairPhysicsEnabled ?: true)
        val clothAllowed = rig.hasClothPhysics &&
            (caps?.supportsClothPhysics ?: true) &&
            (custom?.clothPhysicsEnabled ?: true) &&
            archetype != FramingArchetype.CLOSEUP_BUST

        return when (archetype) {
            FramingArchetype.FULL_BODY -> HumanMotionProfile(
                archetype = archetype,
                weightShiftMaxNorm = 0.0020f,
                breathChestRiseNorm = 0.0018f,
                breathShoulderRiseNorm = 0.0014f,
                armRelaxPendulumNorm = 0.0009f,
                headTiltMaxDeg = 0.72f,
                headShiftXMaxNorm = 0.0011f,
                headNodMaxNorm = 0.0009f,
                hairTipSwayMaxNorm = 0.0022f,
                clothHemSwayMaxNorm = 0.0025f,
                supportsHairFlow = hairAllowed,
                supportsClothDrape = clothAllowed,
                anchorFootBottomNorm = 0.96f
            )
            FramingArchetype.MEDIUM_PORTRAIT -> HumanMotionProfile(
                archetype = archetype,
                weightShiftMaxNorm = 0.0011f,
                breathChestRiseNorm = 0.0014f,
                breathShoulderRiseNorm = 0.0011f,
                armRelaxPendulumNorm = 0.0005f,
                headTiltMaxDeg = 0.60f,
                headShiftXMaxNorm = 0.0008f,
                headNodMaxNorm = 0.0007f,
                hairTipSwayMaxNorm = 0.0015f,
                clothHemSwayMaxNorm = 0.0014f,
                supportsHairFlow = hairAllowed,
                supportsClothDrape = clothAllowed,
                anchorFootBottomNorm = 0.95f
            )
            FramingArchetype.CLOSEUP_BUST -> HumanMotionProfile(
                archetype = archetype,
                weightShiftMaxNorm = 0.0006f,
                breathChestRiseNorm = 0.0010f,
                breathShoulderRiseNorm = 0.0009f,
                armRelaxPendulumNorm = 0.0f,
                headTiltMaxDeg = 0.48f,
                headShiftXMaxNorm = 0.0006f,
                headNodMaxNorm = 0.0006f,
                hairTipSwayMaxNorm = 0.0010f,
                clothHemSwayMaxNorm = 0.0f,
                supportsHairFlow = hairAllowed,
                supportsClothDrape = false,
                anchorFootBottomNorm = 0.94f
            )
        }
    }

    /**
     * Realistic asymmetric human breath waveform in [0f, 1f]:
     * smooth inhale (0.00..0.38), brief crest hold (0.38..0.46),
     * calm exhale (0.46..0.90), natural resting bottom pause (0.90..1.00).
     */
    fun humanBreath01(timeSec: Float, periodSec: Float = 4.35f): Float {
        val period = periodSec.coerceIn(2.0f, 7.0f)
        val raw = (timeSec / period) % 1f
        val u = if (raw < 0f) raw + 1f else raw
        return when {
            u < 0.38f -> {
                val p = u / 0.38f
                0.5f * (1f - cos(PI.toFloat() * p))
            }
            u < 0.46f -> 1.0f
            u < 0.90f -> {
                val p = (u - 0.46f) / 0.44f
                0.5f * (1f + cos(PI.toFloat() * p))
            }
            else -> 0f
        }.coerceIn(0f, 1f)
    }

    /**
     * Computes coherent single-frame human kinematics directly into [out] without heap allocations.
     */
    fun sampleKinematics(
        timeSec: Float,
        mode: MotionMode,
        profile: HumanMotionProfile,
        stateIntensity: Float,
        speechSmoothAmp: Float,
        speechSmoothBass: Float,
        out: MotionSample
    ) {
        val intensity = stateIntensity.coerceIn(0f, 1.5f)
        val breathPeriod = when (mode) {
            MotionMode.SPEAKING -> 3.45f
            MotionMode.LISTENING -> 4.10f
            MotionMode.THINKING -> 4.65f
            MotionMode.IDLE -> 4.40f
        }
        val b01 = humanBreath01(timeSec, breathPeriod)
        val bSigned = (b01 - 0.38f)

        // Slow, organic weight-transfer curve (~11.4s full posture shift, zero fast trembling)
        val slowShiftRaw = sin(timeSec * 0.55f) * 0.72f + sin(timeSec * 0.275f + 0.9f) * 0.28f
        val stanceShiftNorm = slowShiftRaw * profile.weightShiftMaxNorm * intensity

        // Natural head micro-poise & posture adjustment (calm dwell, subtle listening/thinking pose)
        val headTilt = intensity * when (mode) {
            MotionMode.SPEAKING -> {
                val voiceAccent = speechSmoothBass.coerceIn(0f, 1f) * 0.75f * sin(timeSec * 2.6f)
                (profile.headTiltMaxDeg * 1.15f) * sin(timeSec * 0.95f) + voiceAccent
            }
            MotionMode.LISTENING -> 1.10f + profile.headTiltMaxDeg * 0.70f * sin(timeSec * 0.62f)
            MotionMode.THINKING -> -1.45f + profile.headTiltMaxDeg * 0.50f * sin(timeSec * 0.48f)
            MotionMode.IDLE -> profile.headTiltMaxDeg * (sin(timeSec * 0.46f) * 0.75f + sin(timeSec * 0.23f + 1.3f) * 0.25f)
        }

        val headX = intensity * when (mode) {
            MotionMode.SPEAKING -> profile.headShiftXMaxNorm * (sin(timeSec * 0.95f) + 0.45f * speechSmoothAmp * sin(timeSec * 2.1f))
            MotionMode.LISTENING -> profile.headShiftXMaxNorm * 0.65f * sin(timeSec * 0.52f)
            MotionMode.THINKING -> profile.headShiftXMaxNorm * 0.45f * sin(timeSec * 0.42f)
            MotionMode.IDLE -> profile.headShiftXMaxNorm * sin(timeSec * 0.44f)
        }

        // Tiny cervical lift on inhalation + expressive dip when speaking emphasized syllables
        val speakNod = if (mode == MotionMode.SPEAKING) speechSmoothBass * profile.headNodMaxNorm * 1.35f else 0f
        val headY = intensity * (-b01 * profile.headNodMaxNorm + speakNod)

        // Laminar ambient air current for subtle long hair/coat hem movement (single gentle period, zero waves)
        val laminarBreeze = 0.45f * sin(timeSec * 0.85f) + 0.30f * cos(timeSec * 0.43f + 0.7f)

        out.breath01 = b01
        out.breathSigned = bSigned
        out.weightShiftNorm = stanceShiftNorm.coerceIn(-0.0032f, 0.0032f)
        out.targetHeadTiltDeg = headTilt.coerceIn(-2.6f, 2.6f)
        out.targetHeadShiftXNorm = headX.coerceIn(-0.0020f, 0.0020f)
        out.targetHeadShiftYNorm = headY.coerceIn(-0.0022f, 0.0022f)
        out.chestLiftNorm = -b01 * profile.breathChestRiseNorm * intensity
        out.shoulderLiftNorm = -b01 * profile.breathShoulderRiseNorm * intensity
        out.armRelaxNorm = (0.5f - b01) * profile.armRelaxPendulumNorm * intensity
        out.laminarBreezeFactor = laminarBreeze * intensity *
            (if (mode == MotionMode.SPEAKING) 1f + speechSmoothAmp * 0.22f else 1f)
    }

    fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
