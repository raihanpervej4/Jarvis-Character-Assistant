package com.jarvis.assistant.automation.accessibility

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypingFallbackHelperTest {

    @Test
    fun textMatchHandlesNewlinesWhitespaceCaseAndPrefixes() {
        assertTrue(TypingFallbackHelper.isTextMatch("Hello   Boss", "hello boss"))
        assertTrue(TypingFallbackHelper.isTextMatch("line one\r\nline two", "line one\nline two"))
        assertTrue(TypingFallbackHelper.isTextMatch("What do you want...", "What do you want to create today"))
        assertFalse(TypingFallbackHelper.isTextMatch("Message", "Hello Rakib"))
        assertFalse(TypingFallbackHelper.isTextMatch("", "Hello Rakib"))
    }

    @Test
    fun hintDetectionPreventsTreatingPlaceholdersAsUserDrafts() {
        assertTrue(TypingFallbackHelper.isLikelyHintText("Message", "Message", isShowingHintText = false))
        assertTrue(TypingFallbackHelper.isLikelyHintText("Ask Gemini", null, isShowingHintText = true))
        assertTrue(TypingFallbackHelper.isLikelyHintText("   ", "Type here", isShowingHintText = false))
        assertFalse(TypingFallbackHelper.isLikelyHintText("Haan bhai kaisa hai", "Message", isShowingHintText = false))
    }

    @Test
    fun urlBarAllowedOnlyForExplicitSearchOrUrlOutsideProtectedApps() {
        assertTrue(TypingFallbackHelper.wantsUrlOrSearchBar("Search", isProtectedWebApp = false))
        assertTrue(TypingFallbackHelper.wantsUrlOrSearchBar("Search or type web address", isProtectedWebApp = false))
        assertFalse(TypingFallbackHelper.wantsUrlOrSearchBar("Search", isProtectedWebApp = true))
        assertFalse(TypingFallbackHelper.wantsUrlOrSearchBar("What do you want to create", isProtectedWebApp = false))
    }
}
