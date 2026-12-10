package com.gbxr.app.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.core.content.ContextCompat
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import com.gbxr.core.api.VoiceSessionGrant
import com.gbxr.core.director.VoiceConnector
import com.gbxr.core.director.VoiceLink
import com.gbxr.core.model.BotProfile
import com.gbxr.core.voice.RealtimeVoiceClient
import com.gbxr.core.voice.VoiceListener
import okhttp3.OkHttpClient
import kotlin.concurrent.thread
import kotlin.math.sqrt

private const val SAMPLE_RATE = 24_000 // PCM16 mono, the realtime API's usual rate

/**
 * Connects a bot's realtime voice session to the mic and speaker.
 * [onMouth] gets 0..1 loudness of the bot's voice, to drive lip-sync.
 *
 * Only one bot holds the mic at a time: the one you're talking to.
 */
class AndroidVoiceConnector(
    private val context: Context,
    private val http: OkHttpClient,
    microphone: Boolean = true,
    private val onMouth: (botId: String, level: Float) -> Unit,
) : VoiceConnector {
    /** Flipped to true when the wearer grants the mic later. */
    @Volatile var microphone: Boolean = microphone
    /** A plain line for the thought cloud (null clears it). */
    var onMicStatus: (botId: String, line: String?) -> Unit = { _, _ -> }
    /** 0..1 mic loudness while recording, -1 when the mic stops. */
    var onMicLevel: (botId: String, level: Float) -> Unit = { _, _ -> }
    /** Ask Android for RECORD_AUDIO again. */
    var requestMicPermission: () -> Unit = {}

    @Volatile private var micOwner: String? = null

    /** Called with the playback track so the stage can place the sound on the figure. */
    var spatialize: ((botId: String, track: AudioTrack) -> Unit)? = null

    override fun connect(bot: BotProfile, grant: VoiceSessionGrant, listener: VoiceListener): VoiceLink {
        val client = RealtimeVoiceClient(http, log = { Log.w(TAG, "Voice ${bot.id}: $it") })
        val speaker = Speaker()
        micOwner = bot.id
        val mic = Mic(
            context,
            permitted = { microphone },
            onChunk = { pcm -> if (micOwner == bot.id) client.sendAudio(pcm) },
            report = { line -> onMicStatus(bot.id, line) },
            level = { lvl -> onMicLevel(bot.id, lvl) },
            askPermission = { requestMicPermission() },
        )

        client.connect(grant.clientSecret, grant.session, object : VoiceListener by listener {
            override fun onConnected() {
                // Stream the mic only after Grok accepts the session config; audio sent
                // before that is rejected. If the ack never comes, start anyway.
                thread(name = "gbxr-mic-fallback", isDaemon = true) {
                    Thread.sleep(3_000)
                    if (!client.ready) {
                        Log.w(TAG, "No session.updated for ${bot.id} after 3 s; starting the mic anyway")
                        mic.start()
                    }
                }
                listener.onConnected()
            }
            override fun onSessionReady() {
                Log.i(TAG, "Voice session ready for ${bot.id}")
                mic.start()
                listener.onSessionReady()
            }
            override fun onError(message: String) {
                Log.e(TAG, "Voice error for ${bot.id}: $message")
                listener.onError(message)
            }
            override fun onUserSpeechStarted() {
                speaker.flush() // barge-in: stop talking when the person talks
                listener.onUserSpeechStarted()
            }
            override fun onAudio(pcm16: ByteArray) {
                speaker.play(pcm16)
                onMouth(bot.id, rms(pcm16))
                listener.onAudio(pcm16)
            }
            override fun onResponseDone() {
                onMouth(bot.id, 0f)
                listener.onResponseDone()
            }
            override fun onClosed() {
                mic.stop()
                speaker.release()
                listener.onClosed()
            }
        })

        spatialize?.invoke(bot.id, speaker.track)

        return object : VoiceLink {
            override val ready: Boolean get() = client.ready
            override fun listen() {
                micOwner = bot.id
                mic.start()
            }
            override fun say(text: String) = client.say(text)
            override fun sendUserText(text: String) = client.sendUserText(text)
            override fun sendToolResult(callId: String, outputJson: String) = client.sendToolResult(callId, outputJson)
            override fun close() {
                client.close()
                mic.stop()
                speaker.release()
            }
        }
    }

    private fun rms(pcm: ByteArray): Float {
        var sum = 0.0
        var n = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort() / 32768.0
            sum += s * s
            n++
            i += 2
        }
        return if (n == 0) 0f else (sqrt(sum / n) * 4).toFloat().coerceIn(0f, 1f)
    }
}

