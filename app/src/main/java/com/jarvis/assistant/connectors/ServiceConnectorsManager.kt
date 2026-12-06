package com.jarvis.assistant.connectors

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.preferences.AppPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Modular Connector Manager for the 10 official integrations.
 * Stores credentials strictly inside Android Keystore-backed EncryptedSharedPreferences,
 * verifies real API connectivity before setting Connected=true, and exposes real actions to MYRA.
 */
object ServiceConnectorsManager {

    private const val TERMUX_PACKAGE = "com.termux"
    private const val TERMUX_RUN_PERM = "com.termux.permission.RUN_COMMAND"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun tokenKey(id: ServiceConnectorId) = "conn_token_${id.storageKey}"
    private fun secondaryKey(id: ServiceConnectorId) = "conn_sec_${id.storageKey}"
    private fun connectedFlagKey(id: ServiceConnectorId) = "conn_ok_${id.storageKey}"
    private fun accountInfoKey(id: ServiceConnectorId) = "conn_acct_${id.storageKey}"
    private fun lastErrorKey(id: ServiceConnectorId) = "conn_err_${id.storageKey}"
    private fun lastCheckKey(id: ServiceConnectorId) = "conn_ts_${id.storageKey}"

    fun getState(id: ServiceConnectorId, prefs: AppPreferences = JarvisApp.instance.preferences): ServiceConnectorState {
        val connected = prefs.getPlainPref(connectedFlagKey(id), "false") == "true"
        val account = prefs.getPlainPref(accountInfoKey(id), "")
        val err = prefs.getPlainPref(lastErrorKey(id), "")
        val ts = prefs.getPlainPref(lastCheckKey(id), "0").toLongOrNull() ?: 0L
        return ServiceConnectorState(
            id = id,
            isConnected = connected,
            accountInfo = account,
            lastError = err,
            lastCheckedMs = ts
        )
    }

    fun getPrimaryCredential(id: ServiceConnectorId, prefs: AppPreferences = JarvisApp.instance.preferences): String {
        val stored = prefs.getSecureCredential(tokenKey(id))
        if (stored.isNotBlank()) return stored
        return if (id == ServiceConnectorId.INSTAGRAM) prefs.instagramAccessToken else ""
    }

    fun getSecondaryValue(id: ServiceConnectorId, prefs: AppPreferences = JarvisApp.instance.preferences): String {
        val stored = prefs.getSecureCredential(secondaryKey(id))
        if (stored.isNotBlank()) return stored
        return if (id == ServiceConnectorId.INSTAGRAM) prefs.instagramUserId else ""
    }

    fun saveCredentials(
        id: ServiceConnectorId,
        primaryToken: String,
        secondaryValue: String = "",
        prefs: AppPreferences = JarvisApp.instance.preferences
    ) {
        prefs.setSecureCredential(tokenKey(id), primaryToken.trim())
        prefs.setSecureCredential(secondaryKey(id), secondaryValue.trim())
        if (id == ServiceConnectorId.INSTAGRAM) {
            prefs.instagramAccessToken = primaryToken.trim()
            if (secondaryValue.isNotBlank()) prefs.instagramUserId = secondaryValue.trim()
        }
    }

    fun disconnectAndRevoke(id: ServiceConnectorId, prefs: AppPreferences = JarvisApp.instance.preferences) {
        prefs.setSecureCredential(tokenKey(id), "")
        prefs.setSecureCredential(secondaryKey(id), "")
        if (id == ServiceConnectorId.INSTAGRAM) {
            prefs.instagramAccessToken = ""
            prefs.instagramUserId = ""
            prefs.instagramUsername = ""
        }
        prefs.setPlainPref(connectedFlagKey(id), "false")
        prefs.setPlainPref(accountInfoKey(id), "")
        prefs.setPlainPref(lastErrorKey(id), "")
        prefs.setPlainPref(lastCheckKey(id), System.currentTimeMillis().toString())
    }

