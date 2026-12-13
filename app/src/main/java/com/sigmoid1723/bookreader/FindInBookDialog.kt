package com.sigmoid1723.bookreader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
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
    val submit = remember(query) { CompletableDeferred<Unit>() }
    LaunchedEffect(query) {
        if (query.isEmpty()) return@LaunchedEffect
        // Debounce typing, but let the keyboard Search action run immediately.
        withTimeoutOrNull(180) { submit.await() }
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

    val colors = MaterialTheme.colorScheme
    if (!showingResults) {
        BackHandler(onBack = dismiss)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { select(index - 1) }, enabled = index > 0) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous match")
            }
            Text(
                "${index + 1} of ${matches.size}",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurface,
            )
            IconButton(onClick = { select(index + 1) }, enabled = index + 1 < matches.size) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next match")
            }
            Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = showResults,
                modifier = Modifier.heightIn(min = 38.dp),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.outlineVariant),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colors.surfaceContainerLow,
                    contentColor = colors.onSurface,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) { Text("Results", style = MaterialTheme.typography.labelLarge) }
            IconButton(onClick = dismiss) {
                Icon(Icons.Default.Close, "Close search", Modifier.size(20.dp))
            }
        }
        return
    }
    AlertDialog(
        onDismissRequest = dismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = { Text("Find in book", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    shape = RoundedCornerShape(10.dp),
                    label = { Text("Search text") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit.complete(Unit); keyboard?.hide() }),
                )
                LaunchedEffect(focus) { if (index < 0) focus.requestFocus() }
                if (query.isNotEmpty()) {
                    SearchResults(pdf, matches, searching, failed, index, ::select)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = dismiss, shape = RoundedCornerShape(10.dp)) { Text("Close") }
        },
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
    val colors = MaterialTheme.colorScheme
    when {
        searching -> {
            Text("Searching…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.5.dp))
        }
        failed -> Text("Could not finish searching this book.", color = colors.error, style = MaterialTheme.typography.bodyMedium)
        matches.isEmpty() -> Text(
            if (pdf) "No matches in selectable text." else "No matches.",
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (matches.isNotEmpty()) {
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 320.dp),
            state = androidx.compose.foundation.lazy.rememberLazyListState(selectedIndex.coerceAtLeast(0)),
        ) {
            itemsIndexed(matches) { index, match ->
                val isCurrent = index == selectedIndex
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(if (isCurrent) colors.primaryContainer.copy(alpha = 0.55f) else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { select(index) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (isCurrent) {
                        Text("Current match", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    }
                    match.locator.title?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                    val text = match.locator.text
                    Text(
                        buildAnnotatedString {
                            append(text.before.orEmpty())
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = colors.primary)) {
                                append(text.highlight.orEmpty())
                            }
                            append(text.after.orEmpty())
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                    )
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}
