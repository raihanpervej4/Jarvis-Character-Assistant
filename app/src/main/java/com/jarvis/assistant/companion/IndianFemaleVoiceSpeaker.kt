package com.jarvis.assistant.companion

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.telephony.TelephonyManager
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.ElevenLabsVoiceEngine
import com.jarvis.assistant.audio.GeminiNativeVoiceSpeaker
import com.jarvis.assistant.audio.SpeechCoordinator
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.character.CharacterStateEngine
import com.jarvis.assistant.character.MouthViseme
import com.jarvis.assistant.character.VisemeFrame
import com.jarvis.assistant.character.VisemeLipSyncEngine
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

enum class SpeakResult {
    QUEUED,
    SKIPPED_CALL_OR_ACTIVE,
    SKIPPED_DND
}

/**
 * Shared single voice output engine used across Proactive Smart Companion, Battery Alerts,
 * WhatsApp announcements, Notifications, and local fallbacks.
 * Uses the configured ElevenLabs voice everywhere when enabled, and falls back seamlessly on the
 * Main Looper to a natural Indian TTS voice with strict mutual exclusion so two voices never overlap.
 */
object IndianFemaleVoiceSpeaker {

    private const val TAG = "IndianFemaleSpeaker"

    private data class QueuedLine(
        val id: String,
        val text: String,
        val languageCode: String // "hi", "bn", "en"
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val queue = ConcurrentLinkedQueue<QueuedLine>()
    private val completionCallbacks = ConcurrentHashMap<String, () -> Unit>()
    private val activeTextsByUtterance = ConcurrentHashMap<String, String>()
    private val elevenLabsExecutor = Executors.newSingleThreadExecutor()
    private val ttsVisemeLock = Any()
    private var ttsVisemeThread: Thread? = null
    @Volatile
    private var ttsRangeEventsObserved = false
    @Volatile
    private var currentActiveUtteranceId: String? = null

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    @Volatile
    private var isAndroidTtsSpeaking = false
    private var focusRequest: AudioFocusRequest? = null

    init {
        SpeechCoordinator.registerStopHandler(SpeechCoordinator.Engine.ANDROID_TTS) {
            stopAndroidTtsOnly()
        }
    }

    fun isSpeaking(): Boolean = isAndroidTtsSpeaking ||
        runCatching { tts?.isSpeaking == true }.getOrDefault(false) ||
        ElevenLabsVoiceEngine.isBusy() ||
        GeminiNativeVoiceSpeaker.isBusy()

    fun stopSpeaking(stopElevenLabs: Boolean = true) {
        if (stopElevenLabs) {
            ElevenLabsVoiceEngine.stopPlayback()
        }
        GeminiNativeVoiceSpeaker.stopPlayback()
        stopAndroidTtsOnly()
    }

    fun stopAndroidTtsOnly() {
        queue.clear()
        activeTextsByUtterance.clear()
        currentActiveUtteranceId = null
        stopTtsVisemeDriver()
        val callbacks = completionCallbacks.values.toList()
        completionCallbacks.clear()
        isAndroidTtsSpeaking = false
        CharacterStateEngine.onSpeechAudioStopped()
        runOnMain {
            runCatching { tts?.stop() }
            abandonFocus(appContext)
        }
        callbacks.forEach { runCatching { it.invoke() } }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    fun speak(
        context: Context,
        utteranceId: String,
        text: String,
        languageCode: String = "hi",
        allowOverMusic: Boolean = false,
        respectDnd: Boolean = true,
        bypassBusyGuard: Boolean = false,
        skipElevenLabs: Boolean = false,
        onComplete: (() -> Unit)? = null
    ): SpeakResult {
        val ctx = context.applicationContext
        appContext = ctx
        if (text.isBlank()) {
            onComplete?.invoke()
            return SpeakResult.SKIPPED_CALL_OR_ACTIVE
        }

        if (!bypassBusyGuard && isBusyWithCallOrImportantActivity(ctx, allowOverMusic = allowOverMusic)) {
            Log.i(TAG, "Skipped speaking [$utteranceId]: phone call or important activity active.")
            onComplete?.invoke()
            return SpeakResult.SKIPPED_CALL_OR_ACTIVE
        }
        if (respectDnd && isDoNotDisturbActive(ctx)) {
            Log.i(TAG, "Skipped speaking [$utteranceId]: Android Do Not Disturb active.")
            onComplete?.invoke()
            return SpeakResult.SKIPPED_DND
        }

        if (!SpeechCoordinator.shouldSpeak(text, windowMs = 2500L)) {
            Log.d(TAG, "Skipped duplicate announcement [$utteranceId]")
            onComplete?.invoke()
            return SpeakResult.SKIPPED_CALL_OR_ACTIVE
        }

        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val isCrying = prefs?.isEmotionalCryingVoiceSelected == true
        val isSukuna = prefs?.isSukunaVoiceSelected == true
        val spokenText = if (isCrying) ElevenLabsVoiceEngine.shapeEmotionalCryingText(text) else text
        val elevenLabsActive = !skipElevenLabs && (prefs?.isElevenLabsReady() == true) && (prefs?.elevenLabsLiveEnabled == true || isCrying || isSukuna)
        val hasGeminiKey = prefs?.apiKey?.isNotBlank() == true
        val personality = prefs?.personality ?: com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_ASSISTANT

        if (elevenLabsActive || hasGeminiKey) {
            elevenLabsExecutor.execute {
                var played = false
                if (elevenLabsActive) {
                    played = ElevenLabsVoiceEngine.speakBlocking(
                        context = ctx,
                        text = spokenText,
                        allowOverMusic = allowOverMusic,
                        respectDnd = respectDnd,
                        bypassCallGuard = bypassBusyGuard
                    )
                }
                if (!played && hasGeminiKey && !(!bypassBusyGuard && isBusyWithCallOrImportantActivity(ctx, allowOverMusic = allowOverMusic))) {
                    Log.i(TAG, "Using natural Gemini Live voice speaker for [$utteranceId] (matching ${prefs?.voice})")
                    played = GeminiNativeVoiceSpeaker.speakBlocking(
                        context = ctx,
                        text = spokenText,
                        personality = personality
                    )
                }
                if (played) {
                    onComplete?.invoke()
                } else {
                    Log.w(TAG, "Cloud voices unavailable for [$utteranceId]; falling back to on-device natural TTS")
                    enqueueAndroidTts(ctx, utteranceId, spokenText, languageCode, onComplete)
                }
            }
            return SpeakResult.QUEUED
        }

        enqueueAndroidTts(ctx, utteranceId, spokenText, languageCode, onComplete)
        return SpeakResult.QUEUED
    }

    private fun enqueueAndroidTts(
        ctx: Context,
        utteranceId: String,
        text: String,
        languageCode: String,
        onComplete: (() -> Unit)? = null
    ) {
        if (onComplete != null) {
            completionCallbacks[utteranceId] = onComplete
        }
        queue.offer(QueuedLine(utteranceId, text, languageCode))
        runOnMain {
            ensureInitialized(ctx)
            if (ttsReady) {
                flushQueue(ctx)
            }
        }
    }

    fun isBusyWithCallOrImportantActivity(context: Context, allowOverMusic: Boolean = false): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val mode = am?.mode ?: AudioManager.MODE_NORMAL
        val sessionRunning = JarvisConversationService.isSessionOn.value
        // Treat MODE_IN_COMMUNICATION as an external VoIP call only when JARVIS itself isn't routing headset audio.
        if (mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_RINGTONE ||
            (mode == AudioManager.MODE_IN_COMMUNICATION && !sessionRunning)
        ) {
            return true
        }
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        try {
            @Suppress("DEPRECATION")
            val callState = tm?.callState ?: TelephonyManager.CALL_STATE_IDLE
            if (callState != TelephonyManager.CALL_STATE_IDLE) return true
        } catch (_: SecurityException) {
            // AudioManager mode check still covers active calls safely
        } catch (_: Exception) {}

        // Only wait if JARVIS is actively mid-utterance, never merely when mic is idle/listening
        if (JarvisConversationService.conversationState.value == com.jarvis.assistant.data.model.ConversationState.SPEAKING) {
            return true
        }

        // For casual check-ins / greetings, wait if the user is watching/listening to media
        if (!allowOverMusic && am?.isMusicActive == true) {
            return true
        }
        return false
    }

    fun isDoNotDisturbActive(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
            filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    private fun ensureInitialized(context: Context) {
        if (tts != null) return
        try {
            tts = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            isAndroidTtsSpeaking = true
                            currentActiveUtteranceId = utteranceId
                            ttsRangeEventsObserved = false
                            val spokenText = utteranceId?.let { activeTextsByUtterance[it] }.orEmpty()
                            CharacterStateEngine.onSpeechAudioStarted(spokenText)
                            if (spokenText.isNotBlank()) {
                                startFallbackTtsVisemeTimeline(utteranceId, spokenText)
                            }
                        }

                        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                            ttsRangeEventsObserved = true
                            val spokenText = utteranceId?.let { activeTextsByUtterance[it] } ?: return
                            if (start < 0 || end <= start || end > spokenText.length) return
                            val slice = spokenText.substring(start, end)
                            val visemes = VisemeLipSyncEngine.extractVisemesFromText(slice)
                            if (visemes.isEmpty()) return
                            stopTtsVisemeDriver()
                            val stepMs = (slice.length * 44L).coerceIn(55L, 320L) / visemes.size.coerceAtLeast(1)
                            synchronized(ttsVisemeLock) {
                                ttsVisemeThread = Thread {
                                    for (v in visemes) {
                                        if (Thread.currentThread().isInterrupted || !isAndroidTtsSpeaking || currentActiveUtteranceId != utteranceId) break
                                        val effectiveViseme = if (v == MouthViseme.SIL) MouthViseme.AA else v
                                        val intensity = if (v == MouthViseme.SIL) 0.28f else 0.78f
                                        CharacterStateEngine.onExternalVisemeFrame(
                                            VisemeFrame(viseme = effectiveViseme, intensity = intensity)
                                        )
                                        try { Thread.sleep(stepMs.coerceIn(32L, 95L)) } catch (_: InterruptedException) { break }
                                    }
                                }.apply { isDaemon = true; start() }
                            }
                        }

                        override fun onDone(utteranceId: String?) {
                            finishUtterance(utteranceId)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            finishUtterance(utteranceId)
                        }
                        override fun onError(utteranceId: String?, errorCode: Int) {
                            finishUtterance(utteranceId)
                        }
                    })
                    ttsReady = true
                    appContext?.let { ctx -> runOnMain { flushQueue(ctx) } }
                } else {
                    Log.w(TAG, "TTS init status=$status")
                    val cbs = completionCallbacks.values.toList()
                    completionCallbacks.clear()
                    cbs.forEach { runCatching { it.invoke() } }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize TTS", e)
            val cbs = completionCallbacks.values.toList()
            completionCallbacks.clear()
            cbs.forEach { runCatching { it.invoke() } }
        }
    }

    private fun finishUtterance(utteranceId: String?) {
        if (!utteranceId.isNullOrBlank()) {
            activeTextsByUtterance.remove(utteranceId)
            if (currentActiveUtteranceId == utteranceId) {
                currentActiveUtteranceId = null
                stopTtsVisemeDriver()
            }
            completionCallbacks.remove(utteranceId)?.let { runCatching { it.invoke() } }
        }
        val c = appContext
        if (queue.isEmpty() || c == null) {
            isAndroidTtsSpeaking = false
            CharacterStateEngine.onSpeechAudioStopped()
            abandonFocus(c)
        } else {
            runOnMain { flushQueue(c) }
        }
    }

    private fun startFallbackTtsVisemeTimeline(utteranceId: String?, spokenText: String) {
        stopTtsVisemeDriver()
        val estMs = (spokenText.length * 65L).coerceIn(500L, 18_000L)
        val timeline = VisemeLipSyncEngine.buildTextVisemeTimeline(spokenText, estMs)
        if (timeline.isEmpty()) return
        synchronized(ttsVisemeLock) {
            ttsVisemeThread = Thread {
                val startAt = System.currentTimeMillis()
                try {
                    while (!Thread.currentThread().isInterrupted &&
                        isAndroidTtsSpeaking &&
                        currentActiveUtteranceId == utteranceId
                    ) {
                        if (ttsRangeEventsObserved) break
                        val elapsed = System.currentTimeMillis() - startAt
                        if (elapsed > estMs) break
                        val frame = VisemeLipSyncEngine.sampleTimelineAt(timeline, elapsed)
                        CharacterStateEngine.onExternalVisemeFrame(frame)
                        Thread.sleep(36L)
                    }
                } catch (_: InterruptedException) {
                }
            }.apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun stopTtsVisemeDriver() {
        synchronized(ttsVisemeLock) {
            ttsVisemeThread?.interrupt()
            ttsVisemeThread = null
        }
    }

    @Synchronized
    private fun flushQueue(context: Context) {
        val engine = tts ?: return
        if (!ttsReady || queue.isEmpty()) return
        SpeechCoordinator.notifyStarting(SpeechCoordinator.Engine.ANDROID_TTS)
        requestTransientFocus(context)
        while (queue.isNotEmpty()) {
            val line = queue.poll() ?: break
            activeTextsByUtterance[line.id] = line.text
            configureVoiceForLanguage(engine, line.languageCode)
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, line.id)
            }
            isAndroidTtsSpeaking = true
            val rc = engine.speak(line.text, TextToSpeech.QUEUE_ADD, params, line.id)
            if (rc == TextToSpeech.ERROR) {
                Log.w(TAG, "TTS speak failed with locale ${line.languageCode}, retrying with Locale.US")
                engine.language = Locale.US
                val retryRc = engine.speak(line.text, TextToSpeech.QUEUE_ADD, params, line.id)
                if (retryRc == TextToSpeech.ERROR) {
                    finishUtterance(line.id)
                }
            }
        }
    }

    private fun activePersonality(): String {
        return try {
            JarvisApp.instance.preferences.personality
        } catch (_: Exception) {
            com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_ASSISTANT
        }
    }

    private fun isMalePersona(): Boolean {
        val p = activePersonality()
        return p == com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_ANGRY_GF ||
            p == com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_BOYFRIEND
    }

    private fun configureVoiceForLanguage(engine: TextToSpeech, languageCode: String) {
        val isSukunaVoice = try { JarvisApp.instance.preferences.isSukunaVoiceSelected } catch (_: Exception) { false }
        val preferMale = isMalePersona() || isSukunaVoice
        val bestVoice = selectBestNaturalVoice(engine, languageCode, preferMale = preferMale)
        if (bestVoice != null) {
            engine.voice = bestVoice
        } else {
            val targetLocale = when (languageCode.lowercase(Locale.ROOT)) {
                "bn" -> Locale("bn", "IN")
                "en" -> Locale("en", "IN")
                else -> Locale("hi", "IN")
            }
            if (engine.isLanguageAvailable(targetLocale) >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = targetLocale
            } else {
                val hi = Locale("hi", "IN")
                val enIn = Locale("en", "IN")
                when {
                    engine.isLanguageAvailable(hi) >= TextToSpeech.LANG_AVAILABLE -> engine.language = hi
                    engine.isLanguageAvailable(enIn) >= TextToSpeech.LANG_AVAILABLE -> engine.language = enIn
                    else -> engine.language = Locale.US
                }
            }
        }
        // Natural emotional resonance matched to active persona gender & mood
        val isEmotionalCrying = try { JarvisApp.instance.preferences.isEmotionalCryingVoiceSelected } catch (_: Exception) { false }
        val isSukuna = try { JarvisApp.instance.preferences.isSukunaVoiceSelected } catch (_: Exception) { false }
        if (isSukuna || preferMale) {
            val isAngry = activePersonality() == com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_ANGRY_GF
            engine.setPitch(when {
                isSukuna -> 0.86f
                isAngry -> 0.92f
                else -> 0.96f
            })
            engine.setSpeechRate(when {
                isSukuna -> 0.94f
                isAngry -> 1.04f
                else -> 0.99f
            })
        } else if (isEmotionalCrying) {
            // Soft, breathy, trembling slow delivery for Emotional Female – Crying Voice fallback
            engine.setPitch(1.06f)
            engine.setSpeechRate(0.84f)
        } else {
            engine.setPitch(1.03f)
            engine.setSpeechRate(0.98f)
        }
    }

    private fun selectBestNaturalVoice(engine: TextToSpeech, preferredLang: String, preferMale: Boolean): Voice? {
        return try {
            val voices = engine.voices?.toList().orEmpty()
            val scored = voices.mapNotNull { v ->
                val loc = v.locale ?: return@mapNotNull null
                val lang = loc.language.lowercase(Locale.ROOT)
                val country = loc.country.uppercase(Locale.ROOT)
                val name = v.name.lowercase(Locale.ROOT)

                val relevant = (lang == preferredLang && (country == "IN" || country == "BD" || country.isEmpty())) ||
                    ((lang == "hi" || lang == "en" || lang == "bn") && country == "IN")
                if (!relevant) return@mapNotNull null

                var score = when {
                    v.quality >= Voice.QUALITY_VERY_HIGH -> 35
                    v.quality >= Voice.QUALITY_HIGH -> 20
                    else -> 0
                }
                if (!v.isNetworkConnectionRequired) score += 10
                if (lang == preferredLang) score += 60
                if (country == "IN") score += 25

                val looksFemale = name.contains("female") || name.contains("hia") || name.contains("hie") ||
                    name.contains("end") || name.contains("ena") || name.contains("bni") ||
                    name.contains("bna") || name.contains("f0") || name.contains("-sfg")
                val looksMale = (name.contains("male") && !name.contains("female")) ||
                    name.contains("hib") || name.contains("hid") || name.contains("enb") ||
                    name.contains("enc") || name.contains("bnb") || name.contains("-iom") ||
                    name.contains("-iod") || name.contains("m0")

                if (preferMale) {
                    if (looksMale) score += 55
                    if (looksFemale) score -= 55
                } else {
                    if (looksFemale) score += 50
                    if (looksMale) score -= 60
                }
                v to score
            }
            scored.maxByOrNull { it.second }?.first
        } catch (_: Exception) {
            null
        }
    }

    private fun requestTransientFocus(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
            }
            focusRequest?.let { am.requestAudioFocus(it) }
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private fun abandonFocus(context: Context?) {
        val am = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }
}
