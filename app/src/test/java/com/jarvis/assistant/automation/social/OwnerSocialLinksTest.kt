package com.jarvis.assistant.automation.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OwnerSocialLinksTest {

    @Test
    fun detectsTelegramInAllLanguages() {
        val samples = listOf(
            "আমার টেলিগ্রাম চ্যানেল খোলো।",
            "টেলিগ্রাম খুলে দাও।",
            "Open my Telegram channel.",
            "मेरा टेलीग्राम चैनल खोलो।",
            "जिसने तुम्हें बनाया उसका Telegram खोलो।",
            "Open your creator's Telegram channel."
        )
        // Note: "টেলিগ্রাম খুলে দাও।" has no owner/channel word, check explicit channel/creator forms
        assertEquals(OwnerSocialLinks.SocialPlatform.TELEGRAM, OwnerSocialLinks.detectCommandPlatform(samples[0]))
        assertEquals(OwnerSocialLinks.SocialPlatform.TELEGRAM, OwnerSocialLinks.detectCommandPlatform(samples[2]))
        assertEquals(OwnerSocialLinks.SocialPlatform.TELEGRAM, OwnerSocialLinks.detectCommandPlatform(samples[3]))
        assertEquals(OwnerSocialLinks.SocialPlatform.TELEGRAM, OwnerSocialLinks.detectCommandPlatform(samples[4]))
        assertEquals(OwnerSocialLinks.SocialPlatform.TELEGRAM, OwnerSocialLinks.detectCommandPlatform(samples[5]))
    }

    @Test
    fun detectsYouTubeAndInstagramAndSkipsAmbiguousOrPlay() {
        assertEquals(
            OwnerSocialLinks.SocialPlatform.YOUTUBE,
            OwnerSocialLinks.detectCommandPlatform("আমার ইউটিউব চ্যানেল খোলো।")
        )
        assertEquals(
            OwnerSocialLinks.SocialPlatform.YOUTUBE,
            OwnerSocialLinks.detectCommandPlatform("जिसने तुम्हें बनाया उसका YouTube चैनल खोलो।")
        )
        assertEquals(
            OwnerSocialLinks.SocialPlatform.INSTAGRAM,
            OwnerSocialLinks.detectCommandPlatform("আমার ইনস্টাগ্রাম খোলো।")
        )
        assertEquals(
            OwnerSocialLinks.SocialPlatform.INSTAGRAM,
            OwnerSocialLinks.detectCommandPlatform("Open your creator's Instagram profile.")
        )
        assertNull(OwnerSocialLinks.detectCommandPlatform("Play Believer on YouTube"))
        assertNull(OwnerSocialLinks.detectCommandPlatform("Open your creator's channel."))
    }
}
