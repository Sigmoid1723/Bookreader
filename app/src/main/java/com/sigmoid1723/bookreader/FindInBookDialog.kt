package com.sigmoid1723.bookreader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

@Composable
internal fun FindInBookControls(
    showingResults: Boolean,
    showResults: () -> Unit,
    pdf: Boolean,
    search: (String) -> Flow<List<BookSearchMatch>>,
    openMatch: (BookSearchMatch) -> Unit,
    dismiss: () -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    val query = input.trim()
    var index by remember(query) { mutableIntStateOf(-1) }
    val matches = remember(query) { mutableStateListOf<BookSearchMatch>() }
    var searching by remember(query) { mutableStateOf(true) }
    var failed by remember(query) { mutableStateOf(false) }
    LaunchedEffect(query) {
        if (query.isEmpty()) return@LaunchedEffect
        delay(300)
        try {
            search(query).collect { matches.addAll(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
        searching = false
    }

    fun select(next: Int) {
        index = next
        openMatch(matches[next])
    }

    if (!showingResults) {
        BackHandler(onBack = dismiss)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { select(index - 1) }, enabled = index > 0) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous match")
            }
            Text("${index + 1} of ${matches.size}")
            IconButton(onClick = { select(index + 1) }, enabled = index + 1 < matches.size) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next match")
            }
            TextButton(onClick = showResults) { Text("Results") }
            IconButton(onClick = dismiss) { Icon(Icons.Default.Close, "Close search") }
        }
        return
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Find in book") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text("Search text") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                )
                LaunchedEffect(focus) { if (index < 0) focus.requestFocus() }
                if (query.isNotEmpty()) {
                    SearchResults(pdf, matches, searching, failed, index, ::select)
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Close") } },
    )
}

@Composable
private fun SearchResults(
    pdf: Boolean,
    matches: List<BookSearchMatch>,
    searching: Boolean,
    failed: Boolean,
    selectedIndex: Int,
    select: (Int) -> Unit,
) {
    when {
        searching -> {
            Text("Searching…")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        failed -> Text("Could not finish searching this book.")
        matches.isEmpty() -> Text(if (pdf) "No matches in selectable text." else "No matches.")
    }
    if (matches.isNotEmpty()) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp),
            state = androidx.compose.foundation.lazy.rememberLazyListState(selectedIndex.coerceAtLeast(0))) {
            itemsIndexed(matches) { index, match ->
                Column(Modifier.fillMaxWidth().clickable { select(index) }.padding(vertical = 12.dp)) {
                    if (index == selectedIndex) Text("Current match", style = MaterialTheme.typography.labelMedium)
                    match.locator.title?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.labelMedium)
                    }
                    val text = match.locator.text
                    Text(buildAnnotatedString {
                        append(text.before.orEmpty())
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.highlight.orEmpty()) }
                        append(text.after.orEmpty())
                    })
                }
                HorizontalDivider()
            }
        }
    }
}
