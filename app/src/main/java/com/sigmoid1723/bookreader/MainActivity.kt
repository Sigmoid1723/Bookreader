package com.sigmoid1723.bookreader

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

data class LibraryError(val title: String, val message: String)

class LibraryModel(app: Application) : AndroidViewModel(app) {
    private val library = (app as BookreaderApp).library
    private val preferences = app.getSharedPreferences("library", Context.MODE_PRIVATE)
    var sort by mutableStateOf(LibrarySort.entries.find { it.name == preferences.getString("sort", null) }
        ?: LibrarySort.LAST_READ)
        private set
    var importing by mutableStateOf(false)
        private set
    var removing by mutableStateOf(false)
        private set
    var selection by mutableStateOf<Set<String>?>(null)
    var error by mutableStateOf<LibraryError?>(null)
    var openedBook by mutableStateOf<Book?>(null)

    fun observeBooks() = library.books.observeBooks(sort)

    fun chooseSort(order: LibrarySort) {
        sort = order
        preferences.edit().putString("sort", order.name).apply()
    }

    fun setStarred(id: String, starred: Boolean) {
        viewModelScope.launch {
            try {
                library.books.setStarred(id, starred)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = LibraryError("Star update failed", "Could not save this book’s star. Try again.")
            }
        }
    }

