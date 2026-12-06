package com.jarvis.assistant.ui.design

object HomeVisualMode {
    const val DEFAULT = "default"
    const val CHARACTER = "character"
    const val VIDEO = "video"
}

data class CharacterAnimProfile(
    val breatheScale: Float = 0.015f,
    val floatDp: Float = 6.0f,
    val speakBounceDp: Float = 5.5f,
    val listenTiltDeg: Float = 2.0f,
    val haloStyle: String = "golden_shockwave",
    val particles: Boolean = true
)

data class CharacterUiItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val imageAsset: String,
    val thumbnailAsset: String = "",
    val animationProfile: String = "toman_golden_aura",
    val accentColor: String = "#38BDF8",
    val secondaryColor: String = "#818CF8",
    val specialAbilityLabel: String = "Aura Burst",
    val stripWhiteBackground: Boolean = false
)

data class VideoUiItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val videoAsset: String,
    val thumbnailAsset: String = "",
    val accentColor: String = "#60A5FA",
    val defaultMuted: Boolean = true,
    val danceModeSupport: Boolean = false
)
