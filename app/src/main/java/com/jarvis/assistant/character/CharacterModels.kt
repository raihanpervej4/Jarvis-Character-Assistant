package com.jarvis.assistant.character

enum class CharacterRenderFormat {
    MESH_RIGGED_2D,
    ANIMATED_VIDEO,
    FRAME_SEQUENCE
}

enum class CharacterEngineState {
    IDLE,
    LISTENING,
    THINKING,
    PROCESSING,
    SPEAKING,
    HAPPY,
    ERROR
}

enum class CharacterExpression(val displayName: String) {
    NEUTRAL("Neutral"),
    HAPPY("Happy"),
    THINKING("Thinking"),
    LISTENING("Listening"),
    SURPRISED("Surprised"),
    EXCITED("Excited"),
    SAD("Sad"),
    CONFUSED("Confused")
}

/**
 * Standard 15-viseme alphabet compatible with Oculus / Live2D / Rhubarb phoneme mapping.
 */
enum class MouthViseme(
    val openAmount: Float,
    val widthSpread: Float,
    val roundness: Float,
    val teethVisible: Boolean
) {
    SIL(0.0f, 0.50f, 0.0f, false),
    PP(0.05f, 0.42f, 0.05f, false),   // p, b, m (pressed lips)
    FF(0.20f, 0.62f, 0.02f, true),    // f, v (upper teeth on lower lip)
    TH(0.32f, 0.56f, 0.08f, true),    // th, dh
    DD(0.36f, 0.54f, 0.10f, true),    // t, d, l
    KK(0.42f, 0.48f, 0.14f, true),    // k, g
    CH(0.38f, 0.44f, 0.34f, true),    // ch, j, sh
    SS(0.24f, 0.72f, 0.0f, true),     // s, z
    NN(0.28f, 0.52f, 0.05f, true),    // n, ng
    RR(0.35f, 0.46f, 0.30f, false),   // r
    AA(0.92f, 0.58f, 0.12f, true),    // a, ah (wide open jaw)
    EE(0.54f, 0.88f, 0.0f, true),     // e, eh, ay (wide horizontal)
    II(0.36f, 0.84f, 0.0f, true),     // i, ee
    OH(0.68f, 0.36f, 0.68f, false),   // o, aw
    OO(0.46f, 0.24f, 0.90f, false)    // u, oo, w (tight rounded)
}

data class VisemeFrame(
    val viseme: MouthViseme = MouthViseme.SIL,
    val intensity: Float = 0f,
    val bass: Float = 0f,
    val mid: Float = 0f,
    val high: Float = 0f,
    val pitchHz: Float = 180f,
    val timestampMs: Long = 0L
)

data class CharacterRigConfig(
    val spineX: Float = 0.50f,
    val neckY: Float = 0.18f,
    val eyeLeftX: Float = 0.465f,
    val eyeLeftY: Float = 0.125f,
    val eyeRightX: Float = 0.535f,
    val eyeRightY: Float = 0.125f,
    val eyeW: Float = 0.038f,
    val eyeH: Float = 0.014f,
    val mouthX: Float = 0.500f,
    val mouthY: Float = 0.155f,
    val mouthW: Float = 0.038f,
    val mouthH: Float = 0.013f,
    val hasHairPhysics: Boolean = true,
    val hasClothPhysics: Boolean = true,
    val hasBlinking: Boolean = true,
    val hasGaze: Boolean = true,
    val hasMouthOverlay: Boolean = true
)

data class CharacterCapabilities(
    val supportsLipSync: Boolean = true,
    val supportsIdleAnimation: Boolean = true,
    val supportsSpeakingAnimation: Boolean = true,
    val supportsListeningAnimation: Boolean = true,
    val supportsThinkingAnimation: Boolean = true,
    val supportsBlinking: Boolean = true,
    val supportsGaze: Boolean = true,
    val supportsHairPhysics: Boolean = true,
    val supportsClothPhysics: Boolean = true,
    val supportedExpressions: Set<CharacterExpression> = CharacterExpression.values().toSet(),
    val supportsScaleEdit: Boolean = true,
    val supportsPositionEdit: Boolean = true,
    val supportsSpeedEdit: Boolean = true,
    val supportsTransitionEdit: Boolean = true,
    val supportsSoundAssets: Boolean = false
)

enum class CharacterSourceType {
    ASSET,
    LOCAL_IMPORT
}

data class CharacterAnimationFiles(
    val baseDirOrAssetFolder: String,
    val previewFile: String = "",
    val spriteFile: String = "",
    val idleFile: String = "",
    val speakingFile: String = "",
    val listeningFile: String = "",
    val thinkingFile: String = "",
    val soundAssetFile: String = "",
    val expressionFiles: Map<CharacterExpression, String> = emptyMap(),
    val visemeFiles: Map<MouthViseme, String> = emptyMap(),
    val frameSequenceFiles: List<String> = emptyList()
)

data class CharacterCustomization(
    val customName: String = "",
    val customPreviewPath: String = "",
    val scale: Float = 1.0f,
    val offsetXNorm: Float = 0.0f,
    val offsetYNorm: Float = 0.0f,
    val animSpeed: Float = 1.0f,
    val idleIntensity: Float = 1.0f,
    val speakingIntensity: Float = 1.0f,
    val listeningIntensity: Float = 1.0f,
    val lipSyncSensitivity: Float = 1.0f,
    val transitionMs: Int = 220,
    val preferredExpression: CharacterExpression = CharacterExpression.NEUTRAL,
    val blinkingEnabled: Boolean = true,
    val gazeEnabled: Boolean = true,
    val hairPhysicsEnabled: Boolean = true,
    val clothPhysicsEnabled: Boolean = true,
    val lipSyncEnabled: Boolean = true,
    val auraColorHex: String = "#6366F1",
    val auraIntensity: Float = 0.85f,
    val particlesEnabled: Boolean = true,
    val calibratedRig: CharacterRigConfig? = null,
    val calibratedImageKey: String = "",
    val calibrationSource: String = "" // "", "auto", "manual"
)

data class CharacterTemplate(
    val id: String,
    val folderName: String,
    val sourceType: CharacterSourceType,
    val defaultName: String,
    val subtitle: String,
    val renderFormat: CharacterRenderFormat,
    val defaultAuraColorHex: String,
    val rig: CharacterRigConfig,
    val capabilities: CharacterCapabilities,
    val files: CharacterAnimationFiles,
    val customization: CharacterCustomization = CharacterCustomization(auraColorHex = defaultAuraColorHex),
    val validationWarnings: List<String> = emptyList()
) {
    val effectiveRig: CharacterRigConfig
        get() = customization.calibratedRig ?: rig

    val effectiveName: String
        get() = customization.customName.trim().ifBlank { defaultName }

    val effectiveAuraColorHex: String
        get() = customization.auraColorHex.trim().ifBlank { defaultAuraColorHex }
}
