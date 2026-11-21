package com.sigmoid1723.bookreader

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation

@OptIn(ExperimentalReadiumApi::class)
internal data class Appearance(val percent: Int = 100, val theme: Theme = Theme.LIGHT) {
    fun preferences() = EpubPreferences(fontSize = percent / 100.0, theme = theme)

    fun save(context: Context) {
        context.getSharedPreferences("epub", Context.MODE_PRIVATE).edit()
            .putInt("size", percent).putString("theme", theme.name).apply()
    }

    companion object {
        fun load(context: Context): Appearance {
            val prefs = context.getSharedPreferences("epub", Context.MODE_PRIVATE)
            return Appearance(prefs.getInt("size", 100).coerceIn(75, 200),
                Theme.entries.find { it.name == prefs.getString("theme", null) } ?: Theme.LIGHT)
        }
    }
}

@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.visiblePassage(page: Locator = currentLocator.value): Locator {
    val visible = firstVisibleElementLocator()?.takeIf { it.href == page.href } ?: return page
    // Keep Readium's percentage as a fallback for books whose text or markup changes.
    return page.copy(
        locations = page.locations.copy(otherLocations = page.locations.otherLocations + visible.locations.otherLocations),
        text = visible.text.copy(highlight = visible.text.highlight?.take(512))
    )
}

@OptIn(ExperimentalReadiumApi::class)
@Composable
internal fun EpubTools(book: Book, publication: Publication, navigator: EpubNavigatorFragment, onAppearance: (Appearance) -> Unit) {
    var panel by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().background(Paper), horizontalArrangement = Arrangement.SpaceEvenly) {
        TextButton(onClick = { panel = "chapters" }) { Text("Chapters", color = Pine) }
        if (publication.metadata.presentation.layout != EpubLayout.FIXED) {
            TextButton(onClick = { panel = "appearance" }) { Text("Appearance", color = Pine) }
        }
        ReadAloudButton(book.id) { navigator.visiblePassage() }
    }
    val close = { panel = null }
    when (panel) {
        "chapters" -> {
            val entries = remember(publication) {
                buildList<Pair<Link, Int>> {
                    fun append(links: List<Link>, depth: Int) {
                        for (link in links) {
                            add(link to depth)
                            append(link.children, depth + 1)
                        }
                    }
                    append(publication.tableOfContents.ifEmpty { publication.readingOrder }, 0)
                }
            }
            AlertDialog(onDismissRequest = close, title = { Text("Chapters") }, text = {
                LazyColumn {
                    items(entries.size) { index ->
                        val (link, depth) = entries[index]
                        Text(link.title ?: "Section ${index + 1}", Modifier.fillMaxWidth()
                            .clickable { navigator.go(link); close() }
                            .padding(start = (depth.coerceAtMost(5) * 12).dp, top = 12.dp, bottom = 12.dp))
                    }
                }
            }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
        }
        "appearance" -> {
            val context = LocalContext.current
            var choice by remember { mutableStateOf(Appearance.load(context)) }
            AlertDialog(onDismissRequest = close, title = { Text("Appearance") }, text = {
                Column {
                    Stepper("Font size", "${choice.percent}%", choice.percent > 75, choice.percent < 200) {
                        choice = choice.copy(percent = choice.percent + 25 * it)
                    }
                    for (theme in Theme.entries) {
                        val select = { choice = choice.copy(theme = theme) }
                        Row(Modifier.fillMaxWidth().clickable(onClick = select).padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(theme == choice.theme, onClick = null)
                            Text(theme.name.lowercase().replaceFirstChar { it.uppercase() }, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { close(); onAppearance(choice) }) { Text("Apply") } },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, canDecrease: Boolean, canIncrease: Boolean, step: (Int) -> Unit) {
    Text(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { step(-1) }, enabled = canDecrease,
            modifier = Modifier.semantics { contentDescription = "Decrease ${label.lowercase()}" }) { Text("−") }
        Text(value)
        TextButton(onClick = { step(1) }, enabled = canIncrease,
            modifier = Modifier.semantics { contentDescription = "Increase ${label.lowercase()}" }) { Text("+") }
    }
}

@OptIn(ExperimentalReadiumApi::class)
@Composable
internal fun ReadAloudButton(id: String, startLocator: suspend () -> Locator) {
    var open by remember(id) { mutableStateOf(false) }
    val speech by ReadAloudService.state.collectAsState()
    val status = if (speech.bookId == id) speech.status else SpeechStatus.IDLE
    TextButton(onClick = { open = true }) {
        Text(if (status == SpeechStatus.PLAYING) "Listening" else "Read aloud", color = Pine)
    }
    if (open) SpeechDialog(id, startLocator, status, speech.message) { open = false }
}

@Composable
private fun SpeechDialog(id: String, startLocator: suspend () -> Locator, status: SpeechStatus, message: String?, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ReadAloudService.settings(context) }
    var speed by remember { mutableFloatStateOf(prefs.getFloat("speed", 1f)) }
    val active = status == SpeechStatus.PLAYING || status == SpeechStatus.PAUSED
    AlertDialog(onDismissRequest = close, title = { Text("Read aloud") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Stepper("Speech speed", "${speed}×", speed > .5f, speed < 2f) {
                speed += it * .25f
                prefs.edit().putFloat("speed", speed).apply()
                if (active) ReadAloudService.send(context, id, SpeechCommand.SPEED)
            }
            if (status == SpeechStatus.ERROR) Text(message.orEmpty())
            if (status == SpeechStatus.LOADING) Text("Opening speech engine…")
            if (active) {
                val playing = status == SpeechStatus.PLAYING
                Button(onClick = { ReadAloudService.send(context, id, if (playing) SpeechCommand.PAUSE else SpeechCommand.PLAY) }) {
                    Text(if (playing) "Pause" else "Play")
                }
            } else if (status != SpeechStatus.LOADING) {
                if (prefs.contains(id)) {
                    Button(onClick = {
                        ReadAloudService.send(context, id, if (status == SpeechStatus.READY) SpeechCommand.PLAY else SpeechCommand.START)
                    }) { Text("Resume listening") }
                }
                TextButton(onClick = {
                    scope.launch {
                        val locator = startLocator()
                        ReadAloudService.send(context, id, SpeechCommand.START, locator)
                    }
                }) { Text("Read from this page") }
            }
            if (active || status == SpeechStatus.LOADING || status == SpeechStatus.READY) {
                TextButton(onClick = { ReadAloudService.send(context, id, SpeechCommand.STOP) }) { Text("Stop listening") }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
