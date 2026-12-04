package com.jarvis.assistant.automation.instagram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService
import com.jarvis.assistant.automation.phone.PhoneControlManager
import com.jarvis.assistant.automation.whatsapp.WhatsAppSafetyFilter
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.vision.VisualTaskOrchestrator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

data class InstagramActionResult(
    val success: Boolean,
    val message: String,
    val requiresConfirmation: Boolean = false,
    val generatedText: String = "",
    val fallbackUsed: Boolean = false
)

sealed class PendingInstagramConfirmation {
    data class ReplyAllDms(
        val drafts: List<Pair<InstagramDmMessage, String>>
    ) : PendingInstagramConfirmation()

    data class ReplyAllComments(
        val postId: String,
        val drafts: List<Pair<InstagramCommentItem, String>>
    ) : PendingInstagramConfirmation()

    data class PublishMedia(
        val isVideo: Boolean,
        val mediaUrl: String,
        val caption: String
    ) : PendingInstagramConfirmation()

    data class AccessibilityDmReply(
        val replyText: String
    ) : PendingInstagramConfirmation()

    data class AccessibilityCommentReply(
        val replyText: String
    ) : PendingInstagramConfirmation()
}

/**
 * Voice-first hybrid controller for JARVIS Instagram Automation:
 * Uses Official Instagram Graph API + Gemini AI (caption/reply generation & intent understanding),
 * gates sending/posting on explicit voice confirmation, and falls back to Android Accessibility
 * automation when API execution is unavailable or local gallery posting is requested.
 */
