package com.sigmoid1723.bookreader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun speechVoiceKey(bookId: String) = "voice:$bookId"

internal fun voiceSetupMessage(language: Locale?): String {
    val name = language?.displayLanguage?.takeIf { it.isNotBlank() }
    val voice = if (name == null) "an offline voice for this book’s language" else "an offline $name voice"
    return "Read-aloud needs $voice. In Android Settings, find Text-to-speech output, choose a speech engine, then use Install voice data. Return here and try Read aloud again."
}

internal object SpeechVoiceCache {
    private const val TTL_MS = 90_000L
    private data class Entry(val engine: String?, val loadedAt: Long, val voices: List<Voice>)

    private val loadLock = Mutex()
    @Volatile private var cached: Entry? = null

    private fun configuredEngine(context: Context) =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH)

    fun invalidate() {
        cached = null
    }

    suspend fun getOrLoad(context: Context): List<Voice> = loadLock.withLock {
        val engine = configuredEngine(context)
        val entry = cached
        if (entry != null && entry.engine == engine && SystemClock.elapsedRealtime() - entry.loadedAt < TTL_MS) {
            return@withLock entry.voices
        }
        val voices = withSpeechEngine(context) { withContext(Dispatchers.IO) { it.installedSpeechVoices() } }.orEmpty()
        cached = voices.takeIf { it.isNotEmpty() }?.let { Entry(engine, SystemClock.elapsedRealtime(), it) }
        voices
    }
}

internal fun Context.openSpeechSettings() {
    SpeechVoiceCache.invalidate()
    val actions = listOf("com.android.settings.TTS_SETTINGS", TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA,
        Settings.ACTION_SETTINGS)
    for (action in actions) {
        try {
            startActivity(Intent(action))
            return
        } catch (_: ActivityNotFoundException) {
            // Some Android versions expose only the engine installer or the main settings screen.
        } catch (_: SecurityException) {
            // Some devices restrict direct access to their speech settings activity.
        }
    }
}

internal fun TextToSpeech.installedSpeechVoices(): List<Voice> =
    runCatching { voices.orEmpty() }.getOrDefault(emptySet()).filter {
        !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
    }

private fun Voice.matchesSearch(label: String, query: String): Boolean =
    label.contains(query, ignoreCase = true) ||
        locale.getDisplayName().contains(query, ignoreCase = true) ||
        locale.toLanguageTag().contains(query, ignoreCase = true)

internal fun preferredSpeechLocale(locale: Locale): Locale =
    if (locale.language == Locale.US.language) Locale.US else locale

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

internal fun speechVoiceCatalog(voices: List<Voice>, language: Locale): List<Voice> {
    val recommended = rankedSpeechVoices(voices, preferredSpeechLocale(language))
    val otherVoices = voices.sortedWith(
        compareBy<Voice> { it.locale.getDisplayLanguage() }
            .thenByDescending { it.locale == Locale.US }
            .thenBy { it.locale.getDisplayName() }
            .thenByDescending { it.quality }
            .thenBy { it.name }
    )
    return (recommended + otherVoices).distinctBy { it.name }
}

private fun speechVoiceLabels(voices: List<Voice>): Map<String, String> =
    speechVoiceCatalog(voices, Locale.US).mapIndexed { index, voice -> voice.name to "Voice ${index + 1}" }.toMap()

internal fun speechVoiceLanguageOverride(book: Locale, voice: Locale): Boolean =
    book.language != voice.language ||
        (book.script.isNotEmpty() && voice.script.isNotEmpty() && book.script != voice.script)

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
    val focusListener = AudioManager.OnAudioFocusChangeListener { if (it < 0) finished.complete(false) }
    val focusRequest = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
    } else null
    val focusGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        audio.requestAudioFocus(focusRequest!!)
    } else {
        @Suppress("DEPRECATION")
        audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
    }
    if (focusGranted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audio.abandonAudioFocusRequest(focusRequest!!)
        } else {
            @Suppress("DEPRECATION")
            audio.abandonAudioFocus(focusListener)
        }
    }
}