    fun testAndConnect(
        context: Context,
        id: ServiceConnectorId,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): ServiceConnectorState {
        val token = getPrimaryCredential(id, prefs)
        val secondary = getSecondaryValue(id, prefs)
        val now = System.currentTimeMillis()

        val result: ConnectorActionResult = when (id) {
            ServiceConnectorId.WHATSAPP -> testWhatsAppCloud(token, secondary)
            ServiceConnectorId.INSTAGRAM -> testInstagramGraph(token, secondary)
            ServiceConnectorId.TELEGRAM -> testTelegramBot(token)
            ServiceConnectorId.YOUTUBE -> testYouTubeApi(token, secondary)
            ServiceConnectorId.GITHUB -> testGitHubApi(token)
            ServiceConnectorId.TERMUX -> testTermux(context)
            ServiceConnectorId.SPOTIFY -> testSpotifyApi(token)
            ServiceConnectorId.GMAIL -> testGmailApi(token)
            ServiceConnectorId.FACEBOOK -> testFacebookGraph(token)
            ServiceConnectorId.PINTEREST -> testPinterestApi(token)
        }

        prefs.setPlainPref(connectedFlagKey(id), if (result.success) "true" else "false")
        prefs.setPlainPref(accountInfoKey(id), if (result.success) result.message else "")
        prefs.setPlainPref(lastErrorKey(id), if (result.success) "" else result.message)
        prefs.setPlainPref(lastCheckKey(id), now.toString())
        return getState(id, prefs)
    }

    private fun testWhatsAppCloud(token: String, phoneNumberId: String): ConnectorActionResult {
        if (token.isBlank() || phoneNumberId.isBlank()) {
            return ConnectorActionResult(false, "Cloud API Access Token and Phone Number ID are required.")
        }
        return execJsonGet(
            url = "https://graph.facebook.com/v19.0/$phoneNumberId?fields=id,display_phone_number,verified_name",
            bearer = token
        ) { json ->
            val phone = json.optString("display_phone_number").ifBlank { phoneNumberId }
            val name = json.optString("verified_name").ifBlank { "WhatsApp Cloud Business" }
            "$name ($phone)"
        }
    }

    private fun testInstagramGraph(token: String, igUserId: String): ConnectorActionResult {
        if (token.isBlank()) return ConnectorActionResult(false, "Instagram Graph Access Token is required.")
        val target = igUserId.ifBlank { "me" }
        return execJsonGet(
            url = "https://graph.facebook.com/v19.0/$target?fields=id,username,name",
            bearer = token
        ) { json ->
            val uname = json.optString("username").ifBlank { json.optString("name", target) }
            "@$uname (IG Graph)"
        }
    }

    private fun testTelegramBot(token: String): ConnectorActionResult {
        if (token.isBlank()) return ConnectorActionResult(false, "Telegram Bot Token is required.")
        return execJsonGet(url = "https://api.telegram.org/bot$token/getMe", bearer = null) { json ->
            val res = json.optJSONObject("result")
            val username = res?.optString("username").orEmpty()
            if (username.isNotBlank()) "Bot @$username" else "Telegram Bot Connected"
        }
    }

    private fun testYouTubeApi(tokenOrKey: String, channelId: String): ConnectorActionResult {
        if (tokenOrKey.isBlank()) return ConnectorActionResult(false, "OAuth Access Token or YouTube Data API key required.")
        val isApiKey = tokenOrKey.startsWith("AIza")
        val url = if (isApiKey) {
            if (channelId.isNotBlank()) {
                "https://www.googleapis.com/youtube/v3/channels?part=snippet&id=$channelId&key=$tokenOrKey"
            } else {
                "https://www.googleapis.com/youtube/v3/search?part=snippet&maxResults=1&q=music&key=$tokenOrKey"
            }
        } else {
            "https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true"
        }
        return execJsonGet(url = url, bearer = if (isApiKey) null else tokenOrKey) { json ->
            val title = json.optJSONArray("items")?.optJSONObject(0)
                ?.optJSONObject("snippet")?.optString("title").orEmpty()
            if (title.isNotBlank()) "Channel: $title" else "YouTube Data API v3 Active"
        }
    }

    private fun testGitHubApi(token: String): ConnectorActionResult {
        if (token.isBlank()) return ConnectorActionResult(false, "GitHub OAuth / Personal Access Token required.")
        return execJsonGet(url = "https://api.github.com/user", bearer = token) { json ->
            val login = json.optString("login")
            val repos = json.optInt("public_repos", 0)
            if (login.isNotBlank()) "@$login • $repos public repos" else "GitHub Connected"
        }
    }

