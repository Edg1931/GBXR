package com.gbxr.core.voice

import com.gbxr.core.model.BotProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.Base64

/** What the voice session reports back to the app. */
interface VoiceListener {
    fun onConnected() {}
    /** The server accepted the session config (`session.updated`). Safe to stream the mic now. */
    fun onSessionReady() {}
    fun onUserSpeechStarted() {}
    fun onUserSpeechStopped() {}
    /** Raw PCM16 audio from the bot, to play and to drive lip-sync. */
    fun onAudio(pcm16: ByteArray) {}
    fun onTranscript(text: String, final: Boolean) {}
    /** The wearer's words, when the session is transcribing the microphone. */
    fun onUserTranscript(text: String, final: Boolean) {}
    /** The model wants a tool run. Reply with [RealtimeVoiceClient.sendToolResult]. */
    fun onToolCall(callId: String, name: String, argumentsJson: String) {}
    fun onResponseDone() {}
    fun onError(message: String) {}
    fun onClosed() {}
}

/**
 * One bot = one realtime voice session with xAI (wss://api.x.ai/v1/realtime).
 *
 * The app never holds the xAI API key: the backend mints a short-lived client
 * secret per session, passed here as [clientSecret] and sent as the
 * `xai-client-secret.<token>` WebSocket subprotocol.
 *
 * The protocol follows the OpenAI Realtime event format, which xAI states it is
 * compatible with. Where event names differ between spec versions (e.g.
 * `response.audio.delta` vs `response.output_audio.delta`) both are accepted.
 */