/**
 * The microphone, with plain-English diagnostics for everything that can keep
 * audio from reaching Grok: no permission, another app or a call holding the
 * mic, the privacy toggle (Android hands us silence), and read errors.
 * [report] gets a line for the thought cloud (null clears it); [level] gets
 * 0..1 loudness about ten times a second while recording, and -1 when stopped.
 */
private class Mic(
    private val context: Context,
    private val permitted: () -> Boolean,
    private val onChunk: (ByteArray) -> Unit,
    private val report: (String?) -> Unit,
    private val level: (Float) -> Unit,
    private val askPermission: () -> Unit,
) {
    @Volatile private var running = false
    private val audio = context.getSystemService(AudioManager::class.java)

    @SuppressLint("MissingPermission") // checked just below; a denial asks again and reports it
    fun start() {
        if (running) return
        val granted = permitted() &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            Log.e(TAG, "Microphone permission is not granted")
            report(MicDiagnostics.PERMISSION_OFF)
            askPermission()
            return
        }
        callHoldingMic()?.let { report(it) }
        val othersBefore = runCatching { audio.activeRecordingConfigurations.size }.getOrDefault(0)
        if (othersBefore > 0) Log.w(TAG, "$othersBefore other recording(s) active before the mic opened")
        running = true
        thread(name = "gbxr-mic") {
            var rec: AudioRecord? = null
            var silentMs = 0
            var silenceReported = false
            try {
                rec = openRecorder()
                if (rec == null) {
                    Log.e(TAG, "Microphone unavailable after every source and sample rate")
                    report(if (othersBefore > 0) MicDiagnostics.IN_USE else MicDiagnostics.WONT_OPEN)
                    return@thread
                }
                val captureRate = rec.sampleRate
                val buf = ByteArray(captureRate / 10 * 2) // 100 ms
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    Log.e(TAG, "Microphone failed to start recording")
                    report(MicDiagnostics.IN_USE)
                    return@thread
                }
                Log.i(TAG, "Microphone recording at $captureRate Hz, source ${rec.audioSource}")
                if (callHoldingMic() == null) report(null)
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) {
                        Log.e(TAG, "Microphone read failed: $n")
                        report(MicDiagnostics.readError(n))
                        break
                    }
                    if (n == 0) continue
                    val chunk = buf.copyOf(n)
                    val loud = MicDiagnostics.rms(chunk)
                    level(loud)
                    if (MicDiagnostics.allZero(chunk)) {
                        silentMs += n * 1000 / (captureRate * 2)
                        if (silentMs >= 2_000 && !silenceReported) {
                            silenceReported = true
                            val silenced = runCatching {
                                audio.activeRecordingConfigurations
                                    .firstOrNull { it.clientAudioSessionId == rec.audioSessionId }?.isClientSilenced
                            }.getOrNull() == true
                            Log.w(TAG, "Microphone delivered 2 s of pure zeros (silenced=$silenced)")
                            report(callHoldingMic() ?: if (silenced) MicDiagnostics.SILENCED else MicDiagnostics.ALL_ZERO)
                        }
                    } else {
                        if (silenceReported) report(null)
                        silentMs = 0
                        silenceReported = false
                    }
                    onChunk(resampleToSession(chunk, captureRate))
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Microphone unavailable: ${t.javaClass.simpleName}: ${t.message}")
                report(if (t is SecurityException) MicDiagnostics.PERMISSION_OFF else MicDiagnostics.WONT_OPEN)
            } finally {
                running = false
                level(-1f)
                runCatching { rec?.stop() }
                runCatching { rec?.release() }
            }
        }
    }

    /** A phone or video call (ours never sets these modes) owns the mic. */
    private fun callHoldingMic(): String? = runCatching {
        val mode = audio.mode
        val inCall = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_CALL_SCREENING || mode == AudioManager.MODE_CALL_REDIRECT ||
            mode == AudioManager.MODE_COMMUNICATION_REDIRECT
        val device = audio.communicationDevice
        if (inCall) {
            Log.w(TAG, "Audio mode $mode, communication device ${device?.type}: a call holds the mic")
            MicDiagnostics.CALL
        } else null
    }.getOrNull()

    @SuppressLint("MissingPermission")
    private fun openRecorder(): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.DEFAULT,
        )
        val rates = intArrayOf(SAMPLE_RATE, 16_000, 48_000)
        for (source in sources) {
            for (rate in rates) {
                val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (min <= 0) {
                    Log.w(TAG, "Microphone buffer unavailable source=$source rate=$rate code=$min")
                    continue
                }
                val rec = runCatching {
                    AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2)
                }.getOrElse {
                    Log.w(TAG, "Microphone constructor failed source=$source rate=$rate: ${it.javaClass.simpleName}: ${it.message}")
                    if (it is SecurityException) throw it
                    null
                } ?: continue
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    Log.i(TAG, "Microphone opened source=$source rate=$rate")
                    return rec
                }
                Log.w(TAG, "Microphone STATE_UNINITIALIZED source=$source rate=$rate")
                rec.release()
            }
        }
        return null
    }

    fun stop() {
        running = false
    }
}

