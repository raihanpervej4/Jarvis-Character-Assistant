package com.jarvis.assistant.automation.social

import java.util.Locale

object OwnerSocialLinks {

    enum class SocialPlatform(
        val key: String,
        val displayName: String,
        val url: String,
        val preferredPackages: List<String>
    ) {
        TELEGRAM(
            key = "telegram",
            displayName = "Telegram",
            url = "https://t.me/raihanofficial7",
            preferredPackages = listOf(
                "org.telegram.messenger",
                "org.telegram.messenger.web",
                "org.thunderdog.challegram",
                "tw.nekomimi.nekogram"
            )
        ),
        YOUTUBE(
            key = "youtube",
            displayName = "YouTube",
            url = "https://youtube.com/@raihan.offical7",
            preferredPackages = listOf(
                "com.google.android.youtube",
                "app.revanced.android.youtube"
            )
        ),
        INSTAGRAM(
            key = "instagram",
            displayName = "Instagram",
            url = "https://www.instagram.com/raihan_official7",
            preferredPackages = listOf(
                "com.instagram.android",
                "com.instagram.lite"
            )
        )
    }

    fun fromKey(raw: String?): SocialPlatform? {
        val norm = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            norm.contains("telegram") || norm.contains("t.me/raihanofficial7") || norm == "tg" -> SocialPlatform.TELEGRAM
            norm.contains("youtube") || norm.contains("@raihan.offical7") || norm == "yt" -> SocialPlatform.YOUTUBE
            norm.contains("instagram") || norm.contains("insta") || norm.contains("raihan_official7") -> SocialPlatform.INSTAGRAM
            else -> null
        }
    }

    fun fromUrl(url: String?): SocialPlatform? {
        val norm = url?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            norm.contains("t.me/raihanofficial7") -> SocialPlatform.TELEGRAM
            norm.contains("youtube.com/@raihan.offical7") -> SocialPlatform.YOUTUBE
            norm.contains("instagram.com/raihan_official7") -> SocialPlatform.INSTAGRAM
            else -> null
        }
    }

    /**
     * Detects explicit Bengali, Hindi, Hinglish, and English voice/text commands
     * requesting the owner's official Telegram, YouTube, or Instagram channel/profile.
     * Returns null when the platform is ambiguous or when the request is a general
     * YouTube song/video search or messaging action.
     */
    fun detectCommandPlatform(input: String): SocialPlatform? {
        val norm = input.trim().lowercase(Locale.ROOT)
        if (norm.isBlank()) return null

        // Ignore media playback / messaging / unrelated searches
        if (norm.contains("play ") || norm.contains("chalao") || norm.contains("चलाओ") ||
            norm.contains("চালাও") || norm.contains("search ") || norm.contains("সার্চ") ||
            norm.contains("सर्च") || norm.contains("message ") || norm.contains("call ")
        ) {
            return null
        }

        val hasActionVerb = norm.contains("open") || norm.contains("show") || norm.contains("visit") ||
            norm.contains("khol") || norm.contains("khule") || norm.contains("খোল") ||
            norm.contains("খুলে") || norm.contains("ওপেন") || norm.contains("खोल") ||
            norm.contains("ओपन") || norm.contains("दिखा") || norm.contains("দেখা") ||
            norm.contains("go to") || norm.contains("jao") || norm.contains("যাও")

        val hasOwnerOrChannelHint = norm.contains("channel") || norm.contains("profile") ||
            norm.contains("page") || norm.contains("id") || norm.contains("account") ||
            norm.contains("creator") || norm.contains("owner") || norm.contains("developer") ||
            norm.contains("raihan") || norm.contains("my ") || norm.contains("your ") ||
            norm.contains("amar ") || norm.contains("আমার") || norm.contains("তোমার") ||
            norm.contains("বানিয়ে") || norm.contains("বানিয়ে") || norm.contains("তৈরি") ||
            norm.contains("mera ") || norm.contains("tumhare") || norm.contains("aapke") ||
            norm.contains("मेरा") || norm.contains("जिसने") || norm.contains("तुम्हें बनाया") ||
            norm.contains("तुम्हे बनाया") || norm.contains("चैनल") || norm.contains("চ্যানেল") ||
            norm.contains("প্রোফাইল") || norm.contains("प्रोफाइल")

        if (!hasActionVerb || !hasOwnerOrChannelHint) return null

        val mentionsTelegram = norm.contains("telegram") || norm.contains("টেলিগ্রাম") || norm.contains("टेलीग्राम")
        val mentionsYouTube = norm.contains("youtube") || norm.contains("ইউটিউব") || norm.contains("यूट्यूब")
        val mentionsInstagram = norm.contains("instagram") || norm.contains("insta") ||
            norm.contains("ইনস্টাগ্রাম") || norm.contains("ইনস্টা") ||
            norm.contains("इंस्टाग्राम") || norm.contains("इंस्टा")

        val count = listOf(mentionsTelegram, mentionsYouTube, mentionsInstagram).count { it }
        if (count != 1) return null

        return when {
            mentionsTelegram -> SocialPlatform.TELEGRAM
            mentionsYouTube -> SocialPlatform.YOUTUBE
            mentionsInstagram -> SocialPlatform.INSTAGRAM
            else -> null
        }
    }
}
