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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
                    AlertDialog(
                        onDismissRequest = { model.error = null },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        title = { Text(it.title, style = MaterialTheme.typography.titleLarge) },
                        text = { Text(it.message, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyMedium) },
                        confirmButton = {
                            TextButton(onClick = { model.error = null }, shape = RoundedCornerShape(10.dp)) { Text("Close") }
                        },
                    )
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
            shape = RoundedCornerShape(16.dp),
            containerColor = colors.surfaceContainerLow,
            title = { Text(title, style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    "Your original files and saved progress are kept. Import the same files to restore them to your shelf.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmRemoval = false
                        model.removeSelected()
                    },
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Remove from library") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoval = false }, shape = RoundedCornerShape(10.dp)) {
                    Text("Keep books")
                }
            },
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
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Library", Modifier.weight(1f), style = MaterialTheme.typography.displaySmall, color = colors.onSurface)
                if (selection == null) {
                    if (books.isNotEmpty() || searching) {
                        Surface(
                            onClick = { if (searching) closeSearch() else searching = true },
                            modifier = Modifier.size(40.dp).semantics {
                                contentDescription = if (searching) "Close search" else "Search library"
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (searching) colors.primaryContainer else colors.surfaceContainerLow,
                            contentColor = if (searching) colors.onPrimaryContainer else colors.onSurface,
                            border = BorderStroke(1.dp, if (searching) colors.primary.copy(alpha = 0.6f) else colors.outlineVariant),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (searching) Icons.Filled.Close else Icons.Filled.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                    AppearanceButton(appearance, onAppearance)
                } else {
                    Text(
                        "$selectedCount selected",
                        Modifier.background(colors.primaryContainer, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        color = colors.onPrimaryContainer,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            if (searching && selection == null) {
                val focus = remember { FocusRequester() }
                val manager = LocalFocusManager.current
                OutlinedTextField(
                    query, { query = it },
                    Modifier.fillMaxWidth().padding(bottom = 10.dp).focusRequester(focus),
                    shape = RoundedCornerShape(10.dp),
                    singleLine = true,
                    label = { Text("Search by title or author") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { manager.clearFocus() }),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            val listState = key(showRecent, model.sort, query, filterByStar) { rememberLazyListState() }
            LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(bottom = 12.dp)) {
                item {
                    val trackShape = RoundedCornerShape(10.dp)
                    val tabShape = RoundedCornerShape(8.dp)
                    Row(
                        Modifier.fillMaxWidth()
                            .background(colors.surfaceContainer, trackShape)
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), trackShape)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val tabsEnabled = selection == null && !model.importing
                        for ((isRecentTab, label) in listOf(false to "Imported", true to "Recently opened")) {
                            val active = showRecent == isRecentTab
                            Box(
                                Modifier.weight(1f).heightIn(min = 38.dp).clip(tabShape)
                                    .background(if (active) colors.primaryContainer else Color.Transparent)
                                    .then(if (active) Modifier.border(1.dp, colors.primary.copy(alpha = 0.6f), tabShape) else Modifier)
                                    .clickable(enabled = tabsEnabled, role = Role.Tab) { model.showRecent = isRecentTab }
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
                    Spacer(Modifier.height(14.dp))
                    if (!loaded) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(2.5.dp),
                            color = colors.primary,
                            trackColor = colors.surfaceContainerHighest,
                        )
                    } else if (selection == null && !showRecent &&
                        (sectionBooks.isEmpty() || (!searching && !filterByStar && recent != null))) {
                        ReadingPanel(appearance, recent, model.importing, onImport, onOpen,
                            onOpenSample.takeIf { books.isEmpty() && !searching && !filterByStar })
                    } else if (showRecent && sectionBooks.isEmpty()) {
                        Surface(
                            Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surfaceContainerLow,
                            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
                        ) {
                            Text(
                                "Files you open from a file manager appear here.",
                                Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    if (selection != null) {
                        val hasUnselectedBooks = visibleBooks.any { it.id !in selection }
                        val deselectAll = !hasUnselectedBooks && selection.isNotEmpty()
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 44.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Select books", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton(
                                onClick = {
                                    model.selection = if (deselectAll) emptySet() else visibleBooks.map { it.id }.toSet()
                                },
                                enabled = !model.importing && !model.removing && (hasUnselectedBooks || deselectAll),
                                shape = RoundedCornerShape(8.dp),
                            ) { Text(if (deselectAll) "Deselect All" else "Select All") }
                        }
                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.65f))
                    }
                    if (sectionBooks.isNotEmpty()) {
                        if (selection == null && !showRecent) {
                            FlowRow(
                                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    FilterChip(
                                        selected = !starredOnly,
                                        onClick = { starredOnly = false },
                                        shape = RoundedCornerShape(8.dp),
                                        label = { Text("All", style = MaterialTheme.typography.labelLarge) },
                                        leadingIcon = if (!starredOnly) { { Icon(Icons.Default.Check, null, Modifier.size(15.dp)) } } else null,
                                    )
                                    FilterChip(
                                        selected = starredOnly,
                                        onClick = { starredOnly = true },
                                        shape = RoundedCornerShape(8.dp),
                                        label = { Text("Starred", style = MaterialTheme.typography.labelLarge) },
                                        leadingIcon = if (starredOnly) { { Icon(Icons.Default.Check, null, Modifier.size(15.dp)) } } else null,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                    SortMenu(model.sort, model::chooseSort)
                                    TextButton(
                                        onClick = { model.selection = emptySet() },
                                        enabled = !model.importing,
                                        shape = RoundedCornerShape(8.dp),
                                    ) { Text("Select", style = MaterialTheme.typography.labelLarge) }
                                }
                            }
                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.65f))
                        } else if (selection == null && showRecent && visibleBooks.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(
                                    onClick = { model.selection = emptySet() },
                                    enabled = !model.importing,
                                    shape = RoundedCornerShape(8.dp),
                                ) { Text("Select", style = MaterialTheme.typography.labelLarge) }
                            }
                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.65f))
                        }
                        if (visibleBooks.isEmpty()) {
                            Text(if (query.isNotBlank()) "No matching books" else "No starred books",
                                Modifier.padding(top = 24.dp), style = MaterialTheme.typography.titleLarge)
                            Text(if (query.isNotBlank()) "Try another title or author." else "Tap the star beside a book to find it here.",
                                Modifier.padding(top = 6.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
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
                    Row(
                        Modifier.fillMaxWidth().then(rowAction).padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ShelfCover(book, Modifier.size(46.dp, 62.dp))
                        Column(
                            Modifier.weight(1f).padding(start = 14.dp, end = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                book.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontSize = 16.sp,
                                lineHeight = 21.sp,
                                color = colors.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (book.author.isNotBlank()) {
                                Text(
                                    book.author,
                                    color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                BookFileDetails(book, color = colors.onSurfaceVariant)
                                book.progress?.let {
                                    Text(
                                        "${(it * 100).roundToInt()}% read",
                                        color = colors.primary,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                        Box(contentAlignment = Alignment.CenterEnd) {
                            // Keep the title column the same width when the checkbox replaces the row action.
                            if (showRecent) {
                                OutlinedButton(
                                    onClick = {
                                        starredOnly = false
                                        model.addToLibrary(book)
                                    },
                                    enabled = selection == null && !model.importing,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, colors.outlineVariant),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = if (selection == null) Modifier else Modifier.alpha(0f).clearAndSetSemantics {},
                                ) {
                                    Text("Add to library", style = MaterialTheme.typography.labelLarge)
                                }
                            } else if (selection == null) IconToggleButton(
                                checked = book.starred,
                                enabled = !model.importing,
                                onCheckedChange = { model.setStarred(book.id, it) },
                            ) {
                                if (book.starred) {
                                    Icon(Icons.Filled.Star, contentDescription = "Unstar ${book.title}", tint = colors.primary)
                                } else {
                                    Icon(
                                        painterResource(R.drawable.star_outline),
                                        contentDescription = "Star ${book.title}",
                                        tint = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            if (selection != null) {
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    Checkbox(checked = selected, onCheckedChange = null, enabled = !model.removing)
                                }
                            }
                        }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = .55f))
                }
            }
            if (selection == null && !showRecent && sectionBooks.isNotEmpty()) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.55f))
                Button(
                    onClick = onImport,
                    enabled = !model.importing,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (model.importing) "Importing…" else "Import book", style = MaterialTheme.typography.labelLarge)
                }
            } else if (selection != null) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.55f))
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { model.selection = null },
                        enabled = !model.removing,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.outlineVariant),
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { confirmRemoval = true },
                        enabled = selectedCount > 0 && !model.removing,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(if (model.removing) "Removing…" else "Remove")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadingPanel(
    appearance: Appearance,
    book: Book?,
    importing: Boolean,
    onImport: () -> Unit,
    onOpen: (Book) -> Unit,
    onOpenSample: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val bannerSurface = appearance.accent.darkBrand
    val detail = appearance.secondary.lightBrand
    val illustrationInk = appearance.accent.lightBrand
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
    ) {
        if (book == null) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Box(
                    Modifier.fillMaxWidth().height(112.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(bannerSurface),
                ) {
                    Landscape(Modifier.fillMaxSize(), illustrationInk, bannerSurface, detail)
                }
                Spacer(Modifier.height(16.dp))
                Text("Your shelf is empty", style = MaterialTheme.typography.headlineSmall, color = colors.onSurface)
                Text(
                    "Read EPUB, PDF and TXT books offline.",
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onImport,
                        enabled = !importing,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (importing) "Importing…" else "Import book")
                    }
                    onOpenSample?.let {
                        OutlinedButton(
                            onClick = it,
                            enabled = !importing,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.outlineVariant),
                        ) {
                            Text("Try a sample book")
                        }
                    }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = !importing, onClickLabel = "Continue reading") { onOpen(book) }
                    .height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(colors.primary))
                Row(
                    Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "Continue reading",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                        )
                        Text(
                            book.title,
                            Modifier.padding(top = 2.dp)
                                .clearAndSetSemantics { contentDescription = book.title },
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (book.author.isNotBlank()) {
                            Text(
                                book.author,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BookFileDetails(book, color = colors.onSurfaceVariant)
                        book.progress?.let {
                            Row(
                                Modifier.padding(top = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                LinearProgressIndicator(
                                    progress = { it.toFloat().coerceIn(0f, 1f) },
                                    modifier = Modifier.width(88.dp).height(3.dp).clip(RoundedCornerShape(2.dp)),
                                    color = colors.primary,
                                    trackColor = colors.surfaceContainerHighest,
                                    drawStopIndicator = {},
                                )
                                Text(
                                    "${(it * 100).roundToInt()}% read",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    ShelfCover(book, Modifier.size(56.dp, 76.dp))
                }
            }
        }
    }
}

@Composable
private fun BookFileDetails(book: Book, color: Color = LocalContentColor.current) {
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
    val colors = MaterialTheme.colorScheme
    Box {
        TextButton(onClick = { expanded = true }, shape = RoundedCornerShape(8.dp)) {
            Text("Sort", style = MaterialTheme.typography.labelLarge)
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(12.dp),
            containerColor = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            LibrarySort.entries.forEach { order ->
                val active = order == sort
                DropdownMenuItem(
                    text = {
                        Text(
                            order.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (active) colors.primary else colors.onSurface,
                        )
                    },
                    leadingIcon = { RadioButton(selected = active, onClick = null) },
                    modifier = Modifier.semantics { selected = active },
                    onClick = {
                        expanded = false
                        onChoose(order)
                    },
                )
            }
        }
    }
}
