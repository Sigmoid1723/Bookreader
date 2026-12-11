package com.sigmoid1723.bookreader

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CustomAssetsDialog(
    onAppearanceChanged: (Appearance) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val maximumHeight = LocalConfiguration.current.screenHeightDp.dp * .88f

    var activeTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Fonts, 1 = Voices
    var customFonts by remember { mutableStateOf(CustomFonts.list(context)) }
    var customVoices by remember { mutableStateOf(CustomVoices.list(context)) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var previewingVoiceId by remember { mutableStateOf<String?>(null) }

    fun installFonts(uris: List<Uri>) {
        if (uris.isEmpty() || busyMessage != null) return
        busyMessage = "Validating font…"
        statusMessage = null
        errorMessage = null
        scope.launch {
            val installed = mutableListOf<CustomFont>()
            val errors = mutableListOf<String>()
            try {
                for (uri in uris) {
                    try {
                        installed += CustomFonts.install(context, uri)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val name = CustomFonts.queryDisplayName(context, uri)
                        val reason = e.message ?: "This font file is invalid and was not installed."
                        errors += if (uris.size > 1 && !name.isNullOrBlank()) "$name: $reason" else reason
                    }
                }
                customFonts = CustomFonts.list(context)
                if (installed.isNotEmpty()) {
                    statusMessage = if (installed.size == 1) {
                        "Installed “${installed.first().name}”. Choose it under Appearance → Font in any EPUB or TXT book."
                    } else {
                        "Installed ${installed.size} custom fonts."
                    }
                }
                if (errors.isNotEmpty()) errorMessage = errors.joinToString("\n")
            } finally {
                busyMessage = null
            }
        }
    }

    fun installVoice(uris: List<Uri>) {
        if (uris.isEmpty() || busyMessage != null) return
        busyMessage = "Validating voice…"
        statusMessage = null
        errorMessage = null
        scope.launch {
            try {
                val installed = CustomVoices.install(context, uris)
                customVoices = CustomVoices.list(context)
                statusMessage = "Installed “${installed.name}”. Choose it under Voice in the reader."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.message ?: "This voice file is invalid and was not installed."
            } finally {
                busyMessage = null
            }
        }
    }

    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        installFonts(uris)
    }
    val voicePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        installVoice(uris)
    }

    val isBusy = busyMessage != null || previewingVoiceId != null

    Dialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                .heightIn(max = maximumHeight).widthIn(max = 460.dp).fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outlineVariant),
            shadowElevation = 12.dp,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Custom fonts & voices",
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                    )
                    Text(
                        "${customFonts.size} fonts · ${customVoices.size} voices",
                        Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))

                val trackShape = RoundedCornerShape(10.dp)
                val tabShape = RoundedCornerShape(8.dp)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                        .background(colors.surfaceContainer, trackShape)
                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), trackShape)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    for ((index, label) in listOf(0 to "Fonts (${customFonts.size})", 1 to "TTS voices (${customVoices.size})")) {
                        val active = activeTab == index
                        Box(
                            Modifier.weight(1f).heightIn(min = 38.dp).clip(tabShape)
                                .background(if (active) colors.primaryContainer else Color.Transparent)
                                .then(if (active) Modifier.border(1.dp, colors.primary.copy(alpha = 0.6f), tabShape) else Modifier)
                                .clickable(enabled = !isBusy, role = Role.Tab) {
                                    activeTab = index
                                    statusMessage = null
                                    errorMessage = null
                                }
                                .semantics { selected = active }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (activeTab == 0) {
                        Text(
                            "Install your own TrueType (.ttf) or OpenType (.otf) font files. Every file is verified for structure and readable glyphs before saving.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                val override = CustomFonts.fontImportOverride
                                if (override != null) {
                                    override()?.let(::installFonts)
                                } else {
                                    fontPicker.launch(CustomFonts.PICKER_MIME_TYPES)
                                }
                            },
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            if (busyMessage != null) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                                Spacer(Modifier.width(8.dp))
                                Text(busyMessage.orEmpty())
                            } else {
                                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Install font (.ttf, .otf)")
                            }
                        }
                        if (customFonts.isEmpty()) {
                            EmptyAssetHint("No custom fonts installed yet.")
                        } else {
                            for (font in customFonts) {
                                val fontFamily = remember(font.id) { CustomFonts.previewFontFamily(context, font) }
                                val sizeLabel = remember(font.sizeBytes) { Formatter.formatShortFileSize(context, font.sizeBytes) }
                                val rowShape = RoundedCornerShape(10.dp)
                                Row(
                                    Modifier.fillMaxWidth().clip(rowShape)
                                        .background(colors.surfaceContainer)
                                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), rowShape)
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier.size(36.dp).clip(RoundedCornerShape(8.dp))
                                            .background(colors.surfaceContainerLow)
                                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(8.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("Aa", fontFamily = fontFamily, fontSize = 17.sp, color = colors.onSurface)
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            font.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontFamily = fontFamily,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${font.format} · $sizeLabel",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                CustomFonts.remove(context, font.id)
                                                customFonts = CustomFonts.list(context)
                                                onAppearanceChanged(Appearance.load(context))
                                                statusMessage = "Removed “${font.name}”."
                                                errorMessage = null
                                            }
                                        },
                                        enabled = !isBusy,
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove ${font.name}", tint = colors.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            "Install offline neural TTS voice packages (Sherpa-ONNX / Piper / Kokoro / Matcha archives in .tar.bz2, .tar.gz, or .zip, or select .onnx + tokens.txt / .onnx.json). Every voice is verified in an isolated sandbox before saving.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                val override = CustomVoices.voiceImportOverride
                                if (override != null) {
                                    override()?.let(::installVoice)
                                } else {
                                    voicePicker.launch(CustomVoices.PICKER_MIME_TYPES)
                                }
                            },
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            if (busyMessage != null) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                                Spacer(Modifier.width(8.dp))
                                Text(busyMessage.orEmpty())
                            } else {
                                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Install custom voice")
                            }
                        }
                        if (customVoices.isEmpty()) {
                            EmptyAssetHint("No custom TTS voices installed yet.")
                        } else {
                            for (voice in customVoices) {
                                val sizeLabel = remember(voice.totalBytes) { Formatter.formatShortFileSize(context, voice.totalBytes) }
                                val rowShape = RoundedCornerShape(10.dp)
                                Row(
                                    Modifier.fillMaxWidth().clip(rowShape)
                                        .background(colors.surfaceContainer)
                                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), rowShape)
                                        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            voice.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${voice.displaySubtitle()} · $sizeLabel",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            previewingVoiceId = voice.id
                                            errorMessage = null
                                            scope.launch {
                                                try {
                                                    val speed = SpeechSpeed.sanitize(
                                                        ReadAloudService.settings(context).getFloat("speed", SpeechSpeed.DEFAULT)
                                                    )
                                                    val ok = CustomVoices.preview(
                                                        context, voice, "Hello, this is a voice preview in Bookreader.", speed
                                                    )
                                                    if (!ok) errorMessage = "Could not play preview for “${voice.name}”."
                                                } finally {
                                                    previewingVoiceId = null
                                                }
                                            }
                                        },
                                        enabled = !isBusy,
                                    ) {
                                        if (previewingVoiceId == voice.id) {
                                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Preview ${voice.name}", tint = colors.onSurfaceVariant)
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                CustomVoices.remove(context, voice.id)
                                                customVoices = CustomVoices.list(context)
                                                statusMessage = "Removed “${voice.name}”."
                                                errorMessage = null
                                            }
                                        },
                                        enabled = !isBusy,
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove ${voice.name}", tint = colors.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }

                    statusMessage?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary)
                    }
                    errorMessage?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
                    }
                }

                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("Done") }
                }
            }
        }
    }
}

@Composable
private fun EmptyAssetHint(text: String) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.55f), shape)
            .padding(14.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
}
