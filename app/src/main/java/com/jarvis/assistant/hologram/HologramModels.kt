package com.jarvis.assistant.hologram

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

enum class HologramMeshType {
    HUMAN_DUMMY,
    ARC_REACTOR,
    ENGINEERING_TABLE,
    CUBE_CORE,
    CUSTOM_OBJ
}

enum class HologramMaterial {
    WIREFRAME,
    HOLOGRAM_SOLID,
    METALLIC
}

enum class HandGesture(val label: String) {
    NONE("TRACKING"),
    INDEX_POINT("INDEX POINT"),
    PINCH_GRAB("PINCH GRAB"),
    OPEN_PALM("OPEN PALM (MENU)"),
    TWO_HAND_SCALE("TWO-HAND SCALE"),
    HAND_ROTATE("HAND ROTATE"),
    SWIPE_LEFT("SWIPE PREV"),
    SWIPE_RIGHT("SWIPE NEXT"),
    FIST_RELEASE("FIST RELEASE")
}

data class HologramObject(
    val id: String,
    var name: String,
    var meshType: HologramMeshType,
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f,
    var rotX: Float = 15f,
    var rotY: Float = 25f,
    var scale: Float = 1f,
    var colorHex: String = "#00E5FF",
    var material: HologramMaterial = HologramMaterial.WIREFRAME,
    var layer: Int = 1,
    @Transient var customVertices: FloatArray? = null
)

data class InstalledHoloTool(
    val id: String,
    val name: String,
    val kind: String,
    var layer: Int = 1
)

data class TrackedHandState(
    val handedness: String,
    val landmarksNormalized: List<Pair<Float, Float>>,
    val indexTipX: Float,
    val indexTipY: Float,
    val palmX: Float,
    val palmY: Float,
    val gesture: HandGesture,
    val wristAngleDeg: Float
)

data class HandTrackingFrame(
    val hands: List<TrackedHandState>,
    val combinedGesture: HandGesture,
    val twoHandSpan: Float = 0f
)

sealed class HologramVoiceAction {
    data class CreateModel(val modelKind: String) : HologramVoiceAction()
    data class RotateObject(val degY: Float = 45f) : HologramVoiceAction()
    data class ZoomObject(val factor: Float) : HologramVoiceAction()
    data class MoveObject(val dx: Float, val dy: Float) : HologramVoiceAction()
    data class ChangeColor(val colorHex: String) : HologramVoiceAction()
    data class InstallTool(val toolName: String) : HologramVoiceAction()
    object SaveProject : HologramVoiceAction()
}

object HologramEventBus {
    private val _actions = MutableSharedFlow<HologramVoiceAction>(extraBufferCapacity = 16)
    val actions: SharedFlow<HologramVoiceAction> = _actions.asSharedFlow()

    fun emit(action: HologramVoiceAction) {
        _actions.tryEmit(action)
    }
}
