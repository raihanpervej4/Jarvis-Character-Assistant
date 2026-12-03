package com.jarvis.assistant.automation.instagram

import com.jarvis.assistant.data.preferences.AppPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class InstagramAccountInfo(
    val id: String,
    val username: String,
    val name: String,
    val followersCount: Int,
    val mediaCount: Int
)

data class InstagramCommentItem(
    val id: String,
    val username: String,
    val text: String,
    val timestamp: String,
    val alreadyRepliedByOwner: Boolean
)

data class InstagramPostWithComments(
    val mediaId: String,
    val mediaType: String,
    val caption: String,
    val timestamp: String,
    val commentsCount: Int,
    val comments: List<InstagramCommentItem>
)

data class InstagramDmMessage(
    val threadId: String,
    val senderId: String,
    val senderUsername: String,
    val latestIncomingText: String,
    val latestFromOwner: Boolean,
    val updatedTime: String
)

sealed class InstagramApiResult<out T> {
    data class Success<T>(val data: T) : InstagramApiResult<T>()
    data class Error(val message: String, val httpCode: Int = 0) : InstagramApiResult<Nothing>()
}

/**
 * Official Meta Instagram Graph API client (v21.0) supporting System User tokens, Page tokens,
 * and Instagram Business/Creator accounts.
 */