    private fun testTermux(context: Context): ConnectorActionResult {
        val pm = context.packageManager
        val installed = try {
            @Suppress("DEPRECATION")
            val info = pm.getPackageInfo(TERMUX_PACKAGE, 0)
            info.versionName ?: "installed"
        } catch (_: PackageManager.NameNotFoundException) {
            return ConnectorActionResult(false, "Termux app (com.termux) is not installed on this device.")
        }
        val hasRunPerm = ContextCompat.checkSelfPermission(context, TERMUX_RUN_PERM) == PackageManager.PERMISSION_GRANTED
        return if (hasRunPerm) {
            ConnectorActionResult(true, "Termux v$installed • RUN_COMMAND permission granted")
        } else {
            ConnectorActionResult(true, "Termux v$installed installed (launch workflows ready; grant RUN_COMMAND in Android Settings for background scripts)")
        }
    }

    private fun testSpotifyApi(token: String): ConnectorActionResult {
        if (token.isBlank()) return ConnectorActionResult(false, "Spotify OAuth Access Token is required.")
        return execJsonGet(url = "https://api.spotify.com/v1/me", bearer = token) { json ->
            val name = json.optString("display_name").ifBlank { json.optString("id", "Spotify User") }
            "Spotify: $name"
        }
    }

    private fun testGmailApi(token: String): ConnectorActionResult {
        if (token.isBlank()) return ConnectorActionResult(false, "Google OAuth Access Token for Gmail is required.")
        return execJsonGet(url = "https://gmail.googleapis.com/gmail/v1/users/me/profile", bearer = token) { json ->
            val email = json.optString("emailAddress")
            val msgs = json.optInt("messagesTotal", 0)
            if (email.isNotBlank()) "$email ($msgs msgs)" else "Gmail Connected"
        }
    }

    private fun testFacebookGraph(token: String): ConnectorActionResult {
        if (token.isBlank()) return ConnectorActionResult(false, "Facebook Graph Access Token is required.")
        return execJsonGet(url = "https://graph.facebook.com/v19.0/me?fields=id,name", bearer = token) { json ->
            val name = json.optString("name").ifBlank { "Meta Account" }
            "Meta: $name"
        }
    }

    private fun testPinterestApi(token: String): ConnectorActionResult {
        if (token.isBlank()) return ConnectorActionResult(false, "Pinterest API v5 OAuth Token is required.")
        return execJsonGet(url = "https://api.pinterest.com/v5/user_account", bearer = token) { json ->
            val uname = json.optString("username").ifBlank { "Pinterest Account" }
            "@$uname (Pinterest v5)"
        }
    }

