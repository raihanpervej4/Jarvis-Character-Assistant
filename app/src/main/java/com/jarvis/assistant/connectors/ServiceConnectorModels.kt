package com.jarvis.assistant.connectors

enum class ConnectorCategory(val label: String) {
    ALL("Sab"),
    MESSAGING("Messaging"),
    SOCIAL("Social"),
    MEDIA("Media"),
    DEVELOPER("Developer")
}

/**
 * Exact 10 official integrations supported by the Connectors Hub.
 */
enum class ServiceConnectorId(
    val storageKey: String,
    val displayName: String,
    val subtitle: String,
    val primaryFieldLabel: String,
    val primaryFieldHint: String,
    val secondaryFieldLabel: String?,
    val secondaryFieldHint: String?,
    val permissionsSummary: String,
    val setupGuideUrl: String,
    val badgeShort: String,
    val accentHex: String,
    val category: ConnectorCategory
) {
    WHATSAPP(
        storageKey = "whatsapp_cloud",
        displayName = "WhatsApp",
        subtitle = "Official WhatsApp Business Cloud API",
        primaryFieldLabel = "Cloud API Access Token",
        primaryFieldHint = "Paste permanent Meta Cloud Bearer token",
        secondaryFieldLabel = "Phone Number ID",
        secondaryFieldHint = "e.g. 123456789012345",
        permissionsSummary = "Requires Meta Business Cloud API token + Phone Number ID (whatsapp_business_messaging).",
        setupGuideUrl = "https://developers.facebook.com/docs/whatsapp/cloud-api",
        badgeShort = "WA",
        accentHex = "#10B981",
        category = ConnectorCategory.MESSAGING
    ),
    INSTAGRAM(
        storageKey = "instagram_graph",
        displayName = "Instagram",
        subtitle = "Official Instagram Graph API",
        primaryFieldLabel = "Instagram Graph Access Token",
        primaryFieldHint = "Paste Instagram Graph OAuth token",
        secondaryFieldLabel = "IG Business Account ID (optional)",
        secondaryFieldHint = "Auto-detected if blank",
        permissionsSummary = "Requires Meta OAuth scopes: instagram_basic, instagram_manage_messages, instagram_manage_comments.",
        setupGuideUrl = "https://developers.facebook.com/docs/instagram-api",
        badgeShort = "IG",
        accentHex = "#EC4899",
        category = ConnectorCategory.SOCIAL
    ),
    TELEGRAM(
        storageKey = "telegram_bot",
        displayName = "Telegram",
        subtitle = "Official Telegram Bot API",
        primaryFieldLabel = "Telegram Bot Token",
        primaryFieldHint = "e.g. 123456789:ABCdef...",
        secondaryFieldLabel = "Default Chat ID (optional)",
        secondaryFieldHint = "Numeric chat ID for quick sends",
        permissionsSummary = "Uses BotFather token with getMe, getUpdates, and sendMessage permissions.",
        setupGuideUrl = "https://core.telegram.org/bots/api",
        badgeShort = "TG",
        accentHex = "#38BDF8",
        category = ConnectorCategory.MESSAGING
    ),
    YOUTUBE(
        storageKey = "youtube_data",
        displayName = "YouTube",
        subtitle = "YouTube Data API v3 & OAuth",
        primaryFieldLabel = "OAuth Access Token or API Key",
        primaryFieldHint = "Paste Google OAuth token (ya29...) or Data API key",
        secondaryFieldLabel = "Channel ID (optional for API Key)",
        secondaryFieldHint = "e.g. UC_x5XG1OV2P6uZZ5FSM9Ttw",
        permissionsSummary = "Requires Google OAuth scope (youtube.readonly) for your channel or Data API v3 key for search & public info.",
        setupGuideUrl = "https://developers.google.com/youtube/v3",
        badgeShort = "YT",
        accentHex = "#EF4444",
        category = ConnectorCategory.MEDIA
    ),
    GITHUB(
        storageKey = "github_rest",
        displayName = "GitHub",
        subtitle = "GitHub OAuth & REST API",
        primaryFieldLabel = "GitHub OAuth / Personal Access Token",
        primaryFieldHint = "ghp_... or oauth token",
        secondaryFieldLabel = null,
        secondaryFieldHint = null,
        permissionsSummary = "Requires repo and read:user scopes to list repositories and issues.",
        setupGuideUrl = "https://github.com/settings/tokens",
        badgeShort = "GH",
        accentHex = "#A78BFA",
        category = ConnectorCategory.DEVELOPER
    ),
    TERMUX(
        storageKey = "termux_intent",
        displayName = "Termux",
        subtitle = "Android Termux Intent & RUN_COMMAND",
        primaryFieldLabel = "Working Directory (optional)",
        primaryFieldHint = "/data/data/com.termux/files/home",
        secondaryFieldLabel = null,
        secondaryFieldHint = null,
        permissionsSummary = "Checks Termux app installation (`com.termux`), `com.termux.permission.RUN_COMMAND`, and Termux external-apps allow-external-apps=true setting.",
        setupGuideUrl = "https://wiki.termux.com/wiki/Intents_and_Hooks",
        badgeShort = ">_",
        accentHex = "#22C55E",
        category = ConnectorCategory.DEVELOPER
    ),
    SPOTIFY(
        storageKey = "spotify_web",
        displayName = "Spotify",
        subtitle = "Spotify OAuth & Web API",
        primaryFieldLabel = "Spotify OAuth Access Token",
        primaryFieldHint = "Paste Spotify Web API Bearer token",
        secondaryFieldLabel = null,
        secondaryFieldHint = null,
        permissionsSummary = "Requires OAuth scopes: user-read-currently-playing, user-modify-playback-state, user-read-playback-state.",
        setupGuideUrl = "https://developer.spotify.com/dashboard",
        badgeShort = "SP",
        accentHex = "#1DB954",
        category = ConnectorCategory.MEDIA
    ),
    GMAIL(
        storageKey = "gmail_api",
        displayName = "Gmail",
        subtitle = "Google OAuth & Gmail REST API",
        primaryFieldLabel = "Google OAuth Access Token",
        primaryFieldHint = "Paste Gmail OAuth Bearer token (ya29...)",
        secondaryFieldLabel = null,
        secondaryFieldHint = null,
        permissionsSummary = "Requires Google OAuth scopes: gmail.readonly or gmail.modify to read and manage messages.",
        setupGuideUrl = "https://developers.google.com/gmail/api",
        badgeShort = "GM",
        accentHex = "#F59E0B",
        category = ConnectorCategory.MESSAGING
    ),
    FACEBOOK(
        storageKey = "facebook_graph",
        displayName = "Facebook",
        subtitle = "Official Meta Graph API",
        primaryFieldLabel = "Meta Graph Access Token",
        primaryFieldHint = "Paste Facebook User/Page Access Token",
        secondaryFieldLabel = null,
        secondaryFieldHint = null,
        permissionsSummary = "Requires Meta OAuth scopes: pages_show_list, pages_read_engagement, pages_messaging.",
        setupGuideUrl = "https://developers.facebook.com/docs/graph-api",
        badgeShort = "FB",
        accentHex = "#3B82F6",
        category = ConnectorCategory.SOCIAL
    ),
    PINTEREST(
        storageKey = "pinterest_v5",
        displayName = "Pinterest",
        subtitle = "Pinterest REST API v5",
        primaryFieldLabel = "Pinterest OAuth Access Token",
        primaryFieldHint = "Paste Pinterest API v5 Bearer token",
        secondaryFieldLabel = null,
        secondaryFieldHint = null,
        permissionsSummary = "Requires Pinterest OAuth scopes: user_accounts:read, boards:read, pins:read, pins:write.",
        setupGuideUrl = "https://developers.pinterest.com/docs/api/v5",
        badgeShort = "PT",
        accentHex = "#F43F5E",
        category = ConnectorCategory.SOCIAL
    )
}

data class ServiceConnectorState(
    val id: ServiceConnectorId,
    val isConnected: Boolean,
    val accountInfo: String,
    val lastError: String,
    val lastCheckedMs: Long
)

data class ConnectorActionResult(
    val success: Boolean,
    val message: String
)
