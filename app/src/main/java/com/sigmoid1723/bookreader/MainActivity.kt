package com.sigmoid1723.bookreader

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

data class LibraryError(val title: String, val message: String)

class LibraryModel(app: Application) : AndroidViewModel(app) {
    private val library = (app as BookreaderApp).library
    private val preferences = app.getSharedPreferences("library", Context.MODE_PRIVATE)
    var sort by mutableStateOf(LibrarySort.entries.find { it.name == preferences.getString("sort", null) }
        ?: LibrarySort.LAST_READ)
        private set
    var pendingImport by mutableStateOf<List<Uri>>(emptyList())
        private set
    val importing get() = pendingImport.isNotEmpty()
    var removing by mutableStateOf(false)
        private set
    var selection by mutableStateOf<Set<String>?>(null)
    var error by mutableStateOf<LibraryError?>(null)
    var openedBook by mutableStateOf<Book?>(null)
    var openingFromFile by mutableStateOf(false)
        private set
    var showRecent by mutableStateOf(false)
    private var importJob: Job? = null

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

    fun restoreImport(uris: List<Uri>, fromFile: Boolean) {
        // A configuration change retains the original job. Process recreation needs a new one.
        if (importJob == null) import(uris, fromFile)
    }

    fun import(uris: List<Uri>, fromFile: Boolean = false) {
        if (uris.isEmpty()) return
        importJob?.cancel()
        pendingImport = uris
        openingFromFile = fromFile
        openedBook = null
        error = null
        importJob = viewModelScope.launch {
            try {
                val singleFile = uris.size == 1
                val failures = mutableListOf<String>()
                for ((index, uri) in uris.withIndex()) {
                    try {
                        val book = library.import(uri, imported = !fromFile)
                        if (singleFile) openedBook = book
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val message = if (e is IOException) e.message ?: "Could not read this file."
                            else "Could not import this book. Check that the file is available."
                        if (singleFile) {
                            openingFromFile = false
                            error = LibraryError(if (fromFile) "Could not open book" else "Import failed", message)
                        } else {
                            val name = withContext(Dispatchers.IO) { library.displayName(uri) }
                            failures += "${name?.takeIf { it.isNotBlank() } ?: "File ${index + 1}"}\n$message"
                        }
                    }
                }
                if (failures.isNotEmpty()) {
                    val succeeded = uris.size - failures.size
                    val summary = if (succeeded == 1) "1 file imported." else "$succeeded files imported."
                    error = LibraryError("Import results", (listOf(summary) + failures).joinToString("\n\n"))
                }
            } finally {
                if (isActive) pendingImport = emptyList()
            }
        }
    }

    fun readerReturned() {
        if (!importing) openingFromFile = false
    }

