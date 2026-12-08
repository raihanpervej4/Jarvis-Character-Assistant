package com.jarvis.assistant.nexus.shopping

import com.jarvis.assistant.nexus.brain.NexusDetectedLanguage
import java.net.URI
import java.util.Locale

/**
 * Pure Kotlin shopping comparison, seller-reliability analyzer & formatter.
 * Works strictly from real fetched listings/snippets — NEVER invents fake products, prices, or ratings.
 */
object ShoppingProductEvaluator {

    private val OFFICIAL_BRAND_HOSTS = setOf(
        "apple.com", "samsung.com", "oneplus.in", "sony.co.in", "mi.com", "store.mi.com",
        "realme.com", "motorola.in", "vivo.com", "oppo.com", "iqoo.com", "nothing.tech",
        "hp.com", "dell.com", "lenovo.com", "asus.com", "boat-lifestyle.com", "jbl.com"
    )

    private val VERIFIED_MARKETPLACE_HOSTS = mapOf(
        "amazon.in" to "Amazon India",
        "amazon.com" to "Amazon",
        "flipkart.com" to "Flipkart",
        "myntra.com" to "Myntra",
        "croma.com" to "Croma",
        "reliancedigital.in" to "Reliance Digital",
        "tatacliq.com" to "Tata CLiQ",
        "ajio.com" to "AJIO",
        "nykaa.com" to "Nykaa",
        "vijaysales.com" to "Vijay Sales",
        "meesho.com" to "Meesho"
    )

    private val KNOWN_SPEC_REVIEW_HOSTS = mapOf(
        "gsmarena.com" to "GSMArena",
        "91mobiles.com" to "91mobiles",
        "smartprix.com" to "Smartprix",
        "gadgets360.com" to "Gadgets360",
        "digit.in" to "Digit"
    )

    fun classifyHost(url: String): Pair<String, SellerReliabilityTier> {
        val host = runCatching { URI(url).host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: "" }.getOrDefault("")
        if (host.isBlank()) return "Web" to SellerReliabilityTier.GENERAL_WEB_LISTING

        VERIFIED_MARKETPLACE_HOSTS.entries.firstOrNull { host == it.key || host.endsWith(".${it.key}") }?.let {
            return it.value to SellerReliabilityTier.VERIFIED_MARKETPLACE
        }
        if (OFFICIAL_BRAND_HOSTS.any { host == it || host.endsWith(".$it") }) {
            val brandName = host.substringBefore('.').replaceFirstChar { c -> c.uppercase() }
            return "$brandName Official" to SellerReliabilityTier.OFFICIAL_BRAND_STORE
        }
        KNOWN_SPEC_REVIEW_HOSTS.entries.firstOrNull { host == it.key || host.endsWith(".${it.key}") }?.let {
            return it.value to SellerReliabilityTier.KNOWN_TECH_REVIEW_OR_RETAILER
        }
        return host to SellerReliabilityTier.GENERAL_WEB_LISTING
    }

    fun extractPriceInr(text: String): Pair<Int?, String> {
        val m = Regex("(?:₹|Rs\\.?|INR)\\s*([0-9][0-9,]{2,7})", RegexOption.IGNORE_CASE).find(text)
            ?: return null to "Check verified link"
        val cleanNum = m.groupValues[1].replace(",", "").toIntOrNull()
            ?.takeIf { it in 50..5_000_000 }
            ?: return null to "Check verified link"
        return cleanNum to "₹${formatIndianCurrency(cleanNum)}"
    }

    fun extractRatingAndReviews(text: String): Pair<Double?, Int?> {
        val ratingMatch = Regex("\\b([1-5](?:\\.\\d)?)\\s*(?:/\\s*5|out\\s+of\\s+5|★|stars?)\\b", RegexOption.IGNORE_CASE).find(text)
            ?: Regex("(?:rating|rated)\\s*[:\\-]?\\s*([1-5](?:\\.\\d)?)", RegexOption.IGNORE_CASE).find(text)
        val rating = ratingMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it in 1.0..5.0 }