class InstagramGraphApiClient(
    private val preferences: AppPreferences,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
) {

    suspend fun resolveAccount(forceRefresh: Boolean = false): InstagramApiResult<InstagramAccountInfo> =
        withContext(Dispatchers.IO) {
            val token = preferences.instagramAccessToken
            if (token.isBlank()) {
                return@withContext InstagramApiResult.Error("No Instagram API access token configured.")
            }

            if (!forceRefresh && preferences.instagramUserId.isNotBlank()) {
                val cachedId = preferences.instagramUserId
                val direct = fetchAccountById(cachedId, token)
                if (direct is InstagramApiResult.Success) {
                    return@withContext direct
                }
            }

            // 1. Check /me (System User or User ID)
            val meResp = getJson("https://graph.facebook.com/$GRAPH_VERSION/me", mapOf("fields" to "id,name", "access_token" to token))
            if (meResp is InstagramApiResult.Success) {
                val meId = meResp.data.optString("id", "").trim()
                if (meId.isNotBlank()) {
                    // 1a. System User asset lookup (assigned_instagram_accounts)
                    val assigned = getJson(
                        "https://graph.facebook.com/$GRAPH_VERSION/$meId/assigned_instagram_accounts",
                        mapOf(
                            "fields" to "id,username,name,followers_count,media_count",
                            "access_token" to token
                        )
                    )
                    if (assigned is InstagramApiResult.Success) {
                        val arr = assigned.data.optJSONArray("data")
                        if (arr != null && arr.length() > 0) {
                            val info = parseAccountJson(arr.getJSONObject(0))
                            cacheAccount(info)
                            return@withContext InstagramApiResult.Success(info)
                        }
                    }
                }

                // 1b. Standard Facebook Page -> instagram_business_account lookup
                val accounts = getJson(
                    "https://graph.facebook.com/$GRAPH_VERSION/me/accounts",
                    mapOf(
                        "fields" to "id,name,instagram_business_account{id,username,name,followers_count,media_count}",
                        "access_token" to token
                    )
                )
                if (accounts is InstagramApiResult.Success) {
                    val dataArr = accounts.data.optJSONArray("data")
                    if (dataArr != null) {
                        for (i in 0 until dataArr.length()) {
                            val igObj = dataArr.getJSONObject(i).optJSONObject("instagram_business_account")
                            if (igObj != null && igObj.optString("id").isNotBlank()) {
                                val info = parseAccountJson(igObj)
                                cacheAccount(info)
                                return@withContext InstagramApiResult.Success(info)
                            }
                        }
                    }
                }
            }

            // 2. Instagram Graph Login direct token fallback (graph.instagram.com)
            val igMe = getJson(
                "https://graph.instagram.com/$GRAPH_VERSION/me",
                mapOf(
                    "fields" to "id,user_id,username,name,followers_count,media_count",
                    "access_token" to token
                )
            )
            if (igMe is InstagramApiResult.Success && igMe.data.optString("username").isNotBlank()) {
                val info = parseAccountJson(igMe.data)
                cacheAccount(info)
                return@withContext InstagramApiResult.Success(info)
            }

            val errMsg = (meResp as? InstagramApiResult.Error)?.message
                ?: "No Instagram Business/Creator account was found for this token."
            InstagramApiResult.Error(errMsg)
        }

    suspend fun getFollowerCount(): InstagramApiResult<InstagramAccountInfo> = resolveAccount(forceRefresh = true)

    suspend fun getLatestPostWithComments(): InstagramApiResult<InstagramPostWithComments> =
        withContext(Dispatchers.IO) {
            val acctRes = resolveAccount()
            val acct = when (acctRes) {
                is InstagramApiResult.Success -> acctRes.data
                is InstagramApiResult.Error -> return@withContext acctRes
            }
            val token = preferences.instagramAccessToken
            val resp = getJson(
                "https://graph.facebook.com/$GRAPH_VERSION/${acct.id}/media",
                mapOf(
                    "limit" to "1",
                    "fields" to "id,caption,media_type,timestamp,comments_count,comments{id,text,username,timestamp,replies{id,text,username}}",
                    "access_token" to token
                )
            )
            when (resp) {
                is InstagramApiResult.Error -> resp
                is InstagramApiResult.Success -> {
                    val data = resp.data.optJSONArray("data")
                    if (data == null || data.length() == 0) {
                        return@withContext InstagramApiResult.Error("No posts found on @${acct.username}.")
                    }
                    val post = data.getJSONObject(0)
                    val commentsArr = post.optJSONObject("comments")?.optJSONArray("data") ?: JSONArray()
                    val parsedComments = mutableListOf<InstagramCommentItem>()
                    for (i in 0 until commentsArr.length()) {
                        val c = commentsArr.getJSONObject(i)
                        val repliesArr = c.optJSONObject("replies")?.optJSONArray("data")
                        var ownerReplied = false
                        if (repliesArr != null) {
                            for (j in 0 until repliesArr.length()) {
                                val rUser = repliesArr.getJSONObject(j).optString("username", "")
                                if (rUser.equals(acct.username, ignoreCase = true)) {
                                    ownerReplied = true
                                    break
                                }
                            }
                        }
                        parsedComments.add(
                            InstagramCommentItem(
                                id = c.optString("id"),
                                username = c.optString("username", "user"),
                                text = c.optString("text", ""),
                                timestamp = c.optString("timestamp", ""),
                                alreadyRepliedByOwner = ownerReplied || c.optString("username", "").equals(acct.username, ignoreCase = true)
                            )
                        )
                    }
                    InstagramApiResult.Success(
                        InstagramPostWithComments(
                            mediaId = post.optString("id"),
                            mediaType = post.optString("media_type", "IMAGE"),
                            caption = post.optString("caption", ""),
                            timestamp = post.optString("timestamp", ""),
                            commentsCount = post.optInt("comments_count", parsedComments.size),
                            comments = parsedComments
                        )
                    )
                }
            }
        }

    suspend fun replyToComment(commentId: String, message: String): InstagramApiResult<String> =
        withContext(Dispatchers.IO) {
            val token = preferences.instagramAccessToken
            if (token.isBlank()) return@withContext InstagramApiResult.Error("Instagram token not configured.")
            val body = FormBody.Builder()
                .add("message", message)
                .add("access_token", token)
                .build()
            val request = Request.Builder()
                .url("https://graph.facebook.com/$GRAPH_VERSION/$commentId/replies")
                .post(body)
                .build()
            executeJsonRequest(request) { json ->
                val replyId = json.optString("id", "")
                if (replyId.isNotBlank()) InstagramApiResult.Success(replyId)
                else InstagramApiResult.Error("Instagram did not return a reply ID.")
            }
        }

    suspend fun getRecentMessages(limit: Int = 8): InstagramApiResult<List<InstagramDmMessage>> =
        withContext(Dispatchers.IO) {
            val acctRes = resolveAccount()
            val acct = when (acctRes) {
                is InstagramApiResult.Success -> acctRes.data
                is InstagramApiResult.Error -> return@withContext acctRes
            }
            val token = preferences.instagramAccessToken
            val resp = getJson(
                "https://graph.facebook.com/$GRAPH_VERSION/${acct.id}/conversations",
                mapOf(
                    "platform" to "instagram",
                    "limit" to limit.toString(),
                    "fields" to "id,updated_time,participants{id,username},messages{id,message,from{id,username},created_time}",
                    "access_token" to token
                )
            )
            when (resp) {
                is InstagramApiResult.Error -> resp
                is InstagramApiResult.Success -> {
                    val threads = resp.data.optJSONArray("data") ?: JSONArray()
                    val list = mutableListOf<InstagramDmMessage>()
                    for (i in 0 until threads.length()) {
                        val thread = threads.getJSONObject(i)
                        val threadId = thread.optString("id")
                        val updatedTime = thread.optString("updated_time", "")
                        val participants = thread.optJSONObject("participants")?.optJSONArray("data") ?: JSONArray()
                        var otherId = ""
                        var otherUsername = ""
                        for (p in 0 until participants.length()) {
                            val po = participants.getJSONObject(p)
                            val pid = po.optString("id")
                            val puname = po.optString("username")
                            if (pid != acct.id && !puname.equals(acct.username, ignoreCase = true)) {
                                otherId = pid
                                otherUsername = puname.ifBlank { "user_$pid" }
                                break
                            }
                        }

                        val msgs = thread.optJSONObject("messages")?.optJSONArray("data") ?: JSONArray()
                        var latestText = ""
                        var latestIsOwner = true
                        for (m in 0 until msgs.length()) {
                            val mo = msgs.getJSONObject(m)
                            val text = mo.optString("message", "").trim()
                            val fromObj = mo.optJSONObject("from")
                            val fromId = fromObj?.optString("id", "").orEmpty()
                            val fromUsername = fromObj?.optString("username", "").orEmpty()
                            val isOwner = fromId == acct.id || fromUsername.equals(acct.username, ignoreCase = true)
                            if (m == 0) {
                                latestIsOwner = isOwner
                            }
                            if (text.isNotBlank()) {
                                latestText = text
                                if (!isOwner) {
                                    latestIsOwner = (m == 0) && isOwner
                                    break
                                } else if (m == 0) {
                                    break
                                }
                            }
                        }

                        if (otherId.isNotBlank() && latestText.isNotBlank()) {
                            list.add(
                                InstagramDmMessage(
                                    threadId = threadId,
                                    senderId = otherId,
                                    senderUsername = otherUsername.ifBlank { "Instagram User" },
                                    latestIncomingText = latestText,
                                    latestFromOwner = latestIsOwner,
                                    updatedTime = updatedTime
                                )
                            )
                        }
                    }
                    InstagramApiResult.Success(list)
                }
            }
        }

    suspend fun sendDirectMessage(recipientId: String, text: String): InstagramApiResult<String> =
        withContext(Dispatchers.IO) {
            val acctRes = resolveAccount()
            val acct = when (acctRes) {
                is InstagramApiResult.Success -> acctRes.data
                is InstagramApiResult.Error -> return@withContext acctRes
            }
            val token = preferences.instagramAccessToken
            val payload = JSONObject()
                .put("recipient", JSONObject().put("id", recipientId))
                .put("message", JSONObject().put("text", text))

            val url = "https://graph.facebook.com/$GRAPH_VERSION/${acct.id}/messages"
                .toHttpUrl().newBuilder()
                .addQueryParameter("access_token", token)
                .build()

            val request = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            executeJsonRequest(request) { json ->
                val messageId = json.optString("message_id", "").ifBlank { json.optString("recipient_id", "") }
                if (messageId.isNotBlank()) InstagramApiResult.Success(messageId)
                else InstagramApiResult.Error("Instagram Messaging API did not confirm message delivery.")
            }
        }

    suspend fun publishMediaByUrl(
        isVideo: Boolean,
        publicMediaUrl: String,
        caption: String
    ): InstagramApiResult<String> = withContext(Dispatchers.IO) {
        if (!publicMediaUrl.startsWith("https://", ignoreCase = true) &&
            !publicMediaUrl.startsWith("http://", ignoreCase = true)
        ) {
            return@withContext InstagramApiResult.Error("Official Instagram Content Publishing API requires a public HTTPS media URL.")
        }

        val acctRes = resolveAccount()
        val acct = when (acctRes) {
            is InstagramApiResult.Success -> acctRes.data
            is InstagramApiResult.Error -> return@withContext acctRes
        }
        val token = preferences.instagramAccessToken

        val createForm = FormBody.Builder().apply {
            if (isVideo) {
                add("media_type", "REELS")
                add("video_url", publicMediaUrl)
            } else {
                add("image_url", publicMediaUrl)
            }
            if (caption.isNotBlank()) add("caption", caption)
            add("access_token", token)
        }.build()

        val createReq = Request.Builder()
            .url("https://graph.facebook.com/$GRAPH_VERSION/${acct.id}/media")
            .post(createForm)
            .build()

        val containerRes = executeJsonRequest(createReq) { json ->
            val id = json.optString("id", "")
            if (id.isNotBlank()) InstagramApiResult.Success(id)
            else InstagramApiResult.Error("Failed to create Instagram media container.")
        }

        val creationId = when (containerRes) {
            is InstagramApiResult.Success -> containerRes.data
            is InstagramApiResult.Error -> return@withContext containerRes
        }

        // Wait for container processing (especially needed for REELS/VIDEO)
        if (isVideo) {
            for (i in 0 until 10) {
                delay(2000L)
                val statusRes = getJson(
                    "https://graph.facebook.com/$GRAPH_VERSION/$creationId",
                    mapOf("fields" to "status_code", "access_token" to token)
                )
                if (statusRes is InstagramApiResult.Success) {
                    val code = statusRes.data.optString("status_code", "")
                    if (code.equals("FINISHED", ignoreCase = true)) break
                    if (code.equals("ERROR", ignoreCase = true)) {
                        return@withContext InstagramApiResult.Error("Instagram failed processing the video container.")
                    }
                }
            }
        }

        val publishForm = FormBody.Builder()
            .add("creation_id", creationId)
            .add("access_token", token)
            .build()
        val publishReq = Request.Builder()
            .url("https://graph.facebook.com/$GRAPH_VERSION/${acct.id}/media_publish")
            .post(publishForm)
            .build()

        executeJsonRequest(publishReq) { json ->
            val postId = json.optString("id", "")
            if (postId.isNotBlank()) InstagramApiResult.Success(postId)
            else InstagramApiResult.Error("Failed to publish Instagram media container.")
        }
    }

    private fun fetchAccountById(igId: String, token: String): InstagramApiResult<InstagramAccountInfo> {
        val resp = getJson(
            "https://graph.facebook.com/$GRAPH_VERSION/$igId",
            mapOf(
                "fields" to "id,username,name,followers_count,media_count",
                "access_token" to token
            )
        )
        return when (resp) {
            is InstagramApiResult.Success -> {
                val info = parseAccountJson(resp.data)
                cacheAccount(info)
                InstagramApiResult.Success(info)
            }
            is InstagramApiResult.Error -> resp
        }
    }

    private fun parseAccountJson(json: JSONObject): InstagramAccountInfo {
        return InstagramAccountInfo(
            id = json.optString("id").ifBlank { json.optString("user_id") },
            username = json.optString("username", "instagram_user"),
            name = json.optString("name", ""),
            followersCount = json.optInt("followers_count", 0),
            mediaCount = json.optInt("media_count", 0)
        )
    }

    private fun cacheAccount(info: InstagramAccountInfo) {
        if (info.id.isNotBlank()) preferences.instagramUserId = info.id
        if (info.username.isNotBlank()) preferences.instagramUsername = info.username
    }

    private fun getJson(baseUrl: String, params: Map<String, String>): InstagramApiResult<JSONObject> {
        val urlBuilder = baseUrl.toHttpUrl().newBuilder()
        params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        val request = Request.Builder().url(urlBuilder.build()).get().build()
        return executeJsonRequest(request) { InstagramApiResult.Success(it) }
    }

    private fun <T> executeJsonRequest(
        request: Request,
        mapper: (JSONObject) -> InstagramApiResult<T>
    ): InstagramApiResult<T> {
        return try {
            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val json = JSONObject(raw.ifBlank { "{}" })
                    mapper(json)
                } else {
                    val errMsg = try {
                        JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty()
                    } catch (_: Exception) {
                        ""
                    }.ifBlank { "HTTP ${response.code}" }
                    InstagramApiResult.Error(errMsg, response.code)
                }
            }
        } catch (e: IOException) {
            InstagramApiResult.Error("Network error communicating with Instagram: ${e.message ?: "offline"}")
        } catch (e: Exception) {
            InstagramApiResult.Error("Instagram API failure: ${e.message ?: "unknown"}")
        }
    }

    companion object {
        private const val GRAPH_VERSION = "v21.0"
    }
}
