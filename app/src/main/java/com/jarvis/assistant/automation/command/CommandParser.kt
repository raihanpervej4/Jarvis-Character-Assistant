package com.jarvis.assistant.automation.command

import com.jarvis.assistant.automation.phone.DomainNormalizer
import java.util.Locale

data class ParsedCommandResult(
    val command: JarvisCommand?,
    val confidence: Float,
    val matchedPattern: String = ""
)

object CommandParser {

    private const val CONFIDENCE_THRESHOLD = 0.90f

    // Words/queries that are too vague to safely act on without checking with the user first.
    // If speech recognition only picks up one of these (or something this short), it usually
    // means the mic missed the real title, not that the user actually wants to play "it".
    private val AMBIGUOUS_PLAY_WORDS = setOf(
        "something", "anything", "whatever", "that", "this", "it", "one",
        "song", "video", "music", "gana", "gane", "track",
        "kuch", "kuch bhi", "pata nahi", "i don't know", "idk", "um", "uh", "hmm", "huh"
    )

    /**
     * Returns true when a parsed YouTube play query is too vague/short to trust blindly
     * (likely a mis-heard or dropped title), meaning Jarvis should confirm with the user
     * before actually launching a video instead of guessing.
     */
    fun isAmbiguousPlayQuery(query: String): Boolean {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) return true
        if (q.length < 3) return true
        if (AMBIGUOUS_PLAY_WORDS.contains(q)) return true
        val words = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return true
        if (words.size == 1 && words[0].length <= 3) return true
        if (words.all { AMBIGUOUS_PLAY_WORDS.contains(it) }) return true
        return false
    }

    fun parse(input: String, isAwaitingConfirmation: Boolean = false, isAwaitingDisambiguation: Boolean = false): ParsedCommandResult {
        val clean = input
            .replace(Regex("(?i)^(?:hey jarvis|hi jarvis|hello jarvis|ok jarvis|service)[,\\s]*"), "")
            .replace(Regex("(?i)^jarvis(?=[,\\s]+(?!mode\\b))[,\\s]*"), "")
            .replace(Regex("[.,!?:;\"'\\s]+$"), "")
            .trim()
            .lowercase(Locale.ROOT)

        if (clean.isBlank()) {
            return ParsedCommandResult(null, 0.0f)
        }

        // 1. Confirmations & Cancellations (Priority when awaiting confirmation)
        if (isAwaitingConfirmation) {
            if (clean.matches(Regex("^(yes|yeah|yup|send|send it|post it|confirm|do it|sure|okay|go ahead|please send|haan|haanji|han|kardo|kar do|laga do|call laga do|theek hai|thik hai|hyan|haa|pathiye dao|kore dao|avunu|sare|chey|aamaa|sari|ho|thik ache|thik ahe|kar da).*"))) {
                return ParsedCommandResult(JarvisCommand.ConfirmAction(true), 1.0f, "CONFIRM")
            }
            if (clean.matches(Regex("^(no|nope|cancel|don't|dont|never mind|stop|abort|nahi|na|naa|mat karo|thak|lagbe na|lagbena|bondho|ruko|vaddu|oddu|vendaam|nako|thamba|naahi|mat kara).*"))) {
                return ParsedCommandResult(JarvisCommand.ConfirmAction(false), 1.0f, "CANCEL")
            }
        }

        // 2. Disambiguation choice when multiple contacts match
        if (isAwaitingDisambiguation) {
            return ParsedCommandResult(JarvisCommand.DisambiguationChoice(clean), 0.95f, "DISAMBIGUATION")
        }

        val prefix = "^(?:please\\s+|can you\\s+|could you\\s+|just\\s+)?"

        // 3. Flashlight / Torch Commands (Strict Anchoring & Natural Variations across Indian languages)
        val flashWords = "(?:flash\\s*light|flash\\s*lite|flashlight|flash|torch|light|batti)"
        if (clean.matches(Regex("$prefix(?:turn\\s+on|open|enable|switch\\s+on)\\s+(?:the\\s+)?$flashWords$")) ||
            clean.matches(Regex("$prefix(?:turn|switch)\\s+(?:the\\s+)?$flashWords\\s+on$")) ||
            clean.matches(Regex("$prefix$flashWords\\s+(?:on|chalu|jalao|chalu\\s+karo|chalu\\s+kar\\s+do|on\\s+karo|on\\s+chey|on\\s+pannu|jwalao|chalu\\s+kara|jara)$")) ||
            clean.matches(Regex("$prefix(?:turn\\s+torch\\s+on|turn\\s+$flashWords\\s+on)$"))
        ) {
            return ParsedCommandResult(JarvisCommand.Flash(true), 0.98f, "FLASH_ON")
        }
        if (clean.matches(Regex("$prefix(?:turn\\s+off|close|disable|switch\\s+off)\\s+(?:the\\s+)?$flashWords$")) ||
            clean.matches(Regex("$prefix(?:turn|switch)\\s+(?:the\\s+)?$flashWords\\s+off$")) ||
            clean.matches(Regex("$prefix$flashWords\\s+(?:off|band|bujhao|band\\s+karo|band\\s+kar\\s+do|off\\s+karo|off\\s+chey|off\\s+pannu|nibhao|band\\s+kara|buta)$")) ||
            clean.matches(Regex("$prefix(?:turn\\s+torch\\s+off|turn\\s+$flashWords\\s+off)$"))
        ) {
            return ParsedCommandResult(JarvisCommand.Flash(false), 0.98f, "FLASH_OFF")
        }

        // 3b. YouTube Subscribe (Strict Anchoring)
        if (clean.matches(Regex("$prefix(?:subscribe|hit\\s+subscribe|click\\s+subscribe|press\\s+subscribe|subscribe\\s+to\\s+(?:this|the)\\s+channel|subscribe\\s+(?:karo|kardo|kar\\s+do))$"))) {
            return ParsedCommandResult(JarvisCommand.SubscribeChannel, 0.97f, "YOUTUBE_SUBSCRIBE")
        }

        // 3c. Live Camera Vision
        if (clean.matches(Regex("$prefix(?:open\\s+live\\s+camera|start\\s+live\\s+camera|live\\s+camera\\s+vision|camera\\s+(?:open|chalu|on)\\s+(?:karo|kardo|kar\\s+do)|camera\\s+se\\s+(?:dekho|dekh)|mujhe\\s+dekho|amake\\s+dekho|see\\s+me\\s+on\\s+camera)$"))) {
            return ParsedCommandResult(JarvisCommand.OpenLiveCameraVision, 0.97f, "OPEN_LIVE_CAMERA")
        }

        // 3d. Real Stage Singing Voice
        if (clean.matches(Regex("$prefix(?:stop\\s+(?:the\\s+)?(?:song|singing|music)|(?:gana|gaan|song|music)\\s+(?:band|stop|bondho)\\s*(?:karo|kardo|kar\\s+do|koro|kor)?|গান\\s*(?:বন্ধ|থামাও)\\s*(?:করো|কর)?)$"))) {
            return ParsedCommandResult(JarvisCommand.SingStageSong(stop = true), 0.97f, "STOP_STAGE_SONG")
        }
        if (clean.matches(Regex("$prefix(?:sing\\s+(?:a\\s+|me\\s+a\\s+)?song|sing\\s+for\\s+me|sing\\s+something|(?:koi\\s+|ek\\s+|ekta\\s+)?(?:gana|gaan)\\s+(?:sunao|gao|shonao|gaao|bolo)|(?:gana|gaan)\\s+(?:sunao|gao|shonao|gaao)\\s*(?:na|please|toh|to)?|stage\\s+(?:pe|te)\\s+(?:gana|gaan)\\s+(?:sunao|gao|shonao)|(?:apni|tomar)\\s+(?:aawaz|golay)\\s+(?:mein|te)\\s+(?:gana|gaan)\\s+(?:sunao|gao|shonao)|(?:একটা\\s+|কোনো\\s+)?গান\\s*(?:শোনাও|গাও|বলো))$"))) {
            return ParsedCommandResult(JarvisCommand.SingStageSong(stop = false), 0.97f, "PLAY_STAGE_SONG")
        }

        // 3e. Explicit Spoken Language Switch
        val langSwitchMatch = Regex("$prefix(?:(?:change|switch|set)\\s+(?:your\\s+)?language\\s+(?:to|in)?\\s*|language\\s+change\\s+(?:karo|koro)\\s*(?:to|in)?\\s*|speak\\s+in\\s+|talk\\s+in\\s+|reply\\s+in\\s+)(hindi|hinglish|bengali|bangla|english|urdu|telugu|tamil|marathi|punjabi|bhojpuri|gujarati|kannada|malayalam|odia|auto)$").find(clean)
            ?: Regex("$prefix(hindi|hinglish|bengali|bangla|english|urdu)\\s+(?:mein|me|te|e)\\s+(?:baat\\s+karo|bolo|kotha\\s+bolo)$").find(clean)
        if (langSwitchMatch != null) {
            val raw = langSwitchMatch.groupValues[1].lowercase(Locale.ROOT)
            val normalized = when (raw) {
                "bangla", "bengali" -> "Bengali"
                "english" -> "English"
                "hinglish" -> "Hinglish"
                "urdu" -> "Urdu"
                "telugu" -> "Telugu"
                "tamil" -> "Tamil"
                "marathi" -> "Marathi"
                "punjabi" -> "Punjabi"
                "bhojpuri" -> "Bhojpuri"
                "gujarati" -> "Gujarati"
                "kannada" -> "Kannada"
                "malayalam" -> "Malayalam"
                "odia" -> "Odia"
                "auto" -> "Auto"
                else -> "Hindi"
            }
            return ParsedCommandResult(JarvisCommand.ChangeLanguage(normalized), 0.98f, "CHANGE_LANGUAGE")
        }

        // 3c. YouTube Fullscreen Toggle (Strict Anchoring)
        if (clean.matches(Regex("$prefix(?:make\\s+it\\s+|go\\s+)?full\\s*screen(?:\\s+mode)?$")) ||
            clean.matches(Regex("$prefix(?:make|go)\\s+full\\s*screen$")) ||
            clean.matches(Regex("$prefix(?:expand|maximi[sz]e)\\s+(?:the\\s+)?(?:video|screen|player)$")) ||
            clean.matches(Regex("^full\\s*screen\\s+(?:karo|kardo|kar\\s+do)$"))
        ) {
            return ParsedCommandResult(JarvisCommand.ToggleFullscreen, 0.97f, "YOUTUBE_FULLSCREEN")
        }

        // 3d. Voice Phone Lock & Unlock
        parseLockUnlockCommand(clean)?.let { return it }

        // 3e. Self Voice Switch (Hindi, Bengali, Hinglish, English)
        parseVoiceChangeCommand(clean)?.let { return it }

        // 3e-2. Personality Mode Switch (Angry Mode, Girlfriend Mode, Boyfriend Mode, Jarvis Pro)
        parsePersonalitySwitchCommand(clean)?.let { return it }

        // 3d. Owner Official Social Media Commands (Bengali, Hindi, Hinglish, English)
        val socialPlatform = com.jarvis.assistant.automation.social.OwnerSocialLinks.detectCommandPlatform(clean)
        if (socialPlatform != null) {
            return ParsedCommandResult(
                JarvisCommand.OpenOwnerSocial(socialPlatform),
                0.98f,
                "OWNER_SOCIAL_${socialPlatform.name}"
            )
        }

        // 3e. WhatsApp Auto-Reply Automation ON/OFF toggle via Voice Command
        val waAutoKeywords = "(?:whatsapp\\s+(?:auto\\s*reply|automation|auto\\s*responder)|auto\\s*reply\\s+(?:for\\s+|on\\s+)?whatsapp)"
        if (clean.matches(Regex("$prefix(?:turn\\s+on|enable|activate|start|switch\\s+on|open)\\s+$waAutoKeywords$")) ||
            clean.matches(Regex("$prefix$waAutoKeywords\\s+(?:on|enable|chalu|shuru|on\\s+karo|chalu\\s+karo|on\\s+koro|koro)$")) ||
            clean.matches(Regex("$prefix(?:ab|upp|abhi)?\\s*(?:mera\\s+mobile|mobile|phone|whatsapp|amar\\s+mobile)\\s+(?:sambhalo|samhalo|samalo|samlao|handle\\s+karo)$")) ||
            clean.matches(Regex("$prefix(?:handle\\s+my\\s+(?:mobile|phone|whatsapp)|take\\s+care\\s+of\\s+my\\s+(?:mobile|phone|whatsapp))$"))
        ) {
            return ParsedCommandResult(JarvisCommand.SetWhatsAppAutomation(true), 0.96f, "WA_AUTOMATION_ON")
        }
        if (clean.matches(Regex("$prefix(?:turn\\s+off|disable|deactivate|stop|switch\\s+off|close)\\s+$waAutoKeywords$")) ||
            clean.matches(Regex("$prefix$waAutoKeywords\\s+(?:off|disable|band|bondho|band\\s+karo|off\\s+karo|bondho\\s+koro)$")) ||
            clean.matches(Regex("$prefix(?:mera\\s+mobile|mobile|phone|whatsapp)\\s+(?:sambhalna|samhalna|samalna)\\s+(?:band|stop)\\s*(?:karo|kardo)?$"))
        ) {
            return ParsedCommandResult(JarvisCommand.SetWhatsAppAutomation(false), 0.96f, "WA_AUTOMATION_OFF")
        }

        // 3f. Character Dance Mode ("dance karo" / "nach karo" / "dance band karo")
        if (clean.matches(Regex("$prefix(?:dance\\s+karo|nach\\s+karo|naach\\s+karo|dance\\s+koro|dance\\s+for\\s+me|start\\s+dancing|gana\\s+chala\\s*ke\\s+dance\\s+karo|নাচ\\s+করো|ড্যান্স\\s+করো)$"))) {
            return ParsedCommandResult(JarvisCommand.CharacterDance(true), 0.98f, "DANCE_START")
        }
        if (clean.matches(Regex("$prefix(?:stop\\s+dancing|dance\\s+(?:band|stop|bondho)\\s*(?:karo|kardo|koro)?|nach\\s+band\\s+karo)$"))) {
            return ParsedCommandResult(JarvisCommand.CharacterDance(false), 0.98f, "DANCE_STOP")
        }

        // 3g. Voice-Command 3D Website Builder
        val web3dMatch = Regex("$prefix(?:create|make|build|banao|bani[ye]*\\s+dao|create\\s+a)\\s+(?:a\\s+)?3d\\s+website(?:\\s+(?:for|on|about))?(?:\\s+(.+))?$").find(clean)
            ?: Regex("$prefix(?:3d\\s+website\\s+(?:create|make|banao|baniye\\s+dao|koro))(?:\\s+(.+))?$").find(clean)
        if (web3dMatch != null) {
            val topic = web3dMatch.groupValues.getOrNull(1)?.trim().orEmpty().ifBlank { "MYRA AI 3D Studio" }
            return ParsedCommandResult(JarvisCommand.Create3dWebsite(topic), 0.97f, "CREATE_3D_WEBSITE")
        }

        // 3h. Stranger Guard Auto-Lock ("amar chara keu kotha bolle warning diye lock kore dibe")
        if (clean.matches(Regex(".*(?:amar\\s+chara\\s+keu|mere\\s+bina\\s+koi|stranger\\s+(?:guard|lock)|unknown\\s+voice\\s+lock|keu\\s+amar\\s+mobile\\s+(?:nare|chhuye)|lock\\s+kore\\s+dibe).*(?:lock|warning|on|karo|koro|enable|activate|dibe|dena).*")) ||
            clean.matches(Regex("$prefix(?:enable|turn\\s+on|activate)\\s+stranger\\s+(?:guard|lock)$"))
        ) {
            return ParsedCommandResult(JarvisCommand.ConfigureStrangerGuard(true), 0.96f, "STRANGER_GUARD_ON")
        }
        if (clean.matches(Regex("$prefix(?:disable|turn\\s+off|stop)\\s+stranger\\s+(?:guard|lock)$"))) {
            return ParsedCommandResult(JarvisCommand.ConfigureStrangerGuard(false), 0.96f, "STRANGER_GUARD_OFF")
        }

        // 3i. Holographic 3D Workspace Triggers & Voice Manipulation
        if (clean.matches(Regex(".*(?:building\\s+a\\s+project|start\\s+hologram\\s+mode|open\\s+3d\\s+workspace|open\\s+engineering\\s+mode|hologram\\s+workspace).*"))) {
            return ParsedCommandResult(JarvisCommand.HologramAction("open"), 0.98f, "HOLOGRAM_OPEN")
        }
        val toolAddMatch = Regex(".*(?:add\\s+(?:a\\s+)?new\\s+tool\\s+(?:to\\s+my\\s+hand)?|add\\s+(?:a\\s+)?(scanner|reactor|cube|dummy))(.*)?").find(clean)
        if (toolAddMatch != null) {
            val toolName = (toolAddMatch.groupValues.getOrNull(1).orEmpty() + " " + toolAddMatch.groupValues.getOrNull(2).orEmpty()).trim().ifBlank { "Laser Scanner" }
            return ParsedCommandResult(JarvisCommand.HologramAction("install_tool", toolName), 0.96f, "HOLOGRAM_TOOL")
        }
        if (clean.matches(Regex("$prefix(?:create\\s+(?:a\\s+)?3d\\s+model|rotate\\s+this\\s+object|zoom\\s+in|zoom\\s+out|move\\s+it\\s+to\\s+the\\s+(?:left|right)|change\\s+(?:the\\s+)?hologram\\s+color|save\\s+this\\s+project)$"))) {
            return ParsedCommandResult(JarvisCommand.HologramAction("voice_ctrl", clean), 0.96f, "HOLOGRAM_VOICE_CTRL")
        }

        // 3f. Voice-Controlled Instagram Automation (Bengali, Hindi, Hinglish, English)
        parseInstagramCommand(clean)?.let { return it }

        // 3g. Smart Notification Reader (Hindi, Hinglish, Bengali, English)
        parseSmartNotificationCommand(clean)?.let { return it }

        // 4. Brightness Controls (Strict Anchoring)
        val levelWords = "(\\d{1,3}|zero|mute|min|minimum|lowest|silence|nil|off|ten|twenty|twenty five|quarter|thirty|forty|fifty|half|sixty|seventy|seventy five|eighty|ninety|hundred|full|max|maximum|highest)"
        val brightnessPattern = Regex("$prefix(?:set|make|turn|put|bring)?\\s*(?:the\\s+)?(?:screen\\s+)?brightness\\s*(?:to|at|is|=)?\\s*$levelWords\\s*%?$")
            .find(clean)
            ?: Regex("^(?:screen\\s+)?brightness\\s+(?:ko\\s+)?$levelWords\\s*(?:percent|%|karo)?$").find(clean)
            ?: Regex("$prefix(?:make|set)\\s+(?:the\\s+)?(?:screen\\s+)?brightness\\s+$levelWords$").find(clean)

        if (brightnessPattern != null) {
            val token = brightnessPattern.groupValues[1]
            val level = parseNumericLevel(token)
            if (level != null) {
                return ParsedCommandResult(JarvisCommand.Brightness(level), 0.96f, "BRIGHTNESS_SET")
            }
        }

        if (clean == "increase brightness" || clean == "brightness up" ||
            clean == "make it brighter" || clean == "make screen brighter" ||
            clean == "turn up brightness" || clean == "raise brightness" ||
            clean == "brighter" || clean == "more brightness" ||
            clean == "bright up" || clean == "screen brighter" ||
            clean == "brightness badhao" || clean == "light badhao" ||
            clean == "brightness badha do" || clean == "light badha do") {
            return ParsedCommandResult(JarvisCommand.Brightness(0, isRelative = true, delta = 20), 0.95f, "BRIGHTNESS_UP")
        }
        if (clean == "decrease brightness" || clean == "brightness down" ||
            clean == "dim brightness" || clean == "lower brightness" ||
            clean == "make it dimmer" || clean == "make screen dimmer" ||
            clean == "turn down brightness" || clean == "reduce brightness" ||
            clean == "dim the screen" || clean == "dimmer" ||
            clean == "less brightness" || clean == "screen dimmer" ||
            clean == "brightness kam" || clean == "light kam" ||
            clean == "brightness kam karo" || clean == "light kam karo") {
            return ParsedCommandResult(JarvisCommand.Brightness(0, isRelative = true, delta = -20), 0.95f, "BRIGHTNESS_DOWN")
        }
        if (clean == "maximum brightness" || clean == "full brightness" ||
            clean == "brightness maximum" || clean == "brightness full" ||
            clean == "max brightness" || clean == "brightness max" ||
            clean == "brightest") {
            return ParsedCommandResult(JarvisCommand.Brightness(100), 0.95f, "BRIGHTNESS_MAX")
        }
        if (clean == "minimum brightness" || clean == "lowest brightness" ||
            clean == "brightness minimum" || clean == "brightness lowest" ||
            clean == "min brightness" || clean == "brightness min" ||
            clean == "brightness zero" || clean == "dimmest") {
            return ParsedCommandResult(JarvisCommand.Brightness(0), 0.95f, "BRIGHTNESS_MIN")
        }

        // 5. Volume Controls (Strict Anchoring)
        val volumePattern = Regex("$prefix(?:set|make|turn|put|bring)?\\s*(?:the\\s+)?(?:media\\s+|sound\\s+)?volume\\s*(?:to|at|is|=)?\\s*$levelWords\\s*%?$")
            .find(clean)
            ?: Regex("^(?:media\\s+|sound\\s+)?volume\\s+(?:ko\\s+)?$levelWords\\s*(?:percent|%|karo)?$").find(clean)
            ?: Regex("$prefix(?:make|set)\\s+(?:the\\s+)?(?:media\\s+|sound\\s+)?volume\\s+$levelWords$").find(clean)

        if (volumePattern != null) {
            val token = volumePattern.groupValues[1]
            val level = parseNumericLevel(token)
            if (level != null) {
                return ParsedCommandResult(JarvisCommand.Volume(level), 0.96f, "VOLUME_SET")
            }
        }

        if (clean == "volume up" || clean == "increase volume" ||
            clean == "louder" || clean == "turn up volume" ||
            clean == "turn up the volume" || clean == "raise volume" ||
            clean == "raise the volume" || clean == "more volume" ||
            clean == "volume increase" || clean == "increase the volume" ||
            clean == "make it louder" || clean == "up the volume" ||
            clean == "sound up" || clean == "audio up" ||
            clean == "volume badhao" || clean == "awaz badhao" ||
            clean == "volume badha do" || clean == "awaz badha do" ||
            clean == "crank up" || clean == "pump up the volume") {
            return ParsedCommandResult(JarvisCommand.Volume(0, isRelative = true, delta = 1), 0.95f, "VOLUME_UP")
        }
        if (clean == "volume down" || clean == "decrease volume" ||
            clean == "lower volume" || clean == "softer" ||
            clean == "turn down volume" || clean == "turn down the volume" ||
            clean == "reduce volume" || clean == "reduce the volume" ||
            clean == "less volume" || clean == "volume decrease" ||
            clean == "decrease the volume" || clean == "lower the volume" ||
            clean == "make it softer" || clean == "quieter" ||
            clean == "sound down" || clean == "audio down" ||
            clean == "volume kam" || clean == "awaz kam" ||
            clean == "volume kam karo" || clean == "awaz kam karo" ||
            clean == "make it quieter" || clean == "down the volume") {
            return ParsedCommandResult(JarvisCommand.Volume(0, isRelative = true, delta = -1), 0.95f, "VOLUME_DOWN")
        }
        if (clean == "mute" || clean == "mute volume" || clean == "silence media" ||
            clean == "mute the volume" || clean == "mute it" ||
            clean == "go silent" || clean == "silent mode" ||
            clean == "sound band" || clean == "volume band" ||
            clean == "volume zero" || clean == "awaz band") {
            return ParsedCommandResult(JarvisCommand.Volume(0), 0.95f, "VOLUME_MUTE")
        }
        if (clean == "full volume" || clean == "max volume" ||
            clean == "maximum volume" || clean == "volume max" ||
            clean == "volume full" || clean == "awaz full" ||
            clean == "loudest") {
            return ParsedCommandResult(JarvisCommand.Volume(100), 0.95f, "VOLUME_MAX")
        }

        // 6. Media Playback Controls (Strict Anchoring)
        if (clean == "pause" || clean == "pause music" || clean == "pause video" || clean == "pause playback" ||
            clean == "pause the music" || clean == "pause the video" || clean == "stop playing") {
            return ParsedCommandResult(JarvisCommand.PauseMedia, 0.98f, "MEDIA_PAUSE")
        }
        if (clean == "resume" || clean == "resume music" || clean == "resume playback" || clean == "continue playback" ||
            clean == "resume the music" || clean == "continue playing" || clean == "resume playing") {
            return ParsedCommandResult(JarvisCommand.ResumeMedia, 0.98f, "MEDIA_RESUME")
        }
        if (clean == "next" || clean == "next video" || clean == "next song" || clean == "skip" ||
            clean == "skip this" || clean == "next track" || clean == "play next") {
            return ParsedCommandResult(JarvisCommand.NextMedia, 0.98f, "MEDIA_NEXT")
        }
        if (clean == "previous" || clean == "previous video" || clean == "previous song" ||
            clean == "go back" || clean == "previous track" || clean == "play previous") {
            return ParsedCommandResult(JarvisCommand.PreviousMedia, 0.98f, "MEDIA_PREVIOUS")
        }

        // 7. Memory Commands
        if (clean.startsWith("remember ") || clean.startsWith("remember that ")) {
            val fact = input.replace(Regex("(?i)^(hey jarvis|jarvis|please)?\\s*(remember that|remember)\\s*"), "").trim()
            return ParsedCommandResult(JarvisCommand.Remember(fact), 0.95f, "MEMORY_REMEMBER")
        }
        if (clean.startsWith("forget ") || clean.startsWith("forget that ") || clean.startsWith("forget my ")) {
            val target = input.replace(Regex("(?i)^(hey jarvis|jarvis|please)?\\s*(forget that|forget my|forget about|forget)\\s*"), "").trim()
            return ParsedCommandResult(JarvisCommand.Forget(target), 0.95f, "MEMORY_FORGET")
        }
        if (clean == "what do you remember about me" || clean == "what do you remember" || clean == "tell me what you remember") {
            return ParsedCommandResult(JarvisCommand.WhatDoYouRemember, 0.98f, "MEMORY_WHAT")
        }

        // Memory Recall: Birthday
        if (clean.matches(Regex("$prefix(?:when\\s+is|what\\s+is|when's|what's|tell\\s+me|do\\s+you\\s+know)\\s+(?:my\\s+)?birthday$")) ||
            clean.matches(Regex("$prefix(?:mera\\s+)?(?:birthday|janamdin)\\s+(?:kab\\s+hai|kab\\s+aata\\s+hai|kab\\s+h)$")) ||
            clean == "when is my birthday" || clean == "what is my birthday" || clean == "mera birthday kab hai") {
            return ParsedCommandResult(JarvisCommand.RecallBirthday, 0.98f, "MEMORY_RECALL_BIRTHDAY")
        }

        // Memory Recall: Favorite Song
        if (clean.matches(Regex("$prefix(?:what\\s+is|what's|tell\\s+me|do\\s+you\\s+know)\\s+(?:my\\s+)?favou?rite\\s+(?:song|music|gana|track)$")) ||
            clean.matches(Regex("$prefix(?:mera\\s+)?favou?rite\\s+(?:gana|song)\\s+(?:kaun\\s+sa\\s+hai|kya\\s+hai)$")) ||
            clean == "what is my favorite song" || clean == "what is my favourite song" || clean == "mera favorite gana kaun sa hai") {
            return ParsedCommandResult(JarvisCommand.RecallFavoriteSong, 0.98f, "MEMORY_RECALL_FAVORITE_SONG")
        }

        // Memory Recall: Routine
        if (clean.matches(Regex("$prefix(?:what\\s+is|what's|tell\\s+me|do\\s+you\\s+know)\\s+(?:my\\s+)?(?:daily\\s+)?routine$")) ||
            clean.matches(Regex("$prefix(?:mera\\s+)?(?:daily\\s+)?routine\\s+(?:kya\\s+hai|batao)$")) ||
            clean == "what is my routine" || clean == "what is my daily routine" || clean == "mera routine kya hai") {
            return ParsedCommandResult(JarvisCommand.RecallRoutine, 0.98f, "MEMORY_RECALL_ROUTINE")
        }

        // 8. Calling & Messaging (Strict Intent Filtering)

        // 0. WhatsApp Delete Message ("delete for everyone" must be checked before the
        //    generic "delete message" pattern so intent isn't lost)
        val deleteEveryoneRegex = Regex(
            "${prefix}delete\\s+(?:the\\s+)?(?:last\\s+|my\\s+|that\\s+)?(?:whatsapp\\s+)?message" +
                "(?:\\s+(?:on|from|in)\\s+whatsapp)?\\s*(?:from|for)\\s+everyone" +
                "(?:\\s+(?:to|for|from)\\s+([a-zA-Z0-9\\s]+))?$",
            RegexOption.IGNORE_CASE
        )
        val deleteEveryoneMatch = deleteEveryoneRegex.find(clean)
        if (deleteEveryoneMatch != null) {
            val contact = deleteEveryoneMatch.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
            return ParsedCommandResult(JarvisCommand.WhatsAppDeleteMessage(contact, forEveryone = true), 0.96f, "WHATSAPP_DELETE_EVERYONE")
        }

        val deleteForMeRegex = Regex(
            "${prefix}delete\\s+(?:the\\s+)?(?:last\\s+|my\\s+|that\\s+)?(?:whatsapp\\s+)?message" +
                "(?:\\s+(?:on|from|in)\\s+whatsapp)?" +
                "(?:\\s+(?:to|for)\\s+([a-zA-Z0-9\\s]+))?$",
            RegexOption.IGNORE_CASE
        )
        val deleteForMeMatch = deleteForMeRegex.find(clean)
        if (deleteForMeMatch != null) {
            val contact = deleteForMeMatch.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
            return ParsedCommandResult(JarvisCommand.WhatsAppDeleteMessage(contact, forEveryone = false), 0.94f, "WHATSAPP_DELETE_FOR_ME")
        }

        // A. WhatsApp Video Call
        val waVideoRegex = Regex("$prefix(?:whatsapp\\s+video\\s+call\\s+(?:to\\s+)?|video\\s+call\\s+(?:to\\s+)?([a-zA-Z0-9\\s]+?)\\s+on\\s+whatsapp|video\\s+call\\s+(?:to\\s+)?)([a-zA-Z0-9\\s]+?)$", RegexOption.IGNORE_CASE)
        val waVideoHinglish = Regex("^([a-zA-Z0-9]+)\\s+ko\\s+(?:whatsapp\\s+)?video\\s+call\\s*(?:karo|lagao|kardo)$", RegexOption.IGNORE_CASE)
        val waVideoMatch = waVideoRegex.find(clean) ?: waVideoHinglish.find(clean)
        if (waVideoMatch != null && (clean.contains("video") || clean.contains("whatsapp"))) {
            val contact = (waVideoMatch.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() } ?: waVideoMatch.groupValues[1])
                .replace(Regex("(?i)\\s+(on\\s+whatsapp|using\\s+whatsapp|karo|lagao|kardo)$"), "")
                .trim()
            if (contact.isNotBlank() && !listOf("me", "him", "her", "them", "someone", "anyone").contains(contact)) {
                return ParsedCommandResult(JarvisCommand.WhatsAppCall(contact, video = true), 0.96f, "WHATSAPP_VIDEO_CALL")
            }
        }

        // B. WhatsApp Voice Call
        val waVoiceRegex = Regex("$prefix(?:whatsapp\\s+call(?:\\s+to)?|make\\s+a\\s+whatsapp\\s+call\\s+to|call\\s+([a-zA-Z0-9\\s]+?)\\s+on\\s+whatsapp)\\s*([a-zA-Z0-9\\s]*)$", RegexOption.IGNORE_CASE)
        val waVoiceHinglish = Regex("^([a-zA-Z0-9]+)\\s+ko\\s+whatsapp\\s+call\\s*(?:karo|lagao|kardo)$", RegexOption.IGNORE_CASE)
        val waVoiceMatch = waVoiceRegex.find(clean) ?: waVoiceHinglish.find(clean)
        if (waVoiceMatch != null && clean.contains("whatsapp") && !clean.contains("message") && !clean.contains("msg")) {
            val c1 = waVoiceMatch.groupValues.getOrNull(2)?.trim() ?: ""
            val c2 = waVoiceMatch.groupValues.getOrNull(1)?.trim() ?: ""
            val rawContact = if (c1.isNotBlank()) c1 else c2
            val contact = rawContact.replace(Regex("(?i)\\s+(on\\s+whatsapp|using\\s+whatsapp|karo|lagao)$"), "").trim()
            if (contact.isNotBlank() && !listOf("me", "him", "her", "them", "someone").contains(contact)) {
                return ParsedCommandResult(JarvisCommand.WhatsAppCall(contact, video = false), 0.96f, "WHATSAPP_VOICE_CALL")
            }
        }

        // C. WhatsApp Messages (Anchored with clear recipient and message)
        val waComprehensiveRegex = Regex("$prefix(?:send\\s+(?:a\\s+)?(?:whatsapp\\s+)?message\\s+(?:to\\s+)?|send\\s+(?:a\\s+)?whatsapp\\s+(?:to\\s+)?|message\\s+(?:to\\s+)?|whatsapp\\s+(?:to\\s+)?)\\s*([a-zA-Z0-9]+)\\s+(?:that|saying|:)?\\s*(.+)$", RegexOption.IGNORE_CASE)
        val waComprehensiveHinglish = Regex("^([a-zA-Z0-9]+)\\s+ko\\s+(?:whatsapp\\s+)?(?:message|msg)?\\s*(?:bhejo|karo|bhej do)\\s*(?:saying|that|:)?\\s*(.+)$", RegexOption.IGNORE_CASE)
        val waSendMatch = waComprehensiveRegex.find(input) ?: waComprehensiveHinglish.find(input)
        if (waSendMatch != null) {
            val contact = waSendMatch.groupValues[1]
                .replace(Regex("(?i)\\s+(on\\s+whatsapp|via\\s+whatsapp|using\\s+whatsapp)$"), "")
                .trim()
            val message = waSendMatch.groupValues[2].trim()
            val nonContacts = listOf("me", "someone", "anyone", "him", "her", "that", "to", "the", "for")
            if (contact.isNotBlank() && message.isNotBlank() && !nonContacts.contains(contact.lowercase(Locale.ROOT))) {
                return ParsedCommandResult(JarvisCommand.WhatsAppMessage(contact, message), 0.96f, "WHATSAPP_MESSAGE")
            }
        }

        // D. Cellular Phone Call (SIM / Dialer)
        // Must start with call verb (e.g. "call mom", "dial 9876543210", "make a phone call to dad")
        val phoneCallRegex = Regex("$prefix(?:make\\s+(?:a\\s+)?(?:phone\\s+)?call\\s+to|phone\\s+call\\s+to|dial|call(?:\\s+to)?|phone)\\s+([a-zA-Z0-9+\\s]+)$", RegexOption.IGNORE_CASE)
        val phoneCallHinglish = Regex("^([a-zA-Z0-9+\\s]+?)\\s+(?:ko|ke)\\s+(?:phone\\s+|call\\s+)?(?:call\\s+karo|call\\s+koro|call\\s+lagao|phone\\s+karo|phone\\s+koro|phone\\s+lagao)$", RegexOption.IGNORE_CASE)
        val phoneCallMatch = phoneCallRegex.find(clean) ?: phoneCallHinglish.find(clean)
        if (phoneCallMatch != null && !clean.contains("whatsapp") && !clean.contains("video")) {
            val target = phoneCallMatch.groupValues[1].trim()
                .replace(Regex("(?i)^(him|her|them|someone|anyone|later|back)$"), "")
                .trim()
            val nonTargetWords = listOf("it", "that", "this", "day", "off", "back", "later", "yesterday", "tomorrow", "jarvis")
            if (target.isNotBlank() && target.length >= 2 && !nonTargetWords.contains(target.lowercase(Locale.ROOT))) {
                return ParsedCommandResult(JarvisCommand.PhoneCall(target), 0.96f, "PHONE_CALL")
            }
        }

        // 9. YouTube Video Play & Search (Strict Intent Anchoring)
        // Compound command: "open youtube and play [song]" / "open youtube and search [query]"
        val openAndPlayMatch = Regex("$prefix(?:open\\s+youtube\\s+(?:and|&)?\\s*(?:play|search)\\s+)(.+)$", RegexOption.IGNORE_CASE).find(clean)
        if (openAndPlayMatch != null) {
            val query = openAndPlayMatch.groupValues[1].trim()
            if (query.isNotBlank()) {
                return ParsedCommandResult(JarvisCommand.PlayYouTube(query), 0.96f, "YOUTUBE_OPEN_AND_PLAY")
            }
        }

        // Explicit "play on youtube [query]" or "play in youtube [query]"
        val playOnYtMatch = Regex("$prefix(?:play\\s+(?:on|in|from)\\s+youtube\\s+)(.+)$", RegexOption.IGNORE_CASE).find(clean)
        if (playOnYtMatch != null) {
            val q = playOnYtMatch.groupValues[1]
                .replace(Regex("(?i)\\s+(song|video|gana)$"), "")
                .trim()
            if (q.isNotBlank()) {
                return ParsedCommandResult(JarvisCommand.PlayYouTube(q), 0.97f, "YOUTUBE_PLAY_ON")
            }
        }

        // Hinglish Suffix Play: "<query> (song|gana|video)? (play karo|chalao|laga do|chala do|play kardo|bajao)"
        val ytSuffixRegex = Regex("^(.+?)\\s+(?:song|gana|video|track)?\\s*(?:play\\s+karo|play\\s+kardo|chalao|laga\\s+do|chala\\s+do|bajao|baja\\s+do)$", RegexOption.IGNORE_CASE)
        val ytSuffixMatch = ytSuffixRegex.find(clean)
        if (ytSuffixMatch != null && !clean.startsWith("open ") && !clean.startsWith("launch ")) {
            var raw = ytSuffixMatch.groupValues[1].trim()
            raw = raw.replace(Regex("(?i)^(hey jarvis|jarvis|please|in|on|at|pe|par)\\s+"), "")
                .replace(Regex("(?i)^(youtube\\s+(?:pe|par|in|on)?)\\s*"), "")
                .replace(Regex("(?i)\\s+(ke\\s+gane|ka\\s+gana|song|video|gana)$"), "")
                .trim()
            if (raw.isNotBlank() && raw.length > 1 && !listOf("cricket", "match", "game", "football").contains(raw.lowercase(Locale.ROOT))) {
                return ParsedCommandResult(JarvisCommand.PlayYouTube(raw), 0.96f, "YOUTUBE_PLAY_HINGLISH_SUFFIX")
            }
        }

        // Favorite Song Shortcut ("play my favorite song", "mera favorite gana chalao")
        if (clean.matches(Regex("$prefix(?:play\\s+(?:my\\s+)?(?:favou?rite\\s+song|favou?rite|song)|(?:mera\\s+)?favou?rite\\s+(?:gana|song)\\s+(?:play\\s+karo|chalao|bajao|laga\\s+do))$")) ||
            clean == "play something i like" || clean == "play my song") {
            return ParsedCommandResult(JarvisCommand.PlayYouTube("my favorite song"), 0.98f, "YOUTUBE_PLAY_FAVORITE")
        }

        // Standard Play: "Play Believer", "Play Shape of You on YouTube", "youtube pe Believer chalao"
        val ytPlayRegex = Regex("$prefix(?:play|chalao|laga\\s+do|bajao)\\s+(?:a\\s+|the\\s+)?(?:song\\s+|video\\s+)?(.+)$", RegexOption.IGNORE_CASE)
        val ytPlayMatch = ytPlayRegex.find(clean)
        val isCasualSpeech = clean.contains("game") || clean.contains("match") || clean.contains("store") ||
                clean.contains("cricket") || clean.contains("football") || clean.contains("with") ||
                clean.contains("talking") || clean.contains("friend") || clean.contains("cousin") ||
                clean.startsWith("open ") || clean.startsWith("launch ")

        if (ytPlayMatch != null && !isCasualSpeech) {
            var rawQuery = ytPlayMatch.groupValues[1].trim()
                .replace(Regex("[.,!?:;\"'\\s]+$"), "")
            rawQuery = rawQuery
                .replace(Regex("(?i)^(in|on|at)\\s+youtube\\s+"), "")
                .replace(Regex("(?i)\\s+(on|in|pe|par|from|or|and)\\s+youtube$"), "")
                .replace(Regex("(?i)\\s+(song|video|gana|track|again)$"), "")
                .replace(Regex("[.,!?:;\"'\\s]+$"), "")
                .trim()
            if (rawQuery.isNotBlank() && rawQuery.length > 1 && rawQuery != "youtube" && rawQuery != "song" && rawQuery != "music") {
                return ParsedCommandResult(JarvisCommand.PlayYouTube(rawQuery), 0.95f, "YOUTUBE_PLAY")
            }
        }

        // YouTube Search: "search on youtube [query]" or "search [query] on youtube" or "search [query] video"
        val ytSearchPattern1 = Regex("$prefix(?:search\\s+on\\s+youtube|search\\s+in\\s+youtube|search\\s+youtube\\s+for|youtube\\s+pe\\s+search\\s+karo)\\s+(.+)$", RegexOption.IGNORE_CASE).find(clean)
        val ytSearchPattern2 = Regex("$prefix(?:search\\s+for|search)\\s+(.+?)\\s+(?:on|in)\\s+youtube$", RegexOption.IGNORE_CASE).find(clean)
        val ytSearchPattern3 = Regex("^(.+?)\\s+(?:youtube\\s+pe\\s+search\\s+karo|youtube\\s+search\\s+karo)$", RegexOption.IGNORE_CASE).find(clean)
        val ytSearchMatch = ytSearchPattern1 ?: ytSearchPattern2 ?: ytSearchPattern3
        if (ytSearchMatch != null) {
            val query = ytSearchMatch.groupValues[1].trim()
                .replace(Regex("(?i)\\s+(on\\s+youtube|in\\s+youtube|pe|par|search\\s+karo)$"), "")
                .trim()
            if (query.isNotBlank()) {
                return ParsedCommandResult(JarvisCommand.SearchYouTube(query), 0.96f, "YOUTUBE_SEARCH")
            }
        }

        // 10. Multi-Website and Web URL Navigation
        val cleanForDomain = clean
            .replace(Regex("\\s+dot\\s+"), ".")
            .replace(Regex("\\bdot\\s+(com|org|net|in|io|co|ai|edu|gov|app|dev|me)\\b"), ".$1")
            .replace("twenty first", "21st")
            .replace("twenty-first", "21st")

        val hasExplicitOpenVerb = cleanForDomain.startsWith("open ") ||
                cleanForDomain.startsWith("launch ") ||
                cleanForDomain.startsWith("go to ") ||
                cleanForDomain.startsWith("browse ") ||
                cleanForDomain.contains("website") ||
                cleanForDomain.contains("tab") ||
                cleanForDomain.contains("in chrome") ||
                cleanForDomain.contains("in browser")

        // Check for opening multiple websites: "open vercel.com and github.com", "open vercel, github and twitter"
        val multiUrls = DomainNormalizer.extractMultipleUrls(cleanForDomain)
        if (hasExplicitOpenVerb && multiUrls.size > 1) {
            val hasWebIntent = multiUrls.any { url ->
                cleanForDomain.contains(".com") || cleanForDomain.contains(".dev") ||
                cleanForDomain.contains(".org") || cleanForDomain.contains(".net") ||
                cleanForDomain.contains(".in") || cleanForDomain.contains(".io") ||
                cleanForDomain.contains("wersel") || cleanForDomain.contains("vercel") ||
                cleanForDomain.contains("github") || cleanForDomain.contains("chatgpt") ||
                cleanForDomain.contains("21st")
            }
            if (hasWebIntent) {
                return ParsedCommandResult(JarvisCommand.OpenWebUrls(multiUrls), 0.98f, "OPEN_MULTIPLE_URLS")
            }
        }

        // Single Domain / Web URL check (e.g. "open vercel.com", "open wersel.com", "open 21st.dev", "twenty first dot dev")
        val domainRegex = Regex(".*\\b([a-zA-Z0-9-]+\\.(?:com|org|net|in|io|co|ai|edu|gov|app|dev|me)(?:/[^\\s]*)?)\\b.*", RegexOption.IGNORE_CASE)
        val domainMatch = domainRegex.find(cleanForDomain)
        if (domainMatch != null && hasExplicitOpenVerb && !clean.contains("message") && !clean.contains("whatsapp")) {
            val rawDomain = domainMatch.groupValues[1].trim()
            val normalizedUrl = DomainNormalizer.normalizeToUrl(rawDomain)
            return ParsedCommandResult(JarvisCommand.OpenWebUrls(listOf(normalizedUrl)), 0.98f, "WEB_URL")
        }

        // Phonetic Domain / Spoken tech websites: "open wersel", "open varsel", "open vercel", "open 21st dev", "open website vercel", "open flipkart website"
        if (cleanForDomain.startsWith("open ") || cleanForDomain.startsWith("launch ") || cleanForDomain.startsWith("go to ") || cleanForDomain.startsWith("browse ")) {
            val target = cleanForDomain.replace(Regex("(?i)^(open|launch|go to|browse)\\s+(the\\s+)?"), "")
                .replace(Regex("(?i)^(the\\s+)?(website|site|web)\\s+"), "")
                .replace(Regex("(?i)\\s+(website|site|web|in browser|in chrome)$"), "")
                .trim()
            val isExplicitWeb = cleanForDomain.contains("website") || cleanForDomain.contains("site") ||
                    cleanForDomain.contains("in browser") || cleanForDomain.contains("in chrome") ||
                    DomainNormalizer.isKnownWebAlias(target)
            if (isExplicitWeb && target.isNotBlank()) {
                val normalizedUrl = DomainNormalizer.normalizeToUrl(target)
                return ParsedCommandResult(JarvisCommand.OpenWebUrls(listOf(normalizedUrl)), 0.97f, "WEB_KNOWN_ALIAS")
            }
        }

        // Web Search (Google in browser) - Must explicitly have search or google intent
        val searchWebRegex = Regex("$prefix(?:search\\s+on\\s+google|search\\s+the\\s+web\\s+for|search\\s+google\\s+for|search\\s+for|search|google)\\s+(.+?)(?:\\s+(?:on\\s+google|on\\s+the\\s+web|online|in\\s+browser))?$", RegexOption.IGNORE_CASE)
        val searchHinglish = Regex("^(.+?)\\s+(?:search\\s+karo|search\\s+kardo|google\\s+karo|google\\s+pe\\s+search\\s+karo)$", RegexOption.IGNORE_CASE)
        val searchWebMatch = searchWebRegex.find(clean) ?: searchHinglish.find(clean)
        if (searchWebMatch != null && !clean.contains("youtube")) {
            val query = searchWebMatch.groupValues[1]
                .replace(Regex("(?i)\\s*(on google|on the web|on the internet|online|on browser|pe search karo|search karo|please)$"), "")
                .trim()
            // Ignore casual speech like "search me", "search here"
            if (query.isNotBlank() && query.length > 1 && !listOf("me", "here", "it", "this", "that").contains(query.lowercase(Locale.ROOT))) {
                return ParsedCommandResult(JarvisCommand.SearchWeb(query), 0.95f, "WEB_SEARCH")
            }
        }

        // 10b. Go To Background / Standby
        if (clean.matches(Regex("$prefix(?:go\\s+to\\s+background|go\\s+background|go\\s+in\\s+background|go\\s+in\\s+the\\s+background|minimize|go\\s+to\\s+home\\s+screen|go\\s+home|background\\s+me\\s+jao|background\\s+mein\\s+jao|background\\s+ki\\s+vellu|background\\s+po|background\\s+ch\\s+jao|background\\s+la\\s+ja|background\\s+e\\s+jao|send\\s+to\\s+background|go\\s+to\\s+sleep|sleep\\s+jarvis|enter\\s+standby|standby\\s+mode|so\\s+jao|paduko|sleep)$", RegexOption.IGNORE_CASE))) {
            return ParsedCommandResult(JarvisCommand.GoToBackground, 1.0f, "GO_TO_BACKGROUND")
        }

        // 11. Open Apps (Strict: English open/launch AND Banglish/Hinglish kholo/khule dao/chalu karo)
        val openAppRegex = Regex("$prefix(?:open|launch)\\s+(?:the\\s+)?([a-zA-Z0-9\\s]+)$", RegexOption.IGNORE_CASE)
        val openAppHinglish = Regex("$prefix([a-zA-Z0-9\\s]+?)\\s+(?:app\\s+)?(?:kholo|khol\\s+do|khule\\s+dao|open\\s+karo|open\\s+koro|open\\s+kore\\s+dao|chalu\\s+karo|chalu\\s+koro)$", RegexOption.IGNORE_CASE)
        val openMatch = openAppRegex.find(clean) ?: openAppHinglish.find(clean)
        if (openMatch != null) {
            var app = openMatch.groupValues[1].trim()
            app = app.replace(Regex("(?i)\\s+(app|application|please|for me|now)$"), "").trim()
            val nonAppWords = listOf("door", "window", "gate", "bottle", "box", "bag", "something", "anything", "background", "tab", "website", "site", "lock", "phone", "screen", "mobile")
            val nativeAndroidApps = setOf(
                "telegram", "tg", "whatsapp", "instagram", "insta", "youtube", "yt",
                "facebook", "fb", "messenger", "spotify", "snapchat", "twitter", "x",
                "gmail", "chrome", "chatgpt", "gemini", "canva", "netflix",
                "amazon", "flipkart", "pinterest", "reddit", "linkedin"
            )
            val isNativeApp = nativeAndroidApps.contains(app.lowercase(Locale.ROOT))
            val isWebDomain = app.contains(".com") || app.contains(".dev") || app.contains(".org") ||
                    app.contains(".net") || app.contains(".io") || (!isNativeApp && DomainNormalizer.isKnownWebAlias(app))
            if (app.isNotBlank() && !nonAppWords.contains(app.lowercase(Locale.ROOT)) && !isWebDomain) {
                return ParsedCommandResult(JarvisCommand.OpenApp(app), 0.95f, "OPEN_APP")
            }
        }

        return ParsedCommandResult(null, 0.0f)
    }

    private fun parseInstagramCommand(clean: String): ParsedCommandResult? {
        val mentionsInstagram = clean.contains("instagram") || clean.contains("insta") ||
            clean.contains("ইনস্টাগ্রাম") || clean.contains("ইন্সটাগ্রাম") || clean.contains("ইন্সটা") ||
            clean.contains("इंस्टाग्राम") || clean.contains("इंस्टा")

        // 10. Stop / Start Instagram automation
        if (mentionsInstagram && (clean.contains("automation") || clean.contains("অটোমেশন") || clean.contains("ऑटोमेशन"))) {
            val stopWords = listOf("bondho", "band", "stop", "off", "disable", "deactivate", "বন্ধ", "बंद")
            if (stopWords.any { clean.contains(it) }) {
                return ParsedCommandResult(JarvisCommand.InstagramAction("disable_automation"), 0.97f, "IG_AUTOMATION_OFF")
            }
            val startWords = listOf("chalu", "start", "on", "enable", "activate", "চালু", "শুরু", "चालू")
            if (startWords.any { clean.contains(it) }) {
                return ParsedCommandResult(JarvisCommand.InstagramAction("enable_automation"), 0.97f, "IG_AUTOMATION_ON")
            }
        }

        // 6. Write caption (works with or without the word "instagram")
        if (clean.contains("caption") || clean.contains("ক্যাপশন") || clean.contains("कैप्शन")) {
            val writeVerb = clean.contains("likh") || clean.contains("write") || clean.contains("create") ||
                clean.contains("generate") || clean.contains("ban") || clean.contains("dao") || clean.contains("de") ||
                clean.contains("লিখ") || clean.contains("लिख")
            if (writeVerb || mentionsInstagram) {
                return ParsedCommandResult(JarvisCommand.InstagramAction("write_caption", topic = clean), 0.96f, "IG_WRITE_CAPTION")
            }
        }

        // 7 & 8. Comments check / reply (works naturally with "latest post er comment", "comment gulor reply", or with Instagram)
        val mentionsComment = clean.contains("comment") || clean.contains("কমেন্ট") || clean.contains("कमेंट")
        if (mentionsComment && (mentionsInstagram || clean.contains("latest post") || clean.contains("gulor") || clean.contains("gulo") || clean.contains("post er") || clean.contains("sabhi"))) {
            if (clean.contains("reply") || clean.contains("রিপ্লাই") || clean.contains("উত্তর") || clean.contains("जवाब") || clean.contains("रिप्लाई")) {
                return ParsedCommandResult(JarvisCommand.InstagramAction("reply_all_comments"), 0.96f, "IG_REPLY_COMMENTS")
            }
            if (clean.contains("check") || clean.contains("read") || clean.contains("dekho") || clean.contains("dekh") ||
                clean.contains("bolo") || clean.contains("চেক") || clean.contains("দেখ") || clean.contains("चेक") || clean.contains("देख")
            ) {
                return ParsedCommandResult(JarvisCommand.InstagramAction("check_latest_comments"), 0.96f, "IG_CHECK_COMMENTS")
            }
        }

        // 3. Reply all messages ("sob message er reply dao", "all instagram messages reply")
        val mentionsMessage = clean.contains("message") || clean.contains("messages") || clean.contains("dm") ||
            clean.contains("inbox") || clean.contains("মেসেজ") || clean.contains("मैसेज")
        if (mentionsMessage && (clean.contains("reply") || clean.contains("রিপ্লাই") || clean.contains("উত্তর") || clean.contains("जवाब") || clean.contains("रिप्लाई")) &&
            (mentionsInstagram || clean.contains("sob") || clean.contains("sab") || clean.contains("all") || clean.contains("sabhi") || clean.contains("সব"))
        ) {
            return ParsedCommandResult(JarvisCommand.InstagramAction("reply_all_messages"), 0.96f, "IG_REPLY_DMS")
        }

        if (!mentionsInstagram) return null

        // 2. Check Instagram messages
        if (mentionsMessage && (clean.contains("check") || clean.contains("read") || clean.contains("show") || clean.contains("dekho") ||
                clean.contains("dekh") || clean.contains("bolo") || clean.contains("चेक") || clean.contains("চেক"))
        ) {
            return ParsedCommandResult(JarvisCommand.InstagramAction("check_messages"), 0.97f, "IG_CHECK_DMS")
        }

        // 9. Follower count
        if (clean.contains("follower") || clean.contains("followers") || clean.contains("ফলোয়ার") || clean.contains("ফলোয়ার") || clean.contains("फॉलोअर")) {
            return ParsedCommandResult(JarvisCommand.InstagramAction("get_follower_count"), 0.97f, "IG_FOLLOWER_COUNT")
        }

        // 4. Upload photo
        if ((clean.contains("photo") || clean.contains("pic") || clean.contains("image") || clean.contains("picture") ||
                clean.contains("ছবি") || clean.contains("ফটো") || clean.contains("फोटो") || clean.contains("तस्वीर")) &&
            (clean.contains("upload") || clean.contains("post") || clean.contains("share") || clean.contains("koro") || clean.contains("karo") || clean.contains("আপলোড"))
        ) {
            return ParsedCommandResult(JarvisCommand.InstagramAction("upload_photo", topic = clean), 0.96f, "IG_UPLOAD_PHOTO")
        }

        // 5. Post video / reel
        if ((clean.contains("video") || clean.contains("reel") || clean.contains("ভিডিও") || clean.contains("वीडियो")) &&
            (clean.contains("upload") || clean.contains("post") || clean.contains("share") || clean.contains("koro") || clean.contains("karo") || clean.contains("পোস্ট"))
        ) {
            return ParsedCommandResult(JarvisCommand.InstagramAction("post_video", topic = clean), 0.96f, "IG_POST_VIDEO")
        }

        // 1. Open Instagram ("Instagram kholo", "open instagram")
        if (clean.matches(Regex("^(?:please\\s+|can you\\s+|could you\\s+|jarvis\\s+)?(?:instagram|insta|ইনস্টাগ্রাম|ইন্সটাগ্রাম|इंस्टाग्राम)\\s*(?:app\\s+)?(?:kholo|khol|khule dao|open|launch|খোলো|খুলে দাও|खोलो)$")) ||
            clean.matches(Regex("^(?:please\\s+|can you\\s+|could you\\s+)?(?:open|launch)\\s+(?:the\\s+)?(?:instagram|insta)(?:\\s+app)?$"))
        ) {
            return ParsedCommandResult(JarvisCommand.InstagramAction("open_instagram"), 0.97f, "IG_OPEN")
        }

        return null
    }

    private fun parseSmartNotificationCommand(clean: String): ParsedCommandResult? {
        val asksNotifications = (clean.contains("notification") || clean.contains("notifications") ||
            clean.contains("নোটিফিকেশন") || clean.contains("नोटिफिकेशन") ||
            (clean.contains("message aaya") && (clean.contains("phone") || clean.contains("mere"))))
        if (!asksNotifications) return null

        if (clean.contains("clear") || clean.contains("delete history") || clean.contains("saaf") || clean.contains("হিস্ট্রি ক্লিয়ার")) {
            return ParsedCommandResult(JarvisCommand.SmartNotificationAction("clear_history", userSpeech = clean), 0.96f, "NOTIF_CLEAR")
        }

        val apps = listOf("whatsapp", "instagram", "telegram", "gmail", "messenger", "messages")
        val targetApp = apps.firstOrNull { clean.contains(it) }
        if (targetApp != null && (clean.contains("read") || clean.contains("padh") || clean.contains("sunao") || clean.contains("shunao") || clean.contains("poro"))) {
            return ParsedCommandResult(JarvisCommand.SmartNotificationAction("read_app", targetFilter = targetApp, userSpeech = clean), 0.96f, "NOTIF_READ_APP")
        }

        if (clean.contains("kya") || clean.contains("what") || clean.contains("which") || clean.contains("kon") ||
            clean.contains("amar ki") || clean.contains("esheche") || clean.contains("eseche") ||
            clean.contains("check") || clean.contains("did i receive") || clean.contains("aaya") ||
            clean.contains("show") || clean.contains("bolo") || clean.contains("read")
        ) {
            return ParsedCommandResult(JarvisCommand.SmartNotificationAction("summary", userSpeech = clean), 0.97f, "NOTIF_SUMMARY")
        }
        return null
    }

    private fun parseLockUnlockCommand(clean: String): ParsedCommandResult? {
        val unlockPatterns = listOf(
            Regex("^(?:please\\s+|can you\\s+|could you\\s+|just\\s+)?(?:unlock|wake(?:\\s+up)?|open\\s+lock\\s+of)\\s+(?:the\\s+|my\\s+)?(?:phone|mobile|device|screen)$"),
            Regex("^(?:phone|mobile|device|screen|lock)(?:\\s+ta|\\s+ko)?\\s+(?:unlock|anlock|kholo|khule\\s+dao|khol\\s+do)(?:\\s+(?:karo|kardo|kar\\s+do|koro|kore\\s+dao|please))?$"),
            Regex("^(?:unlock|anlock)\\s+(?:karo|kardo|kar\\s+do|koro|kore\\s+dao)$"),
            Regex("^(?:ফোন|মোবাইল|স্ক্রিন|লক)\\s*(?:টা)?\\s*(?:আনলক|খোলো|খুলে\\s+দাও)(?:\\s+করো)?$"),
            Regex("^(?:फोन|मोबाइल|स्क्रीन|लॉक)\\s*(?:को)?\\s*(?:अनलॉक|खोलो|खोल\\s+दो)(?:\\s+करो)?$")
        )
        if (unlockPatterns.any { clean.matches(it) }) {
            return ParsedCommandResult(JarvisCommand.UnlockPhone, 0.98f, "UNLOCK_PHONE")
        }

        val lockPatterns = listOf(
            Regex("^(?:please\\s+|can you\\s+|could you\\s+|just\\s+)?lock\\s+(?:the\\s+|my\\s+)?(?:phone|mobile|device|screen)$"),
            Regex("^(?:phone|mobile|device|screen)(?:\\s+ta|\\s+ko)?\\s+(?:lock|band|off)(?:\\s+(?:karo|kardo|kar\\s+do|koro|kore\\s+dao|please))?$"),
            Regex("^screen\\s+off(?:\\s+(?:karo|kardo|koro|kore\\s+dao))?$"),
            Regex("^(?:ফোন|মোবাইল|স্ক্রিন)(?:\\s+টা)?\\s*(?:লক\\s+করো|লক\\s+করে\\s+দাও|বন্ধ\\s+করো)$"),
            Regex("^(?:फोन|मोबाइल|स्क्रीन)(?:\\s+को)?\\s*(?:लॉक\\s+करो|लॉक\\s+कर\\s+दो)$")
        )
        if (lockPatterns.any { clean.matches(it) }) {
            return ParsedCommandResult(JarvisCommand.LockPhone, 0.98f, "LOCK_PHONE")
        }
        return null
    }

    private fun parseVoiceChangeCommand(clean: String): ParsedCommandResult? {
        val mentionsVoice = clean.contains("voice") || clean.contains("aawaz") || clean.contains("awaz") ||
            clean.contains("gola") || clean.contains("ভয়েস") || clean.contains("আওয়াজ") ||
            clean.contains("গলা") || clean.contains("आवाज़") || clean.contains("आवाज") ||
            clean.contains("वॉइस") || clean.contains("elevenlabs") ||
            listOf("aoede", "kore", "fenrir", "puck", "charon", "zephyr").any { clean.contains(it) }

        if (!mentionsVoice) return null
        // Never hijack owner enrollment ("enroll voice"), voice calls, singing requests, or WhatsApp commands
        if (clean.contains("enroll") || clean.contains("profile") || clean.contains("whatsapp") || clean.contains("call") ||
            clean.contains("sing") || clean.contains("song") || clean.contains("gana") || clean.contains("gaana") ||
            clean.contains("gaan") || clean.contains("গান") || clean.contains("गाना")) return null

        val listIntent = clean.contains("list") || clean.contains("kaun") || clean.contains("kon kon") ||
            clean.contains("what voice") || clean.contains("which voice")
        if (listIntent) {
            return ParsedCommandResult(JarvisCommand.ChangeVoice(targetVoice = clean, action = "list"), 0.96f, "LIST_VOICES")
        }

        val changeVerb = clean.contains("change") || clean.contains("switch") || clean.contains("badlo") ||
            clean.contains("badal") || clean.contains("bodlao") || clean.contains("lagao") ||
            clean.contains("koro") || clean.contains("karo") || clean.contains("set") ||
            clean.contains("enable") || clean.contains("disable") || clean.contains("on") ||
            clean.contains("off") || clean.contains("চেঞ্জ") || clean.contains("বদলা") ||
            clean.contains("बदलो") || clean.contains("चेंज") || clean.contains("लगाओ")
        if (changeVerb) {
            return ParsedCommandResult(JarvisCommand.ChangeVoice(targetVoice = clean, action = "change"), 0.97f, "CHANGE_VOICE")
        }
        return null
    }

    private fun parsePersonalitySwitchCommand(clean: String): ParsedCommandResult? {
        val hasModeIntent = clean.contains("mode") || clean.contains("persona") ||
            clean.contains("ban jao") || clean.contains("bano") || clean.contains("hou") || clean.contains("হও") || clean.contains("মোড")
        if (!hasModeIntent) return null
        val actionVerb = clean.contains("on") || clean.contains("lagao") || clean.contains("enable") ||
            clean.contains("activate") || clean.contains("switch") || clean.contains("set") ||
            clean.contains("karo") || clean.contains("koro") || clean.contains("ban") || clean.contains("মোড") ||
            clean.contains("ऑन") || clean.contains("लगाओ") || clean.contains("चालू")
        if (!actionVerb) return null

        return when {
            clean.contains("content creator") || clean.contains("creator mode") || clean.contains("youtube mode") -> {
                ParsedCommandResult(
                    JarvisCommand.ChangePersonality(com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_CONTENT_CREATOR),
                    0.97f,
                    "SWITCH_PERSONALITY_CREATOR"
                )
            }
            clean.contains("angry") || clean.contains("gussa") || clean.contains("naraaz") || clean.contains("naraz") ||
                clean.contains("raag") || clean.contains("রাগী") || clean.contains("রাগ") || clean.contains("गुस्सा") -> {
                ParsedCommandResult(
                    JarvisCommand.ChangePersonality(com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_ANGRY_GF),
                    0.97f,
                    "SWITCH_PERSONALITY_ANGRY"
                )
            }
            clean.contains("girlfriend") || clean.contains("gf mode") || clean.contains("pari") || clean.contains("sweet") -> {
                ParsedCommandResult(
                    JarvisCommand.ChangePersonality(com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_GIRLFRIEND),
                    0.96f,
                    "SWITCH_PERSONALITY_GF"
                )
            }
            clean.contains("boyfriend") || clean.contains("kabir") -> {
                ParsedCommandResult(
                    JarvisCommand.ChangePersonality(com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_BOYFRIEND),
                    0.96f,
                    "SWITCH_PERSONALITY_BF"
                )
            }
            clean.contains("jarvis mode") || clean.contains("normal mode") || clean.contains("assistant mode") -> {
                ParsedCommandResult(
                    JarvisCommand.ChangePersonality(com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_ASSISTANT),
                    0.95f,
                    "SWITCH_PERSONALITY_DEFAULT"
                )
            }
            else -> null
        }
    }

    private fun parseNumericLevel(token: String): Int? {
        val clean = token.lowercase(Locale.ROOT).trim()
        clean.toIntOrNull()?.let { return it.coerceIn(0, 100) }
        return when (clean) {
            "zero", "mute", "min", "minimum", "lowest", "silence", "nil", "off" -> 0
            "ten" -> 10
            "twenty" -> 20
            "twenty five", "quarter" -> 25
            "thirty" -> 30
            "forty" -> 40
            "fifty", "half" -> 50
            "sixty" -> 60
            "seventy" -> 70
            "seventy five" -> 75
            "eighty" -> 80
            "ninety" -> 90
            "hundred", "full", "max", "maximum", "highest" -> 100
            else -> null
        }
    }
}
