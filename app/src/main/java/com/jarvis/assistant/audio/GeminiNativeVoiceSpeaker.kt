package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Base64
import android.util.Log
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.character.CharacterStateEngine
import com.jarvis.assistant.data.model.GeminiConstants
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Generates and plays natural, non-robotic proactive speech (companion check-ins, charging alerts,
 * notification reader, WhatsApp announcements) using the exact same Gemini Live voice persona
 * configured by the user whenever ElevenLabs is inactive or unavailable.
 */
object GeminiNativeVoiceSpeaker {

    private const val TAG = "GeminiNativeSpeaker"
    private const val SAMPLE_RATE = 24000

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private val speakLock = Any()
    private val playerLock = Any()
    private val activeFlag = AtomicBoolean(false)

    @Volatile
    private var activeWebSocket: WebSocket? = null
    @Volatile
    private var activeTrack: AudioTrack? = null
    @Volatile
    private var activeStopSignal: AtomicBoolean? = null
    private var focusRequest: AudioFocusRequest? = null

    init {
        SpeechCoordinator.registerStopHandler(SpeechCoordinator.Engine.GEMINI_PROACTIVE) {
            stopPlayback()
        }
    }

    fun isBusy(): Boolean = activeFlag.get()

    fun speakBlocking(
        context: Context,
        text: String,
        personality: String = GeminiConstants.PERSONALITY_ASSISTANT,
        voiceNameOverride: String? = null
    ): Boolean {
        val ctx = context.applicationContext
        val prefs = try { JarvisApp.instance.preferences } catch (_: Exception) { null } ?: return false
        val apiKey = prefs.apiKey.trim()
        if (apiKey.isBlank() || text.isBlank()) return false

        val voiceName = voiceNameOverride?.ifBlank { null } ?: prefs.voice.ifBlank { GeminiConstants.DEFAULT_VOICE }
        val model = prefs.aiModel.ifBlank { GeminiConstants.DEFAULT_MODEL }

        activeFlag.set(true)
        return try {
            synchronized(speakLock) {
                val stopSignal = AtomicBoolean(false)
                activeStopSignal = stopSignal

                val pcm = synthesizePcmViaLiveSocket(
                    apiKey = apiKey,
                    model = model,
                    voiceName = voiceName,
                    personality = personality,
                    text = text,
                    stopSignal = stopSignal
                )
                if (pcm.isEmpty() || stopSignal.get()) {
                    return false
                }
                playPcmBlocking(ctx, pcm, stopSignal)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Gemini proactive synthesis failed: ${e.message}")
            false
        } finally {
            activeStopSignal = null
            activeFlag.set(false)
        }
    }

    fun stopPlayback() {
        activeStopSignal?.set(true)
        runCatching { activeWebSocket?.close(1000, "Stopped") }
        activeWebSocket = null
        synchronized(playerLock) {
            activeTrack?.let { t ->
                runCatching {
                    t.pause()
                    t.flush()
                    t.stop()
                }
                runCatching { t.release() }
            }
            activeTrack = null
        }
    }

    private fun synthesizePcmViaLiveSocket(
        apiKey: String,
        model: String,
        voiceName: String,
        personality: String,
        text: String,
        stopSignal: AtomicBoolean
    ): ByteArray {
        val pcmStream = ByteArrayOutputStream()
        val doneLatch = CountDownLatch(1)
        val promptSent = AtomicBoolean(false)
        val safeUrl = "${GeminiConstants.WS_BASE_URL}?key=$apiKey"
        val request = Request.Builder().url(safeUrl).build()

        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (stopSignal.get()) {
                    webSocket.close(1000, "Cancelled")
                    doneLatch.countDown()
                    return
                }
                val moodDirective = when (personality) {
                    GeminiConstants.PERSONALITY_ANGRY_GF ->
                        "Deliver the line with raw, wounded, sarcastic, fiery emotional male energy."
                    GeminiConstants.PERSONALITY_GIRLFRIEND ->
                        "Deliver the line with deeply warm, loving, affectionate, playful girlfriend emotion."
                    GeminiConstants.PERSONALITY_BOYFRIEND ->
                        "Deliver the line with warm, charming, affectionate boyfriend emotion."
                    else ->
                        "Deliver the line with natural, warm, expressive human voice."
                }
                val setup = JSONObject().apply {
                    put("setup", JSONObject().apply {
                        put("model", model)
                        put("system_instruction", JSONObject().apply {
                            put("parts", JSONArray().put(JSONObject().put(
                                "text",
                                "You are a pure live voice actor. Read ONLY the exact message text given by the user word-for-word aloud with natural breathing and authentic human emotion. $moodDirective Do NOT add any extra words, greetings, or commentary."
                            )))
                        })
                        put("generation_config", JSONObject().apply {
                            put("response_modalities", JSONArray().put("AUDIO"))
                            put("speech_config", JSONObject().apply {
                                put("voice_config", JSONObject().apply {
                                    put("prebuilt_voice_config", JSONObject().apply {
                                        put("voice_name", voiceName)
                                    })
                                })
                            })
                            if (model.contains("2.5")) {
                                put("thinking_config", JSONObject().apply {
                                    put("thinking_budget", 0)
                                })
                            }
                        })
                    })
                }
                webSocket.send(setup.toString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                onMessage(webSocket, bytes.utf8())
            }

            override fun onMessage(webSocket: WebSocket, message: String) {
                if (stopSignal.get()) {
                    webSocket.close(1000, "Cancelled")
                    doneLatch.countDown()
                    return
                }
                try {
                    val root = JSONObject(message)
                    if (root.has("setupComplete") && promptSent.compareAndSet(false, true)) {
                        val content = JSONObject().apply {
                            put("client_content", JSONObject().apply {
                                put("turns", JSONArray().put(JSONObject().apply {
                                    put("role", "user")
                                    put("parts", JSONArray().put(JSONObject().put(
                                        "text",
                                        "Speak this exact sentence aloud naturally verbatim: $text"
                                    )))
                                }))
                                put("turn_complete", true)
                            })
                        }
                        webSocket.send(content.toString())
                        return
                    }

                    val sc = root.optJSONObject("serverContent") ?: return
                    val mt = sc.optJSONObject("modelTurn")
                    val parts = mt?.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                            val b64 = inline.optString("data", "")
                            if (b64.length > 8) {
                                val bytes = Base64.decode(b64, Base64.DEFAULT)
                                val validLen = bytes.size and 1.inv()
                                if (validLen > 0) {
                                    pcmStream.write(bytes, 0, validLen)
                                }
                            }
                        }
                    }

                    if (sc.optBoolean("turnComplete", false) || sc.optBoolean("endOfTurn", false)) {
                        webSocket.close(1000, "Done")
                        doneLatch.countDown()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Proactive parse error: ${e.message}")
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                doneLatch.countDown()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "Proactive WS failed: ${t.message}")
                doneLatch.countDown()
            }
        })

        activeWebSocket = ws
        doneLatch.await(16_000L, TimeUnit.MILLISECONDS)
        runCatching { ws.close(1000, "Finished") }
        if (activeWebSocket === ws) activeWebSocket = null
        return pcmStream.toByteArray()
    }

    private fun playPcmBlocking(context: Context, pcm: ByteArray, stopSignal: AtomicBoolean): Boolean {
        if (pcm.isEmpty() || stopSignal.get()) return false
        SpeechCoordinator.notifyStarting(SpeechCoordinator.Engine.GEMINI_PROACTIVE)
        requestTransientFocus(context)

        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = maxOf(minBuf * 2, 16384)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(bufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        return try {
            synchronized(playerLock) { activeTrack = track }
            CharacterStateEngine.onSpeechAudioStarted()
            track.play()
            val frameStepBytes = 960 // 20ms at 24kHz 16-bit mono
            var offset = 0
            while (offset < pcm.size && !stopSignal.get()) {
                val len = minOf(frameStepBytes, pcm.size - offset) and 1.inv()
                if (len <= 0) break
                val written = track.write(pcm, offset, len)
                if (written <= 0) break
                val slice = pcm.copyOfRange(offset, offset + written)
                val freq = AudioUtils.analyzeFrequency(slice, slice.size, SAMPLE_RATE)
                CharacterStateEngine.onPcmAudioFrame(freq)
                offset += written
            }
            if (!stopSignal.get()) {
                val durationMs = ((pcm.size / 2L) * 1000L) / SAMPLE_RATE
                val startWait = System.currentTimeMillis()
                while (!stopSignal.get() && System.currentTimeMillis() - startWait < (durationMs + 450L)) {
                    val head = runCatching { track.playbackHeadPosition.toLong() }.getOrDefault(0L)
                    if (head >= (pcm.size / 2L)) break
                    Thread.sleep(25L)
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "AudioTrack playback failed: ${e.message}")
            false
        } finally {
            CharacterStateEngine.onSpeechAudioStopped()
            synchronized(playerLock) {
                if (activeTrack === track) activeTrack = null
            }
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
            abandonFocus(context)
        }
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
}
