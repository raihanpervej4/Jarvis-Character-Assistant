package com.jarvis.assistant.nexus.brain

import com.jarvis.assistant.data.model.GeminiConstants
import java.util.Locale

/**
 * Error Detection & Recovery Suggestion Engine for JARVIS NEXUS.
 * Translates runtime/API/permission/network issues into localized actionable recovery advice
 * while respecting permanent Hindi default (or explicit Bengali/English if active).
 */
object NexusErrorRecoveryEngine {

    fun diagnoseError(
        errorCode: String?,
        rawMessage: String,
        activeLanguage: String = GeminiConstants.DEFAULT_LANGUAGE
    ): RecoverySuggestion {
        val code = errorCode.orEmpty().uppercase(Locale.ROOT)
        val msg = rawMessage.lowercase(Locale.ROOT)
        val lang = activeLanguage.trim()

        return when {
            code == "API_KEY_MISSING" || msg.contains("api key is missing") -> RecoverySuggestion(
                errorCode = "API_KEY_MISSING",
                rootCause = "Gemini API Key is not configured.",
                localizedAdvice = pickLocalized(
                    lang,
                    hi = "सेटिंग्स में जाकर अपनी Gemini API Key जोड़ें। तब तक मैं ऑफलाइन मेमोरी और लोकल कमांड्स से आपकी मदद कर सकता हूं।",
                    bn = "সেটিংসে গিয়ে আপনার Gemini API Key যোগ করুন। ততক্ষণ আমি অফলাইন মেমোরি ও লোকাল কমান্ড দিয়ে সাহায্য করতে পারব।",
                    en = "Please configure your Gemini API key in Settings. Offline memory retrieval and local commands remain available."
                ),
                canFallbackOffline = true,
                suggestedActionLabel = "Open API Settings"
            )

            code == "API_KEY_INVALID" || msg.contains("api_key_invalid") || msg.contains("403") -> RecoverySuggestion(
                errorCode = "API_KEY_INVALID",
                rootCause = "Configured Gemini API key was rejected by Google AI.",
                localizedAdvice = pickLocalized(
                    lang,
                    hi = "आपकी Gemini API Key अमान्य दिख रही है। कृपया Settings → API Connection में नई वैध key डालें; ऑफलाइन मेमोरी अभी भी चालू है।",
                    bn = "আপনার Gemini API Key-টি সঠিক নয় বলে মনে হচ্ছে। অনুগ্রহ করে Settings থেকে বৈধ Key দিন; অফলাইন মেমোরি চালু আছে।",
                    en = "Your Gemini API key was rejected. Please update a valid key in API Settings; offline memory remains active."
                ),
                canFallbackOffline = true,
                suggestedActionLabel = "Verify API Key"
            )

            code == "RESOURCE_EXHAUSTED" || msg.contains("quota") || msg.contains("429") -> RecoverySuggestion(
                errorCode = "RESOURCE_EXHAUSTED",
                rootCause = "Gemini API quota or rate limit temporarily exceeded.",
                localizedAdvice = pickLocalized(
                    lang,
                    hi = "API लिमिट अभी पूरी हो गई है। कुछ सेकंड बाद फिर कोशिश करें या अभी ऑफलाइन मेमोरी और लोकल टूल्स का उपयोग करें।",
                    bn = "API কোটা সাময়িকভাবে শেষ হয়েছে। কিছুক্ষণ পরে আবার চেষ্টা করুন, বা এখন অফলাইন মেমোরি ব্যবহার করুন।",
                    en = "API rate limit reached temporarily. Retry shortly or use offline memory and local commands."
                ),
                canFallbackOffline = true,
                suggestedActionLabel = "Retry After Cooldown"
            )

            code.contains("NETWORK") || msg.contains("timeout") || msg.contains("unable to resolve host") || msg.contains("connect") -> RecoverySuggestion(
                errorCode = "NETWORK_UNAVAILABLE",
                rootCause = "Network connection to AI provider failed or timed out.",
                localizedAdvice = pickLocalized(
                    lang,
                    hi = "इंटरनेट कनेक्शन कमजोर या बंद है। Wi-Fi या मोबाइल डेटा जांचें; ऑफलाइन मेमोरी और लोकल कमांड्स काम कर रहे हैं।",
                    bn = "ইন্টারনেট সংযোগ পাওয়া যাচ্ছে না। নেটওয়ার্ক পরীক্ষা করুন; অফলাইন মেমোরি ও লোকাল কমান্ড চালু আছে।",
                    en = "Internet connection unavailable or timed out. Check your network; offline memory retrieval is still active."
                ),
                canFallbackOffline = true,
                suggestedActionLabel = "Check Network"
            )

            code.contains("PERMISSION") || msg.contains("accessibility") -> RecoverySuggestion(
                errorCode = "PERMISSION_REQUIRED",
                rootCause = "Required Android runtime or Accessibility permission is missing.",
                localizedAdvice = pickLocalized(
                    lang,
                    hi = "इस कार्य के लिए आवश्यक Android अनुमति या Accessibility सेवा बंद है। कृपया Authorizations में जाकर अनुमति दें।",
                    bn = "এই কাজটির জন্য প্রয়োজনীয় Android পারমিশন বা Accessibility বন্ধ আছে। অনুগ্রহ করে অনুমতি দিন।",
                    en = "Required Android permission or Accessibility Service is disabled. Please enable it in Authorizations."
                ),
                canFallbackOffline = false,
                suggestedActionLabel = "Grant Permissions"
            )

            else -> RecoverySuggestion(
                errorCode = code.ifBlank { "RUNTIME_ERROR" },
                rootCause = rawMessage.ifBlank { "Unexpected assistant execution error." },
                localizedAdvice = pickLocalized(
                    lang,
                    hi = "तकनीकी समस्या आई है। कृपया कमांड दोबारा बोलें या कनेक्शन जांचें; आपकी मेमोरी पूरी तरह सुरक्षित है।",
                    bn = "একটি প্রযুক্তিগত সমস্যা হয়েছে। অনুগ্রহ করে আবার বলুন বা সংযোগ দেখুন; আপনার মেমোরি সুরক্ষিত আছে।",
                    en = "A runtime issue occurred. Please retry the request or check connectivity; your memories remain safe."
                ),
                canFallbackOffline = true,
                suggestedActionLabel = "Retry"
            )
        }
    }

    private fun pickLocalized(lang: String, hi: String, bn: String, en: String): String {
        return when {
            lang.equals("Bengali", ignoreCase = true) -> bn
            lang.equals("English", ignoreCase = true) -> en
            else -> hi
        }
    }
}
