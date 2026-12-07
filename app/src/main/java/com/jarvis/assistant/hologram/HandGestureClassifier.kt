package com.jarvis.assistant.hologram

import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Classifies MediaPipe 21-landmark left/right hands into Tony Stark workspace gestures:
 * Index Point, Pinch Grab, Open Palm, Two-Hand Scale, Hand Rotation, Swipe, and Closed Fist.
 */
class HandGestureClassifier {

    var pinchThresholdNormalized: Float = 0.06f

    private var prevWristX: Float = -1f
    private var prevWristTimeMs: Long = 0L

    fun classify(result: HandLandmarkerResult): HandTrackingFrame {
        val allHands = result.landmarks()
        if (allHands.isNullOrEmpty()) {
            prevWristX = -1f
            return HandTrackingFrame(emptyList(), HandGesture.NONE, 0f)
        }

        val now = System.currentTimeMillis()
        val trackedList = ArrayList<TrackedHandState>(allHands.size)

        for (i in allHands.indices) {
            val lms = allHands[i]
            if (lms.size < 21) continue

            val handedness = result.handednesses()
                ?.getOrNull(i)
                ?.firstOrNull()
                ?.categoryName()
                ?: if (i == 0) "Right" else "Left"

            // Front camera preview is mirrored visually: invert X so hand overlay matches finger motion.
            val normPts = lms.map { (1f - it.x()) to it.y() }

            val wrist = normPts[0]
            val thumbTip = normPts[4]
            val indexTip = normPts[8]
            val indexPip = normPts[6]
            val middleMcp = normPts[9]
            val middleTip = normPts[12]
            val middlePip = normPts[10]
            val ringTip = normPts[16]
            val ringPip = normPts[14]
            val pinkyTip = normPts[20]
            val pinkyPip = normPts[18]

            val indexExt = dist(indexTip, wrist) > dist(indexPip, wrist) * 1.08f
            val middleExt = dist(middleTip, wrist) > dist(middlePip, wrist) * 1.08f
            val ringExt = dist(ringTip, wrist) > dist(ringPip, wrist) * 1.08f
            val pinkyExt = dist(pinkyTip, wrist) > dist(pinkyPip, wrist) * 1.08f
            val pinchDist = dist(thumbTip, indexTip)

            val wristAngle = Math.toDegrees(
                atan2((middleMcp.second - wrist.second).toDouble(), (middleMcp.first - wrist.first).toDouble())
            ).toFloat()

            var swipeGesture: HandGesture? = null
            if (i == 0 && prevWristX >= 0f) {
                val dt = (now - prevWristTimeMs).coerceAtLeast(16L)
                val vx = (wrist.first - prevWristX) / (dt / 1000f)
                if (dt < 260L && vx > 1.35f) swipeGesture = HandGesture.SWIPE_RIGHT
                else if (dt < 260L && vx < -1.35f) swipeGesture = HandGesture.SWIPE_LEFT
            }
            if (i == 0) {
                prevWristX = wrist.first
                prevWristTimeMs = now
            }

            val singleGesture = when {
                swipeGesture != null -> swipeGesture
                pinchDist < pinchThresholdNormalized -> HandGesture.PINCH_GRAB
                indexExt && middleExt && ringExt && pinkyExt -> HandGesture.OPEN_PALM
                !indexExt && !middleExt && !ringExt && !pinkyExt -> HandGesture.FIST_RELEASE
                indexExt && !middleExt && !ringExt && !pinkyExt -> HandGesture.INDEX_POINT
                indexExt && middleExt && !ringExt -> HandGesture.HAND_ROTATE
                else -> HandGesture.INDEX_POINT
            }

            trackedList.add(
                TrackedHandState(
                    handedness = handedness,
                    landmarksNormalized = normPts,
                    indexTipX = indexTip.first,
                    indexTipY = indexTip.second,
                    palmX = (wrist.first + middleMcp.first) * 0.5f,
                    palmY = (wrist.second + middleMcp.second) * 0.5f,
                    gesture = singleGesture,
                    wristAngleDeg = wristAngle
                )
            )
        }

        if (trackedList.size >= 2) {
            val h0 = trackedList[0]
            val h1 = trackedList[1]
            val span = hypot(h0.palmX - h1.palmX, h0.palmY - h1.palmY)
            return HandTrackingFrame(trackedList, HandGesture.TWO_HAND_SCALE, span)
        }

        return HandTrackingFrame(
            hands = trackedList,
            combinedGesture = trackedList.firstOrNull()?.gesture ?: HandGesture.NONE,
            twoHandSpan = 0f
        )
    }

    private fun dist(a: Pair<Float, Float>, b: Pair<Float, Float>): Float {
        return hypot(a.first - b.first, a.second - b.second)
    }
}
