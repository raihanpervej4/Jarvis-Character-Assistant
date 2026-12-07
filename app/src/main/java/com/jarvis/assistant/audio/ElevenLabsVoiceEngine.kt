package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.character.CharacterStateEngine
import com.jarvis.assistant.character.VisemeLipSyncEngine
import com.jarvis.assistant.companion.IndianFemaleVoiceSpeaker
import okhttp3.MediaType.Companion.toMediaType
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

    val BUILTIN_FREE_PRESETS: List<ElevenLabsVoiceItem> = listOf(
        ElevenLabsVoiceItem("EXAVITQu4vr4xnSDxMaL", "Sarah (Sweet Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("9BWtsMINqrJLrRacOk9x", "Aria (Expressive Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("21m00Tcm4TlvDq8ikWAM", "Rachel (Calm Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("FGY2WhTYpPnrIDTdsKH5", "Laura (Warm Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("Xb7hH8MSUJpSbSDYk0k2", "Alice (Friendly Female • Free Plan)", "premade"),
        ElevenLabsVoiceItem("ErXwobaYiN019PkySvjV", "Antoni (Warm Male • Free Plan)", "premade"),
        ElevenLabsVoiceItem("IKne3meq5aSn9XLyUdCD", "Charlie (Casual Male • Free Plan)", "premade")
    )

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
                val voiceId = prefs.elevenLabsVoiceId.trim()
                val apiKey = prefs.elevenLabsApiKey.trim()
                val modelId = prefs.elevenLabsModelId.trim().ifBlank { "eleven_multilingual_v2" }

                var mp3File = synthesizeWithTransientRetry(
                    context = ctx,
                    text = text,
                    apiKey = apiKey,
                    voiceId = voiceId,
                    modelId = modelId
                )
                // If selected library/custom voice requires paid plan (HTTP 402), auto-fallback to verified Free preset matching persona gender
                val fallbackPresetId = if (isMalePersonality(prefs.personality)) {
                    FREE_MALE_FALLBACK_VOICE_ID
                } else {
                    FREE_FALLBACK_VOICE_ID
                }
                if (mp3File == null && lastErrorCode == 402 && !voiceId.equals(fallbackPresetId, ignoreCase = true)) {
                    Log.w(TAG, "Voice $voiceId returned HTTP 402; retrying seamlessly with Free Plan preset ($fallbackPresetId)")
                    mp3File = synthesizeWithTransientRetry(
                        context = ctx,
                        text = text,
                        apiKey = apiKey,
                        voiceId = fallbackPresetId,
                        modelId = modelId
                    )
                }
                if (mp3File == null) return false

                currentEnvelope = VisemeLipSyncEngine.decodeFileEnvelope(mp3File, stepMs = 25L)
                CharacterStateEngine.onSpeechAudioStarted(text)
                playAudioFile(ctx, mp3File, onStart, onComplete)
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
        val activePersonality = try { JarvisApp.instance.preferences.personality } catch (_: Exception) { "" }
        val (stability, similarity, style) = when (activePersonality) {
            com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_ANGRY_GF -> Triple(0.24, 0.80, 0.78)
            com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_GIRLFRIEND -> Triple(0.24, 0.85, 0.65)
            com.jarvis.assistant.data.model.GeminiConstants.PERSONALITY_BOYFRIEND -> Triple(0.30, 0.82, 0.62)
            else -> Triple(0.42, 0.78, 0.32)
        }
        val payload = JSONObject().apply {
            put("text", text.trim())
            put("model_id", modelId)
            put("voice_settings", JSONObject().apply {
                put("stability", stability)
                put("similarity_boost", similarity)
                put("style", style)
                put("use_speaker_boost", true)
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
            onStart?.invoke()
            player.start()
            latch.await(60_000L, TimeUnit.MILLISECONDS)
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
