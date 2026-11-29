package com.sigmoid1723.bookreader

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeoutOrNull

internal fun speechVoiceKey(bookId: String) = "voice:$bookId"

internal fun TextToSpeech.installedSpeechVoices(): List<Voice> =
    runCatching { voices.orEmpty() }.getOrDefault(emptySet()).filter {
        !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
    }

private val voiceNames = listOf("Alex", "Lily", "Sam", "Maya", "Jordan")

internal fun rankedSpeechVoices(voices: List<Voice>, language: Locale): List<Voice> =
    voices.filter {
        it.locale.language == language.language &&
            (language.script.isEmpty() || it.locale.script.isEmpty() || it.locale.script == language.script)
    }.sortedWith(
        compareByDescending<Voice> { it.locale == language }
            .thenByDescending { language.script.isNotEmpty() && it.locale.script == language.script }
            .thenByDescending { language.country.isNotEmpty() && it.locale.country == language.country }
            .thenByDescending { it.quality }
            .thenBy { it.latency }
            .thenBy { it.name }
    ).distinctBy { it.name }

internal suspend fun <T> withSpeechEngine(context: Context, use: suspend (TextToSpeech) -> T): T? {
    val initialized = CompletableDeferred<Boolean>()
    val engine = TextToSpeech(context.applicationContext) { initialized.complete(it == TextToSpeech.SUCCESS) }
    try {
        return if (withTimeoutOrNull(5_000) { initialized.await() } == true) use(engine) else null
    } finally {
        engine.shutdown()
    }
}

private suspend fun TextToSpeech.preview(context: Context, sample: String, voice: Voice, speed: Float): Boolean {
    val audio = context.getSystemService(AudioManager::class.java)
    val finished = CompletableDeferred<Boolean>()
    val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0) finished.complete(false) }
        .build()
    if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
    try {
        val id = UUID.randomUUID().toString()
        setAudioAttributes(attributes)
        setSpeechRate(speed)
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) {
                if (utteranceId == id) finished.complete(true)
            }
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onError(utteranceId: String) {
                if (utteranceId == id) finished.complete(false)
            }
        })
        return setVoice(voice) == TextToSpeech.SUCCESS &&
            speak(sample, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS &&
            withTimeoutOrNull(20_000) { finished.await() } == true
    } finally {
        stop()
        setOnUtteranceProgressListener(null)
        audio.abandonAudioFocusRequest(focus)
    }
}

@Composable
internal fun SpeechVoiceDialog(
    preferred: String?,
    sample: String,
    speed: Float,
    bookLanguage: suspend () -> Locale?,
    onClose: () -> Unit,
    onSelect: (String?) -> Unit,
    pauseNarration: suspend () -> Boolean,
) {
    val context = LocalContext.current
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var choices by remember { mutableStateOf<SpeechVoiceChoices?>(null) }
    var preview by remember { mutableStateOf<Voice?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(preferred) {
        withSpeechEngine(context) { client ->
            val locale = bookLanguage()?.takeIf { it.language.isNotEmpty() }
                ?: runCatching { client.defaultVoice?.locale }.getOrNull() ?: Locale.getDefault()
            val ranked = rankedSpeechVoices(client.installedSpeechVoices(), locale)
            val deadline = SystemClock.elapsedRealtime() + 6_000
            choices = distinctSpeechVoices(ranked, preferred) { voice ->
                val remaining = deadline - SystemClock.elapsedRealtime()
                withTimeoutOrNull(remaining) { client.speechFingerprint(context, voice) }
            }
            engine = client
            awaitCancellation()
        }
        choices = SpeechVoiceChoices(emptyList())
    }
    LaunchedEffect(preview) {
        val voice = preview ?: return@LaunchedEffect
        message = null
        if (!pauseNarration() || engine?.preview(context, sample, voice, speed) != true) {
            message = "Could not play this voice preview."
        }
        preview = null
    }

    val options = choices?.voices
    val active = choices?.selected ?: options?.firstOrNull()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Read-aloud voice") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                when {
                    options == null -> Text("Finding installed voices…", Modifier.padding(vertical = 8.dp))
                    options.isEmpty() -> Text("No installed offline voices match this language.", Modifier.padding(vertical = 8.dp))
                    else -> for ((index, voice) in options.withIndex()) {
                        val name = voiceNames[index]
                        val locale = voice.locale.getDisplayName()
                        val subtitle = if (index == 0) "Recommended · $locale" else locale
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                VoiceOption(name, subtitle, active == voice,
                                    onClick = { onSelect(voice.name.takeUnless { index == 0 }) })
                            }
                            IconButton(enabled = preview == null, onClick = { preview = voice }) {
                                Icon(Icons.Filled.PlayArrow, "Preview $name")
                            }
                        }
                    }
                }
                message?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}

@Composable
private fun VoiceOption(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Column(Modifier.padding(start = 8.dp, top = 6.dp, bottom = 6.dp)) {
            Text(title)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