class RealtimeVoiceClient(
    private val http: OkHttpClient,
    private val url: String = DEFAULT_URL,
    /** Diagnostics that should reach logcat but not the wearer. */
    private val log: (String) -> Unit = {},
) {
    private var socket: WebSocket? = null
    private val json = Json { ignoreUnknownKeys = true }

    /** True once the server acknowledged our session config. */
    @Volatile var ready: Boolean = false
        private set
    @Volatile private var session: JsonObject = JsonObject(emptyMap())
    @Volatile private var retriedSetup = false
    /** Last cumulative user transcript from `...input_audio_transcription.updated`. */
    private var userSoFar = ""

    fun connect(clientSecret: String, session: JsonObject, listener: VoiceListener) {
        this.session = session
        val request = Request.Builder()
            .url(url)
            .header("Sec-WebSocket-Protocol", "xai-client-secret.$clientSecret")
            .build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(sessionUpdate(session).toString())
                listener.onConnected()
            }

            override fun onMessage(webSocket: WebSocket, text: String) = dispatch(text, listener)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = Unit

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                listener.onError(t.message ?: "voice connection failed")
                listener.onClosed()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = listener.onClosed()
        })
    }

    /** Stream microphone audio (PCM16 mono, at the session's input rate). */
    fun sendAudio(pcm16: ByteArray) {
        send(buildJsonObject {
            put("type", "input_audio_buffer.append")
            put("audio", Base64.getEncoder().encodeToString(pcm16))
        })
    }

    /** Ask the bot to say something proactively (e.g. a pill reminder). */
    fun say(text: String) {
        send(buildJsonObject {
            put("type", "conversation.item.create")
            putJsonObject("item") {
                put("type", "message")
                put("role", "user")
                put("content", JsonArray(listOf(buildJsonObject {
                    put("type", "input_text")
                    put("text", "[system event — speak this to the user in your own voice] $text")
                })))
            }
        })
        send(buildJsonObject { put("type", "response.create") })
    }

    /** Typed words from the bubble. The bot answers in its own voice. */
    fun sendUserText(text: String) {
        send(buildJsonObject {
            put("type", "conversation.item.create")
            putJsonObject("item") {
                put("type", "message")
                put("role", "user")
                put("content", JsonArray(listOf(buildJsonObject {
                    put("type", "input_text")
                    put("text", text)
                })))
            }
        })
        send(buildJsonObject { put("type", "response.create") })
    }

    fun sendToolResult(callId: String, outputJson: String) {
        send(buildJsonObject {
            put("type", "conversation.item.create")
            putJsonObject("item") {
                put("type", "function_call_output")
                put("call_id", callId)
                put("output", outputJson)
            }
        })
        send(buildJsonObject { put("type", "response.create") })
    }

    fun close() {
        socket?.close(1000, "bye")
        socket = null
    }

    private fun send(obj: JsonObject) {
        socket?.send(obj.toString())
    }

    internal fun dispatch(text: String, listener: VoiceListener) {
        val event = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        when (event.str("type")) {
            "session.updated" -> if (!ready) {
                ready = true
                listener.onSessionReady()
            }
            // Grok sends the cumulative transcript so far; the bubble wants the new words.
            "conversation.item.input_audio_transcription.updated" -> event.str("transcript")?.let { all ->
                if (all.startsWith(userSoFar)) {
                    val added = all.substring(userSoFar.length)
                    if (added.isNotEmpty()) listener.onUserTranscript(added, final = false)
                }
                userSoFar = all
            }
            "input_audio_buffer.speech_started" -> listener.onUserSpeechStarted()
            "input_audio_buffer.speech_stopped" -> listener.onUserSpeechStopped()
            "conversation.item.input_audio_transcription.delta" ->
                event.str("delta")?.let { listener.onUserTranscript(it, final = false) }
            "conversation.item.input_audio_transcription.completed" -> {
                userSoFar = ""
                event.str("transcript")?.let { listener.onUserTranscript(it, final = true) }
            }
            "response.audio.delta", "response.output_audio.delta" ->
                event.str("delta")?.let { listener.onAudio(Base64.getDecoder().decode(it)) }
            "response.audio_transcript.delta", "response.output_audio_transcript.delta" ->
                event.str("delta")?.let { listener.onTranscript(it, final = false) }
            "response.audio_transcript.done", "response.output_audio_transcript.done" ->
                event.str("transcript")?.let { listener.onTranscript(it, final = true) }
            "response.function_call_arguments.done" -> {
                val callId = event.str("call_id") ?: return
                val name = event.str("name") ?: return
                listener.onToolCall(callId, name, event.str("arguments") ?: "{}")
            }
            "response.done" -> listener.onResponseDone()
            "error" -> onServerError(event, text, listener)
        }
    }

    /**
     * A rejected `session.update` leaves the bot with no voice, no prompt and no
     * tools. Retry once with only the fields every Grok voice model accepts, so
     * the wearer can still talk; only a second failure reaches the bubble.
     */
    private fun onServerError(event: JsonObject, raw: String, listener: VoiceListener) {
        val err = event["error"] as? JsonObject
        val message = err?.str("message") ?: raw
        val detail = listOfNotNull(err?.str("code"), err?.str("param")?.let { "param=$it" }, err?.str("event_id"))
            .joinToString(" ")
        log("Realtime error ($detail): $message")
        val aboutSetup = err?.str("event_id") == SESSION_EVENT_ID || (!ready && err?.str("event_id") == null)
        if (aboutSetup && !ready && !retriedSetup) {
            retriedSetup = true
            log("Session config rejected; retrying with voice, instructions and turn detection only")
            socket?.send(sessionUpdate(minimalSession(session)).toString())
            return
        }
        listener.onError(message)
    }

    private fun sessionUpdate(session: JsonObject): JsonObject = buildJsonObject {
        put("type", "session.update")
        put("event_id", SESSION_EVENT_ID)
        put("session", session)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonElement)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

    companion object {
        const val DEFAULT_URL = "wss://api.x.ai/v1/realtime?model=grok-voice-latest"
        internal const val SESSION_EVENT_ID = "gbxr_session_update"
        private val MINIMAL_KEYS = setOf("voice", "instructions", "turn_detection", "audio")

        /** The documented core of a Grok voice session, without tools or extras. */
        fun minimalSession(session: JsonObject): JsonObject =
            JsonObject(session.filterKeys { it in MINIMAL_KEYS })

        /**
         * Builds the `session.update` body for a bot. The backend returns this
         * ready-made (with tool schemas) from /v1/voice/session; this helper is
         * the offline fallback.
         */
        fun sessionFor(bot: BotProfile, tools: JsonArray = JsonArray(emptyList())): JsonObject = buildJsonObject {
            put("voice", bot.voice)
            put("instructions", bot.instructions)
            putJsonObject("turn_detection") { put("type", "server_vad") }
            put("audio", pcm24k())
            put("tools", tools)
        }
    }
}

/** 24 kHz PCM16 mono both ways: what the mic is resampled to and the speaker plays. */
fun pcm24k(): JsonObject = buildJsonObject {
    putJsonObject("input") { putJsonObject("format") { put("type", "audio/pcm"); put("rate", 24_000) } }
    putJsonObject("output") { putJsonObject("format") { put("type", "audio/pcm"); put("rate", 24_000) } }
}
