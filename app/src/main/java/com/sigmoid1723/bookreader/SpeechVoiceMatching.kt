package com.sigmoid1723.bookreader

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Base64
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class SpeechVoiceChoices(val voices: List<Voice>, val selected: Voice? = null)

internal fun distinctSpeechVoices(
    ranked: List<Voice>,
    preferred: String?,
    fingerprints: Map<String, String>,
): SpeechVoiceChoices {
    val choices = mutableListOf<Voice>()
    val byAudio = mutableMapOf<String, Voice>()
    var selected: Voice? = null
    for (voice in ranked) {
        val audio = fingerprints[voice.name]
        val match = audio?.let { byAudio.putIfAbsent(it, voice) }
        if (match == null) choices.add(voice)
        if (voice.name == preferred) selected = match ?: voice
    }
    return SpeechVoiceChoices(choices, selected)
}

private val fingerprints = LruCache<Pair<String, String>, String>(256)

internal fun cachedSpeechFingerprints(engine: String, voices: List<Voice>): Map<String, String> =
    voices.mapNotNull { voice -> fingerprints.get(engine to voice.name)?.let { voice.name to it } }.toMap()

internal suspend fun TextToSpeech.speechFingerprint(context: Context, voice: Voice): String? {
    val key = defaultEngine.orEmpty() to voice.name
    fingerprints.get(key)?.let { return it }
    return withContext(Dispatchers.IO) {
        val file = try {
            File.createTempFile("voice-sample-", ".wav", context.cacheDir)
        } catch (_: IOException) {
            return@withContext null
        }
        val id = UUID.randomUUID().toString()
        val finished = CompletableDeferred<String?>()
        val digest = MessageDigest.getInstance("SHA-256")
        var hasAudio = false
        try {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit
                override fun onBeginSynthesis(utteranceId: String, rate: Int, format: Int, channels: Int) {
                    if (utteranceId == id) synchronized(digest) {
                        digest.update("$rate/$format/$channels\u0000".toByteArray())
                    }
                }
                override fun onAudioAvailable(utteranceId: String, audio: ByteArray) {
                    if (utteranceId == id && audio.isNotEmpty()) synchronized(digest) {
                        digest.update(audio)
                        hasAudio = true
                    }
                }
                override fun onDone(utteranceId: String) {
                    if (utteranceId == id) synchronized(digest) {
                        finished.complete(if (hasAudio) Base64.encodeToString(digest.digest(), Base64.NO_WRAP) else null)
                    }
                }
                @Suppress("OVERRIDE_DEPRECATION")
                override fun onError(utteranceId: String) {
                    if (utteranceId == id) finished.complete(null)
                }
            })
            if (setVoice(voice) != TextToSpeech.SUCCESS ||
                synthesizeToFile("1, 2, 3, 4, 5.", Bundle(), file, id) != TextToSpeech.SUCCESS) {
                return@withContext null
            }
            withTimeoutOrNull(2_000) { finished.await() }?.also { fingerprints.put(key, it) }
        } finally {
            if (!finished.isCompleted) stop()
            setOnUtteranceProgressListener(null)
            file.delete()
        }
    }
}
