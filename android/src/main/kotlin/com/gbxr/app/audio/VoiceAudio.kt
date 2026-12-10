package com.gbxr.app.audio

import android.annotation.SuppressLint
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
    private val http: OkHttpClient,
    private val microphone: Boolean = true,
    private val onMouth: (botId: String, level: Float) -> Unit,
) : VoiceConnector {

    @Volatile private var micOwner: String? = null

    /** Called with the playback track so the stage can place the sound on the figure. */
    var spatialize: ((botId: String, track: AudioTrack) -> Unit)? = null

    override fun connect(bot: BotProfile, grant: VoiceSessionGrant, listener: VoiceListener): VoiceLink {
        val client = RealtimeVoiceClient(http, log = { Log.w(TAG, "Voice ${bot.id}: $it") })
        val speaker = Speaker()
        micOwner = bot.id
        val mic = Mic(microphone) { pcm -> if (micOwner == bot.id) client.sendAudio(pcm) }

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

private class Mic(private val enabled: Boolean, private val onChunk: (ByteArray) -> Unit) {
    @Volatile private var running = false

    @SuppressLint("MissingPermission") // RECORD_AUDIO is requested before a session. A denial skips the mic.
    fun start() {
        if (!enabled || running) {
            if (!enabled) Log.e(TAG, "Microphone permission denied; voice chat cannot hear you. Allow the microphone and try again.")
            return
        }
        running = true
        thread(name = "gbxr-mic") {
            var rec: AudioRecord? = null
            var captureRate = SAMPLE_RATE
            try {
                rec = openRecorder()
                if (rec == null) {
                    Log.e(TAG, "Microphone unavailable after every source and sample rate")
                    return@thread
                }
                captureRate = rec.sampleRate
                val buf = ByteArray(captureRate / 10 * 2)
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    Log.e(TAG, "Microphone failed to start recording")
                    return@thread
                }
                Log.i(TAG, "Microphone recording at $captureRate Hz")
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) onChunk(resampleToSession(buf.copyOf(n), captureRate))
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Microphone unavailable: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                running = false
                runCatching { rec?.stop() }
                runCatching { rec?.release() }
            }
        }
    }

    private fun openRecorder(): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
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
                val rec = AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2)
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    Log.i(TAG, "Microphone opened source=$source rate=$rate")
                    return rec
                }
                Log.w(TAG, "Microphone failed to initialize source=$source rate=$rate")
                rec.release()
            }
        }
        return null
    }

    fun stop() {
        running = false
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