class InstagramVoiceController(
    private val context: Context,
    private val preferences: AppPreferences,
    private val phoneControlManager: PhoneControlManager
) {
    private val appContext = context.applicationContext
    val apiClient = InstagramGraphApiClient(preferences)

    private val geminiClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var pendingConfirmation: PendingInstagramConfirmation? = null

    @Volatile
    private var lastGeneratedCaption: String = ""

    fun hasPendingConfirmation(): Boolean = pendingConfirmation != null

    fun clearPendingConfirmation() {
        pendingConfirmation = null
    }

    suspend fun handleAction(
        action: String,
        captionTopic: String = "",
        customText: String = "",
        mediaUrl: String = "",
        confirmed: Boolean = false,
        userSpeechHint: String = ""
    ): InstagramActionResult {
        val normAction = action.trim().lowercase(Locale.ROOT)
        val langTag = detectReplyLanguageHint("$userSpeechHint $captionTopic $customText")

        // Handle enable / disable regardless of current state
        when (normAction) {
            "disable_automation", "stop_automation", "off" -> {
                preferences.isInstagramAutomationEnabled = false
                pendingConfirmation = null
                return InstagramActionResult(
                    success = true,
                    message = "Instagram automation has been turned off. Say 'Instagram automation chalu koro' whenever you want to re-enable it."
                )
            }
            "enable_automation", "start_automation", "on" -> {
                preferences.isInstagramAutomationEnabled = true
                return InstagramActionResult(
                    success = true,
                    message = "Instagram automation is now active."
                )
            }
            "set_token_from_clipboard" -> {
                val clip = readClipboardText()
                if (clip.startsWith("EAA") || clip.startsWith("IG")) {
                    preferences.instagramAccessToken = clip
                    preferences.instagramUserId = ""
                    return when (val acct = apiClient.resolveAccount(forceRefresh = true)) {
                        is InstagramApiResult.Success -> InstagramActionResult(
                            true,
                            "Instagram token updated securely and connected to @${acct.data.username} (${acct.data.followersCount} followers)."
                        )
                        is InstagramApiResult.Error -> InstagramActionResult(
                            false,
                            "Token saved, but verification failed: ${acct.message}"
                        )
                    }
                }
                return InstagramActionResult(false, "Clipboard does not contain a valid Meta/Instagram access token.")
            }
            "confirm_pending" -> return executePendingConfirmation(langTag)
            "cancel_pending" -> {
                val had = pendingConfirmation != null
                pendingConfirmation = null
                return InstagramActionResult(
                    success = true,
                    message = if (had) "Cancelled the pending Instagram action." else "There was no pending Instagram action to cancel."
                )
            }
        }

        if (!preferences.isInstagramAutomationEnabled && normAction != "open_instagram") {
            return InstagramActionResult(
                success = false,
                message = "Instagram automation is currently turned off. Say 'Jarvis, Instagram automation chalu koro' to turn it back on."
            )
        }

        return when (normAction) {
            "open_instagram", "open" -> openInstagramApp()
            "get_follower_count", "follower_count", "followers" -> fetchFollowerCount()
            "check_messages", "check_dm", "messages" -> checkMessagesWithFallback()
            "reply_all_messages", "reply_messages" -> handleReplyAllMessages(confirmed, customText, langTag)
            "check_latest_comments", "check_comments", "comments" -> checkLatestCommentsWithFallback()
            "reply_all_comments", "reply_comments" -> handleReplyAllComments(confirmed, customText, langTag)
            "write_caption", "caption" -> generateInstagramCaption(captionTopic.ifBlank { userSpeechHint }, langTag)
            "upload_photo", "post_photo" -> handlePublishMedia(isVideo = false, mediaUrl = mediaUrl, caption = customText.ifBlank { captionTopic }, confirmed = confirmed, langHint = langTag)
            "post_video", "upload_video", "post_reel" -> handlePublishMedia(isVideo = true, mediaUrl = mediaUrl, caption = customText.ifBlank { captionTopic }, confirmed = confirmed, langHint = langTag)
            else -> InstagramActionResult(false, "Unknown Instagram action '$action'. Tell me what you want to do on Instagram.")
        }
    }

    private fun launchInstagramPackage(): Boolean {
        return phoneControlManager.openApp("Instagram").startsWith("Opening", ignoreCase = true)
    }

    private fun openInstagramApp(): InstagramActionResult {
        val opened = launchInstagramPackage()
        return if (opened) {
            InstagramActionResult(true, "Instagram opened successfully.")
        } else {
            InstagramActionResult(false, "Could not open Instagram app on this device.")
        }
    }

    private suspend fun fetchFollowerCount(): InstagramActionResult {
        if (preferences.instagramAccessToken.isBlank()) {
            return tryAccessibilityProfileInspect("")
        }
        return when (val res = apiClient.getFollowerCount()) {
            is InstagramApiResult.Success -> {
                val a = res.data
                InstagramActionResult(
                    success = true,
                    message = "Instagram profile @${a.username}: ${a.followersCount} followers and ${a.mediaCount} posts."
                )
            }
            is InstagramApiResult.Error -> tryAccessibilityProfileInspect(res.message)
        }
    }

    private suspend fun checkMessagesWithFallback(): InstagramActionResult {
        if (preferences.instagramAccessToken.isBlank()) {
            return tryAccessibilityDmInspect("")
        }
        return when (val res = apiClient.getRecentMessages()) {
            is InstagramApiResult.Success -> {
                val threads = res.data
                if (threads.isEmpty()) {
                    InstagramActionResult(true, "There are no recent Instagram direct messages.")
                } else {
                    val incoming = threads.filter { !it.latestFromOwner }
                    val summary = threads.take(5).joinToString(" | ") { dm ->
                        val tag = if (dm.latestFromOwner) "(Already replied)" else "(Needs reply)"
                        "@${dm.senderUsername} $tag: \"${dm.latestIncomingText}\""
                    }
                    InstagramActionResult(
                        success = true,
                        message = "Found ${threads.size} recent Instagram DM threads (${incoming.size} awaiting reply): $summary"
                    )
                }
            }
            is InstagramApiResult.Error -> tryAccessibilityDmInspect(res.message)
        }
    }

    private suspend fun handleReplyAllMessages(
        confirmed: Boolean,
        customReplyOverride: String,
        langHint: String
    ): InstagramActionResult {
        if (confirmed && pendingConfirmation is PendingInstagramConfirmation.ReplyAllDms) {
            return executePendingConfirmation(langHint)
        }
        if (confirmed && pendingConfirmation is PendingInstagramConfirmation.AccessibilityDmReply) {
            return executePendingConfirmation(langHint)
        }

        if (preferences.instagramAccessToken.isBlank()) {
            return handleAccessibilityDmReply(confirmed, customReplyOverride, langHint)
        }

        return when (val res = apiClient.getRecentMessages()) {
            is InstagramApiResult.Success -> {
                val awaiting = res.data.filter { !it.latestFromOwner && it.latestIncomingText.isNotBlank() }
                if (awaiting.isEmpty()) {
                    pendingConfirmation = null
                    return InstagramActionResult(
                        success = true,
                        message = "All recent Instagram messages have already been answered — there are no unanswered incoming DMs."
                    )
                }

                val drafts = awaiting.take(5).map { dm ->
                    val reply = if (customReplyOverride.isNotBlank()) {
                        customReplyOverride.trim()
                    } else {
                        generateReplyWithGemini(
                            kind = "Instagram direct message",
                            sender = "@${dm.senderUsername}",
                            incoming = dm.latestIncomingText,
                            fallbackLangHint = langHint
                        )
                    }
                    dm to reply
                }

                if (confirmed) {
                    return sendDmDrafts(drafts)
                }

                pendingConfirmation = PendingInstagramConfirmation.ReplyAllDms(drafts)
                val preview = drafts.joinToString("; ") { (dm, rep) -> "@${dm.senderUsername} -> \"$rep\"" }
                InstagramActionResult(
                    success = true,
                    requiresConfirmation = true,
                    message = "Prepared ${drafts.size} DM reply draft(s): $preview. Ask the user for confirmation before calling with confirmed=true (or let them say Yes/Haan/Pathiye dao)."
                )
            }
            is InstagramApiResult.Error -> handleAccessibilityDmReply(confirmed, customReplyOverride, langHint)
        }
    }

    private suspend fun checkLatestCommentsWithFallback(): InstagramActionResult {
        if (preferences.instagramAccessToken.isBlank()) {
            return tryAccessibilityCommentsInspect("")
        }
        return when (val res = apiClient.getLatestPostWithComments()) {
            is InstagramApiResult.Success -> {
                val post = res.data
                val captionPreview = post.caption.replace("\n", " ").take(80)
                if (post.comments.isEmpty()) {
                    InstagramActionResult(
                        success = true,
                        message = "Latest post (${post.mediaType}, caption: \"$captionPreview\") currently has ${post.commentsCount} comments."
                    )
                } else {
                    val commentsText = post.comments.take(6).joinToString(" | ") { c ->
                        val status = if (c.alreadyRepliedByOwner) "[Replied]" else "[Unreplied]"
                        "@${c.username} $status: \"${c.text}\""
                    }
                    InstagramActionResult(
                        success = true,
                        message = "Latest post (${post.mediaType}) has ${post.commentsCount} comment(s): $commentsText"
                    )
                }
            }
            is InstagramApiResult.Error -> tryAccessibilityCommentsInspect(res.message)
        }
    }

    private suspend fun handleReplyAllComments(
        confirmed: Boolean,
        customReplyOverride: String,
        langHint: String
    ): InstagramActionResult {
        if (confirmed && pendingConfirmation is PendingInstagramConfirmation.ReplyAllComments) {
            return executePendingConfirmation(langHint)
        }
        if (confirmed && pendingConfirmation is PendingInstagramConfirmation.AccessibilityCommentReply) {
            return executePendingConfirmation(langHint)
        }

        if (preferences.instagramAccessToken.isBlank()) {
            return handleAccessibilityCommentReply(confirmed, customReplyOverride, langHint)
        }

        return when (val res = apiClient.getLatestPostWithComments()) {
            is InstagramApiResult.Success -> {
                val post = res.data
                val pending = post.comments.filter { !it.alreadyRepliedByOwner && it.text.isNotBlank() }
                if (pending.isEmpty()) {
                    pendingConfirmation = null
                    return InstagramActionResult(
                        success = true,
                        message = "All comments on your latest Instagram post have already been replied to (total comments: ${post.commentsCount})."
                    )
                }

                val drafts = pending.take(6).map { comment ->
                    val reply = if (customReplyOverride.isNotBlank()) {
                        customReplyOverride.trim()
                    } else {
                        generateReplyWithGemini(
                            kind = "Instagram post comment",
                            sender = "@${comment.username}",
                            incoming = comment.text,
                            fallbackLangHint = langHint
                        )
                    }
                    comment to reply
                }

                if (confirmed) {
                    return sendCommentDrafts(drafts)
                }

                pendingConfirmation = PendingInstagramConfirmation.ReplyAllComments(post.mediaId, drafts)
                val preview = drafts.joinToString("; ") { (c, rep) -> "@${c.username} (\"${c.text}\") -> \"$rep\"" }
                InstagramActionResult(
                    success = true,
                    requiresConfirmation = true,
                    message = "Prepared ${drafts.size} comment reply draft(s) on your latest post: $preview. Ask the user for confirmation before posting."
                )
            }
            is InstagramApiResult.Error -> handleAccessibilityCommentReply(confirmed, customReplyOverride, langHint)
        }
    }

    private suspend fun generateInstagramCaption(topic: String, langHint: String): InstagramActionResult {
        val cleanTopic = topic.trim().ifBlank { "a new Instagram photo/reel update" }
        val caption = generateCaptionWithGemini(cleanTopic, langHint)
        lastGeneratedCaption = caption
        copyToClipboard(caption)
        return InstagramActionResult(
            success = true,
            generatedText = caption,
            message = "Generated Instagram caption and copied it to clipboard: $caption"
        )
    }

    private suspend fun handlePublishMedia(
        isVideo: Boolean,
        mediaUrl: String,
        caption: String,
        confirmed: Boolean,
        langHint: String
    ): InstagramActionResult {
        if (confirmed && pendingConfirmation is PendingInstagramConfirmation.PublishMedia) {
            return executePendingConfirmation(langHint)
        }

        val finalCaption = caption.trim().ifBlank { lastGeneratedCaption }
        if (!confirmed) {
            pendingConfirmation = PendingInstagramConfirmation.PublishMedia(
                isVideo = isVideo,
                mediaUrl = mediaUrl.trim(),
                caption = finalCaption
            )
            val kind = if (isVideo) "video/Reel" else "photo"
            val capNote = if (finalCaption.isNotBlank()) " with caption \"$finalCaption\"" else ""
            return InstagramActionResult(
                success = true,
                requiresConfirmation = true,
                message = "Ready to post $kind to Instagram$capNote. Ask the user to confirm before proceeding."
            )
        }

        return publishConfirmedMedia(isVideo, mediaUrl, finalCaption)
    }

    suspend fun executePendingConfirmation(langHint: String = "Bengali/Hindi/English"): InstagramActionResult {
        val pending = pendingConfirmation
            ?: return InstagramActionResult(false, "There is no pending Instagram action awaiting confirmation.")
        pendingConfirmation = null

        return when (pending) {
            is PendingInstagramConfirmation.ReplyAllDms -> sendDmDrafts(pending.drafts)
            is PendingInstagramConfirmation.ReplyAllComments -> sendCommentDrafts(pending.drafts)
            is PendingInstagramConfirmation.PublishMedia -> publishConfirmedMedia(pending.isVideo, pending.mediaUrl, pending.caption)
            is PendingInstagramConfirmation.AccessibilityDmReply -> sendAccessibilityDmReply(pending.replyText)
            is PendingInstagramConfirmation.AccessibilityCommentReply -> sendAccessibilityCommentReply(pending.replyText)
        }
    }

    private suspend fun sendDmDrafts(drafts: List<Pair<InstagramDmMessage, String>>): InstagramActionResult {
        var sentCount = 0
        val failures = mutableListOf<String>()
        for ((dm, reply) in drafts) {
            when (val sendRes = apiClient.sendDirectMessage(dm.senderId, reply)) {
                is InstagramApiResult.Success -> sentCount++
                is InstagramApiResult.Error -> failures.add("@${dm.senderUsername}: ${sendRes.message}")
            }
        }
        return if (failures.isEmpty()) {
            InstagramActionResult(true, "Sent $sentCount Instagram DM replies successfully via official API.")
        } else {
            InstagramActionResult(
                success = sentCount > 0,
                message = "Sent $sentCount/${drafts.size} DM replies. Failed: ${failures.joinToString("; ")}. Do not claim the failed replies succeeded."
            )
        }
    }

    private suspend fun sendCommentDrafts(drafts: List<Pair<InstagramCommentItem, String>>): InstagramActionResult {
        var postedCount = 0
        val failures = mutableListOf<String>()
        for ((comment, reply) in drafts) {
            when (val res = apiClient.replyToComment(comment.id, reply)) {
                is InstagramApiResult.Success -> postedCount++
                is InstagramApiResult.Error -> failures.add("@${comment.username}: ${res.message}")
            }
        }
        return if (failures.isEmpty()) {
            InstagramActionResult(true, "Posted $postedCount comment replies successfully via official Instagram API.")
        } else {
            InstagramActionResult(
                success = postedCount > 0,
                message = "Replied to $postedCount/${drafts.size} comments. Failed: ${failures.joinToString("; ")}. Do not claim the failed replies succeeded."
            )
        }
    }

    private suspend fun publishConfirmedMedia(
        isVideo: Boolean,
        mediaUrl: String,
        caption: String
    ): InstagramActionResult {
        // 1. Official Instagram Graph API if a public HTTPS media URL was provided
        if (mediaUrl.startsWith("http://", ignoreCase = true) || mediaUrl.startsWith("https://", ignoreCase = true)) {
            return when (val apiRes = apiClient.publishMediaByUrl(isVideo, mediaUrl, caption)) {
                is InstagramApiResult.Success -> InstagramActionResult(
                    success = true,
                    message = "Published ${if (isVideo) "video/Reel" else "photo"} to Instagram via official Graph API (Post ID: ${apiRes.data})."
                )
                is InstagramApiResult.Error -> tryAccessibilityUploadFallback(isVideo, caption, apiRes.message)
            }
        }

        // 2. Local phone gallery photo/video -> Official Graph API requires public URL, so use Accessibility fallback
        if (caption.isNotBlank()) copyToClipboard(caption)
        return tryAccessibilityUploadFallback(
            isVideo = isVideo,
            caption = caption,
            apiReason = "Local phone media has no public HTTPS URL for Content Publishing API"
        )
    }

    private suspend fun tryAccessibilityProfileInspect(apiError: String): InstagramActionResult {
        val service = JarvisAccessibilityService.instance
            ?: return InstagramActionResult(false, "Please enable JARVIS Accessibility Service to control Instagram without any API key.")
        if (!launchInstagramPackage()) {
            return InstagramActionResult(false, "Could not open Instagram app on this phone.")
        }
        val orchestrator = VisualTaskOrchestrator.getInstance()
        orchestrator.inspectScreen(waitForContent = true)
        val profileClick = orchestrator.handleClick(targetName = "Profile")
        val summary = if (profileClick.success) {
            orchestrator.inspectScreen(waitForContent = true)
        } else {
            orchestrator.inspectScreen(waitForContent = false)
        }
        return InstagramActionResult(
            success = true,
            fallbackUsed = true,
            message = "Opened Instagram Profile via Accessibility. On screen: ${summary.take(650)}"
        )
    }

    private suspend fun tryAccessibilityDmInspect(apiError: String): InstagramActionResult {
        val service = JarvisAccessibilityService.instance
            ?: return InstagramActionResult(false, "Please enable JARVIS Accessibility Service to inspect Instagram DMs without an API key.")
        if (!launchInstagramPackage()) {
            return InstagramActionResult(false, "Could not open Instagram app on this phone.")
        }
        val orchestrator = VisualTaskOrchestrator.getInstance()
        val initialScreen = orchestrator.inspectScreen(waitForContent = true)

        var tapRes = orchestrator.handleClick(targetName = "Messages")
        if (!tapRes.success) tapRes = orchestrator.handleClick(targetName = "Direct")
        if (!tapRes.success) tapRes = orchestrator.handleClick(targetName = "Messaging")
        if (!tapRes.success) {
            // Standard Instagram Home gesture: swipe left opens Direct Messages inbox
            service.performSmartScroll("left", "large")
            kotlinx.coroutines.delay(550)
        }
        val screen = orchestrator.inspectScreen(waitForContent = true)
        val effective = screen.ifBlank { initialScreen }
        return InstagramActionResult(
            success = true,
            fallbackUsed = true,
            message = "Opened Instagram Direct Messages via Accessibility. Visible chats/elements: ${effective.take(700)}"
        )
    }

    private suspend fun handleAccessibilityDmReply(
        confirmed: Boolean,
        customReplyOverride: String,
        langHint: String
    ): InstagramActionResult {
        val service = JarvisAccessibilityService.instance
            ?: return InstagramActionResult(false, "Please enable JARVIS Accessibility Service to reply on Instagram without an API key.")
        val draftReply = customReplyOverride.trim().ifBlank {
            when (langHint) {
                "Bengali" -> "ধন্যবাদ আপনার মেসেজের জন্য! আমি একটু পরে জানাচ্ছি।"
                "Hindi", "Hinglish" -> "Shukriya message ke liye! Main abhi thodi der mein reply karta hoon."
                else -> "Thanks for your message! I'll get back to you shortly."
            }
        }
        if (!confirmed) {
            tryAccessibilityDmInspect("")
            pendingConfirmation = PendingInstagramConfirmation.AccessibilityDmReply(draftReply)
            return InstagramActionResult(
                success = true,
                requiresConfirmation = true,
                generatedText = draftReply,
                fallbackUsed = true,
                message = "Opened Instagram DMs via Accessibility. Ready to reply with \"$draftReply\" — Boss, kya main bhej doon? (Say Yes/Confirm or tell me which chat & message to send)"
            )
        }
        return sendAccessibilityDmReply(draftReply)
    }

    private suspend fun sendAccessibilityDmReply(replyText: String): InstagramActionResult {
        val service = JarvisAccessibilityService.instance
            ?: return InstagramActionResult(false, "Accessibility Service is disabled.")
        val orchestrator = VisualTaskOrchestrator.getInstance()
        val typeRes = orchestrator.handleType(text = replyText, targetInputName = "Message", submit = false)
        if (!typeRes.success) {
            // Maybe we're on Inbox list rather than inside a chat thread — report visible screen cleanly
            val screen = orchestrator.inspectScreen(waitForContent = true)
            return InstagramActionResult(
                success = false,
                fallbackUsed = true,
                message = "Opened Instagram DMs via Accessibility. Tap the specific person's chat on screen (or tell me their name) and I will type \"$replyText\" and send it. Screen: ${screen.take(500)}"
            )
        }
        val sendClick = orchestrator.handleClick(targetName = "Send")
        return InstagramActionResult(
            success = sendClick.success,
            fallbackUsed = true,
            message = if (sendClick.success) {
                "Sent Instagram DM reply \"$replyText\" via Accessibility."
            } else {
                "Typed \"$replyText\" into Instagram chat via Accessibility — tap Send or let me click Send."
            }
        )
    }

    private suspend fun tryAccessibilityCommentsInspect(apiError: String): InstagramActionResult {
        val service = JarvisAccessibilityService.instance
            ?: return InstagramActionResult(false, "Please enable JARVIS Accessibility Service to read Instagram comments.")
        if (!launchInstagramPackage()) {
            return InstagramActionResult(false, "Could not open Instagram app on this phone.")
        }
        val orchestrator = VisualTaskOrchestrator.getInstance()
        orchestrator.inspectScreen(waitForContent = true)
        val commentTap = orchestrator.handleClick(targetName = "Comment")
        if (!commentTap.success) {
            orchestrator.handleClick(targetName = "Comments")
        }
        val summary = orchestrator.inspectScreen(waitForContent = true)
        return InstagramActionResult(
            success = true,
            fallbackUsed = true,
            message = "Inspecting Instagram comments via Accessibility. Visible screen: ${summary.take(650)}"
        )
    }

    private suspend fun handleAccessibilityCommentReply(
        confirmed: Boolean,
        customReplyOverride: String,
        langHint: String
    ): InstagramActionResult {
        val draftReply = customReplyOverride.trim().ifBlank {
            when (langHint) {
                "Bengali" -> "অনেক ধন্যবাদ সুন্দর কমেন্টের জন্য!"
                "Hindi", "Hinglish" -> "Bahut shukriya aapke pyaare comment ke liye!"
                else -> "Thank you so much for your comment!"
            }
        }
        if (!confirmed) {
            tryAccessibilityCommentsInspect("")
            pendingConfirmation = PendingInstagramConfirmation.AccessibilityCommentReply(draftReply)
            return InstagramActionResult(
                success = true,
                requiresConfirmation = true,
                generatedText = draftReply,
                fallbackUsed = true,
                message = "Prepared comment reply via Accessibility: \"$draftReply\". Boss, kya main post kar doon?"
            )
        }
        return sendAccessibilityCommentReply(draftReply)
    }

    private suspend fun sendAccessibilityCommentReply(replyText: String): InstagramActionResult {
        val service = JarvisAccessibilityService.instance
            ?: return InstagramActionResult(false, "Accessibility Service is disabled.")
        val orchestrator = VisualTaskOrchestrator.getInstance()
        var typed = orchestrator.handleType(text = replyText, targetInputName = "Add a comment", submit = false)
        if (!typed.success) {
            orchestrator.handleClick(targetName = "Reply")
            typed = orchestrator.handleType(text = replyText, targetInputName = "comment", submit = false)
        }
        if (!typed.success) {
            return InstagramActionResult(false, "Please open the post comments screen so I can type your reply \"$replyText\" via Accessibility.")
        }
        val posted = orchestrator.handleClick(targetName = "Post")
        return InstagramActionResult(
            success = posted.success,
            fallbackUsed = true,
            message = if (posted.success) "Posted Instagram comment \"$replyText\" via Accessibility." else "Typed comment \"$replyText\"; tap Post to submit."
        )
    }

    private suspend fun tryAccessibilityUploadFallback(
        isVideo: Boolean,
        caption: String,
        apiReason: String
    ): InstagramActionResult {
        val service = JarvisAccessibilityService.instance
            ?: return InstagramActionResult(
                success = false,
                message = "Enable JARVIS Accessibility Service to open Instagram and select media automatically."
            )
        if (!launchInstagramPackage()) {
            return InstagramActionResult(false, "Could not launch Instagram app.")
        }
        val orchestrator = VisualTaskOrchestrator.getInstance()
        val initialScreen = orchestrator.inspectScreen(waitForContent = true)
        var createClick = orchestrator.handleClick(targetName = "Create")
        if (!createClick.success) createClick = orchestrator.handleClick(targetName = "New post")
        val afterCreateScreen = if (createClick.success) {
            orchestrator.inspectScreen(waitForContent = true)
        } else {
            initialScreen
        }
        val label = if (isVideo) "video/Reel" else "photo"
        val captionNote = if (caption.isNotBlank()) " Caption copied to clipboard: \"$caption\"." else ""
        return InstagramActionResult(
            success = createClick.success,
            fallbackUsed = true,
            message = if (createClick.success) {
                "Opened Instagram Create screen via Accessibility for $label.$captionNote Screen: ${afterCreateScreen.take(450)}"
            } else {
                "Opened Instagram via Accessibility.$captionNote Tap '+' / Create to select your $label. Screen: ${initialScreen.take(400)}"
            }
        )
    }

    private suspend fun generateCaptionWithGemini(topic: String, langHint: String): String =
        withContext(Dispatchers.IO) {
            val apiKey = preferences.apiKey.trim()
            if (apiKey.isBlank()) {
                return@withContext when (langHint) {
                    "Bengali" -> "নতুন মুহূর্ত, নতুন শুরু! ✨ #Instagram #RaihanOfficial7"
                    "Hindi", "Hinglish" -> "Naya din, nayi vibe! ✨ #Instagram #Trending"
                    else -> "Capturing moments that matter ✨ #Instagram #DailyVibe"
                }
            }
            val prompt = """
Write ONE natural, engaging Instagram caption (2 short lines + 3-5 relevant hashtags) about: "$topic".
Language requirement: Write in $langHint matching the user's request language naturally.
Return ONLY the caption text without quotes or markdown preamble.
            """.trimIndent()
            callGeminiText(apiKey, prompt) ?: when (langHint) {
                "Bengali" -> "নতুন গল্প, নতুন অনুভূতি ✨ #Instagram #Bangla"
                "Hindi", "Hinglish" -> "Har pal khaas hai ✨ #Instagram #Vibes"
                else -> "Creating memories worth sharing ✨ #Instagram"
            }
        }

    private suspend fun generateReplyWithGemini(
        kind: String,
        sender: String,
        incoming: String,
        fallbackLangHint: String
    ): String = withContext(Dispatchers.IO) {
        val detected = WhatsAppSafetyFilter.detectLanguage(incoming).displayName
        val replyLang = if (detected == "Automatic") fallbackLangHint else detected
        val apiKey = preferences.apiKey.trim()
        if (apiKey.isBlank()) {
            return@withContext when (replyLang) {
                "Bengali" -> "ধন্যবাদ আপনার মেসেজের জন্য! আমি একটু পরে বিস্তারিত জানাচ্ছি।"
                "Hindi", "Hinglish" -> "Shukriya message ke liye! Main jaldi reply karta hoon."
                else -> "Thanks for reaching out! I'll get back to you shortly."
            }
        }
        val prompt = """
You are JARVIS replying on behalf of Instagram creator Raihan Official 7 (@raihan_official7).
Generate ONE short, polite, human-like reply (1-2 sentences) to this $kind from $sender:
"$incoming"
Match the sender's language naturally ($replyLang). Never make financial promises or share sensitive data.
Return ONLY the reply text without quotes.
        """.trimIndent()
        callGeminiText(apiKey, prompt) ?: "Thanks for your message! Will connect with you soon."
    }

    private fun callGeminiText(apiKey: String, promptText: String): String? {
        val body = JSONObject().put(
            "contents",
            JSONArray().put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", promptText)))
            )
        ).toString()

        for (model in listOf("gemini-2.5-flash", "gemini-2.0-flash")) {
            try {
                val request = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .addHeader("x-goog-api-key", apiKey)
                    .addHeader("Content-Type", "application/json")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                geminiClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val raw = resp.body?.string().orEmpty()
                    val text = JSONObject(raw)
                        .optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optString("text", "")
                        ?.trim()
                        ?.removePrefix("\"")
                        ?.removeSuffix("\"")
                        .orEmpty()
                    if (text.isNotBlank()) return text
                }
            } catch (e: Exception) {
                Log.w(TAG, "Gemini $model text gen error", e)
            }
        }
        return null
    }

    private fun copyToClipboard(text: String) {
        try {
            val cb = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cb.setPrimaryClip(ClipData.newPlainText("Instagram Caption", text))
        } catch (_: Exception) {}
    }

    private fun readClipboardText(): String {
        return try {
            val cb = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
            cb.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString()?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun detectReplyLanguageHint(text: String): String {
        val detected = WhatsAppSafetyFilter.detectLanguage(text)
        if (detected.displayName != "Automatic") return detected.displayName
        val lower = text.lowercase(Locale.ROOT)
        return when {
            listOf("koro", "amar", "khub", "ektu", "bolbo", "bhalo", "sob", "gulor", "ekta", "ei video", "bondho", "chalu")
                .any { lower.contains(it) } -> "Bengali"
            else -> "English"
        }
    }

    companion object {
        private const val TAG = "InstagramVoiceCtrl"
    }
}
