package com.jarvis.assistant.nexus.shopping

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * JARVIS NEXUS — Real-Time Authorized Smart Shopping Research Engine.
 *
 * Uses ONLY real, verifiable live data sources:
 * 1) Gemini 2.5 Flash with native `google_search` Grounding (returning live Google Search results + real web URIs).
 * 2) Direct live e-commerce HTML search extraction across Amazon India, Flipkart, Croma, Myntra, Reliance Digital & official brand stores.
 *
 * Strictly prohibits generating synthetic products, fabricated prices, or fake reviews.
 */
object SmartShoppingResearchEngine {

    private const val TAG = "SmartShoppingResearch"
    private const val MODEL_GROUNDED = "gemini-2.5-flash"
    private const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(28, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    suspend fun research(
        query: ShoppingQuery,
        geminiApiKey: String,
        outputLanguage: String = "Hindi"
    ): ShoppingComparisonResult = withContext(Dispatchers.IO) {
        val candidates = mutableListOf<ShoppingCandidate>()
        var groundedAnalysisText = ""

        // 1. Live E-Commerce HTML Search across authorized public retail listings
        val htmlCandidates = fetchEcommerceHtmlCandidates(query)
        candidates.addAll(htmlCandidates)

        // 2. Gemini Google Search Grounding (verified live web search + real groundingChunks URIs)
        if (geminiApiKey.isNotBlank()) {
            val grounded = fetchGeminiSearchGroundedAnalysis(query, geminiApiKey, outputLanguage)
            if (grounded != null) {
                groundedAnalysisText = grounded.first
                candidates.addAll(grounded.second)
            }
        }

        val evaluated = ShoppingProductEvaluator.evaluateCandidates(query, candidates)
        evaluated.copy(groundedAnalysis = groundedAnalysisText)
    }

    private fun fetchGeminiSearchGroundedAnalysis(
        query: ShoppingQuery,
        apiKey: String,
        outputLanguage: String
    ): Pair<String, List<ShoppingCandidate>>? {
        val budgetNote = query.maxBudgetInr?.let { "Maximum budget: ₹$it INR." }.orEmpty()
        val platformNote = if (query.requestedPlatforms.isNotEmpty()) {
            "Prioritize checking: ${query.requestedPlatforms.joinToString(", ")}."
        } else {
            "Compare verified listings on Amazon India, Flipkart, Croma, Myntra, Reliance Digital, or official brand stores."
        }

        val prompt = """
You are JARVIS Smart Shopping Research Engine.
Search live web data for the user's shopping request: "${query.productQuery}".
$budgetNote
$platformNote

STRICT TRUTH RULES:
- Use ONLY verified facts, prices (in ₹), ratings, review insights, and specifications found in Google Search results right now.
- NEVER invent, guess, or fabricate any product, price, star rating, review count, or seller detail. If a value isn't clearly listed, explicitly say it is not specified.
- Cover:
  1. Top real product comparison (price, key specs, rating & customer review takeaways)
  2. Seller / platform reliability assessment
  3. Best Overall recommendation & Best Value for Money pick with natural reasoning.
- Write naturally in $outputLanguage cleanly without markdown tables or robotic filler.
        """.trimIndent()

        val bodyJson = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", prompt)))
            }))
            put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.3)
                put("maxOutputTokens", 700)
            })
        }

        val req = Request.Builder()
            .url("$GEMINI_BASE/$MODEL_GROUNDED:generateContent?key=${apiKey.trim()}")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Gemini shopping grounding returned HTTP ${resp.code}")
                    return null
                }
                val raw = resp.body?.string().orEmpty()
                val root = JSONObject(raw)
                val cand0 = root.optJSONArray("candidates")?.optJSONObject(0) ?: return null

                val parts = cand0.optJSONObject("content")?.optJSONArray("parts")
                val textSb = StringBuilder()
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val t = parts.optJSONObject(i)?.optString("text", "").orEmpty()
                        if (t.isNotBlank()) textSb.append(t)
                    }
                }

                val groundedList = mutableListOf<ShoppingCandidate>()
                val chunks = cand0.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
                if (chunks != null) {
                    for (i in 0 until chunks.length()) {
                        val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                        val uri = web.optString("uri", "").trim()
                        val title = web.optString("title", "").trim()
                        if (uri.startsWith("http") && title.isNotBlank()) {
                            val (platform, tier) = ShoppingProductEvaluator.classifyHost(uri)
                            groundedList += ShoppingCandidate(
                                title = title,
                                platform = platform,
                                sellerReliabilityTier = tier,
                                verifiedUrl = uri,
                                snippet = "Verified live Google Search grounding source"
                            )
                        }
                    }
                }
                textSb.toString().trim() to groundedList
            }
        } catch (e: Exception) {
            Log.w(TAG, "Gemini shopping grounding failed: ${e.message}")
            null
        }
    }

    private fun fetchEcommerceHtmlCandidates(query: ShoppingQuery): List<ShoppingCandidate> {
        val siteClause = when {
            query.requestedPlatforms.isNotEmpty() -> query.requestedPlatforms.joinToString(" OR ") {
                when (it) {
                    "Amazon India" -> "site:amazon.in"
                    "Flipkart" -> "site:flipkart.com"
                    "Myntra" -> "site:myntra.com"
                    "Croma" -> "site:croma.com"
                    "Reliance Digital" -> "site:reliancedigital.in"
                    "Tata CLiQ" -> "site:tatacliq.com"
                    else -> it
                }
            }
            else -> "site:amazon.in OR site:flipkart.com OR site:croma.com OR site:reliancedigital.in"
        }
        val budgetSuffix = query.maxBudgetInr?.let { " under $it" }.orEmpty()
        val searchTerm = "${query.productQuery}$budgetSuffix $siteClause"

        return runCatching {
            val encoded = URLEncoder.encode(searchTerm, "UTF-8")
            val req = Request.Builder()
                .url("https://html.duckduckgo.com/html/?q=$encoded")
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "en-IN,en;q=0.9")
                .build()
            client.newCall(req).execute().use { resp ->
                val html = resp.body?.string().orEmpty()
                parseDuckDuckGoShoppingResults(html)
            }
        }.getOrElse {
            Log.w(TAG, "HTML shopping search failed: ${it.message}")
            emptyList()
        }
    }

    internal fun parseDuckDuckGoShoppingResults(html: String): List<ShoppingCandidate> {
        val out = mutableListOf<ShoppingCandidate>()
        if (html.isBlank()) return out

        val linkPattern = Pattern.compile(
            "<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>",
            Pattern.DOTALL
        )
        val snippetPattern = Pattern.compile(
            "<a[^>]*class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</a>",
            Pattern.DOTALL
        )

        val links = mutableListOf<Pair<String, String>>()
        val linkMatcher = linkPattern.matcher(html)
        while (linkMatcher.find() && links.size < 8) {
            val rawHref = linkMatcher.group(1).orEmpty()
            val cleanTitle = stripHtml(linkMatcher.group(2).orEmpty())
            val resolvedUrl = unwrapDuckDuckGoHref(rawHref)
            if (resolvedUrl.startsWith("http") && cleanTitle.length >= 4) {
                links += resolvedUrl to cleanTitle
            }
        }

        val snippets = mutableListOf<String>()
        val snipMatcher = snippetPattern.matcher(html)
        while (snipMatcher.find() && snippets.size < 8) {
            snippets += stripHtml(snipMatcher.group(1).orEmpty())
        }

        links.forEachIndexed { idx, (url, title) ->
            val snippet = snippets.getOrNull(idx).orEmpty()
            val combinedText = "$title $snippet"
            val (platform, tier) = ShoppingProductEvaluator.classifyHost(url)
            val (priceNum, priceDisp) = ShoppingProductEvaluator.extractPriceInr(combinedText)
            val (rating, reviewCount) = ShoppingProductEvaluator.extractRatingAndReviews(combinedText)

            out += ShoppingCandidate(
                title = title,
                platform = platform,
                priceInr = priceNum,
                priceDisplay = priceDisp,
                rating = rating,
                reviewCount = reviewCount,
                specsSummary = snippet.take(160),
                sellerName = platform,
                sellerReliabilityTier = tier,
                verifiedUrl = url,
                snippet = snippet
            )
        }
        return out
    }

    private fun unwrapDuckDuckGoHref(rawHref: String): String {
        val decodedHtml = rawHref.replace("&amp;", "&")
        val uddgMatch = Regex("[?&]uddg=([^&]+)").find(decodedHtml)
        if (uddgMatch != null) {
            return runCatching { URLDecoder.decode(uddgMatch.groupValues[1], "UTF-8") }
                .getOrDefault(decodedHtml)
        }
        return if (decodedHtml.startsWith("//")) "https:$decodedHtml" else decodedHtml
    }

    private fun stripHtml(s: String): String {
        return s.replace(Regex("<[^>]*>"), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
