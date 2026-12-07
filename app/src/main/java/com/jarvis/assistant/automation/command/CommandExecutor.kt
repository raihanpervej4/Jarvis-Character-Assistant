package com.jarvis.assistant.automation.command

import android.util.Log
import com.jarvis.assistant.automation.phone.PhoneControlManager
import com.jarvis.assistant.automation.whatsapp.WhatsAppAssistant
import com.jarvis.assistant.automation.youtube.YouTubeAutomationManager
import com.jarvis.assistant.data.memory.MemoryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CommandExecutor(
    private val phoneManager: PhoneControlManager,
    private val youtubeManager: YouTubeAutomationManager,
    private val whatsappAssistant: WhatsAppAssistant,
    private val memoryManager: MemoryManager
) {
    companion object {
        private const val TAG = "CommandExecutor"
    }

    suspend fun execute(command: JarvisCommand): String = withContext(Dispatchers.Main) {
        Log.i(TAG, "Executing command: $command")
        when (command) {
            // YouTube
            is JarvisCommand.PlayYouTube -> {
                val resolvedSong = memoryManager.resolveSongQuery(command.query)
                memoryManager.trackSongPlay(resolvedSong)
                youtubeManager.playVideo(resolvedSong)
            }
            is JarvisCommand.SearchYouTube -> youtubeManager.searchYouTube(command.query)
            is JarvisCommand.PauseMedia -> youtubeManager.pausePlayback()
            is JarvisCommand.ResumeMedia -> youtubeManager.resumePlayback()
            is JarvisCommand.NextMedia -> youtubeManager.nextMedia()
            is JarvisCommand.PreviousMedia -> youtubeManager.previousMedia()
            is JarvisCommand.SubscribeChannel -> youtubeManager.subscribeToChannel()
            is JarvisCommand.ToggleFullscreen -> youtubeManager.toggleFullscreen()

            // Phone Controls
            is JarvisCommand.Flash -> phoneManager.setFlashlight(command.enabled)
            is JarvisCommand.Brightness -> {
                if (command.isRelative) {
                    phoneManager.adjustBrightness(command.delta > 0)
                } else {
                    phoneManager.setBrightnessPercent(command.level)
                }
            }
            is JarvisCommand.Volume -> {
                if (command.isRelative) {
                    phoneManager.adjustVolume(command.delta > 0)
                } else {
                    phoneManager.setVolumePercent(command.level)
                }
            }
            is JarvisCommand.OpenApp -> phoneManager.openApp(command.packageName)
            is JarvisCommand.OpenWebUrls -> phoneManager.openMultipleUrls(command.urls)
            is JarvisCommand.OpenOwnerSocial -> {
                if (phoneManager.openSocialPlatform(command.platform)) {
                    "Opening ${command.platform.displayName}."
                } else {
                    "Could not open ${command.platform.displayName}."
                }
            }
            is JarvisCommand.PhoneCall -> {
                val caller = com.jarvis.assistant.JarvisApp.instance.smartVoiceCaller
                when (val prep = caller.prepareCall(command.contactOrNumber)) {
                    is com.jarvis.assistant.automation.calling.CallPrepareOutcome.ReadyForConfirmation -> prep.promptMessage
                    is com.jarvis.assistant.automation.calling.CallPrepareOutcome.BlockedEmergency -> prep.reason
                    is com.jarvis.assistant.automation.calling.CallPrepareOutcome.MultipleMatches -> prep.message
                    is com.jarvis.assistant.automation.calling.CallPrepareOutcome.UnknownContact -> prep.message
                }
            }
            is JarvisCommand.SearchWeb -> phoneManager.searchWeb(command.query)

            // WhatsApp
            is JarvisCommand.WhatsAppMessage -> whatsappAssistant.sendMessageDirectly(command.contact, command.message)
            is JarvisCommand.WhatsAppCall -> whatsappAssistant.makeCall(command.contact, command.video)
            is JarvisCommand.WhatsAppDeleteMessage -> whatsappAssistant.deleteLastMessage(command.contact, command.forEveryone)
            is JarvisCommand.SetWhatsAppAutomation -> {
                val manager = com.jarvis.assistant.JarvisApp.instance.whatsAppAutomationManager
                manager.setAutomationEnabled(command.enabled, enableAutoReply = command.enabled)
                if (command.enabled) {
                    if (com.jarvis.assistant.util.PermissionHelper.isNotificationListenerEnabled(com.jarvis.assistant.JarvisApp.instance)) {
                        "WhatsApp Auto-Reply Automation is now enabled."
                    } else {
                        "WhatsApp Auto-Reply Automation enabled. Please grant Notification Access in Settings to receive WhatsApp messages."
                    }
                } else {
                    "WhatsApp Auto-Reply Automation is now disabled."
                }
            }
            is JarvisCommand.InstagramAction -> {
                val ctrl = com.jarvis.assistant.JarvisApp.instance.instagramVoiceController
                ctrl.handleAction(
                    action = command.action,
                    captionTopic = command.topic,
                    confirmed = command.confirmed
                ).message
            }
            is JarvisCommand.SmartNotificationAction -> {
                val reader = com.jarvis.assistant.JarvisApp.instance.smartNotificationReaderManager
                val resp = reader.handleVoiceRequest(
                    action = command.action,
                    targetFilter = command.targetFilter,
                    userUtterance = command.userSpeech
                )
                reader.speakInIndianFemaleVoice(resp.spokenText, resp.languageCode)
                resp.spokenText
            }
            is JarvisCommand.ConfirmAction -> {
                if (command.confirmed) {
                    whatsappAssistant.confirmAndSend()
                } else {
                    whatsappAssistant.cancelDraft()
                }
            }
            is JarvisCommand.DisambiguationChoice -> whatsappAssistant.handleDisambiguationChoice(command.choice)

            // Memory
            is JarvisCommand.Remember -> memoryManager.rememberFact(command.text)
            is JarvisCommand.Forget -> memoryManager.forgetFact(command.query)
            is JarvisCommand.WhatDoYouRemember -> memoryManager.getWhatDoYouRemember()
            is JarvisCommand.RecallBirthday -> memoryManager.getBirthdayResponse()
            is JarvisCommand.RecallFavoriteSong -> memoryManager.getFavoriteSongResponse()
            is JarvisCommand.RecallRoutine -> memoryManager.getRoutineResponse()
            is JarvisCommand.LockPhone -> com.jarvis.assistant.automation.phone.DeviceLockController.lockPhone(
                com.jarvis.assistant.JarvisApp.instance,
                speakConfirmation = true
            ).message
            is JarvisCommand.UnlockPhone -> com.jarvis.assistant.automation.phone.DeviceLockController.unlockPhone(
                com.jarvis.assistant.JarvisApp.instance,
                speakConfirmation = true
            ).message
            is JarvisCommand.ChangeVoice -> com.jarvis.assistant.audio.VoiceSwitcherManager.applyVoiceCommand(
                context = com.jarvis.assistant.JarvisApp.instance,
                rawTarget = command.targetVoice,
                actionHint = command.action,
                speakConfirmation = true,
                delayRestartForLiveTool = false
            ).message
            is JarvisCommand.ChangePersonality -> com.jarvis.assistant.audio.VoiceSwitcherManager.applyPersonalityCommand(
                context = com.jarvis.assistant.JarvisApp.instance,
                personality = command.personality,
                speakConfirmation = true
            )
            is JarvisCommand.OpenLiveCameraVision -> {
                val app = com.jarvis.assistant.JarvisApp.instance
                app.startActivity(
                    android.content.Intent(
                        app,
                        com.jarvis.assistant.ui.vision.LiveCameraVisionActivity::class.java
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
                "Opening Live Camera Vision."
            }
            is JarvisCommand.SingStageSong -> {
                val app = com.jarvis.assistant.JarvisApp.instance
                if (command.stop) {
                    com.jarvis.assistant.audio.StageSongPlayer.stop()
                    "Stopped singing."
                } else {
                    com.jarvis.assistant.audio.StageSongPlayer.play(app)
                    ""
                }
            }
            is JarvisCommand.ChangeLanguage -> {
                val app = com.jarvis.assistant.JarvisApp.instance
                app.preferences.language = command.language
                if (com.jarvis.assistant.background.JarvisConversationService.isSessionOn.value) {
                    com.jarvis.assistant.background.JarvisConversationService.restartSession()
                }
                "Language changed to ${command.language}."
            }
            is JarvisCommand.CharacterDance -> {
                com.jarvis.assistant.background.JarvisConversationService.setDanceMode(command.start)
                if (command.start) "Dance mode started." else "Dance mode stopped."
            }
            is JarvisCommand.Create3dWebsite -> {
                val app = com.jarvis.assistant.JarvisApp.instance
                val file = com.jarvis.assistant.ui.web.Web3dCreator.generate3dWebsiteFile(app, command.topic)
                app.startActivity(
                    android.content.Intent(app, com.jarvis.assistant.ui.web.Web3dPreviewActivity::class.java)
                        .putExtra(com.jarvis.assistant.ui.web.Web3dPreviewActivity.EXTRA_FILE_PATH, file.absolutePath)
                        .putExtra(com.jarvis.assistant.ui.web.Web3dPreviewActivity.EXTRA_SITE_TITLE, command.topic)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
                "3D website created for ${command.topic}."
            }
            is JarvisCommand.ConfigureStrangerGuard -> {
                val app = com.jarvis.assistant.JarvisApp.instance
                app.preferences.isStrangerLockEnabled = command.enabled
                if (command.enabled) {
                    if (app.preferences.hasOwnerVoiceProfile()) {
                        app.preferences.isOwnerVoiceEnabled = true
                        "Stranger Guard activated. If anyone else speaks to me, I will warn them and lock the phone."
                    } else {
                        app.startActivity(
                            android.content.Intent(app, com.jarvis.assistant.ui.voice.VoiceEnrollmentActivity::class.java)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        )
                        "Stranger Guard enabled. Please enroll your voice profile first so I can recognize you."
                    }
                } else {
                    "Stranger Guard disabled."
                }
            }
            is JarvisCommand.HologramAction -> {
                val app = com.jarvis.assistant.JarvisApp.instance
                when (command.action) {
                    "open" -> {
                        app.startActivity(
                            android.content.Intent(app, com.jarvis.assistant.ui.hologram.HologramWorkspaceActivity::class.java)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        )
                        "Opening 3D Holographic Workspace."
                    }
                    "install_tool" -> {
                        com.jarvis.assistant.hologram.HologramEventBus.emit(
                            com.jarvis.assistant.hologram.HologramVoiceAction.InstallTool(command.value)
                        )
                        "Installed ${command.value} into your holographic hand."
                    }
                    else -> {
                        val v = command.value.lowercase()
                        val evt = when {
                            v.contains("rotate") -> com.jarvis.assistant.hologram.HologramVoiceAction.RotateObject(45f)
                            v.contains("zoom in") -> com.jarvis.assistant.hologram.HologramVoiceAction.ZoomObject(1.25f)
                            v.contains("zoom out") -> com.jarvis.assistant.hologram.HologramVoiceAction.ZoomObject(0.8f)
                            v.contains("left") -> com.jarvis.assistant.hologram.HologramVoiceAction.MoveObject(-0.35f, 0f)
                            v.contains("right") -> com.jarvis.assistant.hologram.HologramVoiceAction.MoveObject(0.35f, 0f)
                            v.contains("color") -> com.jarvis.assistant.hologram.HologramVoiceAction.ChangeColor("#FACC15")
                            v.contains("save") -> com.jarvis.assistant.hologram.HologramVoiceAction.SaveProject
                            else -> com.jarvis.assistant.hologram.HologramVoiceAction.CreateModel(v)
                        }
                        com.jarvis.assistant.hologram.HologramEventBus.emit(evt)
                        "Executed hologram command: ${command.value}."
                    }
                }
            }
            is JarvisCommand.GoToBackground -> "Going to background."
        }
    }
}