        val revMatch = Regex("\\b([0-9][0-9,]{0,6})\\s*(?:reviews|ratings)\\b", RegexOption.IGNORE_CASE).find(text)
        val reviews = revMatch?.groupValues?.getOrNull(1)?.replace(",", "")?.toIntOrNull()
        return rating to reviews
    }

    fun evaluateCandidates(
        query: ShoppingQuery,
        rawCandidates: List<ShoppingCandidate>
    ): ShoppingComparisonResult {
        if (rawCandidates.isEmpty()) {
            return ShoppingComparisonResult(
                success = false,
                query = query,
                candidates = emptyList(),
                errorMessage = "No verified live listings could be retrieved for '${query.productQuery}'."
            )
        }

        val deduped = rawCandidates
            .filter { it.verifiedUrl.startsWith("http", ignoreCase = true) && it.title.isNotBlank() }
            .distinctBy { it.verifiedUrl.substringBefore('?') }
            .take(8)

        if (deduped.isEmpty()) {
            return ShoppingComparisonResult(
                success = false,
                query = query,
                candidates = emptyList(),
                errorMessage = "Live search returned no verified direct product URLs."
            )
        }

        val queryTokens = query.productQuery.lowercase(Locale.ROOT)
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }
            .toSet()

        val pricedCandidates = deduped.map { it to scoreOverall(it, queryTokens) }
            .sortedByDescending { it.second }

        val bestOverall = pricedCandidates.firstOrNull()?.first

        val valuePool = deduped.filter { cand ->
            query.maxBudgetInr == null || cand.priceInr == null || cand.priceInr <= query.maxBudgetInr
        }.ifEmpty { deduped }

        val bestValue = valuePool
            .map { it to scoreValueForMoney(it, query.maxBudgetInr) }
            .maxByOrNull { it.second }
            ?.first

        return ShoppingComparisonResult(
            success = true,
            query = query,
            candidates = deduped,
            bestOverall = bestOverall,
            bestValueForMoney = bestValue,
            sourcesUsed = deduped.map { it.platform }.distinct()
        )
    }

    private fun scoreOverall(c: ShoppingCandidate, queryTokens: Set<String>): Double {
        val ratingScore = ((c.rating ?: 3.8) / 5.0) * 0.45
        val reviewScore = when {
            (c.reviewCount ?: 0) >= 500 -> 0.20
            (c.reviewCount ?: 0) >= 50 -> 0.14
            c.rating != null -> 0.08
            else -> 0.03
        }
        val sellerScore = c.sellerReliabilityTier.score * 0.25
        val titleLower = c.title.lowercase(Locale.ROOT)
        val matchRatio = if (queryTokens.isEmpty()) 0.5 else {
            queryTokens.count { titleLower.contains(it) }.toDouble() / queryTokens.size.toDouble()
        }
        return ratingScore + reviewScore + sellerScore + matchRatio * 0.10
    }

    private fun scoreValueForMoney(c: ShoppingCandidate, maxBudgetInr: Int?): Double {
        val quality = ((c.rating ?: 3.8) / 5.0) * 0.55 + c.sellerReliabilityTier.score * 0.30
        val budgetBonus = when {
            c.priceInr != null && maxBudgetInr != null && c.priceInr <= maxBudgetInr -> 0.25
            c.priceInr != null && maxBudgetInr != null && c.priceInr > maxBudgetInr -> -0.25
            else -> 0.0
        }
        val priceEfficiency = if (c.priceInr != null && c.priceInr > 0) {
            (1.0 / (1.0 + c.priceInr / 25000.0)) * 0.15
        } else 0.05
        return quality + budgetBonus + priceEfficiency
    }

    fun formatUserReply(result: ShoppingComparisonResult, outputLanguage: String): String {
        if (!result.success) {
            return when {
                outputLanguage.equals("Bengali", ignoreCase = true) ->
                    "দুঃখিত, এই মুহূর্তে রিয়েল শপিং ডেটা পাওয়া যায়নি (${result.errorMessage.orEmpty()})। অনুগ্রহ করে ইন্টারনেট বা Gemini API সংযোগ পরীক্ষা করুন।"
                outputLanguage.equals("English", ignoreCase = true) ->
                    "I couldn't retrieve verified live shopping results right now (${result.errorMessage.orEmpty()}). Please check your internet connection or API configuration."
                else ->
                    "क्षमा करें, अभी लाइव ई-कॉमर्स डेटा नहीं मिल सका (${result.errorMessage.orEmpty()})। कृपया इंटरनेट या Gemini API कनेक्शन जांचें—मैं बिना सत्यापित डेटा के नकली कीमत या रेटिंग नहीं दिखाता।"
            }
        }

        val sb = StringBuilder()
        if (result.groundedAnalysis.isNotBlank()) {
            sb.append(result.groundedAnalysis.trim()).append("\n\n")
        }

        result.bestOverall?.let { best ->
            val label = when {
                outputLanguage.equals("Bengali", ignoreCase = true) -> "সেরা পণ্য (Best Overall)"
                outputLanguage.equals("English", ignoreCase = true) -> "Best Overall Pick"
                else -> "सर्वश्रेष्ठ विकल्प (Best Overall)"
            }
            sb.append("$label: ${best.title} (${best.platform})\n")
            sb.append("- Price: ${best.priceDisplay}")
            if (best.rating != null) sb.append(" | Rating: ${best.rating}/5")
            if (best.reviewCount != null) sb.append(" (${best.reviewCount} reviews)")
            sb.append("\n- Seller Trust: ${best.sellerReliabilityTier.label}")
            sb.append("\n- Link: ${best.verifiedUrl}\n\n")
        }

        val value = result.bestValueForMoney
        if (value != null && value.verifiedUrl != result.bestOverall?.verifiedUrl) {
            val label = when {
                outputLanguage.equals("Bengali", ignoreCase = true) -> "সেরা ভ্যালু ফর মানি"
                outputLanguage.equals("English", ignoreCase = true) -> "Best Value for Money"
                else -> "बेस्ट वैल्यू फॉर मनी"
            }
            sb.append("$label: ${value.title} (${value.platform})\n")
            sb.append("- Price: ${value.priceDisplay}")
            if (value.rating != null) sb.append(" | Rating: ${value.rating}/5")
            sb.append("\n- Seller Trust: ${value.sellerReliabilityTier.label}")
            sb.append("\n- Link: ${value.verifiedUrl}\n\n")
        }

        val otherLinks = result.candidates.drop(2).take(3)
        if (otherLinks.isNotEmpty()) {
            sb.append(
                when {
                    outputLanguage.equals("Bengali", ignoreCase = true) -> "অন্যান্য ভেরিফায়েড লিংক:\n"
                    outputLanguage.equals("English", ignoreCase = true) -> "More Verified Options:\n"
                    else -> "अन्य सत्यापित विकल्प:\n"
                }
            )
            otherLinks.forEachIndexed { i, item ->
                sb.append("${i + 1}. ${item.title} (${item.platform} • ${item.priceDisplay}) -> ${item.verifiedUrl}\n")
            }
        }
        return sb.toString().trim()
    }

    private fun formatIndianCurrency(amount: Int): String {
        val s = amount.toString()
        if (s.length <= 3) return s
        val last3 = s.takeLast(3)
        val rest = s.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
        return "$rest,$last3"
    }
}