    fun addToLibrary(book: Book) {
        viewModelScope.launch {
            try {
                if (library.addToLibrary(book.id) != null) showRecent = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = LibraryError("Could not add book", "Try adding this book to your library again.")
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
    private val externalReader = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.readerReturned()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleOpenIntent(intent)
        } else {
            savedInstanceState.getStringArrayList("pendingImportUris")?.let { uris ->
                model.restoreImport(uris.map { it.toUri() }, savedInstanceState.getBoolean("openingFromFile"))
            }
        }
        enableEdgeToEdge()
        applyAppearance(Appearance.load(this))
        setContent {
            val books by remember(model.sort) { model.observeBooks() }.collectAsState(initial = null)
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
                model.import(it)
            }
            LaunchedEffect(model.openedBook) {
                model.openedBook?.let {
                    model.selection = null
                    model.showRecent = !it.imported
                    if (model.openingFromFile) externalReader.launch(readerIntent(it)) else open(it)
                    model.openedBook = null
                }
            }
            BookreaderTheme(appearance) {
                if (model.openingFromFile) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                CircularProgressIndicator()
                                Text("Opening book…")
                            }
                        }
                    }
                } else {
                    LibraryScreen(books.orEmpty(), books != null, model, appearance, onAppearance = {
                        it.save(this@MainActivity)
                        applyAppearance(it)
                    }, onImport = {
                        picker.launch(arrayOf("application/epub+zip", "application/pdf", "text/plain"))
                    }, onOpen = ::open, onOpenSample = {
                        startActivity(Intent(this@MainActivity, ReaderActivity::class.java)
                            .putExtra(ReaderActivity.BOOK_ID, SAMPLE_BOOK_ID))
                    })
                }
                model.error?.let {
                    AlertDialog(onDismissRequest = { model.error = null }, title = { Text(it.title) },
                        text = { Text(it.message, Modifier.verticalScroll(rememberScrollState())) }, confirmButton = {
                            TextButton(onClick = { model.error = null }) { Text("Close") }
                        })
                }
            }
            val shelf = books.orEmpty()
            LaunchedEffect(shelf.map { it.id }.toSet()) {
                val covers = (application as BookreaderApp).library.covers
                for (book in shelf) covers.cache(book)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (model.importing) {
            outState.putStringArrayList("pendingImportUris", model.pendingImport.mapTo(ArrayList()) { it.toString() })
            outState.putBoolean("openingFromFile", model.openingFromFile)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenIntent(intent)
    }

    private fun handleOpenIntent(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val uri = intent.data
        if (uri?.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank()) {
            model.import(listOf(uri), fromFile = true)
        } else {
            model.error = LibraryError("Could not open book", "Open a PDF or EPUB from your file manager.")
        }
    }

    override fun onResume() {
        super.onResume()
        applyAppearance(Appearance.load(this))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAppearance(appearance)
    }

    private fun applyAppearance(choice: Appearance) {
        appearance = choice
        choice.applyWindowAppearance(window)
    }

    private fun readerIntent(book: Book) =
        Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id)

    private fun open(book: Book) = startActivity(readerIntent(book))
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun LibraryScreen(
    books: List<Book>,
    loaded: Boolean,
    model: LibraryModel,
    appearance: Appearance,
    onAppearance: (Appearance) -> Unit,
    onImport: () -> Unit,
    onOpen: (Book) -> Unit,
    onOpenSample: () -> Unit,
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
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var starredOnly by rememberSaveable { mutableStateOf(false) }
    val closeSearch = {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching && selection == null) { closeSearch() }
    val showRecent = model.showRecent
    val sectionBooks = remember(books, showRecent) {
        if (showRecent) books.filter { !it.imported }.sortedByDescending { it.lastReadAt ?: it.added }
        else books.filter { it.imported }
    }
    val filterByStar = starredOnly && !showRecent
    val visibleBooks = remember(sectionBooks, query, filterByStar) {
        sectionBooks.filter { (!filterByStar || it.starred) &&
            (it.title.contains(query.trim(), ignoreCase = true) || it.author.contains(query.trim(), ignoreCase = true)) }
    }
    val recent = remember(sectionBooks) {
        sectionBooks.maxByOrNull { it.lastReadAt ?: Long.MIN_VALUE }?.takeIf { it.lastReadAt != null }
    }
    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding(),
        contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Bookreader", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (selection == null) {
                    if (books.isNotEmpty() || searching) FilledTonalIconButton(onClick = { if (searching) closeSearch() else searching = true }) {
                        Icon(if (searching) Icons.Filled.Close else Icons.Filled.Search,
                            if (searching) "Close search" else "Search library")
                    }
                    AppearanceButton(appearance, onAppearance)
                } else Text("$selectedCount selected", color = colors.primary)
            }
            if (searching && selection == null) {
                val focus = remember { FocusRequester() }
                val manager = LocalFocusManager.current
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true, label = { Text("Search by title or author") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { manager.clearFocus() }))
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            val listState = key(showRecent, model.sort, query, filterByStar) { rememberLazyListState() }
            LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(bottom = 12.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Library", Modifier.weight(1f), style = MaterialTheme.typography.displaySmall)
                        if (showRecent && selection == null && visibleBooks.isNotEmpty()) {
                            TextButton(onClick = { model.selection = emptySet() }, enabled = !model.importing) {
                                Text("Select")
                            }
                        }
                    }
                    SecondaryTabRow(selectedTabIndex = if (showRecent) 1 else 0) {
                        Tab(selected = !showRecent, enabled = selection == null && !model.importing,
                            onClick = { model.showRecent = false }, text = { Text("Imported") })
                        Tab(selected = showRecent, enabled = selection == null && !model.importing,
                            onClick = { model.showRecent = true }, text = { Text("Recently opened") })
                    }
                    Spacer(Modifier.height(12.dp))
                    if (!loaded) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else if (selection == null && !showRecent &&
                        (sectionBooks.isEmpty() || (!searching && !filterByStar && recent != null))) {
                        ReadingPanel(appearance, recent, model.importing, onImport, onOpen,
                            onOpenSample.takeIf { books.isEmpty() && !searching && !filterByStar })
                    } else if (showRecent && sectionBooks.isEmpty()) {
                        Text("Files you open from a file manager appear here.",
                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                    if (selection != null) {
                        val hasUnselectedBooks = visibleBooks.any { it.id !in selection }
                        val deselectAll = !hasUnselectedBooks && selection.isNotEmpty()
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Select books", Modifier.weight(1f))
                            TextButton(
                                onClick = {
                                    model.selection = if (deselectAll) emptySet() else visibleBooks.map { it.id }.toSet()
                                },
                                enabled = !model.importing && !model.removing && (hasUnselectedBooks || deselectAll),
                            ) { Text(if (deselectAll) "Deselect All" else "Select All") }
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                    if (sectionBooks.isNotEmpty()) {
                        if (selection == null && !showRecent) {
                            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(!starredOnly, { starredOnly = false }, label = { Text("All") },
                                        leadingIcon = if (!starredOnly) { { Icon(Icons.Default.Check, null, Modifier.size(16.dp)) } } else null)
                                    FilterChip(starredOnly, { starredOnly = true }, label = { Text("Starred") },
                                        leadingIcon = if (starredOnly) { { Icon(Icons.Default.Check, null, Modifier.size(16.dp)) } } else null)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SortMenu(model.sort, model::chooseSort)
                                    TextButton(onClick = { model.selection = emptySet() }, enabled = !model.importing) {
                                        Text("Select")
                                    }
                                }
                            }
                            HorizontalDivider(color = colors.outlineVariant)
                        }
                        if (visibleBooks.isEmpty()) {
                            Text(if (query.isNotBlank()) "No matching books" else "No starred books",
                                Modifier.padding(top = 24.dp), style = MaterialTheme.typography.titleLarge)
                            Text(if (query.isNotBlank()) "Try another title or author." else "Tap the star beside a book to find it here.",
                                Modifier.padding(top = 6.dp), color = colors.onSurfaceVariant)
                        }
                    }
                }
                // Keep the viewport at the same index when a star moves a book above it.
                items(visibleBooks) { book ->
                    val selected = book.id in selection.orEmpty()
                    val rowAction = if (selection == null) {
                        Modifier.combinedClickable(
                            enabled = !model.importing,
                            onClickLabel = "Open book",
                            onLongClickLabel = "Select book",
                            onLongClick = { model.toggleSelection(book.id) },
                            onClick = { onOpen(book) },
                        )
                    } else {
                        Modifier.toggleable(value = selected, enabled = !model.removing, role = Role.Checkbox) {
                            model.toggleSelection(book.id)
                        }
                    }
                    Row(Modifier.fillMaxWidth().then(rowAction).padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        ShelfCover(book, Modifier.size(49.dp, 65.dp))
                        Column(Modifier.weight(1f).padding(start = 16.dp)) {
                            Text(book.title, fontFamily = FontFamily.Serif, fontSize = 22.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (book.author.isNotBlank()) Text(book.author, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BookFileDetails(book, color = colors.onSurfaceVariant)
                            book.progress?.let { Text("${(it * 100).roundToInt()}% read", color = colors.primary, fontSize = 13.sp) }
                        }
                        Box(contentAlignment = Alignment.CenterEnd) {
                            // Keep the title column the same width when the checkbox replaces the row action.
                            if (showRecent) {
                                OutlinedButton(onClick = {
                                    starredOnly = false
                                    model.addToLibrary(book)
                                }, enabled = selection == null && !model.importing,
                                    modifier = if (selection == null) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}) {
                                    Text("Add to library")
                                }
                            } else if (selection == null) IconToggleButton(checked = book.starred, enabled = !model.importing,
                                onCheckedChange = { model.setStarred(book.id, it) }) {
                                if (book.starred) {
                                    Icon(Icons.Filled.Star, contentDescription = "Unstar ${book.title}")
                                } else {
                                    Icon(painterResource(R.drawable.star_outline),
                                        contentDescription = "Star ${book.title}")
                                }
                            }
                            if (selection != null) {
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    Checkbox(checked = selected, onCheckedChange = null, enabled = !model.removing)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .55f))
                }
            }
            if (selection == null && !showRecent && sectionBooks.isNotEmpty()) {
                Button(onClick = onImport, enabled = !model.importing,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (model.importing) "Importing…" else "Import book", modifier = Modifier.padding(6.dp))
                }
            } else if (selection != null) {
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
}

