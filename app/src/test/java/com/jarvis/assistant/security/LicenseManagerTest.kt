package com.jarvis.assistant.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseManagerTest {

    @Test
    fun validatesTenMinuteKeysAndBlocksReuse() {
        val valid = LicenseManager.validateKeyForRedemption("ZM5CUS2X", emptySet())
        assertTrue(valid.success)
        assertEquals("TEN_MINUTES", valid.tier)

        val reused = LicenseManager.validateKeyForRedemption("zm5cus2x", setOf("ZM5CUS2X"))
        assertFalse(reused.success)
        assertEquals("ALREADY_USED", reused.tier)
    }

    @Test
    fun rejectsMalformedKeys() {
        val badKeys = listOf("", "ABC12345", "ZM5CUS2A", "AM5CUS2X", "Z123X", "Z12345678X")
        for (k in badKeys) {
            val res = LicenseManager.validateKeyForRedemption(k, emptySet())
            assertFalse("Expected invalid for '$k'", res.success)
            assertEquals("INVALID", res.tier)
        }
    }

    @Test
    fun acceptsLifetimeMasterKey() {
        val res = LicenseManager.validateKeyForRedemption("RAIHANOFFICIAL7", emptySet())
        assertTrue(res.success)
        assertEquals("LIFETIME", res.tier)
    }
}
