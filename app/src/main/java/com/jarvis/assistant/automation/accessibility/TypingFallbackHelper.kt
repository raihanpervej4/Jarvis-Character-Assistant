package com.jarvis.assistant.automation.accessibility

import java.util.Locale

/**
 * Pure helper functions for reliable cross-app accessibility typing verification,
 * placeholder/hint detection, and safe URL/search bar routing.
 */
object TypingFallbackHelper {

    fun normalizeText(raw: String?): String =
        raw.orEmpty()
            .replace("\r\n", "\n")
            .replace('\u00A0', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

    /**
     * Checks whether the current field value represents the requested [expected] text,
     * handling OS newline normalization, auto-capitalization, and truncated preview fields.
     */
    fun isTextMatch(actual: String?, expected: String): Boolean {
        val normActual = normalizeText(actual)
        val normExpected = normalizeText(expected)
        if (normExpected.isEmpty()) return true
        if (normActual.isEmpty()) return false
        if (normActual.equals(normExpected, ignoreCase = true)) return true

        val prefixLen = minOf(normExpected.length, 16)
        if (prefixLen >= 3 && normActual.startsWith(normExpected.take(prefixLen), ignoreCase = true)) {
            return true
        }
        return false
    }

    /**
     * Returns true when [text] appears to only be an empty placeholder/hint label rather
     * than user-entered draft text.
     */
    fun isLikelyHintText(text: String?, hintText: String?, isShowingHintText: Boolean): Boolean {
        val raw = text.orEmpty()
        if (raw.isBlank()) return true
        if (isShowingHintText) return true
        val hint = hintText.orEmpty()
        if (hint.isNotBlank() && normalizeText(raw).equals(normalizeText(hint), ignoreCase = true)) {
            return true
        }
        return false
    }

    /**
     * Allows Chrome's address/NTP search box ONLY when the caller explicitly targets search/url
     * and NOT inside protected prompt web apps (Google Flow / AI Studio).
     */
    fun wantsUrlOrSearchBar(targetInputName: String?, isProtectedWebApp: Boolean): Boolean {
        if (isProtectedWebApp) return false
        val name = targetInputName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (name.isEmpty()) return false
        return name.contains("url") ||
            name.contains("address") ||
            name.contains("omnibox") ||
            name.contains("search or type") ||
            name == "search" ||
            name == "search bar"
    }
}