@Composable
private fun ReadingPanel(
    appearance: Appearance,
    book: Book?,
    importing: Boolean,
    onImport: () -> Unit,
    onOpen: (Book) -> Unit,
    onOpenSample: (() -> Unit)?,
) {
    val panel = appearance.accent.darkBrand
    val paper = androidx.compose.ui.graphics.Color(0xFFFBFAF6)
    val detail = appearance.secondary.lightBrand
    val illustrationInk = appearance.accent.lightBrand
    Surface(shape = RoundedCornerShape(18.dp), color = panel, contentColor = paper,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        if (book == null) {
            Column(Modifier.fillMaxWidth().padding(24.dp)) {
                Landscape(Modifier.fillMaxWidth().height(150.dp), illustrationInk, panel, detail)
                Spacer(Modifier.height(22.dp))
                Text("Your shelf is empty", style = MaterialTheme.typography.headlineSmall)
                Text("Read EPUB, PDF and TXT books offline.", Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodyMedium)
                Button(onClick = onImport, enabled = !importing, modifier = Modifier.padding(top = 14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = detail, contentColor = panel)) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (importing) "Importing…" else "Import book")
                }
                onOpenSample?.let {
                    TextButton(onClick = it, enabled = !importing,
                        colors = ButtonDefaults.textButtonColors(contentColor = paper)) {
                        Text("Try a sample book")
                    }
                }
            }
        } else {
            Row(Modifier.clickable(enabled = !importing, onClickLabel = "Continue reading") { onOpen(book) }
                .padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Continue reading", style = MaterialTheme.typography.labelLarge, color = detail)
                    Text(book.title, Modifier.padding(vertical = 5.dp)
                        .clearAndSetSemantics { contentDescription = book.title },
                        style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (book.author.isNotBlank()) Text(book.author, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BookFileDetails(book)
                    book.progress?.let {
                        Text("${(it * 100).roundToInt()}% read", style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(top = 8.dp))
                        LinearProgressIndicator(progress = { it.toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.width(100.dp).padding(top = 4.dp),
                            color = detail, trackColor = illustrationInk.copy(alpha = .3f))
                    }
                }
                Spacer(Modifier.width(12.dp))
                ShelfCover(book, Modifier.size(60.dp, 80.dp))
            }
        }
    }
}

@Composable
private fun BookFileDetails(book: Book, color: androidx.compose.ui.graphics.Color = LocalContentColor.current) {
    val context = LocalContext.current
    val library = (context.applicationContext as BookreaderApp).library
    var sizeBytes by remember(library, book.id, book.format) { mutableStateOf<Long?>(null) }
    LaunchedEffect(library, book.id, book.format) {
        sizeBytes = withContext(Dispatchers.IO) {
            val file = library.file(book)
            file.length().takeIf { it > 0L || file.isFile }
        }
    }
    val size = sizeBytes?.let { Formatter.formatShortFileSize(context, it) }
    Text(if (size == null) book.format else "${book.format}, $size",
        color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
