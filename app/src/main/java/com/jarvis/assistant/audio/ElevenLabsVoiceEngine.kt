package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.character.CharacterExpression
import com.jarvis.assistant.character.CharacterStateEngine
import com.jarvis.assistant.character.MouthViseme
import com.jarvis.assistant.character.VisemeFrame
import com.jarvis.assistant.character.VisemeLipSyncEngine
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class ElevenLabsVoiceItem(
    val voiceId: String,
    val name: String,
    val category: String
)

/**
 * ElevenLabs REST TTS + Voice Library client for custom/cloned realistic voices across
 * Hindi, Bengali, and English (using eleven_multilingual_v2 / eleven_flash_v2_5).
 */
object ElevenLabsVoiceEngine {

    private const val TAG = "ElevenLabsVoiceEngine"
    private const val BASE_URL = "https://api.elevenlabs.io/v1"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val playerLock = Any()
    private val synthesisLock = Any()
    private val speakSerializeLock = Any()
    private val activeRequestCount = AtomicInteger(0)

    @Volatile
    private var activePlayer: MediaPlayer? = null
    @Volatile
    private var activeCompletionLatch: CountDownLatch? = null
    @Volatile
    private var currentEnvelope: VisemeLipSyncEngine.DecodedAudioEnvelope? = null

    fun currentDecodedEnvelope(): VisemeLipSyncEngine.DecodedAudioEnvelope? = currentEnvelope

    fun currentPlaybackPositionMs(): Long = synchronized(playerLock) {
        try {
            val p = activePlayer
            if (p != null && p.isPlaying) p.currentPosition.toLong().coerceAtLeast(0L) else -1L
        } catch (_: Exception) {
            -1L
        }
    }

    init {
        SpeechCoordinator.registerStopHandler(SpeechCoordinator.Engine.ELEVENLABS) {
            stopPlayback()
        }
    }

    fun isBusy(): Boolean = activeRequestCount.get() > 0 || isPlaying()
    private var focusRequest: AudioFocusRequest? = null

    @Volatile
    var lastErrorMessage: String? = null
        private set

    @Volatile
    var lastErrorCode: Int = 0
        private set

    private const val FREE_FALLBACK_VOICE_ID = "EXAVITQu4vr4xnSDxMaL" // Sarah (verified Free Plan)
    private const val FREE_MALE_FALLBACK_VOICE_ID = "ErXwobaYiN019PkySvjV" // Antoni (Warm Male • Free Plan)
    const val EMOTIONAL_CRYING_VOICE_ID = "CoQByuTrT9gbKYx6QFL6" // Anika – Warm & Intimate Expressive Female
    const val EMOTIONAL_CRYING_VOICE_NAME = "Emotional Female – Crying Voice"
    const val SUKUNA_VOICE_ID = "ErXwobaYiN019PkySvjV" // Deep commanding male baseline / cloned from R.raw.voice_preview_sukuna
    const val SUKUNA_VOICE_NAME = "Sukuna"

    data class ElevenLabsProsody(
        val stability: Double,
        val similarityBoost: Double,
        val style: Double,
        val speed: Double
    )

