package com.jarvis.assistant.ui.effects

/**
 * Color palettes and mode helpers for JARVIS RGB Screen Edge Lighting.
 * Each palette ends with its starting color so 360-degree SweepGradients loop seamlessly.
 */
object RgbEdgePalette {

    const val PRESET_RAINBOW = "rainbow"
    const val PRESET_CYBER_NEON = "cyber_neon"
    const val PRESET_APPLE_SIRI = "apple_siri"
    const val PRESET_SUNSET_FIRE = "sunset_fire"
    const val PRESET_EMERALD_AURA = "emerald_aura"

    const val MODE_ALWAYS = "always"
    const val MODE_VOICE_REACTIVE = "voice_reactive"
    const val MODE_VOICE_ONLY = "voice_only"

    val ALL_PRESETS = listOf(
        PRESET_RAINBOW to "Rainbow RGB",
        PRESET_APPLE_SIRI to "AI Iris Glow",
        PRESET_CYBER_NEON to "Cyber Neon",
        PRESET_SUNSET_FIRE to "Sunset Fire",
        PRESET_EMERALD_AURA to "Emerald Aura"
    )

    val ALL_MODES = listOf(
        MODE_ALWAYS to "Always On + Voice Reactive",
        MODE_VOICE_REACTIVE to "Bright on Voice • Soft Idle",
        MODE_VOICE_ONLY to "Only When Listening / Speaking"
    )

    fun colorsForPreset(preset: String): IntArray = when (preset) {
        PRESET_CYBER_NEON -> intArrayOf(
            0xFF00F0FF.toInt(), // Neon Cyan
            0xFF2979FF.toInt(), // Electric Blue
            0xFF7C4DFF.toInt(), // Violet
            0xFFFF00C8.toInt(), // Neon Pink
            0xFF00F0FF.toInt()
        )
        PRESET_APPLE_SIRI -> intArrayOf(
            0xFF38BDF8.toInt(), // Sky Blue
            0xFF818CF8.toInt(), // Indigo
            0xFFE879F9.toInt(), // Orchid Pink
            0xFFFB7185.toInt(), // Coral Rose
            0xFF34D399.toInt(), // Mint Glow
            0xFF38BDF8.toInt()
        )
        PRESET_SUNSET_FIRE -> intArrayOf(
            0xFFFF1744.toInt(), // Crimson
            0xFFFF6D00.toInt(), // Vivid Orange
            0xFFFFD600.toInt(), // Gold
            0xFFFF2E93.toInt(), // Hot Magenta
            0xFFFF1744.toInt()
        )
        PRESET_EMERALD_AURA -> intArrayOf(
            0xFF00E676.toInt(), // Neon Green
            0xFF1DE9B6.toInt(), // Teal Aqua
            0xFF00E5FF.toInt(), // Cyan
            0xFF69F0AE.toInt(), // Soft Mint
            0xFF00E676.toInt()
        )
        else -> intArrayOf(
            0xFFFF1744.toInt(), // Red
            0xFFFF9100.toInt(), // Orange
            0xFFFFEA00.toInt(), // Yellow
            0xFF00E676.toInt(), // Green
            0xFF00E5FF.toInt(), // Cyan
            0xFF2979FF.toInt(), // Blue
            0xFF7C4DFF.toInt(), // Violet
            0xFFFF2E93.toInt(), // Magenta
            0xFFFF1744.toInt()  // Red (seamless close)
        )
    }

    fun presetDisplayName(preset: String): String =
        ALL_PRESETS.firstOrNull { it.first == preset }?.second ?: "Rainbow RGB"
}
