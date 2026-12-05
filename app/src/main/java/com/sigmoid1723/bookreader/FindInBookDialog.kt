package com.sigmoid1723.bookreader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
internal fun FindInBookDialog(
    pdf: Boolean,
    search: (String) -> Flow<List<BookSearchMatch>>,
    openMatch: (BookSearchMatch) -> Unit,
    dismiss: () -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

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
                LaunchedEffect(focus) { focus.requestFocus() }
                val query = input.trim()
                if (query.isNotEmpty()) key(query) {
                    SearchResults(query, pdf, search, openMatch)
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Close") } },
    )
}

@Composable
private fun SearchResults(
    query: String,
    pdf: Boolean,
    search: (String) -> Flow<List<BookSearchMatch>>,
    openMatch: (BookSearchMatch) -> Unit,
) {
    val matches = remember { mutableStateListOf<BookSearchMatch>() }
    var searching by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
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

    when {
        searching -> {
            Text("Searching…")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        failed -> Text("Could not finish searching this book.")
        matches.isEmpty() -> Text(if (pdf) "No matches in selectable text." else "No matches.")
    }
    if (matches.isNotEmpty()) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
            items(matches) { match ->
                Column(Modifier.fillMaxWidth().clickable { openMatch(match) }.padding(vertical = 12.dp)) {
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
