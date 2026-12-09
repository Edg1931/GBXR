package com.gbxr.app.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * On-device speech used when the Grok realtime voice sends words but no audio.
 * Pitch and rate come from the bot profile so each bot sounds different.
 * Swap this for a server voice by keeping the same [speak] call.
 */
class DeviceVoice(context: Context) {
    private var ready = false
    private val tts = TextToSpeech(context) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            tts.language = Locale.US
            Log.i(TAG, "On-device TTS ready")
        } else {
            Log.e(TAG, "On-device TTS failed to start, status=$status")
        }
    }

    fun speak(name: String, voiceId: String, pitch: Float, rate: Float, text: String) {
        if (!ready) {
            Log.e(TAG, "TTS not ready; $name could not speak")
            return
        }
        val line = text.trim()
        if (line.isEmpty()) return
        runCatching { pickVoice(voiceId) }
            .onFailure { Log.w(TAG, "TTS voice pick failed for $voiceId: ${it.message}") }
        tts.setPitch(pitch.coerceIn(0.5f, 2f))
        tts.setSpeechRate(rate.coerceIn(0.5f, 2f))
        val code = tts.speak(line, TextToSpeech.QUEUE_FLUSH, null, name)
        if (code == TextToSpeech.ERROR) Log.e(TAG, "TTS speak failed for $name")
        else Log.i(TAG, "TTS speaking for $name voice=$voiceId pitch=$pitch rate=$rate")
    }

    private fun pickVoice(voiceId: String) {
        val female = voiceId in FEMALE
        val match = tts.voices?.firstOrNull { voice ->
            val label = voice.name.lowercase(Locale.US)
            if (female) "female" in label || "woman" in label else "male" in label || label.contains("-m-")
        }
        if (match != null) tts.voice = match
    }

    fun shutdown() {
        runCatching { tts.shutdown() }
    }

    private companion object {
        const val TAG = "GBXR"
        val FEMALE = setOf("eve", "ara", "sal")
    }
}