    val BUILTIN_FREE_PRESETS: List<ElevenLabsVoiceItem> = listOf(
        ElevenLabsVoiceItem(EMOTIONAL_CRYING_VOICE_ID, "$EMOTIONAL_CRYING_VOICE_NAME (Anika • Expressive)", "emotional"),
        ElevenLabsVoiceItem(SUKUNA_VOICE_ID, "$SUKUNA_VOICE_NAME (Deep Commanding Male)", "male_cloned"),
        ElevenLabsVoiceItem("EXAVITQu4vr4xnSDxMaL", "Sarah (Sweet Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("9BWtsMINqrJLrRacOk9x", "Aria (Expressive Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("21m00Tcm4TlvDq8ikWAM", "Rachel (Calm Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("FGY2WhTYpPnrIDTdsKH5", "Laura (Warm Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("Xb7hH8MSUJpSbSDYk0k2", "Alice (Friendly Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("ErXwobaYiN019PkySvjV", "Antoni (Warm Male • Free Plan)", "premade"),
        ElevenLabsVoiceItem("IKne3meq5aSn9XLyUdCD", "Charlie (Casual Male • Free Plan)", "premade")
    )

    fun prosodyForContext(
        personality: String,
        isEmotionalCrying: Boolean,
        isSukuna: Boolean = false
    ): ElevenLabsProsody {
        if (isEmotionalCrying) {
            return ElevenLabsProsody(
                stability = 0.14,       // subtle trembling, shaky emotional delivery
                similarityBoost = 0.78,
                style = 0.92,           // deeply expressive tearful cadence
                speed = 0.88            // soft conversational pacing with natural sighs
            )
        }
        if (isSukuna) {
            return ElevenLabsProsody(
                stability = 0.36,
                similarityBoost = 0.86,
                style = 0.68,
                speed = 0.94
            )
        }
        return when (personality) {
            com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_ANGRY_GF -> ElevenLabsProsody(0.24, 0.80, 0.78, 1.0)
            com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_GIRLFRIEND -> ElevenLabsProsody(0.24, 0.85, 0.65, 0.96)
            com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_BOYFRIEND -> ElevenLabsProsody(0.30, 0.82, 0.62, 1.0)
            else -> ElevenLabsProsody(0.42, 0.78, 0.32, 1.0)
        }
    }

    /**
     * Shapes spoken dialogue with gentle breathing/hesitation pauses when
     * `Emotional Female – Crying Voice` is active while leaving facts untouched.
     */
    fun shapeEmotionalCryingText(text: String): String {
        val clean = text.trim()
        if (clean.isEmpty()) return clean
        return clean
            .replace(Regex("(?<=[^.])\\.\\s+"), "... ")
            .replace(Regex(",\\s+"), "... ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Resolves an existing Anika / Emotional Crying Voice from the ElevenLabs account,
     * clones the bundled reference audio via Instant Voice Cloning (`POST /v1/voices/add`)
     * if permitted by the account plan, or returns [EMOTIONAL_CRYING_VOICE_ID].
     */
    fun resolveOrCloneEmotionalCryingVoice(context: Context, apiKey: String): String {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val cached = prefs?.elevenLabsCryingClonedVoiceId.orEmpty()
        if (cached.isNotBlank()) return cached

        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return EMOTIONAL_CRYING_VOICE_ID

        fetchAccountVoices(cleanKey).getOrNull()?.let { voices ->
            val match = voices.firstOrNull {
                it.name.contains("crying", ignoreCase = true) ||
                    it.name.contains("anika", ignoreCase = true) ||
                    it.voiceId.equals(EMOTIONAL_CRYING_VOICE_ID, ignoreCase = true)
            }
            if (match != null) {
                prefs?.elevenLabsCryingClonedVoiceId = match.voiceId
                return match.voiceId
            }
        }

        // Attempt Instant Voice Cloning from the bundled reference audio sample
        val clonedId = runCatching {
            val sampleBytes = context.applicationContext.resources
                .openRawResource(R.raw.voice_preview_emotional_crying)
                .use { it.readBytes() }
            if (sampleBytes.isEmpty()) return@runCatching ""
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("name", EMOTIONAL_CRYING_VOICE_NAME)
                .addFormDataPart("description", "Expressive emotional crying Hindi/English female voice referenced from Anika")
                .addFormDataPart(
                    "files",
                    "anika_emotional_reference.mp3",
                    sampleBytes.toRequestBody("audio/mpeg".toMediaType())
                )
                .build()
            val req = Request.Builder()
                .url("$BASE_URL/voices/add")
                .post(body)
                .addHeader("xi-api-key", cleanKey)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    JSONObject(raw).optString("voice_id", "").trim()
                } else ""
            }
        }.getOrDefault("")

        if (clonedId.isNotBlank()) {
            prefs?.elevenLabsCryingClonedVoiceId = clonedId
            return clonedId
        }
        return EMOTIONAL_CRYING_VOICE_ID
    }

    /**
     * Resolves an existing 'Sukuna' male voice on the ElevenLabs account, clones the bundled
     * video sample (`R.raw.voice_preview_sukuna`) via Instant Voice Cloning (`POST /v1/voices/add`)
     * when permitted by the plan, or returns [SUKUNA_VOICE_ID].
     */
    fun resolveOrCloneSukunaVoice(context: Context, apiKey: String): String {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val cached = prefs?.elevenLabsSukunaClonedVoiceId.orEmpty()
        if (cached.isNotBlank()) return cached

        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return SUKUNA_VOICE_ID

        fetchAccountVoices(cleanKey).getOrNull()?.let { voices ->
            val match = voices.firstOrNull {
                it.name.contains("sukuna", ignoreCase = true)
            }
            if (match != null) {
                prefs?.elevenLabsSukunaClonedVoiceId = match.voiceId
                return match.voiceId
            }
        }

        val clonedId = runCatching {
            val sampleBytes = context.applicationContext.resources
                .openRawResource(R.raw.voice_preview_sukuna)
                .use { it.readBytes() }
            if (sampleBytes.isEmpty()) return@runCatching ""
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("name", SUKUNA_VOICE_NAME)
                .addFormDataPart("description", "Deep commanding calm male voice referenced from Sukuna video sample")
                .addFormDataPart(
                    "files",
                    "sukuna_male_reference.mp4",
                    sampleBytes.toRequestBody("video/mp4".toMediaType())
                )
                .build()
            val req = Request.Builder()
                .url("$BASE_URL/voices/add")
                .post(body)
                .addHeader("xi-api-key", cleanKey)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    JSONObject(raw).optString("voice_id", "").trim()
                } else ""
            }
        }.getOrDefault("")

        if (clonedId.isNotBlank()) {
            prefs?.elevenLabsSukunaClonedVoiceId = clonedId
            return clonedId
        }
        return SUKUNA_VOICE_ID
    }

    fun fetchAccountVoices(apiKey: String): Result<List<ElevenLabsVoiceItem>> {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return Result.failure(IllegalArgumentException("ElevenLabs API key is empty."))
        }
        val request = Request.Builder()
            .url("$BASE_URL/voices")
            .get()
            .addHeader("xi-api-key", cleanKey)
            .addHeader("Accept", "application/json")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return Result.failure(IllegalStateException("HTTP ${response.code}: ${extractErrorMessage(raw)}"))
                }
                val arr = JSONObject(raw).optJSONArray("voices")
                val list = mutableListOf<ElevenLabsVoiceItem>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("voice_id", "").trim()
                        val name = obj.optString("name", "").trim()
                        val cat = obj.optString("category", "custom").trim()
                        if (id.isNotBlank() && name.isNotBlank()) {
                            list.add(ElevenLabsVoiceItem(id, name, cat))
                        }
                    }
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Synthesizes [text] using the configured ElevenLabs API key & Voice ID and plays it
     * synchronously until playback completes or [stopPlayback] is invoked. Returns true if audio
     * playback started/completed cleanly, false if unconfigured or synthesis failed.
     */
    fun speakBlocking(
        context: Context,
        text: String,
        allowOverMusic: Boolean = true,
        respectDnd: Boolean = false,
        bypassCallGuard: Boolean = false,
        interruptPrevious: Boolean = false,
        onStart: (() -> Unit)? = null,
        onComplete: (() -> Unit)? = null
    ): Boolean {
        val ctx = context.applicationContext
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null } ?: return false
        if (!prefs.isElevenLabsReady() || text.isBlank()) return false

        if (!bypassCallGuard && IndianFemaleVoiceSpeaker.isBusyWithCallOrImportantActivity(ctx, allowOverMusic = allowOverMusic)) {
            return false
        }
        if (respectDnd && IndianFemaleVoiceSpeaker.isDoNotDisturbActive(ctx)) {
            return false
        }

        if (interruptPrevious) {
            stopPlayback()
        }

        activeRequestCount.incrementAndGet()
        return try {
            synchronized(speakSerializeLock) {
                val apiKey = prefs.elevenLabsApiKey.trim()
                val isEmotionalCrying = prefs.isEmotionalCryingVoiceSelected ||
                    prefs.elevenLabsVoiceId.trim().equals(EMOTIONAL_CRYING_VOICE_ID, ignoreCase = true)
                val isSukuna = prefs.isSukunaVoiceSelected ||
                    prefs.elevenLabsVoiceName.equals(SUKUNA_VOICE_NAME, ignoreCase = true) ||
                    (prefs.elevenLabsSukunaClonedVoiceId.isNotBlank() && prefs.elevenLabsVoiceId == prefs.elevenLabsSukunaClonedVoiceId)
                val voiceId = when {
                    isEmotionalCrying -> resolveOrCloneEmotionalCryingVoice(ctx, apiKey)
                    isSukuna -> resolveOrCloneSukunaVoice(ctx, apiKey)
                    else -> prefs.elevenLabsVoiceId.trim()
                }
                val modelId = prefs.elevenLabsModelId.trim().ifBlank { "eleven_multilingual_v2" }
                val effectiveText = if (isEmotionalCrying) shapeEmotionalCryingText(text) else text

                var mp3File = synthesizeWithTransientRetry(
                    context = ctx,
                    text = effectiveText,
                    apiKey = apiKey,
                    voiceId = voiceId,
                    modelId = modelId
                )
                // If selected library/custom voice requires paid plan (HTTP 402/404), auto-fallback to verified Free preset matching persona gender
                val fallbackPresetId = if (isSukuna || isMalePersonality(prefs.personality)) {
                    FREE_MALE_FALLBACK_VOICE_ID
                } else {
                    FREE_FALLBACK_VOICE_ID
                }
                if (mp3File == null && (lastErrorCode == 402 || lastErrorCode == 404) && !voiceId.equals(fallbackPresetId, ignoreCase = true)) {
                    Log.w(TAG, "Voice $voiceId returned HTTP $lastErrorCode; retrying seamlessly with Free Plan preset ($fallbackPresetId)")
                    mp3File = synthesizeWithTransientRetry(
                        context = ctx,
                        text = effectiveText,
                        apiKey = apiKey,
                        voiceId = fallbackPresetId,
                        modelId = modelId
                    )
                }
                if (mp3File == null) return false

                currentEnvelope = VisemeLipSyncEngine.decodeFileEnvelope(mp3File, stepMs = 25L)
                CharacterStateEngine.onSpeechAudioStarted(text)
                if (isEmotionalCrying) {
                    CharacterStateEngine.setManualExpression(CharacterExpression.SAD)
                }
                playAudioFile(ctx, mp3File, text, onStart, onComplete)
            }
        } finally {
            activeRequestCount.decrementAndGet()
        }
    }