/** The lines shown in the thought cloud, and the small sums behind them. */
internal object MicDiagnostics {
    const val PERMISSION_OFF = "Voice: microphone permission is off. Allow it when asked, then tap Mic again."
    const val IN_USE = "Voice: mic is being used by another app. Close other calls and try again."
    const val WONT_OPEN = "Voice: the microphone would not open. Close other apps using the mic and try again."
    const val CALL = "Voice: a phone or video call is holding the mic. End the call and try again."
    const val SILENCED = "Voice: Android is silencing the mic because another app is using it. Close it and tap Mic again."
    const val ALL_ZERO = "Voice: the mic is sending silence. Check the microphone privacy toggle and close other voice apps."

    fun readError(code: Int): String = when (code) {
        AudioRecord.ERROR_DEAD_OBJECT -> "Voice: the microphone was taken by another app. Tap Mic to try again."
        AudioRecord.ERROR_INVALID_OPERATION -> "Voice: the microphone stopped (not recording). Tap Mic to try again."
        AudioRecord.ERROR_BAD_VALUE -> "Voice: the microphone rejected the audio settings (error $code)."
        else -> "Voice: the microphone stopped working (error $code). Tap Mic to try again."
    }

    fun allZero(pcm: ByteArray): Boolean = pcm.all { it == 0.toByte() }

    fun rms(pcm: ByteArray): Float {
        var sum = 0.0
        var n = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort() / 32768.0
            sum += s * s
            n++
            i += 2
        }
        return if (n == 0) 0f else (sqrt(sum / n) * 6).toFloat().coerceIn(0f, 1f)
    }
}

private class Speaker {
    val track: AudioTrack = buildTrack()

    private fun buildTrack(): AudioTrack {
        val usages = intArrayOf(AudioAttributes.USAGE_ASSISTANT, AudioAttributes.USAGE_MEDIA)
        var last = "none"
        for (usage in usages) {
            try {
                val built = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(usage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                if (built.state == AudioTrack.STATE_INITIALIZED) {
                    built.play()
                    Log.i(TAG, "Speaker open usage=$usage")
                    return built
                }
                last = "state=${built.state} usage=$usage"
                built.release()
            } catch (t: Throwable) {
                last = "${t.javaClass.simpleName}: ${t.message} usage=$usage"
                Log.w(TAG, "Speaker attempt failed: $last")
            }
        }
        Log.e(TAG, "Speaker unavailable: $last")
        throw IllegalStateException("Speaker unavailable: $last")
    }

    fun play(pcm: ByteArray) {
        track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
    }

    fun flush() {
        track.pause()
        track.flush()
        track.play()
    }

    fun release() = runCatching { track.release() }
}

/** The realtime session expects 24 kHz. Glasses often only offer 16 kHz. */
private fun resampleToSession(pcm: ByteArray, fromRate: Int): ByteArray {
    if (fromRate == SAMPLE_RATE || fromRate <= 0) return pcm
    val samples = pcm.size / 2
    val outSamples = (samples.toLong() * SAMPLE_RATE / fromRate).toInt()
    if (outSamples <= 0) return pcm
    val out = ByteArray(outSamples * 2)
    for (i in 0 until outSamples) {
        val src = i.toLong() * fromRate / SAMPLE_RATE
        val index = (src.coerceAtMost((samples - 1).toLong()) * 2).toInt()
        out[i * 2] = pcm[index]
        out[i * 2 + 1] = pcm[index + 1]
    }
    return out
}

private const val TAG = "GBXR"