    /** Executes real authorized actions for JARVIS / MYRA tools or voice commands. */
    fun executeAction(
        context: Context,
        id: ServiceConnectorId,
        action: String,
        target: String = "",
        message: String = "",
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): ConnectorActionResult {
        val state = getState(id, prefs)
        val token = getPrimaryCredential(id, prefs)
        val secondary = getSecondaryValue(id, prefs)
        if (!state.isConnected && id != ServiceConnectorId.TERMUX) {
            return ConnectorActionResult(false, "${id.displayName} is not connected. Open Settings → Connectors to connect first.")
        }

        return when (id) {
            ServiceConnectorId.TELEGRAM -> {
                val chatId = target.ifBlank { secondary }
                if (action.contains("read", true) || action.contains("update", true) || action.contains("check", true)) {
                    execJsonGet("https://api.telegram.org/bot$token/getUpdates?limit=5", null) { json ->
                        val arr = json.optJSONArray("result") ?: JSONArray()
                        if (arr.length() == 0) "No recent Telegram bot messages."
                        else {
                            val items = (0 until arr.length()).mapNotNull { i ->
                                val msgObj = arr.optJSONObject(i)?.optJSONObject("message") ?: return@mapNotNull null
                                val from = msgObj.optJSONObject("from")?.optString("first_name").orEmpty()
                                val text = msgObj.optString("text")
                                "$from: $text"
                            }
                            items.joinToString(" | ").ifBlank { "No text messages." }
                        }
                    }
                } else {
                    if (chatId.isBlank() || message.isBlank()) {
                        ConnectorActionResult(false, "Telegram chat_id and message text are required.")
                    } else {
                        val body = JSONObject().put("chat_id", chatId).put("text", message)
                        execJsonPost("https://api.telegram.org/bot$token/sendMessage", null, body.toString()) {
                            "Telegram bot message sent to chat $chatId."
                        }
                    }
                }
            }
            ServiceConnectorId.WHATSAPP -> {
                if (token.isBlank() || secondary.isBlank() || target.isBlank() || message.isBlank()) {
                    ConnectorActionResult(false, "WhatsApp Cloud recipient number and message text are required.")
                } else {
                    val body = JSONObject()
                        .put("messaging_product", "whatsapp")
                        .put("to", target)
                        .put("type", "text")
                        .put("text", JSONObject().put("body", message))
                    execJsonPost("https://graph.facebook.com/v19.0/$secondary/messages", token, body.toString()) {
                        "WhatsApp Cloud message dispatched to $target."
                    }
                }
            }
            ServiceConnectorId.GITHUB -> {
                val path = if (action.contains("issue", true)) "/issues?per_page=5" else "/user/repos?sort=updated&per_page=5"
                execJsonGet("https://api.github.com$path", token, acceptJson = "application/vnd.github+json", expectArray = true) { arr ->
                    "GitHub result: $arr"
                }
            }
            ServiceConnectorId.GMAIL -> {
                execJsonGet("https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=5", token) { json ->
                    val arr = json.optJSONArray("messages")
                    "Gmail inbox has ${arr?.length() ?: 0} recent messages listed."
                }
            }
            ServiceConnectorId.SPOTIFY -> {
                val lower = action.lowercase()
                when {
                    lower.contains("pause") -> execEmptyPut("https://api.spotify.com/v1/me/player/pause", token, "Spotify playback paused.")
                    lower.contains("next") -> execEmptyPost("https://api.spotify.com/v1/me/player/next", token, "Skipped to next Spotify track.")
                    lower.contains("play") -> execEmptyPut("https://api.spotify.com/v1/me/player/play", token, "Resumed Spotify playback.")
                    else -> execJsonGet("https://api.spotify.com/v1/me/player/currently-playing", token) { json ->
                        val item = json.optJSONObject("item")?.optString("name").orEmpty()
                        if (item.isNotBlank()) "Currently playing on Spotify: $item" else "Nothing currently playing on Spotify."
                    }
                }
            }
            ServiceConnectorId.TERMUX -> {
                val launch = context.packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)
                if (launch == null) {
                    ConnectorActionResult(false, "Termux is not installed.")
                } else {
                    if (action.contains("run", true) && message.isNotBlank() &&
                        ContextCompat.checkSelfPermission(context, TERMUX_RUN_PERM) == PackageManager.PERMISSION_GRANTED
                    ) {
                        val runIntent = Intent("com.termux.RUN_COMMAND").apply {
                            setClassName(TERMUX_PACKAGE, "com.termux.app.RunCommandService")
                            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", message))
                            if (token.isNotBlank()) putExtra("com.termux.RUN_COMMAND_WORKDIR", token)
                            putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                        }
                        try {
                            context.startService(runIntent)
                            return ConnectorActionResult(true, "Sent workflow command to Termux.")
                        } catch (_: Exception) {}
                    }
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    ConnectorActionResult(true, "Opened Termux terminal.")
                }
            }
            ServiceConnectorId.YOUTUBE -> {
                val isApiKey = token.startsWith("AIza")
                val q = URLEncoder.encode(message.ifBlank { "trending" }, "UTF-8")
                val url = if (isApiKey) {
                    "https://www.googleapis.com/youtube/v3/search?part=snippet&maxResults=3&q=$q&key=$token"
                } else {
                    "https://www.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true"
                }
                execJsonGet(url, if (isApiKey) null else token) { json ->
                    val items = json.optJSONArray("items")
                    val first = items?.optJSONObject(0)?.optJSONObject("snippet")?.optString("title").orEmpty()
                    if (first.isNotBlank()) "YouTube top result/channel: $first" else "YouTube API request succeeded."
                }
            }
            ServiceConnectorId.INSTAGRAM -> {
                execJsonGet("https://graph.facebook.com/v19.0/me/media?fields=id,caption&limit=3", token) { json ->
                    val count = json.optJSONArray("data")?.length() ?: 0
                    "Fetched $count recent Instagram Graph media entries."
                }
            }
            ServiceConnectorId.FACEBOOK -> {
                execJsonGet("https://graph.facebook.com/v19.0/me/accounts?fields=id,name", token) { json ->
                    val count = json.optJSONArray("data")?.length() ?: 0
                    "Fetched $count Facebook pages on Meta Graph API."
                }
            }
            ServiceConnectorId.PINTEREST -> {
                execJsonGet("https://api.pinterest.com/v5/boards?page_size=5", token) { json ->
                    val count = json.optJSONArray("items")?.length() ?: 0
                    "Fetched $count Pinterest boards."
                }
            }
        }
    }

    private fun execJsonGet(
        url: String,
        bearer: String?,
        acceptJson: String = "application/json",
        expectArray: Boolean = false,
        onSuccess: (JSONObject) -> String
    ): ConnectorActionResult {
        return try {
            val builder = Request.Builder().url(url).addHeader("Accept", acceptJson).get()
            if (!bearer.isNullOrBlank()) builder.addHeader("Authorization", "Bearer $bearer")
            client.newCall(builder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = parseApiErr(raw)
                    return ConnectorActionResult(false, "HTTP ${resp.code}: ${err.ifBlank { resp.message }}")
                }
                if (expectArray) {
                    val arr = JSONArray(raw)
                    return ConnectorActionResult(true, "Items returned: ${arr.length()}")
                }
                val json = if (raw.isBlank()) JSONObject() else JSONObject(raw)
                ConnectorActionResult(true, onSuccess(json))
            }
        } catch (e: Exception) {
            ConnectorActionResult(false, "Connection failed: ${e.message ?: "Network error"}")
        }
    }

    private fun execJsonPost(
        url: String,
        bearer: String?,
        jsonBody: String,
        onSuccess: (JSONObject) -> String
    ): ConnectorActionResult {
        return try {
            val builder = Request.Builder()
                .url(url)
                .addHeader("Content-Type", "application/json")
                .post(jsonBody.toRequestBody(JSON_MEDIA))
            if (!bearer.isNullOrBlank()) builder.addHeader("Authorization", "Bearer $bearer")
            client.newCall(builder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return ConnectorActionResult(false, "HTTP ${resp.code}: ${parseApiErr(raw).ifBlank { resp.message }}")
                }
                val json = if (raw.isBlank()) JSONObject() else JSONObject(raw)
                ConnectorActionResult(true, onSuccess(json))
            }
        } catch (e: Exception) {
            ConnectorActionResult(false, "Request failed: ${e.message ?: "Network error"}")
        }
    }

    private fun execEmptyPut(url: String, bearer: String, successMsg: String): ConnectorActionResult {
        return try {
            val req = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $bearer")
                .put("".toRequestBody(null))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) ConnectorActionResult(true, successMsg)
                else ConnectorActionResult(false, "HTTP ${resp.code}: ${resp.message}")
            }
        } catch (e: Exception) {
            ConnectorActionResult(false, "Request failed: ${e.message ?: "Network error"}")
        }
    }

    private fun execEmptyPost(url: String, bearer: String, successMsg: String): ConnectorActionResult {
        return try {
            val req = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $bearer")
                .post("".toRequestBody(null))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) ConnectorActionResult(true, successMsg)
                else ConnectorActionResult(false, "HTTP ${resp.code}: ${resp.message}")
            }
        } catch (e: Exception) {
            ConnectorActionResult(false, "Request failed: ${e.message ?: "Network error"}")
        }
    }

    private fun parseApiErr(raw: String): String {
        if (raw.isBlank()) return ""
        return try {
            val obj = JSONObject(raw)
            obj.optJSONObject("error")?.optString("message")?.trim()
                ?: obj.optString("description").trim()
                    .ifBlank { obj.optString("message").trim() }
        } catch (_: Exception) {
            raw.take(140)
        }
    }
}