@Composable
internal fun SpeechVoiceDialog(
    preferred: String?,
    sample: String,
    speed: Float,
    initialLanguage: Locale,
    bookLanguage: suspend () -> Locale?,
    onClose: () -> Unit,
    onSelect: (String?) -> Unit,
    pauseNarration: suspend () -> Boolean,
    onPickingFileChanged: (Boolean) -> Unit = {},
    onOpenCast: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var language by remember { mutableStateOf(initialLanguage) }
    var installed by remember { mutableStateOf<List<Voice>?>(null) }
    var customVoices by remember { mutableStateOf(CustomVoices.list(context)) }
    var fingerprints by remember { mutableStateOf(emptyMap<String, String>()) }
    var preview by remember { mutableStateOf<Voice?>(null) }
    var previewingCustom by remember { mutableStateOf<Pair<CustomVoice, Int>?>(null) }
    var expandedPackId by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    var installingVoice by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    fun installVoiceUris(uris: List<Uri>) {
        if (uris.isEmpty() || installingVoice) return
        installingVoice = true
        message = null
        infoMessage = null
        scope.launch {
            try {
                val installedVoice = CustomVoices.install(context, uris)
                customVoices = CustomVoices.list(context)
                query = ""
                val becameDefault = installedVoice.engineType == CustomVoiceEngineType.SUPERTONIC ||
                    ReadAloudPrefs.getDefaultNarratorVoice(context) == null
                if (becameDefault) {
                    ReadAloudPrefs.setDefaultNarratorVoice(context, installedVoice.preferenceValue(0))
                    ReadAloudPrefs.setClaraPromptDismissed(context, true)
                }
                infoMessage = if (becameDefault) {
                    "Installed “${installedVoice.name}” — set as default narrator."
                } else {
                    "Installed “${installedVoice.name}”. Tap it to use for this book."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "This voice file is invalid and was not installed."
            } finally {
                installingVoice = false
            }
        }
    }

    val voicePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        onPickingFileChanged(false)
        installVoiceUris(uris)
    }

    val selectedSelection = CustomVoices.parsePreference(preferred)
    val selectedCustomId = selectedSelection?.voiceId
    val selectedCustomSpeakerId = selectedSelection?.speakerId ?: 0
    val selectedCustom = remember(customVoices, selectedCustomId) {
        selectedCustomId?.let { id -> customVoices.firstOrNull { it.id == id } }
    }
    val systemPreferred = if (selectedCustom != null) null else preferred
    val catalog = remember(installed, language) { speechVoiceCatalog(installed.orEmpty(), language) }
    val labels = remember(installed) { speechVoiceLabels(installed.orEmpty()) }
    val recommended = remember(installed, language) {
        rankedSpeechVoices(installed.orEmpty(), preferredSpeechLocale(language)).firstOrNull()
    }
    val choices = remember(catalog, fingerprints, systemPreferred) {
        distinctSpeechVoices(catalog, systemPreferred, fingerprints)
    }
    val options = remember(choices, labels, query) {
        val term = query.trim()
        choices.voices.filter { voice -> voice.matchesSearch(labels.getValue(voice.name), term) }
    }
    val filteredCustom = remember(customVoices, query) {
        val term = query.trim()
        if (term.isEmpty()) customVoices
        else customVoices.filter { v ->
            v.name.contains(term, ignoreCase = true) ||
                v.displaySubtitle().contains(term, ignoreCase = true) ||
                v.languageTag.contains(term, ignoreCase = true)
        }
    }

    LaunchedEffect(customVoices.firstOrNull()?.id, installed != null) {
        if (customVoices.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(previewingCustom) {
        val (requested, speakerId) = previewingCustom ?: return@LaunchedEffect
        message = null
        try {
            if (!pauseNarration() || !CustomVoices.preview(context, requested, sample, speed, speakerId)) {
                message = "Could not play this custom voice preview."
            }
        } finally {
            previewingCustom = null
        }
    }

    LaunchedEffect(Unit) {
        launch { bookLanguage()?.takeIf { it.language.isNotEmpty() }?.let { language = it } }
        withSpeechEngine(context) { client ->
            val voices = withContext(Dispatchers.IO) { client.installedSpeechVoices() }
            if (language.language.isEmpty()) language = client.defaultVoice?.locale ?: Locale.getDefault()
            fingerprints = cachedSpeechFingerprints(client.defaultEngine.orEmpty(), voices)
            installed = voices
            val names = speechVoiceLabels(voices)
            val attempted = fingerprints.keys.toMutableSet()
            snapshotFlow {
                val requested = preview
                if (requested == null) Triple(null, language, query.trim()) else Triple(requested, initialLanguage, "")
            }.collectLatest { (requested, locale, search) ->
                if (requested != null) {
                    message = null
                    if (!pauseNarration() || !client.preview(context, sample, requested, speed)) {
                        message = "Could not play this voice preview."
                    }
                    preview = null
                } else {
                    // Publish the catalog first. A preview cancels the background check and takes priority.
                    delay(250)
                    val candidates = speechVoiceCatalog(voices, locale)
                    val deadline = SystemClock.elapsedRealtime() + 6_000
                    for (voice in candidates) {
                        if (voice.name in attempted || !voice.matchesSearch(names.getValue(voice.name), search)) continue
                        val remaining = deadline - SystemClock.elapsedRealtime()
                        if (remaining <= 0) break
                        val fingerprint = withTimeoutOrNull(remaining) { client.speechFingerprint(context, voice) }
                        attempted += voice.name
                        if (fingerprint != null) fingerprints = fingerprints + (voice.name to fingerprint)
                    }
                }
            }
        }
        installed = emptyList()
    }

    val active = if (selectedCustom != null) null else (choices.selected ?: recommended)
    val needsSetup = installed != null && active == null && customVoices.isEmpty()
    val isPreviewBusy = preview != null || previewingCustom != null
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = { if (!installingVoice) onClose() },
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = { Text("Read-aloud voice", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                OutlinedButton(
                    onClick = {
                        val override = CustomVoices.voiceImportOverride
                        if (override != null) {
                            override()?.let(::installVoiceUris)
                        } else {
                            onPickingFileChanged(true)
                            voicePicker.launch(CustomVoices.PICKER_MIME_TYPES)
                        }
                    },
                    enabled = !installingVoice && !isPreviewBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.surfaceContainer,
                        contentColor = colors.onSurface,
                    ),
                ) {
                    if (installingVoice) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Validating voice…", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Icon(Icons.Filled.Add, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Install custom voice", style = MaterialTheme.typography.labelLarge)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(
                        onClick = { showGuide = true },
                        enabled = !installingVoice && !isPreviewBusy,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) { Text("Get offline neural voices", style = MaterialTheme.typography.labelMedium) }
                    if (onOpenCast != null) {
                        TextButton(
                            onClick = { onOpenCast() },
                            enabled = !installingVoice && !isPreviewBusy,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) { Text("Live Cast…", style = MaterialTheme.typography.labelMedium) }
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (customVoices.isEmpty()) {
                    ClaraSetupPromptCard(
                        installing = installingVoice,
                        onDownload = { CustomVoices.openVoicePackDownload(context, CustomVoices.DEFAULT_CLARA_PACK.downloadUrl) },
                        onImport = {
                            val override = CustomVoices.voiceImportOverride
                            if (override != null) {
                                override()?.let(::installVoiceUris)
                            } else {
                                onPickingFileChanged(true)
                                voicePicker.launch(CustomVoices.PICKER_MIME_TYPES)
                            }
                        },
                        onMorePacks = { showGuide = true },
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                when {
                    installed == null && customVoices.isEmpty() -> Text(
                        "Finding installed voices…",
                        Modifier.padding(vertical = 8.dp),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    catalog.isEmpty() && customVoices.isEmpty() -> Unit
                    else -> {
                        OutlinedTextField(
                            query, { query = it },
                            Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            label = { Text("Search voices") },
                            singleLine = true,
                        )
                        Spacer(Modifier.height(10.dp))
                        if (options.isEmpty() && filteredCustom.isEmpty()) {
                            Text("No voices match your search.", color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        LazyColumn(
                            Modifier.weight(1f, fill = false).selectableGroup(),
                            state = listState,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (filteredCustom.isNotEmpty()) {
                                item(key = "custom-header") {
                                    Text(
                                        "Custom offline voices",
                                        Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.primary,
                                    )
                                }
                                items(filteredCustom, key = { "custom:${it.id}" }) { custom ->
                                    val isSelected = selectedCustom?.id == custom.id
                                    val isExpanded = expandedPackId == custom.id
                                    Column(Modifier.fillMaxWidth()) {
                                        Row(
                                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                                .background(if (isSelected) colors.primaryContainer else Color.Transparent),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(Modifier.weight(1f)) {
                                                VoiceOption(
                                                    title = custom.name,
                                                    subtitle = if (isSelected && custom.numSpeakers > 1) {
                                                        val sp = VoiceSpeakerCatalog.speakerInfo(custom, selectedCustomSpeakerId)
                                                        "${custom.displaySubtitle()} · ${sp.name}"
                                                    } else custom.displaySubtitle(),
                                                    selected = isSelected,
                                                    onClick = {
                                                        val sid = if (isSelected) selectedCustomSpeakerId else 0
                                                        onSelect(custom.preferenceValue(sid))
                                                    },
                                                )
                                            }
                                            IconButton(
                                                enabled = !isPreviewBusy && !installingVoice,
                                                onClick = {
                                                    val sid = if (isSelected) selectedCustomSpeakerId else 0
                                                    previewingCustom = custom to sid
                                                },
                                                modifier = Modifier.size(38.dp),
                                            ) {
                                                Icon(
                                                    Icons.Filled.PlayArrow,
                                                    "Preview ${custom.name}",
                                                    tint = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                                )
                                            }
                                            IconButton(
                                                enabled = !isPreviewBusy && !installingVoice,
                                                onClick = {
                                                    scope.launch {
                                                        CustomVoices.remove(context, custom.id)
                                                        customVoices = CustomVoices.list(context)
                                                        if (isSelected) onSelect(null)
                                                    }
                                                },
                                                modifier = Modifier.size(38.dp),
                                            ) {
                                                Icon(
                                                    Icons.Filled.Close,
                                                    "Remove ${custom.name}",
                                                    tint = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        if (custom.numSpeakers > 1) {
                                            TextButton(
                                                onClick = { expandedPackId = if (isExpanded) null else custom.id },
                                                modifier = Modifier.padding(start = 12.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    if (isExpanded) "Hide voices" else "Choose voice (${custom.numSpeakers})",
                                                    style = MaterialTheme.typography.labelMedium,
                                                )
                                            }
                                            if (isExpanded) {
                                                val speakers = remember(custom.id, custom.numSpeakers, custom.speakerNames) {
                                                    VoiceSpeakerCatalog.speakersFor(custom)
                                                }
                                                Column(
                                                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                                ) {
                                                    for (sp in speakers) {
                                                        val spSelected = isSelected && selectedCustomSpeakerId == sp.speakerId
                                                        Row(
                                                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                                                .background(if (spSelected) colors.primaryContainer.copy(alpha = 0.8f) else colors.surfaceContainer.copy(alpha = 0.5f)),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            Box(Modifier.weight(1f)) {
                                                                VoiceOption(
                                                                    title = sp.name,
                                                                    subtitle = sp.detail,
                                                                    selected = spSelected,
                                                                    onClick = { onSelect(custom.preferenceValue(sp.speakerId)) },
                                                                )
                                                            }
                                                            IconButton(
                                                                enabled = !isPreviewBusy && !installingVoice,
                                                                onClick = { previewingCustom = custom to sp.speakerId },
                                                                modifier = Modifier.size(34.dp),
                                                            ) {
                                                                Icon(
                                                                    Icons.Filled.PlayArrow,
                                                                    "Preview ${sp.name}",
                                                                    tint = if (spSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (options.isNotEmpty() && filteredCustom.isNotEmpty()) {
                                item(key = "system-header") {
                                    Text(
                                        "System voices",
                                        Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            items(options, key = { it.name }) { voice ->
                                val name = labels.getValue(voice.name)
                                val locale = voice.locale.getDisplayName()
                                val subtitle = if (voice == recommended) "Recommended · $locale" else locale
                                val isSelected = active == voice
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                        .background(if (isSelected) colors.primaryContainer else Color.Transparent),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.weight(1f)) {
                                        VoiceOption(name, subtitle, isSelected,
                                            onClick = { onSelect(voice.name.takeUnless { voice == recommended }) })
                                    }
                                    IconButton(
                                        enabled = !isPreviewBusy && !installingVoice,
                                        onClick = { preview = voice },
                                    ) {
                                        Icon(
                                            Icons.Filled.PlayArrow,
                                            "Preview $name",
                                            tint = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (needsSetup) {
                    Text(voiceSetupMessage(language), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    TextButton(
                        onClick = { onClose(); context.openSpeechSettings() },
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("Speech settings") }
                }
                infoMessage?.let {
                    Text(it, Modifier.padding(top = 8.dp), color = colors.primary, style = MaterialTheme.typography.bodySmall)
                }
                message?.let { Text(it, Modifier.padding(top = 8.dp), color = colors.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        dismissButton = if (preferred != null) {
            {
                TextButton(
                    onClick = { onSelect(null) },
                    enabled = !installingVoice,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Use automatic voice")
                }
            }
        } else null,
        confirmButton = {
            TextButton(
                onClick = onClose,
                enabled = !installingVoice,
                shape = RoundedCornerShape(10.dp),
            ) { Text("Done") }
        },
    )
    if (showGuide) {
        OfflineVoicePacksGuideDialog(
            onInstallNow = {
                val override = CustomVoices.voiceImportOverride
                if (override != null) {
                    override()?.let(::installVoiceUris)
                } else {
                    onPickingFileChanged(true)
                    voicePicker.launch(CustomVoices.PICKER_MIME_TYPES)
                }
            },
            onDismiss = { showGuide = false },
        )
    }
}

@Composable
private fun VoiceOption(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Column(Modifier.padding(start = 8.dp, top = 6.dp, bottom = 6.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) colors.onPrimaryContainer else colors.onSurface,
            )
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                )
            }
        }
    }
}