    fun import(uri: Uri) {
        if (importing || removing) return
        importing = true
        error = null
        viewModelScope.launch {
            try {
                openedBook = library.import(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = if (e is IOException) e.message ?: "Could not read this file."
                    else "Could not import this book. Check that the file is available."
                error = LibraryError("Import failed", message)
            } finally {
                importing = false
            }
        }
    }

    fun toggleSelection(id: String) {
        if (importing || removing) return
        val selected = selection.orEmpty()
        selection = if (id in selected) selected - id else selected + id
    }

    fun removeSelected() {
        val ids = selection.orEmpty()
        if (ids.isEmpty() || removing || importing) return
        removing = true
        error = null
        viewModelScope.launch {
            try {
                library.removeFromShelf(ids)
                val speechBookId = ReadAloudService.state.value.bookId
                if (speechBookId != null && speechBookId in ids) {
                    val app = getApplication<BookreaderApp>()
                    val speechService = Intent(app, ReadAloudService::class.java)
                    app.stopService(speechService)
                }
                selection = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = LibraryError("Removal failed", "Could not remove the selected books. Try again.")
            } finally {
                removing = false
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    private val model: LibraryModel by viewModels()
    private var appearance by mutableStateOf(Appearance())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyAppearance(Appearance.load(this))
        setContent {
            val books by remember(model.sort) { model.observeBooks() }.collectAsState(initial = emptyList())
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
                it?.let(model::import)
            }
            LaunchedEffect(model.openedBook) {
                model.openedBook?.let {
                    open(it)
                    model.openedBook = null
                }
            }
            BookreaderTheme(appearance) {
                LibraryScreen(books, model, appearance, onAppearance = {
                    it.save(this@MainActivity)
                    applyAppearance(it)
                }, onImport = {
                    picker.launch(arrayOf("application/epub+zip", "application/pdf", "text/plain"))
                }, onOpen = ::open)
                model.error?.let {
                    AlertDialog(onDismissRequest = { model.error = null }, title = { Text(it.title) },
                        text = { Text(it.message) }, confirmButton = {
                            TextButton(onClick = { model.error = null }) { Text("Close") }
                        })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyAppearance(Appearance.load(this))
    }

    private fun applyAppearance(choice: Appearance) {
        appearance = choice
        choice.applySystemBars(window)
    }

    private fun open(book: Book) {
        startActivity(Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryScreen(
    books: List<Book>,
    model: LibraryModel,
    appearance: Appearance,
    onAppearance: (Appearance) -> Unit,
    onImport: () -> Unit,
    onOpen: (Book) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selection = model.selection
    val selectedCount = selection.orEmpty().size
    var confirmRemoval by remember { mutableStateOf(false) }
    BackHandler(enabled = selection != null) {
        if (!model.removing) model.selection = null
    }
    if (confirmRemoval && selectedCount > 0) {
        val title = if (selectedCount == 1) "Remove 1 book?" else "Remove $selectedCount books?"
        AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            title = { Text(title) },
            text = { Text("Your original files and saved progress are kept. Import the same files to restore them to your shelf.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoval = false
                    model.removeSelected()
                }) { Text("Remove from library") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoval = false }) { Text("Keep books") } },
        )
    }
    Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().padding(horizontal = 24.dp)) {
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Bookreader", Modifier.weight(1f), color = colors.primary, fontSize = 16.sp)
            if (selection != null) {
                Text("$selectedCount selected", color = colors.primary)
            } else if (books.isNotEmpty()) {
                SortMenu(model.sort, model::chooseSort)
                TextButton(onClick = { model.selection = emptySet() }, enabled = !model.importing) {
                    Text("Select")
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Library", Modifier.weight(1f), fontFamily = FontFamily.Serif, fontSize = 48.sp)
            if (selection == null) AppearanceButton(appearance, onAppearance)
        }
        HorizontalDivider(Modifier.padding(top = 16.dp))
        if (books.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.size(94.dp, 82.dp)) {
                    val unit = size.width / 94
                    fun volume(x: Int, y: Int, w: Int, h: Int, color: Color) {
                        drawRect(color, Offset(x * unit, y * unit), Size(w * unit, h * unit))
                        drawLine(colors.background, Offset((x + 2) * unit, (y + 6) * unit),
                            Offset((x + w - 2) * unit, (y + 6) * unit), unit)
                    }
                    volume(11, 13, 16, 57, colors.primary)
                    volume(30, 4, 19, 66, colors.tertiary)
                    volume(52, 21, 15, 49, colors.secondary)
                    drawLine(colors.onBackground, Offset(4 * unit, 73 * unit), Offset(85 * unit, 73 * unit), 2 * unit)
                }
                Text("Your shelf is empty", fontFamily = FontFamily.Serif, fontSize = 26.sp)
                Text("Import an EPUB, PDF, or TXT file to begin reading.", color = colors.primary, fontSize = 15.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
        } else {
            val listState = key(model.sort) { rememberLazyListState() }
            LazyColumn(Modifier.weight(1f), state = listState) {
                // Keep the viewport at the same index when a star moves a book above it.
                items(books) { book ->
                    val selected = book.id in selection.orEmpty()
                    val rowAction = if (selection == null) {
                        Modifier.combinedClickable(
                            enabled = !model.importing,
                            onLongClickLabel = "Select book",
                            onLongClick = { model.toggleSelection(book.id) },
                            onClick = { onOpen(book) },
                        )
                    } else {
                        Modifier.toggleable(value = selected, enabled = !model.removing, role = Role.Checkbox) {
                            model.toggleSelection(book.id)
                        }
                    }
                    Row(Modifier.fillMaxWidth().then(rowAction).padding(vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (selection != null) {
                            Checkbox(checked = selected, onCheckedChange = null, enabled = !model.removing,
                                modifier = Modifier.padding(end = 12.dp))
                        }
                        val isPdf = book.format == "PDF"
                        Box(Modifier.size(54.dp, 72.dp).background(
                            if (isPdf) colors.tertiary else colors.primary, RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center) {
                            Text(book.format, color = if (isPdf) colors.onTertiary else colors.onPrimary, fontSize = 12.sp)
                        }
                        Column(Modifier.weight(1f).padding(start = 16.dp)) {
                            Text(book.title, fontFamily = FontFamily.Serif, fontSize = 22.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (book.author.isNotBlank()) Text(book.author, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            book.progress?.let { Text("${(it * 100).roundToInt()}% read", color = colors.primary, fontSize = 13.sp) }
                        }
                        if (selection == null) {
                            IconToggleButton(checked = book.starred, enabled = !model.importing,
                                onCheckedChange = { model.setStarred(book.id, it) }) {
                                if (book.starred) {
                                    Icon(Icons.Filled.Star, contentDescription = "Unstar ${book.title}")
                                } else {
                                    Icon(painterResource(R.drawable.star_outline),
                                        contentDescription = "Star ${book.title}")
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
        if (selection == null) {
            Button(onClick = onImport, enabled = !model.importing,
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                shape = RoundedCornerShape(12.dp)) {
                Text(if (model.importing) "Importing…" else "Import book", modifier = Modifier.padding(6.dp))
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { model.selection = null }, enabled = !model.removing,
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                    Text("Cancel")
                }
                Button(onClick = { confirmRemoval = true }, enabled = selectedCount > 0 && !model.removing,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)) {
                    Text(if (model.removing) "Removing…" else "Remove")
                }
            }
        }
    }
}

@Composable
private fun SortMenu(sort: LibrarySort, onChoose: (LibrarySort) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) { Text("Sort") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            LibrarySort.entries.forEach { order ->
                DropdownMenuItem(
                    text = { Text(order.label) },
                    leadingIcon = { RadioButton(selected = order == sort, onClick = null) },
                    modifier = Modifier.semantics { selected = order == sort },
                    onClick = {
                        expanded = false
                        onChoose(order)
                    },
                )
            }
        }
    }
}
