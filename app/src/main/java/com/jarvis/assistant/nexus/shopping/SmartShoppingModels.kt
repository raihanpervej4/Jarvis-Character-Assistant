package com.jarvis.assistant.nexus.shopping

import com.jarvis.assistant.nexus.brain.NexusDetectedLanguage

enum class SellerReliabilityTier(val label: String, val score: Double) {
    OFFICIAL_BRAND_STORE("Official Brand Store (Highest Trust)", 0.96),
    VERIFIED_MARKETPLACE("Verified Major E-Commerce Platform", 0.88),
    KNOWN_TECH_REVIEW_OR_RETAILER("Established Retailer / Spec Source", 0.75),
    GENERAL_WEB_LISTING("Unverified Web Listing (Check Seller Rating)", 0.52)
}

data class ShoppingQuery(
    val rawQuery: String,
    val productQuery: String,
    val maxBudgetInr: Int? = null,
    val requestedPlatforms: List<String> = emptyList(),
    val isComparison: Boolean = false,
    val detectedLanguage: NexusDetectedLanguage = NexusDetectedLanguage.ENGLISH
)

data class ShoppingCandidate(
    val title: String,
    val platform: String,
    val priceInr: Int? = null,
    val priceDisplay: String = "Check verified link",
    val rating: Double? = null,
    val reviewCount: Int? = null,
    val specsSummary: String = "",
    val reviewSummary: String = "",
    val sellerName: String = "",
    val sellerReliabilityTier: SellerReliabilityTier = SellerReliabilityTier.GENERAL_WEB_LISTING,
    val verifiedUrl: String,
    val snippet: String = ""
)

data class ShoppingComparisonResult(
    val success: Boolean,
    val query: ShoppingQuery,
    val candidates: List<ShoppingCandidate>,
    val bestOverall: ShoppingCandidate? = null,
    val bestValueForMoney: ShoppingCandidate? = null,
    val groundedAnalysis: String = "",
    val sourcesUsed: List<String> = emptyList(),
    val errorMessage: String? = null
)
