package com.jarvis.assistant.automation.command

sealed class JarvisCommand {
    data class PlayYouTube(val query: String) : JarvisCommand()
    data class SearchYouTube(val query: String) : JarvisCommand()
    data class OpenApp(val packageName: String) : JarvisCommand()
    data class WhatsAppMessage(val contact: String, val message: String) : JarvisCommand()
    data class WhatsAppCall(val contact: String, val video: Boolean) : JarvisCommand()
    data class WhatsAppDeleteMessage(val contact: String?, val forEveryone: Boolean) : JarvisCommand()
    object SubscribeChannel : JarvisCommand()
    object ToggleFullscreen : JarvisCommand()
    data class Brightness(val level: Int, val isRelative: Boolean = false, val delta: Int = 0) : JarvisCommand()
    data class Volume(val level: Int, val isRelative: Boolean = false, val delta: Int = 0) : JarvisCommand()
    data class Flash(val enabled: Boolean) : JarvisCommand()
    data class Remember(val text: String) : JarvisCommand()
    data class Forget(val query: String) : JarvisCommand()
    object WhatDoYouRemember : JarvisCommand()
    data class SearchWeb(val query: String) : JarvisCommand()
    data class OpenWebUrls(val urls: List<String>) : JarvisCommand()
    data class PhoneCall(val contactOrNumber: String) : JarvisCommand()
    object PauseMedia : JarvisCommand()
    object ResumeMedia : JarvisCommand()
    object NextMedia : JarvisCommand()
    object PreviousMedia : JarvisCommand()
    data class ConfirmAction(val confirmed: Boolean) : JarvisCommand()
    data class DisambiguationChoice(val choice: String) : JarvisCommand()
    object RecallBirthday : JarvisCommand()
    object RecallFavoriteSong : JarvisCommand()
    object RecallRoutine : JarvisCommand()
    object GoToBackground : JarvisCommand()
    data class OpenOwnerSocial(
        val platform: com.jarvis.assistant.automation.social.OwnerSocialLinks.SocialPlatform
    ) : JarvisCommand()
    data class SetWhatsAppAutomation(val enabled: Boolean) : JarvisCommand()
    data class InstagramAction(
        val action: String,
        val topic: String = "",
        val confirmed: Boolean = false
    ) : JarvisCommand()
    data class SmartNotificationAction(
        val action: String,
        val targetFilter: String = "",
        val userSpeech: String = ""
    ) : JarvisCommand()
    object LockPhone : JarvisCommand()
    object UnlockPhone : JarvisCommand()
    data class ChangeVoice(
        val targetVoice: String = "",
        val action: String = "change"
    ) : JarvisCommand()
    data class ChangePersonality(
        val personality: String
    ) : JarvisCommand()
    object OpenLiveCameraVision : JarvisCommand()
    data class SingStageSong(
        val stop: Boolean = false
    ) : JarvisCommand()
    data class ChangeLanguage(
        val language: String
    ) : JarvisCommand()
    data class CharacterDance(
        val start: Boolean
    ) : JarvisCommand()
    data class Create3dWebsite(
        val topic: String
    ) : JarvisCommand()
    data class ConfigureStrangerGuard(
        val enabled: Boolean
    ) : JarvisCommand()
    data class HologramAction(
        val action: String,
        val value: String = ""
    ) : JarvisCommand()
}
