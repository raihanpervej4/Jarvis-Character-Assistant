package com.jarvis.assistant.ui.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RgbEdgePaletteTest {

    @Test
    fun allPresetsFormSeamlessClosedColorLoops() {
        for ((key, _) in RgbEdgePalette.ALL_PRESETS) {
            val colors = RgbEdgePalette.colorsForPreset(key)
            assertTrue("Preset $key should have >= 4 gradient stops", colors.size >= 4)
            assertEquals("Preset $key start/end colors must match for seamless loop", colors.first(), colors.last())
        }
    }
}
