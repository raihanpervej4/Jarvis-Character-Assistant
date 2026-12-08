package com.jarvis.assistant.nexus.brain

import android.util.Log
import com.jarvis.assistant.ai.HumanBehaviourEngine
import com.jarvis.assistant.automation.command.CommandExecutor
import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import com.jarvis.assistant.data.memory.MemoryEntity
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.nexus.memory.NexusMemoryEngine
import com.jarvis.assistant.nexus.memory.SaveMemoryOutcome
import com.jarvis.assistant.util.PromptGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * JARVIS NEXUS — Brain Engine (Created by Raihan Sir).
 *
 * Central cognitive orchestrator unifying:
 * - Multi-lingual intent & project detection (Hindi, Bengali, English)
 * - Memory-augmented context retrieval before every response
 * - Multi-step planning & multi-agent coordination (Memory, Planner, SafetyGuard, Action, Recovery)
 * - Confirmation gates for sensitive actions & sensitive memory storage
 * - Online Gemini REST/Live integration + offline memory & local-tool resilience
 * - Error detection & localized recovery suggestions
 */
class JarvisBrainEngine(
    val memoryEngine: NexusMemoryEngine,
    private val preferences: AppPreferences,
    private val commandExecutor: CommandExecutor? = null,
    val confirmationManager: NexusConfirmationManager = NexusConfirmationManager()
) {
    private val _contextState = MutableStateFlow(NexusConversationContext())
    val contextState: StateFlow<NexusConversationContext> = _contextState.asStateFlow()

    suspend fun analyzeTurn(
        userInput: String,
        explicitProjectName: String = ""
    ): BrainTurnAnalysis = withContext(Dispatchers.IO) {
        val cleanInput = userInput.trim()
        val emotion = HumanBehaviourEngine.analyzeUserUtterance(cleanInput)
        val inputLang = NexusIntentAnalyzer.detectInputLanguage(cleanInput)
        val activeOutputLang = preferences.language.ifBlank { "Hindi" }
        val intent = NexusIntentAnalyzer.classifyIntent(cleanInput)

        val extractedProj = explicitProjectName.ifBlank {
            NexusIntentAnalyzer.extractProjectName(cleanInput)
        }
        if (extractedProj.isNotBlank()) {
            memoryEngine.setActiveProject(extractedProj)
        }
        val activeProj = memoryEngine.activeProjectName

        // Retrieve relevant local/offline memories BEFORE planning or generating a response
        val retrieval = memoryEngine.retrieveRelevantContext(
            query = cleanInput,
            projectName = activeProj,
            maxItems = 8
        )

        // Check whether input contains sensitive info that needs consent before storage
        val memoryProposal = if (intent == NexusIntentType.MEMORY_STORE || cleanInput.length >= 10) {
            memoryEngine.inspectForConsentProposal(cleanInput, activeProj)
        } else {
            null
        }

        val plan = NexusTaskPlanner.buildExecutionPlan(
            goal = cleanInput,
            intentType = intent,
            detectedLanguage = inputLang,
            activeProject = activeProj
        )

        val sensitivePending = confirmationManager.pendingAction.value
        val prev = _contextState.value
        val updatedTopics = (prev.recentTopics + cleanInput.take(60)).distinct().takeLast(6)
        _contextState.value = prev.copy(
            activeProject = activeProj,
            recentTopics = updatedTopics,
            lastIntent = intent,
            lastInputLanguage = inputLang,
            activePlan = plan,
            turnCount = prev.turnCount + 1
        )

        BrainTurnAnalysis(
            originalInput = cleanInput,
            intentType = intent,
            inputLanguage = inputLang,
            activeOutputLanguage = activeOutputLang,
            emotion = emotion,
            extractedProjectName = activeProj,
            relevantMemories = retrieval.relevantMemories,
            pendingMemoryConsent = memoryProposal,
            pendingSensitiveAction = sensitivePending,
            executionPlan = plan,
            contextSummary = retrieval.summaryDigest
        )
    }

    /**
     * Full Brain Engine turn processing for Chat / Offline / Fallback execution:
     * 1. Handles pending confirmations (sensitive actions & sensitive memory storage)
     * 2. Executes local memory recalls/saves/summarization & local device tools directly offline
     * 3. Uses Gemini REST API with retrieved NEXUS memory context when remote reasoning is needed
     * 4. Degrades gracefully to offline memory + ErrorRecoveryEngine if API/network fails
     */
    suspend fun processTurn(
        userInput: String,
        allowRemoteGemini: Boolean = true
    ): BrainExecutionResult = withContext(Dispatchers.IO) {
        val cleanInput = userInput.trim()
        if (cleanInput.isBlank()) {
            return@withContext BrainExecutionResult(false, "")
        }

        val activeLang = preferences.language.ifBlank { "Hindi" }

        // A. Handle pending sensitive action confirmation FIRST
        if (confirmationManager.hasPendingAction()) {
            val decision = confirmationManager.parseDecision(cleanInput)
            if (decision != ConfirmationDecision.NONE) {
                val pending = confirmationManager.consumePending()
                if (decision == ConfirmationDecision.APPROVED && pending != null) {
                    val execReply = executeConfirmedUtterance(pending.rawUtterance)
                    return@withContext BrainExecutionResult(
                        handledLocally = true,
                        replyText = execReply,
                        usedOfflineMemoryFallback = true
                    )
                } else {
                    return@withContext BrainExecutionResult(
                        handledLocally = true,
                        replyText = "ठीक है, मैंने \"${pending?.summary.orEmpty()}\" को रद्द कर दिया है।",
                        usedOfflineMemoryFallback = true
                    )
                }
            }
        }

        // B. Handle pending sensitive memory storage consent
        if (memoryEngine.consentManager.hasPendingConsent()) {
            val decision = confirmationManager.parseDecision(cleanInput)
            if (decision != ConfirmationDecision.NONE) {
                val consentMsg = memoryEngine.confirmPendingProposal(decision == ConfirmationDecision.APPROVED)
                return@withContext BrainExecutionResult(
                    handledLocally = true,
                    replyText = consentMsg,
                    usedOfflineMemoryFallback = true
                )
            }
        }

        val analysis = analyzeTurn(cleanInput)

        // C. Sensitive memory detected -> ask permission BEFORE storing raw secrets
        val memConsent = analysis.pendingMemoryConsent
        if (memConsent != null) {
            val confirmAsk = "यह संवेदनशील या महत्वपूर्ण जानकारी लगती है (${memConsent.maskedPreview})। क्या आप चाहते हैं कि मैं इसे सुरक्षित एन्क्रिप्टेड वॉल्ट में सेव करूं? हां या नहीं बोलें।"
            return@withContext BrainExecutionResult(
                handledLocally = true,
                replyText = confirmAsk,
                usedOfflineMemoryFallback = true,
                analysis = analysis
            )
        }

        // D. Offline-capable Memory Intents (Summarize / Recall / Non-sensitive Save / Delete)
        when (analysis.intentType) {
            NexusIntentType.MEMORY_SUMMARIZE -> {
                val summary = memoryEngine.summarizeAllMemories(analysis.extractedProjectName)
                return@withContext BrainExecutionResult(
                    handledLocally = true,
                    replyText = summary,
                    usedOfflineMemoryFallback = true,
                    analysis = analysis
                )
            }
            NexusIntentType.MEMORY_STORE -> {
                val cleanedFact = cleanInput
                    .replace(Regex("(?i)^(hey jarvis|jarvis|myra|please)?\\s*(remember that|remember to|remember|yaad rakhna ki|yaad rakhna|mone rakho|মনে রেখো|याद रखना)\\s*"), "")
                    .trim()
                if (cleanedFact.length >= 3) {
                    when (val outcome = memoryEngine.saveStructuredMemory(
                        rawFact = cleanedFact,
                        projectName = analysis.extractedProjectName
                    )) {
                        is SaveMemoryOutcome.ConsentRequired -> {
                            return@withContext BrainExecutionResult(
                                handledLocally = true,
                                replyText = "इसमें संवेदनशील जानकारी है। क्या मैं इसे सुरक्षित वॉल्ट में सेव करूं? (हां/नहीं)",
                                usedOfflineMemoryFallback = true,
                                analysis = analysis
                            )
                        }
                        is SaveMemoryOutcome.Saved -> {
                            val reply = if (outcome.deduplicated) {
                                "यह जानकारी पहले से मेमोरी में मौजूद थी, मैंने इसे अपडेट कर दिया है।"
                            } else {
                                "ठीक है, मैंने इसे मेमोरी में सेव कर लिया है।"
                            }
                            return@withContext BrainExecutionResult(
                                handledLocally = true,
                                replyText = reply,
                                usedOfflineMemoryFallback = true,
                                analysis = analysis
                            )
                        }
                        else -> Unit
                    }
                }
            }
            NexusIntentType.MEMORY_DELETE -> {
                val keyword = cleanInput
                    .replace(Regex("(?i)^(hey jarvis|jarvis|myra|please)?\\s*(forget about|forget that|forget my|forget|delete memory|erase memory|bhool jao|भूल जाओ|ভুলে যাও)\\s*"), "")
                    .trim()
                if (keyword.length >= 2) {
                    val removed = memoryEngine.forgetByKeyword(keyword)
                    val msg = if (removed > 0) {
                        "मैंने '$keyword' से जुड़ी $removed मेमोरी हटा दी है।"
                    } else {
                        "मुझे '$keyword' से जुड़ी कोई मेमोरी नहीं मिली।"
                    }
                    return@withContext BrainExecutionResult(
                        handledLocally = true,
                        replyText = msg,
                        usedOfflineMemoryFallback = true,
                        analysis = analysis
                    )
                }
            }
            else -> Unit
        }

        // E. Tool selection & sensitive action confirmation check
        val parsedCmd = CommandParser.parse(cleanInput, isAwaitingConfirmation = false, isAwaitingDisambiguation = false)
        val cmd = parsedCmd.command
        if (cmd != null && parsedCmd.confidence >= 0.90f) {
            if (isSensitiveCommand(cmd)) {
                val prompt = "संवेदनशील कार्य की पुष्टि करें: \"$cleanInput\" — क्या मैं आगे बढ़ूं? (हां / नहीं)"
                confirmationManager.queueConfirmation(
                    PendingSensitiveAction(
                        actionCategory = cmd::class.simpleName ?: "SensitiveAction",
                        summary = cleanInput,
                        confirmationPrompt = prompt,
                        rawUtterance = cleanInput
                    )
                )
                return@withContext BrainExecutionResult(
                    handledLocally = true,
                    replyText = prompt,
                    usedOfflineMemoryFallback = true,
                    analysis = analysis
                )
            } else if (commandExecutor != null) {
                val executor = commandExecutor
                val execResult = runCatching { executor.execute(cmd) }.getOrElse { err ->
                    val recovery = NexusErrorRecoveryEngine.diagnoseError("TOOL_ERROR", err.message.orEmpty(), activeLang)
                    return@withContext BrainExecutionResult(
                        handledLocally = true,
                        replyText = recovery.localizedAdvice,
                        usedOfflineMemoryFallback = true,
                        analysis = analysis,
                        recoverySuggestion = recovery
                    )
                }
                return@withContext BrainExecutionResult(
                    handledLocally = true,
                    replyText = execResult,
                    usedOfflineMemoryFallback = true,
                    analysis = analysis
                )
            }
        }

        // E2. Native Smart Shopping Intelligence (auto-activated, no UI/mode required)
        val shoppingQuery = com.jarvis.assistant.nexus.shopping.SmartShoppingIntentDetector.detect(cleanInput)
        if (shoppingQuery != null) {
            val shopResult = com.jarvis.assistant.nexus.shopping.SmartShoppingResearchEngine.research(
                query = shoppingQuery,
                geminiApiKey = if (allowRemoteGemini) preferences.apiKey else "",
                outputLanguage = activeLang
            )
            if (shopResult.success) {
                memoryEngine.saveStructuredMemory(
                    rawFact = "Shopping research interest: ${shoppingQuery.productQuery}",
                    category = MemoryEntity.CATEGORY_PREFERENCES,
                    retentionPolicy = MemoryEntity.RETENTION_EXPIRABLE_30D,
                    importanceScore = 5,
                    userConfirmed = true
                )
            }
            val formattedReply = com.jarvis.assistant.nexus.shopping.ShoppingProductEvaluator
                .formatUserReply(shopResult, activeLang)
            HumanBehaviourEngine.recordAssistantReply(formattedReply)
            return@withContext BrainExecutionResult(
                handledLocally = true,
                replyText = formattedReply,
                usedOfflineMemoryFallback = !shopResult.success,
                analysis = analysis
            )
        }

        // F. Remote Gemini Reasoning grounded in Memory Engine context
        if (allowRemoteGemini && preferences.apiKey.isNotBlank()) {
            val nexusContext = memoryEngine.buildNexusPromptContext(cleanInput)
            val fullSystemPrompt = PromptGenerator.generateSystemPrompt(
                personality = preferences.personality,
                userName = preferences.userName,
                memoryContext = nexusContext,
                favoriteSong = preferences.favoriteSong,
                userBirthday = preferences.userBirthday,
                userLocation = preferences.userLocation,
                language = activeLang,
                isSilentExecutionMode = preferences.isSilentExecutionMode,
                voice = preferences.voice,
                isEmotionalCryingVoice = preferences.isEmotionalCryingVoiceSelected,
                isSukunaVoice = preferences.isSukunaVoiceSelected
            )
            val restResult = NexusGeminiRestClient.generateReasoningReply(
                apiKey = preferences.apiKey,
                systemInstruction = fullSystemPrompt,
                userPrompt = cleanInput
            )
            if (restResult.success) {
                HumanBehaviourEngine.recordAssistantReply(restResult.text)
                return@withContext BrainExecutionResult(
                    handledLocally = true,
                    replyText = restResult.text,
                    usedOfflineMemoryFallback = false,
                    analysis = analysis
                )
            }

            // G. Graceful API failure -> Recovery Suggestion + Offline Memory Recall!
            val recovery = NexusErrorRecoveryEngine.diagnoseError(
                errorCode = restResult.errorCode,
                rawMessage = restResult.errorMessage.orEmpty(),
                activeLanguage = activeLang
            )
            _contextState.value = _contextState.value.copy(lastRecovery = recovery)

            val offlineReply = buildOfflineMemoryResponse(analysis, recovery)
            return@withContext BrainExecutionResult(
                handledLocally = true,
                replyText = offlineReply,
                usedOfflineMemoryFallback = true,
                analysis = analysis,
                recoverySuggestion = recovery
            )
        }

        // H. Pure Offline Mode (No API key or allowRemoteGemini=false)
        val offlineReply = buildOfflineMemoryResponse(analysis, null)
        return@withContext BrainExecutionResult(
            handledLocally = true,
            replyText = offlineReply,
            usedOfflineMemoryFallback = true,
            analysis = analysis
        )
    }

    suspend fun buildLivePromptDirective(recentQuery: String = ""): String = withContext(Dispatchers.IO) {
        val memBlock = memoryEngine.buildNexusPromptContext(recentQuery)
        val state = _contextState.value
        val planNote = state.activePlan?.takeIf { it.isMultiStep }?.let { plan ->
            "- Active Multi-Step Plan (${plan.steps.size} steps): " +
                plan.steps.joinToString(" -> ") { "${it.order}.${it.agentRole.title}:${it.toolOrAction}" }
        }.orEmpty()

        """
$memBlock
[JARVIS NEXUS BRAIN ARCHITECTURE — Created by Raihan Sir]:
- Core Multi-Agent Pipeline: MemoryAgent -> PlannerAgent -> SafetyGuardAgent -> ActionAgent -> RecoveryAgent
- Sensitive Action Confirmation Rule: ALWAYS ask explicit user confirmation before sending messages/calls, deleting data, locking/unlocking the device, or saving secrets/passwords.
- Context Tracking: Active Project='${state.activeProject.ifBlank { "General" }}', Last Intent=${state.lastIntent.name}
$planNote
        """.trimIndent()
    }

    private suspend fun executeConfirmedUtterance(rawUtterance: String): String {
        val parsed = CommandParser.parse(rawUtterance, isAwaitingConfirmation = true, isAwaitingDisambiguation = false)
        val cmd = parsed.command
        val executor = commandExecutor
        if (cmd != null && executor != null) {
            return runCatching { executor.execute(cmd) }
                .getOrElse { err ->
                    Log.w(TAG, "Confirmed action execution failed: ${err.message}")
                    NexusErrorRecoveryEngine.diagnoseError("TOOL_ERROR", err.message.orEmpty(), preferences.language).localizedAdvice
                }
        }
        return "ठीक है, आपकी पुष्टि मिल गई है।"
    }

    private fun buildOfflineMemoryResponse(
        analysis: BrainTurnAnalysis,
        recovery: RecoverySuggestion?
    ): String {
        val topHits = analysis.relevantMemories.take(3)
        val sb = StringBuilder()
        if (topHits.isNotEmpty() && analysis.intentType in setOf(
                NexusIntentType.MEMORY_RECALL,
                NexusIntentType.PROJECT_WORKFLOW,
                NexusIntentType.CONVERSATION
            )
        ) {
            sb.append("ऑफलाइन मेमोरी के आधार पर मुझे यह याद है: ")
            sb.append(topHits.joinToString("; ") { it.memory.rawText })
        } else if (analysis.executionPlan != null && analysis.executionPlan.isMultiStep) {
            sb.append("मैंने आपका ${analysis.executionPlan.steps.size}-चरणीय प्लान तैयार किया है: ")
            sb.append(analysis.executionPlan.steps.joinToString(" → ") { it.title })
        }
        if (recovery != null) {
            if (sb.isNotEmpty()) sb.append("\n\n")
            sb.append(recovery.localizedAdvice)
        } else if (sb.isEmpty()) {
            sb.append("मैं अभी ऑफलाइन मोड में हूं। लोकल कमांड्स और मेमोरी सर्च चालू हैं; पूर्ण AI बातचीत के लिए कृपया Gemini API Key और इंटरनेट जांचें।")
        }
        return sb.toString()
    }

    private fun isSensitiveCommand(cmd: JarvisCommand): Boolean {
        return cmd is JarvisCommand.WhatsAppMessage ||
            cmd is JarvisCommand.WhatsAppDeleteMessage ||
            cmd is JarvisCommand.PhoneCall ||
            cmd is JarvisCommand.WhatsAppCall ||
            cmd is JarvisCommand.LockPhone ||
            cmd is JarvisCommand.UnlockPhone ||
            (cmd is JarvisCommand.InstagramAction && !cmd.confirmed && cmd.action.lowercase(Locale.ROOT) != "read")
    }

    companion object {
        private const val TAG = "JarvisBrainEngine"
    }
}
