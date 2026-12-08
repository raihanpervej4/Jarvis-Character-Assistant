package com.jarvis.assistant.nexus.shopping

import com.jarvis.assistant.nexus.brain.NexusIntentAnalyzer
import java.util.Locale

/**
 * Recognizes natural-language shopping, product comparison, price, review, and recommendation
 * requests across Hindi, Bengali, and English without requiring any manual shopping toggle or mode.
 */
object SmartShoppingIntentDetector {

    private val NON_SHOPPING_EXCLUSIONS = listOf(
        "remember ", "forget ", "memory", "flashlight", "torch", "volume", "brightness",
        "lock phone", "unlock phone", "sheru bhai", "sing a song", "gana sunao", "gana gao",
        "gaan shonao", "change voice", "change language", "whatsapp message", "instagram",
        "call ", "phone call"
    )

    private val SHOPPING_ACTION_VERBS = listOf(
        "buy", "purchase", "shop", "order", "compare", "recommend", "suggest", "find",
        "price", "cost", "worth", "review", "reviews", "rating", "ratings", "specs", "specification",
        "best ", "top ", "under ", "below ", "budget ", "vs ", "versus",
        "khareed", "kharid", "khareedna", "kharidna", "lena hai", "kaun sa lena", "konsa lena",
        "keemat", "daam", "kitne ka", "sasta", "sabse accha", "sabse acha", "compare karo",
        "खरीद", "कीमत", "दाम", "बजट", "तुलना", "सबसे अच्छा",
        "kinbo", "kinte", "kena", "dam ", "daam ", "bhalo hobe", "konটা bhalo", "konta bhalo",
        "কিনব", "কিনতে", "দাম", "বাজেট", "তুলনা", "সবচেয়ে ভালো", "ভালো হবে"
    )

    private val PLATFORM_KEYWORDS = mapOf(
        "amazon" to "Amazon India",
        "flipkart" to "Flipkart",
        "myntra" to "Myntra",
        "croma" to "Croma",
        "meesho" to "Meesho",
        "reliance digital" to "Reliance Digital",
        "tata cliq" to "Tata CLiQ",
        "ajio" to "AJIO",
        "nykaa" to "Nykaa"
    )

    private val PRODUCT_NOUN_HINTS = listOf(
        "phone", "smartphone", "mobile", "laptop", "earbuds", "earphone", "headphone", "tws",
        "watch", "smartwatch", "tv", "television", "ac", "fridge", "refrigerator", "washing machine",
        "camera", "tablet", "ipad", "shoes", "sneakers", "shirt", "jacket", "kurta", "saree",
        "perfume", "monitor", "keyboard", "mouse", "mic", "microphone", "speaker", "powerbank",
        "power bank", "charger", "router", "ssd", "gpu", "graphics card", "chair", "desk",
        "product", "gadget", "gifts", "gift", "फोन", "मोबाइल", "लैपटॉप", "घड़ी", "जूते",
        "ফোন", "মোবাইল", "ল্যাপটপ", "ঘড়ি", "জুতো"
    )

    fun isShoppingRequest(input: String): Boolean {
        val clean = input.trim()
        if (clean.length < 4) return false
        val lower = clean.lowercase(Locale.ROOT)

        if (NON_SHOPPING_EXCLUSIONS.any { lower.contains(it) }) return false

        val hasPlatform = PLATFORM_KEYWORDS.keys.any { lower.contains(it) }
        val hasShoppingVerb = SHOPPING_ACTION_VERBS.any { lower.contains(it) }
        val hasProductNoun = PRODUCT_NOUN_HINTS.any { lower.contains(it) }
        val hasBudgetNumber = extractBudgetInr(clean) != null
        val isComparison = lower.contains(" vs ") || lower.contains(" versus ") ||
            lower.contains("compare") || lower.contains("तुलना") || lower.contains("তুলনা")

        return when {
            hasPlatform -> true
            isComparison && (hasProductNoun || hasShoppingVerb) -> true
            hasBudgetNumber && (hasProductNoun || hasShoppingVerb) -> true
            hasShoppingVerb && hasProductNoun -> true
            (lower.contains("best ") || lower.contains("sabse ") || lower.contains("সবচেয়ে ")) && hasProductNoun -> true
            else -> false
        }
    }

    fun detect(input: String): ShoppingQuery? {
        if (!isShoppingRequest(input)) return null
        val clean = input.trim()
        val lower = clean.lowercase(Locale.ROOT)
        val lang = NexusIntentAnalyzer.detectInputLanguage(clean)
        val budget = extractBudgetInr(clean)
        val platforms = PLATFORM_KEYWORDS.entries
            .filter { lower.contains(it.key) }
            .map { it.value }
            .distinct()
        val isComparison = lower.contains(" vs ") || lower.contains(" versus ") ||
            lower.contains("compare") || lower.contains("तुलना") || lower.contains("তুলনা")

        val strippedQuery = clean
            .replace(Regex("(?i)^(hey jarvis|jarvis|myra|please)?\\s*(find|search|compare|recommend|suggest|show me|tell me|mujhe|batao|btao|dhoondh|dhundo|amake|khujo|খুঁজে দাও|बताओ)\\s*"), "")
            .trim()
            .ifBlank { clean }

        return ShoppingQuery(
            rawQuery = clean,
            productQuery = strippedQuery,
            maxBudgetInr = budget,
            requestedPlatforms = platforms,
            isComparison = isComparison,
            detectedLanguage = lang
        )
    }

    fun extractBudgetInr(input: String): Int? {
        val kMatch = Regex("(?i)(?:under|below|within|budget|around|upto|ke\\s+andar|takar\\s+moddhe|के\\s+अंदर|টাকার\\s+মধ্যে|₹|rs\\.?|inr)?\\s*(\\d{1,3})\\s*k\\b").find(input)
        if (kMatch != null) {
            val base = kMatch.groupValues[1].toIntOrNull()
            if (base != null && base in 1..500) return base * 1000
        }

        val hajarMatch = Regex("(?i)(\\d{1,3})\\s*(?:hajar|hazaar|thousand|হাজার|हजार)").find(input)
        if (hajarMatch != null) {
            val base = hajarMatch.groupValues[1].toIntOrNull()
            if (base != null && base in 1..500) return base * 1000
        }

        val directMatch = Regex("(?:₹|rs\\.?|inr|under|below|within|budget|around|upto)\\s*([0-9][0-9,]{2,6})", RegexOption.IGNORE_CASE).find(input)
            ?: Regex("([0-9][0-9,]{2,6})\\s*(?:rupees|rs|inr|taka|ke\\s+andar|takar\\s+moddhe|টাকার\\s+মধ্যে|টাকা|रुपये|के\\s+अंदर|तक)", RegexOption.IGNORE_CASE).find(input)
        if (directMatch != null) {
            val num = directMatch.groupValues[1].replace(",", "").toIntOrNull()
            if (num != null && num in 100..10_000_000) return num
        }
        return null
    }
}