    private fun synthesizeWithTransientRetry(
        context: Context,
        text: String,
        apiKey: String,
        voiceId: String,
        modelId: String
    ): File? {
        val first = synthesizeToCacheFile(context, text, apiKey, voiceId, modelId)
        if (first != null) return first
        if (lastErrorCode == 429 || lastErrorCode >= 500 || lastErrorCode == -1) {
            try {
                Thread.sleep(380L)
            } catch (_: InterruptedException) {
                return null
            }
            return synthesizeToCacheFile(context, text, apiKey, voiceId, modelId)
        }
        return null
    }

    private fun isMalePersonality(personality: String): Boolean {
        return personality == com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_ANGRY_GF ||
            personality == com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_BOYFRIEND
    }

    fun synthesizeToCacheFile(
        context: Context,
        text: String,
        apiKey: String,
        voiceId: String,
        modelId: String = "eleven_multilingual_v2"
    ): File? = synchronized(synthesisLock) {
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null }
        val activePersonality = prefs?.personality.orEmpty()
        val isCrying = (prefs?.isEmotionalCryingVoiceSelected == true) ||
            voiceId.equals(EMOTIONAL_CRYING_VOICE_ID, ignoreCase = true) ||
            (prefs?.elevenLabsCryingClonedVoiceId?.isNotBlank() == true && voiceId == prefs.elevenLabsCryingClonedVoiceId)
        val isSukuna = (prefs?.isSukunaVoiceSelected == true) ||
            (prefs?.elevenLabsSukunaClonedVoiceId?.isNotBlank() == true && voiceId == prefs.elevenLabsSukunaClonedVoiceId)
        val prosody = prosodyForContext(activePersonality, isCrying, isSukuna)
        val payload = JSONObject().apply {
            put("text", text.trim())
            put("model_id", modelId)
            put("voice_settings", JSONObject().apply {
                put("stability", prosody.stability)
                put("similarity_boost", prosody.similarityBoost)
                put("style", prosody.style)
                put("use_speaker_boost", true)
                if (prosody.speed != 1.0) put("speed", prosody.speed)
            })
        }

