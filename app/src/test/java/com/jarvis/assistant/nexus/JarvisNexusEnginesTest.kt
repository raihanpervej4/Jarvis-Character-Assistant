package com.jarvis.assistant.nexus

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import com.jarvis.assistant.data.memory.MemoryEntity
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.nexus.brain.ConfirmationDecision
import com.jarvis.assistant.nexus.brain.NexusAgentRole
import com.jarvis.assistant.nexus.brain.NexusConfirmationManager
import com.jarvis.assistant.nexus.brain.NexusDetectedLanguage
import com.jarvis.assistant.nexus.brain.NexusErrorRecoveryEngine
import com.jarvis.assistant.nexus.brain.NexusIntentAnalyzer
import com.jarvis.assistant.nexus.brain.NexusIntentType
import com.jarvis.assistant.nexus.brain.NexusTaskPlanner
import com.jarvis.assistant.nexus.brain.PendingSensitiveAction
import com.jarvis.assistant.nexus.memory.MemoryConsentManager
import com.jarvis.assistant.nexus.memory.MemoryImportanceRetriever
import com.jarvis.assistant.nexus.memory.MemorySimilarityAndDeduplicator
import com.jarvis.assistant.nexus.memory.SecureMemoryVault
import com.jarvis.assistant.nexus.memory.SensitiveInfoClassifier
import com.jarvis.assistant.nexus.memory.SensitivityClassification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisNexusEnginesTest {

    @Test
    fun memorySimilarity_detectsExactAndNearDuplicates() {
        val existing = listOf(
            MemoryEntity(
                id = 1,
                category = MemoryEntity.CATEGORY_PREFERENCES,
                key = "favorite_song",
                value = "Tadipaar",
                rawText = "User favorite song is Tadipaar"
            )
        )
        val duplicate = MemorySimilarityAndDeduplicator.findBestDuplicate(
            candidateRawText = "User's favorite song is Tadipaar",
            candidateKey = "favorite_song",
            candidateProject = "",
            existingMemories = existing
        )
        assertNotNull("Expected duplicate match", duplicate)
        assertEquals(1L, duplicate?.id)

        val distinct = MemorySimilarityAndDeduplicator.findBestDuplicate(
            candidateRawText = "User works on Android Kotlin robotics",
            candidateKey = "user_work",
            candidateProject = "",
            existingMemories = existing
        )
        assertNull("Unrelated fact should not match as duplicate", distinct)
    }

    @Test
    fun memoryRetriever_prioritizesProjectAndImportantActiveMemories() {
        val now = 1_700_000_000_000L
        val items = listOf(
            MemoryEntity(
                id = 1,
                category = MemoryEntity.CATEGORY_NOTES,
                key = "expired",
                value = "Old temp note",
                rawText = "Old temporary grocery note",
                timestamp = now - 10_000L,
                retentionPolicy = MemoryEntity.RETENTION_EXPIRABLE_7D,
                expiresAt = now - 1_000L,
                importanceScore = 10
            ),
            MemoryEntity(
                id = 2,
                category = MemoryEntity.CATEGORY_PROJECT,
                key = "nexus_arch",
                value = "JARVIS NEXUS uses Room and Brain Engine",
                rawText = "JARVIS NEXUS uses Room and Brain Engine",
                projectName = "JARVIS NEXUS",
                timestamp = now - 5_000L,
                importanceScore = 9
            ),
            MemoryEntity(
                id = 3,
                category = MemoryEntity.CATEGORY_NOTES,
                key = "coffee",
                value = "Likes black coffee",
                rawText = "User drinks coffee in morning",
                timestamp = now - 5_000L,
                importanceScore = 4
            )
        )

        val ranked = MemoryImportanceRetriever.retrieveRelevant(
            query = "How does Brain Engine store memory",
            memories = items,
            activeProject = "JARVIS NEXUS",
            maxResults = 5,
            nowMs = now
        )

        assertEquals(2, ranked.size)
        assertEquals(2L, ranked.first().memory.id)
        assertFalse(ranked.any { it.memory.id == 1L })
    }

    @Test
    fun memorySummarizer_buildsStructuredDigestAcrossCategoriesAndTurns() {
        val now = System.currentTimeMillis()
        val memories = listOf(
            MemoryEntity(
                id = 1,
                category = MemoryEntity.CATEGORY_PERSONAL,
                key = "creator",
                value = "Created by Raihan Sir",
                rawText = "Creator is Raihan Sir",
                timestamp = now
            ),
            MemoryEntity(
                id = 2,
                category = MemoryEntity.CATEGORY_PROJECT,
                key = "nexus",
                value = "Room offline support ready",
                rawText = "Room offline support ready",
                projectName = "JARVIS NEXUS",
                timestamp = now
            )
        )
        val turns = listOf(ChatTurn(userTranscript = "Summarize memory", jarvisResponse = "Summary ready"))
        val summary = MemoryImportanceRetriever.summarizeMemories(memories, turns, activeProject = "JARVIS NEXUS", nowMs = now)
        assertTrue(summary.contains("Active Project (JARVIS NEXUS)"))
        assertTrue(summary.contains("[Personal (1)]"))
        assertTrue(summary.contains("[Recent Context (1 turns)]"))
    }

    @Test
    fun sensitiveClassifierConsentAndSecureVault_protectSecretsUntilConfirmed() {
        val consentMgr = MemoryConsentManager()
        val proposal = consentMgr.proposeIfRequiresConsent("My bank UPI PIN is 482910", projectName = "")
        assertNotNull("Sensitive PIN must require explicit user consent", proposal)
        assertEquals(SensitivityClassification.HIGHLY_SENSITIVE, proposal?.sensitivityLevel)
        assertTrue(proposal?.maskedPreview?.contains("****") == true)
        assertTrue(consentMgr.hasPendingConsent())

        val normal = SensitiveInfoClassifier.classify("I enjoy listening to Hindi music")
        assertEquals(SensitivityClassification.STANDARD, normal)

        val vault = SecureMemoryVault.forUnitTests()
        val now = 1_700_000_000_000L
        vault.storeSecret("k1", "UPI PIN ****", "482910", expiresAt = now + 100_000L)
        vault.storeSecret("k_exp", "Expired OTP", "998877", expiresAt = now - 10L)

        assertNotNull(vault.readSecret("k1", nowMs = now))
        assertNull("Expired secret must not be returned", vault.readSecret("k_exp", nowMs = now))
    }

    @Test
    fun intentAnalyzerAndPlanner_handleHindiBengaliEnglishAndMultiStep() {
        assertEquals(NexusDetectedLanguage.HINDI, NexusIntentAnalyzer.detectInputLanguage("मेरा जन्मदिन याद रखना"))
        assertEquals(NexusDetectedLanguage.BENGALI, NexusIntentAnalyzer.detectInputLanguage("আমার নাম রাইহান মনে রেখো"))
        assertEquals(NexusDetectedLanguage.ENGLISH, NexusIntentAnalyzer.detectInputLanguage("Summarize my project notes"))

        val multiStepGoal = "Remember project JARVIS NEXUS uses Kotlin and open YouTube then send WhatsApp to Rahul"
        val intent = NexusIntentAnalyzer.classifyIntent(multiStepGoal)
        assertEquals(NexusIntentType.MULTI_STEP_WORKFLOW, intent)

        val plan = NexusTaskPlanner.buildExecutionPlan(
            goal = multiStepGoal,
            intentType = intent,
            detectedLanguage = NexusDetectedLanguage.ENGLISH,
            activeProject = "JARVIS NEXUS"
        )
        assertTrue(plan.isMultiStep)
        assertTrue(plan.steps.any { it.agentRole == NexusAgentRole.MEMORY_AGENT })
        assertTrue(plan.steps.any { it.agentRole == NexusAgentRole.SAFETY_GUARD_AGENT && it.requiresConfirmation })
    }

    @Test
    fun confirmationManager_recognizesMultilingualApproveAndReject() {
        val mgr = NexusConfirmationManager()
        mgr.queueConfirmation(
            PendingSensitiveAction(
                actionCategory = "WhatsAppMessage",
                summary = "Send message to Rahul",
                confirmationPrompt = "Confirm?",
                rawUtterance = "Send WhatsApp message to Rahul hello"
            )
        )
        assertTrue(mgr.hasPendingAction())
        assertEquals(ConfirmationDecision.APPROVED, mgr.parseDecision("हाँ कर दो"))
        assertEquals(ConfirmationDecision.APPROVED, mgr.parseDecision("হ্যাঁ করো"))
        assertEquals(ConfirmationDecision.REJECTED, mgr.parseDecision("नहीं मत करो"))
        assertEquals(ConfirmationDecision.REJECTED, mgr.parseDecision("cancel now"))
    }

    @Test
    fun errorRecoveryEngine_suggestsOfflineAndLocalizedRecovery() {
        val hiRec = NexusErrorRecoveryEngine.diagnoseError("API_KEY_INVALID", "403 API key not valid", "Hindi")
        assertTrue(hiRec.canFallbackOffline)
        assertTrue(hiRec.localizedAdvice.contains("API Key"))

        val bnRec = NexusErrorRecoveryEngine.diagnoseError("NETWORK_UNAVAILABLE", "timeout", "Bengali")
        assertTrue(bnRec.canFallbackOffline)
        assertTrue(bnRec.localizedAdvice.contains("অফলাইন"))
    }

    @Test
    fun sheruBhaiSongCommand_matchesBengaliHindiAndEnglishVariants() {
        val phrases = listOf(
            "Sheru bhai er song lagao",
            "sheru bhai ka gana lagao",
            "play Sheru bhai song",
            "Hey Jarvis Sheru bhai er gaan chalao"
        )
        for (phrase in phrases) {
            val parsed = CommandParser.parse(phrase)
            val cmd = parsed.command
            assertTrue("Expected SingStageSong for '$phrase'", cmd is JarvisCommand.SingStageSong)
            assertEquals("sheru_bhai", (cmd as JarvisCommand.SingStageSong).trackName)
            assertFalse(cmd.stop)
        }
    }

    @Test
    fun sukunaVoiceSelection_resolvesPresetCleanly() {
        val res = com.jarvis.assistant.audio.VoiceSwitcherManager.resolveRequestedVoice("switch to Sukuna male voice", "Puck")
        assertTrue(res is com.jarvis.assistant.audio.VoiceSwitcherManager.TargetResolution.ElevenLabsPreset)
        val item = (res as com.jarvis.assistant.audio.VoiceSwitcherManager.TargetResolution.ElevenLabsPreset).item
        assertTrue(item.name.startsWith("Sukuna", ignoreCase = true))
    }

    @Test
    fun smartShoppingDetector_recognizesMultilingualQueriesAndIgnoresCommands() {
        val hiQuery = com.jarvis.assistant.nexus.shopping.SmartShoppingIntentDetector.detect("20000 ke andar best 5G phone batao Amazon pe")
        assertNotNull(hiQuery)
        assertEquals(20000, hiQuery?.maxBudgetInr)
        assertTrue(hiQuery?.requestedPlatforms?.contains("Amazon India") == true)

        val bnQuery = com.jarvis.assistant.nexus.shopping.SmartShoppingIntentDetector.detect("amar jonno 3000 takar moddhe smartwatch recommend koro")
        assertNotNull(bnQuery)
        assertEquals(3000, bnQuery?.maxBudgetInr)

        val enCompare = com.jarvis.assistant.nexus.shopping.SmartShoppingIntentDetector.detect("Compare iPhone 15 vs Samsung S24 price and reviews")
        assertNotNull(enCompare)
        assertTrue(enCompare?.isComparison == true)

        assertNull(com.jarvis.assistant.nexus.shopping.SmartShoppingIntentDetector.detect("turn on flashlight"))
        assertNull(com.jarvis.assistant.nexus.shopping.SmartShoppingIntentDetector.detect("Sheru bhai er song lagao"))
    }

    @Test
    fun shoppingEvaluator_selectsBestOverallAndBestValueFromRealCandidates() {
        val q = com.jarvis.assistant.nexus.shopping.SmartShoppingIntentDetector.detect("best phone under 25000")!!
        val c1 = com.jarvis.assistant.nexus.shopping.ShoppingCandidate(
            title = "Phone Alpha 5G",
            platform = "Amazon India",
            priceInr = 24999,
            priceDisplay = "₹24,999",
            rating = 4.6,
            reviewCount = 1200,
            sellerReliabilityTier = com.jarvis.assistant.nexus.shopping.SellerReliabilityTier.VERIFIED_MARKETPLACE,
            verifiedUrl = "https://www.amazon.in/dp/B000001"
        )
        val c2 = com.jarvis.assistant.nexus.shopping.ShoppingCandidate(
            title = "Phone Budget 5G",
            platform = "Flipkart",
            priceInr = 16999,
            priceDisplay = "₹16,999",
            rating = 4.4,
            reviewCount = 450,
            sellerReliabilityTier = com.jarvis.assistant.nexus.shopping.SellerReliabilityTier.VERIFIED_MARKETPLACE,
            verifiedUrl = "https://www.flipkart.com/p/itm002"
        )
        val evaluated = com.jarvis.assistant.nexus.shopping.ShoppingProductEvaluator.evaluateCandidates(q, listOf(c1, c2))
        assertTrue(evaluated.success)
        assertEquals("Phone Alpha 5G", evaluated.bestOverall?.title)
        assertNotNull(evaluated.bestValueForMoney)

        val emptyEval = com.jarvis.assistant.nexus.shopping.ShoppingProductEvaluator.evaluateCandidates(q, emptyList())
        assertFalse("Must never generate fake products when real sources return empty", emptyEval.success)
    }
}
