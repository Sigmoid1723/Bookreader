package com.sigmoid1723.bookreader

import android.net.Uri
import android.speech.tts.Voice
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ClaraSetupPromptCard(
    installing: Boolean,
    onDownload: () -> Unit,
    onImport: () -> Unit,
    onMorePacks: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val pack = CustomVoices.DEFAULT_CLARA_PACK
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.primaryContainer.copy(alpha = 0.52f))
            .border(1.dp, colors.primary.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    "Get Clara — natural offline voice",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${pack.sizeLabel} · 10 Live Cast voices · Fast on low-end phones",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            if (onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    enabled = !installing,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        Icons.Filled.Close,
                        "Dismiss Clara prompt",
                        modifier = Modifier.size(16.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onDownload,
                enabled = !installing,
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 34.dp),
            ) {
                Text("Download", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            OutlinedButton(
                onClick = onImport,
                enabled = !installing,
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 34.dp),
            ) {
                if (installing) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Validating…", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                } else {
                    Text("Import", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
            Spacer(Modifier.weight(1f))
            if (onMorePacks != null) {
                TextButton(
                    onClick = onMorePacks,
                    enabled = !installing,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    modifier = Modifier.heightIn(min = 32.dp),
                ) {
                    Text("More", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun OfflineVoicePacksGuideDialog(
    onInstallNow: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = {
            Text(
                "Pre-picked voice bundles",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Bookreader stays 100% offline with zero internet permission. Pick a ready-made multi-character bundle below — tuned for fast playback even on low-end phones.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                for (pack in CustomVoices.RECOMMENDED_VOICE_PACKS) {
                    CuratedVoicePackCard(
                        pack = pack,
                        onDownload = { CustomVoices.openVoicePackDownload(context, pack.downloadUrl) },
                    )
                }
                Text(
                    "1. Tap Download on a curated bundle above (downloads in your browser).\n2. Tap Import file below and select the downloaded .tar.bz2.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = { CustomVoices.openVoicePacksGuide(context) },
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("All packs")
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onInstallNow != null) {
                    TextButton(
                        onClick = {
                            onDismiss()
                            onInstallNow()
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("Import file") }
                }
                TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) {
                    Text("Done")
                }
            }
        },
    )
}

@Composable
private fun CuratedVoicePackCard(
    pack: RecommendedVoicePack,
    onDownload: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                pack.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
            )
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.primaryContainer,
            ) {
                Text(
                    pack.badge,
                    Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onPrimaryContainer,
                    maxLines = 1,
                )
            }
        }
        Text(
            "${pack.sizeLabel} · ${pack.voicesLabel}",
            style = MaterialTheme.typography.labelMedium,
            color = colors.primary,
        )
        Text(
            pack.detail,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            OutlinedButton(
                onClick = onDownload,
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 32.dp),
            ) {
                Text("Download", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun LiveCastDialog(
    book: Book,
    library: Library,
    bookLocale: Locale,
    speed: Float,
    pauseNarration: suspend () -> Boolean,
    onOpenVoiceDialog: () -> Unit,
    onCastChanged: () -> Unit,
    onPickingFileChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.88f

    val characters by remember(book.id) {
        library.books.observeCharacters(book.id)
    }.collectAsState(initial = emptyList())
    val liveSpeech by ReadAloudService.state.collectAsState()

    var liveCastEnabled by remember(book.id) {
        mutableStateOf(ReadAloudPrefs.isLiveCastEnabled(context, book.id))
    }
    val isLivePlaying = liveSpeech.bookId == book.id && liveSpeech.status == SpeechStatus.PLAYING && liveCastEnabled
    val activeSpeaker = if (isLivePlaying) liveSpeech.activeSpeaker else null
    var hasScanned by remember(book.id) {
        mutableStateOf(ReadAloudPrefs.isLiveCastScanned(context, book.id))
    }
    var customVoices by remember { mutableStateOf(CustomVoices.list(context)) }
    var systemVoices by remember { mutableStateOf<List<Voice>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var scanProgress by remember { mutableStateOf(0f) }
    var scanLabel by remember { mutableStateOf<String?>(null) }
    var installingVoice by remember { mutableStateOf(false) }
    var previewingCharId by remember { mutableStateOf<Long?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    var showAddCharacter by remember { mutableStateOf(false) }
    var pickingCharacter by remember { mutableStateOf<BookCharacter?>(null) }

    LaunchedEffect(Unit) {
        systemVoices = withContext(Dispatchers.IO) { SpeechVoiceCache.getOrLoad(context) }
    }

    val narratorPref = ReadAloudPrefs.effectiveNarratorVoice(context, book.id)
    val narratorLabel = remember(narratorPref, customVoices, systemVoices) {
        describeVoicePreference(narratorPref, customVoices, systemVoices, isNarrator = true)
    }
    val hasMultiSpeakerPack = remember(customVoices) { customVoices.any { it.numSpeakers > 1 } }

    fun installVoiceUris(uris: List<Uri>) {
        if (uris.isEmpty() || installingVoice) return
        installingVoice = true
        statusMessage = null
        errorMessage = null
        scope.launch {
            try {
                val installed = CustomVoices.install(context, uris)
                customVoices = CustomVoices.list(context)
                val becameDefault = installed.engineType == CustomVoiceEngineType.SUPERTONIC ||
                    ReadAloudPrefs.getDefaultNarratorVoice(context) == null
                if (becameDefault) {
                    ReadAloudPrefs.setDefaultNarratorVoice(context, installed.preferenceValue(0))
                    ReadAloudPrefs.setClaraPromptDismissed(context, true)
                }
                statusMessage = when {
                    becameDefault && installed.numSpeakers > 1 ->
                        "Installed “${installed.name}” — set as default narrator. Tap Auto-cast to assign characters!"
                    installed.numSpeakers > 1 ->
                        "Installed “${installed.name}” (${installed.numSpeakers} voices). Tap Auto-cast to assign characters!"
                    becameDefault -> "Installed “${installed.name}” — set as default narrator."
                    else -> "Installed “${installed.name}”."
                }
                onCastChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.message ?: "This voice file is invalid and was not installed."
            } finally {
                installingVoice = false
            }
        }
    }

    val voicePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        onPickingFileChanged(false)
        installVoiceUris(uris)
    }

    fun launchInstallVoice() {
        val override = CustomVoices.voiceImportOverride
        if (override != null) {
            override()?.let(::installVoiceUris)
        } else {
            onPickingFileChanged(true)
            voicePicker.launch(CustomVoices.PICKER_MIME_TYPES)
        }
    }

    fun runScan() {
        if (scanning) return
        scanning = true
        scanProgress = 0f
        scanLabel = "Scanning book…"
        statusMessage = null
        errorMessage = null
        scope.launch {
            try {
                val result = BookCharacterScanner.scanBook(context, library, book) { done, total, found ->
                    scanProgress = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    scanLabel = if (found > 0) "Found $found characters" else "Scanning $done / $total…"
                }
                val wasFirstScan = !hasScanned
                hasScanned = true
                ReadAloudPrefs.setLiveCastScanned(context, book.id, true)
                if (result.isEmpty()) {
                    statusMessage = "No speaking characters found. Narration will use the narrator voice."
                } else {
                    if (wasFirstScan && !liveCastEnabled) {
                        liveCastEnabled = true
                        ReadAloudPrefs.setLiveCastEnabled(context, book.id, true)
                    }
                    statusMessage = "Found ${result.size} character${if (result.size == 1) "" else "s"} and assigned voices."
                }
                onCastChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not scan this book for characters."
            } finally {
                scanning = false
                scanLabel = null
            }
        }
    }

    fun autoCastAll() {
        if (characters.isEmpty() || scanning) return
        statusMessage = null
        errorMessage = null
        scope.launch {
            val sysChoices = systemVoices.map {
                SystemVoiceChoice(it.name, it.locale, it.locale.getDisplayName())
            }
            val updated = VoiceCastAssigner.assign(
                characters = characters,
                narratorPreference = ReadAloudPrefs.effectiveNarratorVoice(context, book.id),
                customVoices = customVoices,
                systemVoices = sysChoices,
                bookLocale = bookLocale,
                overwriteExisting = true,
            )
            withContext(Dispatchers.IO) {
                library.replaceCharacters(book.id, updated)
            }
            statusMessage = if (hasMultiSpeakerPack) {
                "Assigned unique neural voices from your multi-speaker pack."
            } else {
                "Auto-assigned available offline voices with pitch differentiation."
            }
            onCastChanged()
        }
    }

    fun previewCharacter(character: BookCharacter) {
        if (previewingCharId != null || scanning || installingVoice) return
        previewingCharId = character.id
        errorMessage = null
        scope.launch {
            try {
                if (!pauseNarration()) return@launch
                val sampleText = "Hello, I am ${character.displayName}."
                val effectivePref = if (character.isUsingNarratorFallback) {
                    ReadAloudPrefs.effectiveNarratorVoice(context, book.id)
                } else character.voicePreference
                val customSel = CustomVoices.parsePreference(effectivePref)
                val custom = customSel?.let { sel -> customVoices.firstOrNull { it.id == sel.voiceId } }
                val ok = if (custom != null) {
                    CustomVoices.preview(context, custom, sampleText, speed, customSel.speakerId)
                } else {
                    withSpeechEngine(context) { engine ->
                        val targetVoice = effectivePref?.let { name ->
                            systemVoices.firstOrNull { it.name == name }
                        } ?: rankedSpeechVoices(systemVoices, preferredSpeechLocale(bookLocale)).firstOrNull()
                        if (targetVoice != null) {
                            engine.setVoice(targetVoice)
                            engine.setPitch(character.pitchShift.coerceIn(0.6f, 1.5f))
                            engine.setSpeechRate(speed)
                            val done = kotlinx.coroutines.CompletableDeferred<Boolean>()
                            val id = java.util.UUID.randomUUID().toString()
                            engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                                override fun onStart(utteranceId: String) = Unit
                                override fun onDone(utteranceId: String) { if (utteranceId == id) done.complete(true) }
                                @Suppress("OVERRIDE_DEPRECATION")
                                override fun onError(utteranceId: String) { if (utteranceId == id) done.complete(false) }
                            })
                            engine.speak(sampleText, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, id) ==
                                android.speech.tts.TextToSpeech.SUCCESS &&
                                kotlinx.coroutines.withTimeoutOrNull(12_000) { done.await() } == true
                        } else false
                    } == true
                }
                if (!ok) errorMessage = "Could not play preview for ${character.displayName}."
            } finally {
                previewingCharId = null
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!scanning && !installingVoice) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(max = maxHeight),
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceContainerLow,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Live Cast",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.onSurface,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            "Unique character voices · Narrator fallback",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = liveCastEnabled,
                        enabled = !scanning && !installingVoice,
                        onCheckedChange = { enabled ->
                            liveCastEnabled = enabled
                            ReadAloudPrefs.setLiveCastEnabled(context, book.id, enabled)
                            onCastChanged()
                        },
                    )
                }

                // Narrator (fallback) card
                val narratorSpeaking = isLivePlaying && activeSpeaker == null
                val narratorShape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.fillMaxWidth().clip(narratorShape)
                        .background(colors.primaryContainer.copy(alpha = if (narratorSpeaking) 0.72f else 0.45f))
                        .border(
                            width = if (narratorSpeaking) 1.5.dp else 1.dp,
                            color = colors.primary.copy(alpha = if (narratorSpeaking) 0.9f else 0.35f),
                            shape = narratorShape,
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                "Narrator (fallback)",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (narratorSpeaking) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = colors.primary,
                                ) {
                                    Text(
                                        "Speaking",
                                        Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        Text(
                            narratorLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(
                        onClick = {
                            onDismiss()
                            onOpenVoiceDialog()
                        },
                        enabled = !scanning && !installingVoice,
                        shape = RoundedCornerShape(8.dp),
                    ) { Text("Change") }
                }

                // Action strip
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { runScan() },
                        enabled = !scanning && !installingVoice,
                        modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (hasScanned || characters.isNotEmpty()) "Rescan" else "Scan book", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { autoCastAll() },
                        enabled = characters.isNotEmpty() && !scanning && !installingVoice,
                        modifier = Modifier.heightIn(min = 40.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("Auto-cast", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { showAddCharacter = true },
                        enabled = !scanning && !installingVoice,
                        modifier = Modifier.heightIn(min = 40.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Default.Add, "Add character", Modifier.size(16.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("Add", maxLines = 1)
                    }
                }

                if (scanning) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { scanProgress.coerceIn(0.05f, 1f) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                        )
                        Text(
                            scanLabel ?: "Scanning book…",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }

                // Suggest installing the lean Clara / Supertonic 2 Lite bundle if no multi-speaker pack is present yet.
                if (!hasMultiSpeakerPack) {
                    ClaraSetupPromptCard(
                        installing = installingVoice,
                        onDownload = { CustomVoices.openVoicePackDownload(context, CustomVoices.DEFAULT_CLARA_PACK.downloadUrl) },
                        onImport = { launchInstallVoice() },
                        onMorePacks = { showGuide = true },
                    )
                }

                statusMessage?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary)
                }
                errorMessage?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
                }

                // Character cast list
                if (characters.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Tap Scan book to detect characters offline. Narration and unassigned lines always use the narrator voice.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        Modifier.weight(1f, fill = false).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(characters, key = { it.id }) { character ->
                            val voiceLabel = describeVoicePreference(
                                pref = character.voicePreference,
                                customVoices = customVoices,
                                systemVoices = systemVoices,
                                isNarrator = false,
                                pitchShift = character.pitchShift,
                            )
                            val isSpeaking = isLivePlaying && activeSpeaker != null &&
                                character.displayName.equals(activeSpeaker, ignoreCase = true)
                            val rowShape = RoundedCornerShape(10.dp)
                            Row(
                                Modifier.fillMaxWidth().clip(rowShape)
                                    .background(if (isSpeaking) colors.primaryContainer.copy(alpha = 0.72f) else colors.surfaceContainer)
                                    .border(
                                        width = if (isSpeaking) 1.5.dp else 1.dp,
                                        color = if (isSpeaking) colors.primary else colors.outlineVariant.copy(alpha = 0.65f),
                                        shape = rowShape,
                                    )
                                    .clickable(enabled = !scanning && !installingVoice, role = Role.Button) {
                                        pickingCharacter = character
                                    }
                                    .padding(start = 12.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            character.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (isSpeaking) colors.onPrimaryContainer else colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (isSpeaking) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = colors.primary,
                                            ) {
                                                Text(
                                                    "Speaking",
                                                    Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.onPrimary,
                                                    maxLines = 1,
                                                )
                                            }
                                        } else if (character.dialogueCount > 0) {
                                            Text(
                                                "${character.dialogueCount} lines",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                        if (character.gender != VoiceGender.NEUTRAL) {
                                            Text(
                                                character.gender.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.primary,
                                            )
                                        }
                                    }
                                    Text(
                                        voiceLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (character.isUsingNarratorFallback) colors.onSurfaceVariant else colors.onSurface.copy(alpha = 0.8f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(
                                    onClick = { previewCharacter(character) },
                                    enabled = previewingCharId == null && !scanning && !installingVoice,
                                    modifier = Modifier.size(38.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.PlayArrow,
                                        "Preview ${character.displayName}",
                                        tint = colors.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                library.books.deleteCharacter(character)
                                            }
                                            onCastChanged()
                                        }
                                    },
                                    enabled = !scanning && !installingVoice,
                                    modifier = Modifier.size(38.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Close,
                                        "Remove ${character.displayName}",
                                        tint = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !scanning && !installingVoice,
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("Done") }
                }
            }
        }
    }

    if (showGuide) {
        OfflineVoicePacksGuideDialog(
            onInstallNow = { launchInstallVoice() },
            onDismiss = { showGuide = false },
        )
    }

    if (showAddCharacter) {
        AddCharacterDialog(
            onAdd = { name, gender ->
                showAddCharacter = false
                val key = DialogueAttributor.canonicalKey(name)
                if (key.isEmpty()) return@AddCharacterDialog
                scope.launch {
                    val sysChoices = systemVoices.map { SystemVoiceChoice(it.name, it.locale, it.locale.getDisplayName()) }
                    val draft = BookCharacter(
                        bookId = book.id,
                        canonicalKey = key,
                        displayName = name.trim(),
                        genderHint = gender.name,
                        dialogueCount = 0,
                    )
                    val assigned = VoiceCastAssigner.assign(
                        characters = characters + draft,
                        narratorPreference = ReadAloudPrefs.effectiveNarratorVoice(context, book.id),
                        customVoices = customVoices,
                        systemVoices = sysChoices,
                        bookLocale = bookLocale,
                        overwriteExisting = false,
                    ).last()
                    withContext(Dispatchers.IO) {
                        library.books.insertCharacter(assigned)
                    }
                    onCastChanged()
                }
            },
            onDismiss = { showAddCharacter = false },
        )
    }

    pickingCharacter?.let { target ->
        CharacterVoicePickerDialog(
            character = target,
            customVoices = customVoices,
            systemVoices = systemVoices,
            bookLocale = bookLocale,
            onSelect = { newPref, newPitch ->
                pickingCharacter = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        library.books.updateCharacter(
                            target.copy(voicePreference = newPref, pitchShift = newPitch)
                        )
                    }
                    onCastChanged()
                }
            },
            onDismiss = { pickingCharacter = null },
        )
    }
}

@Composable
private fun AddCharacterDialog(
    onAdd: (String, VoiceGender) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var gender by remember { mutableStateOf(VoiceGender.NEUTRAL) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = { Text("Add character", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Character name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (option in VoiceGender.entries) {
                        FilterChip(
                            selected = gender == option,
                            onClick = { gender = option },
                            label = { Text(option.label) },
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().length >= 2,
                onClick = { onAdd(name.trim(), gender) },
            ) { Text("Add") }
        },
    )
}

@Composable
private fun CharacterVoicePickerDialog(
    character: BookCharacter,
    customVoices: List<CustomVoice>,
    systemVoices: List<Voice>,
    bookLocale: Locale,
    onSelect: (voicePref: String?, pitchShift: Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val catalog = remember(systemVoices, bookLocale) {
        speechVoiceCatalog(systemVoices, bookLocale)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = {
            Text("Voice for ${character.displayName}", style = MaterialTheme.typography.titleMedium)
        },
        text = {
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "narrator-fallback") {
                    val selected = character.isUsingNarratorFallback
                    PickerOptionRow(
                        title = "Narrator (fallback)",
                        subtitle = "Use the book’s main narrator voice",
                        selected = selected,
                        onClick = { onSelect(NARRATOR_VOICE_PREF, 1.0f) },
                    )
                }
                for (pack in customVoices) {
                    if (pack.numSpeakers > 1) {
                        item(key = "pack-header-${pack.id}") {
                            Text(
                                "${pack.name} (${pack.engineType.label})",
                                Modifier.padding(start = 6.dp, top = 8.dp, bottom = 2.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.primary,
                            )
                        }
                        val speakers = VoiceSpeakerCatalog.speakersFor(pack)
                        items(speakers, key = { "sp-${pack.id}-${it.speakerId}" }) { sp ->
                            val prefValue = pack.preferenceValue(sp.speakerId)
                            PickerOptionRow(
                                title = sp.name,
                                subtitle = sp.detail,
                                selected = character.voicePreference == prefValue,
                                onClick = { onSelect(prefValue, 1.0f) },
                            )
                        }
                    } else {
                        item(key = "single-${pack.id}") {
                            val prefValue = pack.preferenceValue
                            PickerOptionRow(
                                title = pack.name,
                                subtitle = pack.displaySubtitle(),
                                selected = character.voicePreference == prefValue,
                                onClick = { onSelect(prefValue, 1.0f) },
                            )
                        }
                    }
                }
                if (catalog.isNotEmpty()) {
                    item(key = "sys-header") {
                        Text(
                            "System voices",
                            Modifier.padding(start = 6.dp, top = 8.dp, bottom = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    items(catalog.mapIndexed { i, v -> i to v }, key = { "sys-${it.second.name}" }) { (idx, voice) ->
                        PickerOptionRow(
                            title = "Voice ${idx + 1}",
                            subtitle = voice.locale.getDisplayName(),
                            selected = character.voicePreference == voice.name,
                            onClick = { onSelect(voice.name, character.pitchShift) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun PickerOptionRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.primaryContainer else colors.surfaceContainer.copy(alpha = 0.5f))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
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

private fun describeVoicePreference(
    pref: String?,
    customVoices: List<CustomVoice>,
    systemVoices: List<Voice>,
    isNarrator: Boolean,
    pitchShift: Float = 1.0f,
): String {
    if (pref.isNullOrBlank() || pref == NARRATOR_VOICE_PREF) {
        return if (isNarrator) "Automatic voice" else "Narrator (fallback)"
    }
    val customSel = CustomVoices.parsePreference(pref)
    if (customSel != null) {
        val pack = customVoices.firstOrNull { it.id == customSel.voiceId }
            ?: return if (isNarrator) "Automatic voice" else "Narrator (fallback)"
        return if (pack.numSpeakers > 1) {
            val sp = VoiceSpeakerCatalog.speakerInfo(pack, customSel.speakerId)
            "${pack.name} · ${sp.name}"
        } else {
            pack.name
        }
    }
    val idx = systemVoices.indexOfFirst { it.name == pref }
    val baseName = if (idx >= 0) {
        val v = systemVoices[idx]
        "System voice · ${v.locale.getDisplayName()}"
    } else {
        if (isNarrator) "Automatic voice" else "Narrator (fallback)"
    }
    return if (!isNarrator && kotlin.math.abs(pitchShift - 1.0f) >= 0.03f) {
        val tag = if (pitchShift < 1.0f) "deeper" else "higher"
        "$baseName ($tag)"
    } else {
        baseName
    }
}