        val request = Request.Builder()
            .url("$BASE_URL/text-to-speech/$voiceId?output_format=mp3_44100_128")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addHeader("xi-api-key", apiKey)
            .addHeader("Accept", "audio/mpeg")
            .build()

        return try {
            lastErrorMessage = null
            lastErrorCode = 0
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    lastErrorCode = response.code
                    val err = response.body?.string().orEmpty()
                    val msg = "HTTP ${response.code}: ${extractErrorMessage(err)}"
                    lastErrorMessage = msg
                    Log.w(TAG, "ElevenLabs TTS failed $msg")
                    return null
                }
                val bytes = response.body?.bytes() ?: return null
                if (bytes.isEmpty()) return null
                cleanupOldCacheFiles(context.cacheDir)
                val out = File(context.cacheDir, "elevenlabs_tts_${System.currentTimeMillis()}.mp3")
                out.writeBytes(bytes)
                out
            }
        } catch (e: Exception) {
            lastErrorCode = -1
            lastErrorMessage = e.message ?: "Network error"
            Log.w(TAG, "ElevenLabs TTS request failed: ${e.message}")
            null
        }
    }

    private fun playAudioFile(
        context: Context,
        file: File,
        spokenText: String,
        onStart: (() -> Unit)?,
        onComplete: (() -> Unit)?
    ): Boolean {
        val latch = CountDownLatch(1)
        var completionFired = false
        val notifyDone = {
            if (!completionFired) {
                completionFired = true
                currentEnvelope = null
                CharacterStateEngine.onSpeechAudioStopped()
                runCatching { file.delete() }
                abandonFocus(context)
                latch.countDown()
                onComplete?.invoke()
            }
        }
        return try {
            stopPlayback()
            SpeechCoordinator.notifyStarting(SpeechCoordinator.Engine.ELEVENLABS)
            requestTransientFocus(context)
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                setVolume(1.0f, 1.0f)
                setOnCompletionListener { mp ->
                    runCatching { mp.release() }
                    synchronized(playerLock) {
                        if (activePlayer === mp) activePlayer = null
                        if (activeCompletionLatch === latch) activeCompletionLatch = null
                    }
                    notifyDone()
                }
                setOnErrorListener { mp, _, _ ->
                    runCatching { mp.release() }
                    synchronized(playerLock) {
                        if (activePlayer === mp) activePlayer = null
                        if (activeCompletionLatch === latch) activeCompletionLatch = null
                    }
                    notifyDone()
                    true
                }
                prepare()
            }
            synchronized(playerLock) {
                activePlayer = player
                activeCompletionLatch = latch
            }
            val durationMs = (currentEnvelope?.durationMs ?: player.duration.toLong()).coerceAtLeast(300L)
            val timeline = VisemeLipSyncEngine.buildTextVisemeTimeline(spokenText, durationMs)
            onStart?.invoke()
            player.start()

            // Stream audio-envelope + phoneme-synced viseme frames every ~26ms for live lip-sync
            val deadlineMs = System.currentTimeMillis() + 60_000L
            while (System.currentTimeMillis() < deadlineMs && !latch.await(26L, TimeUnit.MILLISECONDS)) {
                val env = currentEnvelope
                val posMs = runCatching { if (player.isPlaying) player.currentPosition.toLong() else -1L }.getOrDefault(-1L)
                if (posMs < 0L) continue
                val txtFrame = VisemeLipSyncEngine.sampleTimelineAt(timeline, posMs)
                val envAmp = if (env != null && env.energies.isNotEmpty()) {
                    val idx = (posMs / env.stepMs.coerceAtLeast(1L)).toInt().coerceIn(0, env.energies.lastIndex)
                    env.energies[idx]
                } else null

                val syncedFrame = when {
                    envAmp != null && envAmp < 0.045f -> VisemeFrame(
                        viseme = MouthViseme.SIL,
                        intensity = 0f,
                        timestampMs = posMs
                    )
                    else -> {
                        val effectiveAmp = (envAmp ?: txtFrame.intensity).coerceIn(0.16f, 1.0f)
                        val vis = if (txtFrame.viseme != MouthViseme.SIL) txtFrame.viseme else MouthViseme.AA
                        VisemeFrame(
                            viseme = vis,
                            intensity = effectiveAmp,
                            bass = txtFrame.bass.coerceAtLeast(effectiveAmp * 0.45f),
                            mid = txtFrame.mid.coerceAtLeast(effectiveAmp * 0.72f),
                            high = txtFrame.high,
                            timestampMs = posMs
                        )
                    }
                }
                CharacterStateEngine.onExternalVisemeFrame(syncedFrame)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "MediaPlayer ElevenLabs playback failed: ${e.message}")
            notifyDone()
            false
        }
    }

    fun isPlaying(): Boolean = synchronized(playerLock) {
        try {
            activePlayer?.isPlaying == true
        } catch (_: Exception) {
            false
        }
    }

    fun pausePlayback() {
        synchronized(playerLock) {
            runCatching {
                activePlayer?.let { p ->
                    if (p.isPlaying) p.pause()
                }
            }
        }
        CharacterStateEngine.onSpeechAudioStopped()
    }

    fun resumePlayback() {
        val resumed = synchronized(playerLock) {
            runCatching {
                val p = activePlayer ?: return@runCatching false
                if (!p.isPlaying) {
                    p.start()
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        }
        if (resumed) {
            CharacterStateEngine.onSpeechAudioStarted()
        }
    }

    fun stopPlayback() {
        var latchToRelease: CountDownLatch?
        synchronized(playerLock) {
            activePlayer?.let { p ->
                runCatching {
                    if (p.isPlaying) p.stop()
                }
                runCatching { p.release() }
            }
            activePlayer = null
            currentEnvelope = null
            latchToRelease = activeCompletionLatch
            activeCompletionLatch = null
        }
        CharacterStateEngine.onSpeechAudioStopped()
        latchToRelease?.countDown()
    }

    private fun cleanupOldCacheFiles(cacheDir: File) {
        try {
            val cutoff = System.currentTimeMillis() - 120_000L
            cacheDir.listFiles { f -> f.name.startsWith("elevenlabs_tts_") && f.lastModified() < cutoff }
                ?.forEach { runCatching { it.delete() } }
        } catch (_: Exception) {}
    }

    private fun requestTransientFocus(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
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

    private fun abandonFocus(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    private fun extractErrorMessage(raw: String): String {
        if (raw.isBlank()) return "Unknown error"
        return try {
            val detail = JSONObject(raw).opt("detail")
            when (detail) {
                is JSONObject -> detail.optString("message", raw.take(120))
                else -> raw.take(120)
            }
        } catch (_: Exception) {
            raw.take(120)
        }
    }
}
