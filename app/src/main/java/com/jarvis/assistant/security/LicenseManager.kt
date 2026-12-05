package com.jarvis.assistant.security

import com.jarvis.assistant.data.preferences.AppPreferences
import java.util.Locale

data class LicenseRedeemResult(
    val success: Boolean,
    val tier: String, // "LIFETIME", "TEN_MINUTES", "ALREADY_USED", "INVALID"
    val message: String
)

/**
 * Enforces the 1-minute free trial, single-use 10-minute license keys (8 chars: Z......X),
 * and the lifetime master unlock key (RAIHANOFFICIAL7).
 */
object LicenseManager {

    const val FREE_TRIAL_MILLIS = 60_000L // 1 minute free
    const val TEN_MINUTE_GRANT_MILLIS = 10 * 60_000L // 10 minutes per valid key
    const val MASTER_LIFETIME_CODE = "RAIHANOFFICIAL7"
    const val LICENSE_WEBSITE_URL = "https://key-perk-license-hub.lovable.app"
    const val LIMIT_EXPIRED_SPEECH =
        "Aapka limit khatam hua hai, aur baat karna hai toh license key lena padega."

    private val TEN_MIN_KEY_REGEX = Regex("^Z[A-Z0-9]{6}X$")

    fun isValidTenMinuteKeyFormat(rawKey: String): Boolean {
        val norm = rawKey.trim().uppercase(Locale.ROOT)
        return norm.length == 8 && TEN_MIN_KEY_REGEX.matches(norm)
    }

    fun isMasterLifetimeKey(rawKey: String): Boolean {
        return rawKey.trim().equals(MASTER_LIFETIME_CODE, ignoreCase = true)
    }

    fun validateKeyForRedemption(
        rawKey: String,
        usedKeys: Set<String>
    ): LicenseRedeemResult {
        val norm = rawKey.trim().uppercase(Locale.ROOT)
        if (norm.isBlank()) {
            return LicenseRedeemResult(
                success = false,
                tier = "INVALID",
                message = "Please enter a license key first."
            )
        }
        if (isMasterLifetimeKey(norm)) {
            return LicenseRedeemResult(
                success = true,
                tier = "LIFETIME",
                message = "Lifetime Free License activated! Ab aap unlimited baat kar sakte hain."
            )
        }
        if (!isValidTenMinuteKeyFormat(norm)) {
            return LicenseRedeemResult(
                success = false,
                tier = "INVALID",
                message = "Wrong license key! Sahi key 8 characters ki honi chahiye (Z se shuru aur X par khatam, jaise ZM5CUS2X)."
            )
        }
        val normalizedUsed = usedKeys.map { it.trim().uppercase(Locale.ROOT) }.toSet()
        if (norm in normalizedUsed) {
            return LicenseRedeemResult(
                success = false,
                tier = "ALREADY_USED",
                message = "Yeh license key pehle hi ek baar use ho chuki hai. Naya license key lijiye."
            )
        }
        return LicenseRedeemResult(
            success = true,
            tier = "TEN_MINUTES",
            message = "License key activated! Aapko 10 minutes talk time mil gaya hai."
        )
    }

    fun redeemKey(prefs: AppPreferences, rawKey: String): LicenseRedeemResult {
        val norm = rawKey.trim().uppercase(Locale.ROOT)
        val check = validateKeyForRedemption(norm, prefs.getUsedLicenseKeys())
        if (!check.success) return check

        when (check.tier) {
            "LIFETIME" -> {
                prefs.isLifetimeLicenseUnlocked = true
            }
            "TEN_MINUTES" -> {
                prefs.addUsedLicenseKey(norm)
                prefs.licenseRemainingMillis = prefs.licenseRemainingMillis + TEN_MINUTE_GRANT_MILLIS
            }
        }
        return check
    }

    fun hasAvailableTalkTime(prefs: AppPreferences): Boolean {
        return prefs.isLifetimeLicenseUnlocked || prefs.licenseRemainingMillis > 0L
    }

    /**
     * Deducts [elapsedMs] from remaining talk time and returns true if time is still left
     * (or lifetime is unlocked), false when the limit just hit 0.
     */
    fun consumeTalkTime(prefs: AppPreferences, elapsedMs: Long): Boolean {
        if (prefs.isLifetimeLicenseUnlocked) return true
        val current = prefs.licenseRemainingMillis
        if (current <= 0L) return false
        val updated = (current - elapsedMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        prefs.licenseRemainingMillis = updated
        return updated > 0L
    }

    fun formatRemainingLabel(prefs: AppPreferences): String {
        if (prefs.isLifetimeLicenseUnlocked) return "Lifetime Free Unlocked"
        val totalSec = (prefs.licenseRemainingMillis / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%d:%02d remaining", mins, secs)
    }
}
