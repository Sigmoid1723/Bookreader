package com.sigmoid1723.bookreader

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

data class LibraryError(val title: String, val message: String)

class LibraryModel(app: Application) : AndroidViewModel(app) {
    private val library get() = getApplication<BookreaderApp>().library
    private val preferences = app.getSharedPreferences("library", Context.MODE_PRIVATE)
    var sort by mutableStateOf(LibrarySort.entries.find { it.name == preferences.getString("sort", null) }
        ?: LibrarySort.LAST_READ)
        private set
    var quickPlayMode by mutableStateOf(preferences.getBoolean("quick_play_mode", false))
        private set
    var pendingImport by mutableStateOf<List<Uri>>(emptyList())
        private set
    val importing get() = pendingImport.isNotEmpty()
    var removing by mutableStateOf(false)
        private set
    var selectionMode by mutableStateOf(false)
        private set
    private val selectedMap = mutableStateMapOf<String, Boolean>()
    val selectedCount: Int get() = selectedMap.size
    fun isSelected(id: String): Boolean = selectedMap[id] == true
    fun selectedIdsSnapshot(): Set<String> = selectedMap.keys.toSet()

    fun enterSelection() {
        if (importing || removing) return
        Snapshot.withMutableSnapshot {
            selectedMap.clear()
            selectionMode = true
        }
    }

    fun exitSelection() {
        Snapshot.withMutableSnapshot {
            selectionMode = false
            selectedMap.clear()
        }
    }

    fun selectAll(books: List<Book>) {
        if (importing || removing) return
        Snapshot.withMutableSnapshot {
            selectionMode = true
            selectedMap.clear()
            for (book in books) selectedMap[book.id] = true
        }
    }

    fun deselectAll() {
        if (importing || removing) return
        selectedMap.clear()
    }

    var error by mutableStateOf<LibraryError?>(null)
    var openedBook by mutableStateOf<Book?>(null)
    var openingFromFile by mutableStateOf(false)
        private set
    var showRecent by mutableStateOf(false)
    var activeFilter by mutableStateOf(LibraryFilter.ALL)
    var selectedShelfId by mutableStateOf<Long?>(null)
    internal var backupStats by mutableStateOf<BackupStats?>(null)
        private set
    internal var backupBusyMessage by mutableStateOf<String?>(null)
        private set
    internal var pendingRestore by mutableStateOf<Pair<Uri, BackupPreview>?>(null)
    internal var pendingExportIncludeFiles by mutableStateOf(false)
    internal var restoredAppearance by mutableStateOf<Appearance?>(null)
    private var importJob: Job? = null

    // Let Compose draw while Room constructs its database and creates the first queries.
    private fun <T> observe(query: BookDao.() -> Flow<T>) = flow<T> {
        emitAll(library.books.query())
    }.flowOn(Dispatchers.IO)

    fun observeBooks(order: LibrarySort = sort) = observe { this.observeBooks(order) }
    fun observeShelves() = observe { this.observeShelves() }
    fun observeBookShelves() = observe { this.observeBookShelves() }

    fun chooseSort(order: LibrarySort) {
        sort = order
        preferences.edit().putString("sort", order.name).apply()
    }

    fun setQuickPlay(enabled: Boolean) {
        if (quickPlayMode == enabled) return
        quickPlayMode = enabled
        preferences.edit().putBoolean("quick_play_mode", enabled).apply()
    }

    fun toggleQuickPlay() = setQuickPlay(!quickPlayMode)

    fun markQuickPlayed(bookId: String) {
        viewModelScope.launch {
            try {
                library.books.markRead(bookId, System.currentTimeMillis())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep quick play responsive even if timestamp persistence fails.
            }
        }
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

    fun updateBookMetadata(id: String, title: String, author: String) {
        viewModelScope.launch {
            try {
                library.updateBookMetadata(id, title, author)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                error = LibraryError("Could not update details", e.message ?: "Enter a valid title.")
            } catch (_: Exception) {
                error = LibraryError("Could not update details", "Could not save book details. Try again.")
            }
        }
    }

    fun setReadingStatus(id: String, status: ReadingStatus?) {
        viewModelScope.launch {
            try {
                library.setReadingStatus(id, status)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = LibraryError("Status update failed", "Could not update reading status. Try again.")
            }
        }
    }

    suspend fun createShelf(name: String): Pair<Long?, String?> = try {
        library.createShelf(name).id to null
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalArgumentException) {
        null to (e.message ?: "Enter a valid shelf name.")
    } catch (_: Exception) {
        null to "Could not create shelf. Try again."
    }

    suspend fun renameShelf(id: Long, name: String): String? = try {
        library.renameShelf(id, name)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalArgumentException) {
        e.message ?: "Enter a valid shelf name."
    } catch (_: Exception) {
        "Could not rename shelf. Try again."
    }

    fun deleteShelf(shelf: Shelf) {
        viewModelScope.launch {
            try {
                library.deleteShelf(shelf.id)
                if (selectedShelfId == shelf.id) selectedShelfId = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = LibraryError("Could not delete shelf", "Try deleting “${shelf.name}” again.")
            }
        }
    }

    fun updateBooksShelves(
        bookIds: Set<String>,
        addShelfIds: Set<Long>,
        removeShelfIds: Set<Long>,
        clearSelection: Boolean = false,
    ) {
        if (bookIds.isEmpty() || (addShelfIds.isEmpty() && removeShelfIds.isEmpty())) {
            if (clearSelection) exitSelection()
            return
        }
        viewModelScope.launch {
            try {
                library.updateBooksShelves(bookIds, addShelfIds, removeShelfIds)
                if (clearSelection) exitSelection()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = LibraryError("Shelf update failed", "Could not update shelves. Try again.")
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
                        val book = withContext(Dispatchers.IO) { library.import(uri, imported = !fromFile) }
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
        Snapshot.withMutableSnapshot {
            if (!selectionMode) selectionMode = true
            if (selectedMap.containsKey(id)) selectedMap.remove(id) else selectedMap[id] = true
        }
    }

    fun loadBackupStats() {
        viewModelScope.launch {
            backupStats = try {
                LibraryBackup.collectStats(library)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                BackupStats(0, 0, 0L, 0, 0, 0)
            }
        }
    }

    fun exportBackup(destinationUri: Uri, includeBookFiles: Boolean) {
        if (backupBusyMessage != null) return
        backupBusyMessage = "Exporting backup…"
        error = null
        viewModelScope.launch {
            try {
                val app = getApplication<BookreaderApp>()
                val result = LibraryBackup.exportBackup(app, library, destinationUri, includeBookFiles)
                error = LibraryError("Backup exported", LibraryBackup.formatExportSummary(app, result))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = LibraryError("Export failed", e.message ?: "Could not write the backup file.")
            } finally {
                backupBusyMessage = null
            }
        }
    }

    fun inspectBackup(sourceUri: Uri) {
        if (backupBusyMessage != null) return
        backupBusyMessage = "Reading backup…"
        error = null
        viewModelScope.launch {
            try {
                val app = getApplication<BookreaderApp>()
                val preview = LibraryBackup.inspectBackup(app, sourceUri)
                pendingRestore = sourceUri to preview
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = LibraryError("Could not read backup", e.message ?: "Choose a valid Bookreader .zip backup.")
            } finally {
                backupBusyMessage = null
            }
        }
    }

    fun confirmRestore(restorePreferences: Boolean) {
        val target = pendingRestore ?: return
        if (backupBusyMessage != null) return
        pendingRestore = null
        backupBusyMessage = "Restoring backup…"
        error = null
        viewModelScope.launch {
            try {
                val app = getApplication<BookreaderApp>()
                val result = LibraryBackup.restoreBackup(app, library, target.first, restorePreferences)
                result.restoredSort?.let { sort = it }
                result.restoredAppearance?.let { restoredAppearance = it }
                backupStats = LibraryBackup.collectStats(library)
                error = LibraryError("Backup restored", LibraryBackup.formatRestoreSummary(result))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = LibraryError("Restore failed", e.message ?: "Could not restore this backup.")
            } finally {
                backupBusyMessage = null
            }
        }
    }

    fun removeSelected() {
        val ids = selectedIdsSnapshot()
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
                exitSelection()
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
            val books by remember(model.sort) { model.observeBooks() }.collectAsStateWithLifecycle(initialValue = null)
            val shelves by remember { model.observeShelves() }.collectAsStateWithLifecycle(initialValue = emptyList())
            val bookShelves by remember { model.observeBookShelves() }.collectAsStateWithLifecycle(initialValue = emptyList())
            val speechState by ReadAloudService.state.collectAsStateWithLifecycle()
            val readAloudPrefs = remember { ReadAloudService.settings(this@MainActivity) }
            var readAloudPrefsVersion by remember { mutableIntStateOf(0) }
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(readAloudPrefs, lifecycleOwner) {
                val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                    readAloudPrefsVersion++
                }
                val lifecycleObserver = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) readAloudPrefsVersion++
                }
                readAloudPrefs.registerOnSharedPreferenceChangeListener(prefListener)
                lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
                onDispose {
                    readAloudPrefs.unregisterOnSharedPreferenceChangeListener(prefListener)
                    lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
                }
            }
            LaunchedEffect(shelves, model.selectedShelfId) {
                val activeId = model.selectedShelfId
                if (activeId != null && shelves.none { it.id == activeId }) {
                    model.selectedShelfId = null
                }
            }
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
                model.import(it)
            }
            val backupExportPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument(LibraryBackup.ZIP_MIME_TYPE)
            ) { uri ->
                if (uri != null) model.exportBackup(uri, model.pendingExportIncludeFiles)
            }
            val backupImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) model.inspectBackup(uri)
            }
            LaunchedEffect(model.restoredAppearance) {
                model.restoredAppearance?.let {
                    applyAppearance(it)
                    model.restoredAppearance = null
                }
            }
            LaunchedEffect(model.openedBook) {
                model.openedBook?.let {
                    model.exitSelection()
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
                    LibraryScreen(books.orEmpty(), books != null, shelves, bookShelves, model, appearance, onAppearance = {
                        it.save(this@MainActivity)
                        applyAppearance(it)
                    }, onImport = {
                        picker.launch(BookFormats.pickerTypes)
                    }, onExportBackup = { includeFiles ->
                        val suggested = LibraryBackup.suggestedFileName()
                        val override = LibraryBackup.exportDestinationOverride
                        if (override != null) {
                            override(suggested, includeFiles)?.let { model.exportBackup(it, includeFiles) }
                        } else {
                            model.pendingExportIncludeFiles = includeFiles
                            backupExportPicker.launch(suggested)
                        }
                    }, onChooseRestoreFile = {
                        val override = LibraryBackup.importSourceOverride
                        if (override != null) {
                            override()?.let { model.inspectBackup(it) }
                        } else {
                            backupImportPicker.launch(LibraryBackup.RESTORE_MIME_TYPES)
                        }
                    }, onOpen = ::open, onOpenSample = {
                        startActivity(Intent(this@MainActivity, ReaderActivity::class.java)
                            .putExtra(ReaderActivity.BOOK_ID, SAMPLE_BOOK_ID))
                    }, speechState = speechState, readAloudPrefsVersion = readAloudPrefsVersion,
                        onQuickPlayAction = ::handleQuickPlay,
                        onQuickPlayStop = {
                            val activeId = ReadAloudService.state.value.bookId
                            if (activeId != null) {
                                ReadAloudService.send(this@MainActivity, activeId, SpeechCommand.STOP)
                            }
                        },
                        onDismissSpeechError = { ReadAloudService.clearError() },
                        onOpenSpeechSettings = { openSpeechSettings() })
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
            // Visible covers load on demand. Backfill the rest only while the shelf is in use.
            val shelf = books.orEmpty()
            if (shelf.isNotEmpty() && !model.importing && !model.openingFromFile) {
                LaunchedEffect(shelf) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        (application as BookreaderApp).library.covers.cacheMissing(shelf)
                    }
                }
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
            model.error = LibraryError("Could not open book", "Open a supported book from your file manager.")
        }
    }

    override fun onResume() {
        super.onResume()
        val current = Appearance.load(this)
        if (appearance != current) applyAppearance(current)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAppearance(appearance)
    }

    private fun applyAppearance(choice: Appearance) {
        appearance = choice
        choice.applyWindowAppearance(window)
        applyBookIcon(choice)
    }

    private fun readerIntent(book: Book) =
        Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id)

    private fun open(book: Book) = startActivity(readerIntent(book))

    private fun handleQuickPlay(book: Book) {
        if (!QuickPlayHelper.isQuickPlayable(book)) return
        val current = ReadAloudService.state.value
        if (current.bookId == book.id) {
            when (current.status) {
                SpeechStatus.PLAYING -> ReadAloudService.send(this, book.id, SpeechCommand.PAUSE)
                SpeechStatus.PAUSED, SpeechStatus.READY -> ReadAloudService.send(this, book.id, SpeechCommand.PLAY)
                SpeechStatus.LOADING, SpeechStatus.PREPARING -> ReadAloudService.send(this, book.id, SpeechCommand.STOP)
                SpeechStatus.IDLE, SpeechStatus.ERROR -> {
                    model.markQuickPlayed(book.id)
                    ReadAloudService.send(this, book.id, SpeechCommand.START)
                }
            }
        } else {
            model.markQuickPlayed(book.id)
            ReadAloudService.send(this, book.id, SpeechCommand.START)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun LibraryScreen(
    books: List<Book>,
    loaded: Boolean,
    shelves: List<Shelf>,
    bookShelves: List<BookShelf>,
    model: LibraryModel,
    appearance: Appearance,
    onAppearance: (Appearance) -> Unit,
    onImport: () -> Unit,
    onExportBackup: (includeBookFiles: Boolean) -> Unit,
    onChooseRestoreFile: () -> Unit,
    onOpen: (Book) -> Unit,
    onOpenSample: () -> Unit,
    speechState: SpeechState,
    readAloudPrefsVersion: Int,
    onQuickPlayAction: (Book) -> Unit,
    onQuickPlayStop: () -> Unit,
    onDismissSpeechError: () -> Unit,
    onOpenSpeechSettings: () -> Unit,
) {
    val context = LocalContext.current
    val readAloudPrefs = remember(context) { ReadAloudService.settings(context) }
    val quickPlayMode = model.quickPlayMode
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val selectionMode = model.selectionMode
    var confirmRemoval by remember { mutableStateOf(false) }
    var showManageShelves by remember { mutableStateOf(false) }
    var showBackupDialog by rememberSaveable { mutableStateOf(false) }
    var showCustomAssetsDialog by rememberSaveable { mutableStateOf(false) }
    var showLibraryMenu by remember { mutableStateOf(false) }
    var assignShelvesTargetIds by remember { mutableStateOf<Set<String>?>(null) }
    var assignClearSelection by remember { mutableStateOf(false) }
    var editingBookId by remember { mutableStateOf<String?>(null) }
    var menuBookId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(showBackupDialog) {
        if (showBackupDialog) model.loadBackupStats()
    }
    BackHandler(enabled = selectionMode) {
        if (!model.removing) model.exitSelection()
    }
    if (confirmRemoval) {
        val count = model.selectedCount
        if (count > 0) {
            val title = if (count == 1) "Remove 1 book?" else "Remove $count books?"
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
        } else {
            confirmRemoval = false
        }
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val closeSearch = {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching && !selectionMode) { closeSearch() }
    val showRecent = model.showRecent
    val importedBooks = remember(books) { books.filter { it.imported } }
    val importedIds = remember(importedBooks) { importedBooks.mapTo(HashSet()) { it.id } }
    val bookShelvesMap = remember(bookShelves) {
        bookShelves.groupBy({ it.bookId }, { it.shelfId }).mapValues { (_, ids) -> ids.toSet() }
    }
    val shelfById = remember(shelves) { shelves.associateBy { it.id } }
    val assignedShelvesByBook = remember(bookShelvesMap, shelfById) {
        bookShelvesMap.mapValues { (_, ids) ->
            ids.mapNotNull { shelfById[it] }.sortedBy { it.name.lowercase() }
        }
    }
    val shelfCounts = remember(bookShelves, importedIds) {
        val counts = HashMap<Long, Int>()
        for (entry in bookShelves) {
            if (entry.bookId in importedIds) {
                counts[entry.shelfId] = (counts[entry.shelfId] ?: 0) + 1
            }
        }
        counts
    }
    val sectionBooks = remember(books, importedBooks, showRecent) {
        if (showRecent) books.filter { !it.imported }.sortedByDescending { it.lastReadAt ?: it.added }
        else importedBooks
    }
    val activeShelf = remember(shelves, model.selectedShelfId, showRecent) {
        if (showRecent) null else shelves.firstOrNull { it.id == model.selectedShelfId }
    }
    val effectiveFilter = if (showRecent) LibraryFilter.ALL else model.activeFilter
    val visibleBooks = remember(sectionBooks, query, effectiveFilter, activeShelf, bookShelvesMap) {
        val trimmed = query.trim()
        if (trimmed.isEmpty() && activeShelf == null && effectiveFilter == LibraryFilter.ALL) sectionBooks
        else sectionBooks.filter { book ->
            (activeShelf == null || activeShelf.id in bookShelvesMap[book.id].orEmpty()) &&
                effectiveFilter.matches(book) &&
                (trimmed.isEmpty() || book.title.contains(trimmed, ignoreCase = true) || book.author.contains(trimmed, ignoreCase = true))
        }
    }
    val recent = remember(sectionBooks) {
        sectionBooks.maxByOrNull { it.lastReadAt ?: Long.MIN_VALUE }?.takeIf { it.lastReadAt != null }
    }
    val displayedBooks = remember(visibleBooks, quickPlayMode) {
        if (quickPlayMode) visibleBooks.filter(QuickPlayHelper::isQuickPlayable) else visibleBooks
    }
    val activeSpeechBook = remember(books, speechState.bookId) {
        speechState.bookId?.let { id -> books.firstOrNull { it.id == id } }
    }

    if (showBackupDialog) {
        BackupAndRestoreDialog(
            stats = model.backupStats,
            busy = model.backupBusyMessage != null,
            onExport = { includeFiles ->
                showBackupDialog = false
                onExportBackup(includeFiles)
            },
            onChooseRestoreFile = {
                showBackupDialog = false
                onChooseRestoreFile()
            },
            onDismiss = { showBackupDialog = false },
        )
    }

    if (showCustomAssetsDialog) {
        CustomAssetsDialog(
            onAppearanceChanged = onAppearance,
            onDismiss = { showCustomAssetsDialog = false },
        )
    }

    model.pendingRestore?.let { (_, preview) ->
        RestoreConfirmDialog(
            preview = preview,
            busy = model.backupBusyMessage != null,
            onConfirm = { restorePrefs -> model.confirmRestore(restorePrefs) },
            onDismiss = { model.pendingRestore = null },
        )
    }

    model.backupBusyMessage?.let { message ->
        AlertDialog(
            onDismissRequest = {},
            shape = RoundedCornerShape(16.dp),
            containerColor = colors.surfaceContainerLow,
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                }
            },
            confirmButton = {},
        )
    }

    if (showManageShelves) {
        ManageShelvesDialog(
            shelves = shelves,
            shelfCounts = shelfCounts,
            selectedShelfId = model.selectedShelfId,
            onSelectShelf = { model.selectedShelfId = it },
            onCreateShelf = { name -> model.createShelf(name).second },
            onRenameShelf = { id, name -> model.renameShelf(id, name) },
            onDeleteShelf = { model.deleteShelf(it) },
            onDismiss = { showManageShelves = false },
        )
    }

    assignShelvesTargetIds?.let { targetIds ->
        val targets = remember(books, targetIds) { books.filter { it.id in targetIds } }
        if (targets.isEmpty()) {
            assignShelvesTargetIds = null
        } else {
            AssignShelvesDialog(
                targetBooks = targets,
                shelves = shelves,
                bookShelves = bookShelvesMap,
                onCreateShelfAndGetId = { name -> model.createShelf(name) },
                onApply = { add, remove ->
                    model.updateBooksShelves(targetIds, add, remove, clearSelection = assignClearSelection)
                },
                onDismiss = {
                    assignShelvesTargetIds = null
                    assignClearSelection = false
                },
            )
        }
    }

    editingBookId?.let { bookId ->
        val target = remember(books, bookId) { books.firstOrNull { it.id == bookId } }
        if (target == null) {
            editingBookId = null
        } else {
            EditBookMetadataDialog(
                book = target,
                onSave = { title, author -> model.updateBookMetadata(target.id, title, author) },
                onDismiss = { editingBookId = null },
            )
        }
    }
    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding(),
        contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 20.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "Library",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 24.sp,
                    ),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!selectionMode) {
                    if (books.isNotEmpty() || quickPlayMode) {
                        val quickPlayInteraction = remember { MutableInteractionSource() }
                        val isPlayingAudio = speechState.status == SpeechStatus.PLAYING
                        Surface(
                            onClick = {
                                focusManager.clearFocus()
                                model.toggleQuickPlay()
                            },
                            interactionSource = quickPlayInteraction,
                            modifier = Modifier.size(40.dp).tactileScale(quickPlayInteraction, 0.94f).semantics {
                                selected = quickPlayMode
                                contentDescription = if (quickPlayMode) "Exit quick play" else "Quick play"
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (quickPlayMode) colors.primaryContainer else colors.surfaceContainerLow,
                            contentColor = if (quickPlayMode) colors.onPrimaryContainer else colors.onSurface,
                            border = BorderStroke(
                                1.dp,
                                if (quickPlayMode) colors.primary.copy(alpha = 0.6f) else colors.outlineVariant,
                            ),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (quickPlayMode && isPlayingAudio) {
                                    AnimatedAudioWave(
                                        playing = true,
                                        color = colors.onPrimaryContainer,
                                        modifier = Modifier.size(width = 18.dp, height = 15.dp),
                                    )
                                } else {
                                    Icon(
                                        painterResource(R.drawable.speaker),
                                        contentDescription = null,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (books.isNotEmpty() || searching) {
                        val searchInteraction = remember { MutableInteractionSource() }
                        Surface(
                            onClick = { if (searching) closeSearch() else searching = true },
                            interactionSource = searchInteraction,
                            modifier = Modifier.size(40.dp).tactileScale(searchInteraction, 0.94f).semantics {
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
                    Box {
                        val menuInteraction = remember { MutableInteractionSource() }
                        Surface(
                            onClick = {
                                focusManager.clearFocus()
                                showLibraryMenu = true
                            },
                            enabled = !model.importing && model.backupBusyMessage == null,
                            interactionSource = menuInteraction,
                            modifier = Modifier.size(40.dp).tactileScale(menuInteraction, 0.94f).semantics {
                                contentDescription = "Library options"
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = colors.surfaceContainerLow,
                            contentColor = colors.onSurface,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                        if (showLibraryMenu) {
                            DropdownMenu(
                                expanded = true,
                                onDismissRequest = { showLibraryMenu = false },
                                shape = RoundedCornerShape(12.dp),
                                containerColor = colors.surfaceContainerLow,
                                border = BorderStroke(1.dp, colors.outlineVariant),
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Custom fonts & voices", style = MaterialTheme.typography.bodyMedium) },
                                    onClick = {
                                        showLibraryMenu = false
                                        showCustomAssetsDialog = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Backup & restore", style = MaterialTheme.typography.bodyMedium) },
                                    onClick = {
                                        showLibraryMenu = false
                                        showBackupDialog = true
                                    },
                                )
                            }
                        }
                    }
                } else {
                    SelectionCountBadge(model)
                }
            }
            if (searching) {
                val focus = remember { FocusRequester() }
                OutlinedTextField(
                    query, { query = it },
                    Modifier.fillMaxWidth().padding(bottom = 10.dp).focusRequester(focus),
                    enabled = !selectionMode,
                    shape = RoundedCornerShape(10.dp),
                    singleLine = true,
                    label = { Text("Search by title or author") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                )
                LaunchedEffect(Unit) { if (!selectionMode) focus.requestFocus() }
            }
            val listState = rememberLazyListState()
            val density = LocalDensity.current
            // The shelf and filter chips can wrap. Keep their measured space when Select All takes over.
            var controlsHeight by remember(showRecent, density) { mutableStateOf(0.dp) }
            val actionWidth = if (showRecent) {
                val measurer = rememberTextMeasurer()
                val style = MaterialTheme.typography.labelLarge
                remember(measurer, style, density) {
                    val labelWidth = measurer.measure(AddToLibraryLabel, style).size.width
                    with(density) { labelWidth.toDp() } + 24.dp
                }
            } else 88.dp
            LaunchedEffect(showRecent, model.sort, query, effectiveFilter, activeShelf?.id) {
                if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                    listState.scrollToItem(0)
                }
            }
            LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(bottom = 12.dp)) {
                item {
                    val tabs = listOf(SegmentedTabItem("Imported"), SegmentedTabItem("Recently opened"))
                    val activeTab = if (showRecent) 1 else 0
                    if (selectionMode) {
                        Box(
                            Modifier.fillMaxWidth().height(SegmentedTabsHeight),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                tabs[activeTab].label,
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        SegmentedTabs(
                            items = tabs,
                            selectedIndex = activeTab,
                            onSelect = { model.showRecent = (it == 1) },
                            enabled = !model.importing,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (!loaded) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(2.5.dp),
                            color = colors.primary,
                            trackColor = colors.surfaceContainerHighest,
                        )
                    } else if (quickPlayMode && books.isNotEmpty()) {
                        if (!selectionMode && sectionBooks.isNotEmpty()) {
                            QuickPlayBanner(
                                appearance = appearance,
                                playableCount = displayedBooks.size,
                                activeBookTitle = activeSpeechBook?.title
                                    ?: if (speechState.bookId == SAMPLE_BOOK_ID) "The Lion and the Mouse" else null,
                                speechStatus = speechState.status,
                            )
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
                    } else if (!showRecent &&
                        (sectionBooks.isEmpty() || (!searching && effectiveFilter == LibraryFilter.ALL && activeShelf == null && recent != null))) {
                        ReadingPanel(appearance, recent, model.importing, onImport, onOpen,
                            selection = model.takeIf { selectionMode },
                            onOpenSample.takeIf { books.isEmpty() && !searching && effectiveFilter == LibraryFilter.ALL && activeShelf == null },
                            onRestoreBackup = onChooseRestoreFile.takeIf { books.isEmpty() && !searching && effectiveFilter == LibraryFilter.ALL && activeShelf == null })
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
                    if (sectionBooks.isNotEmpty()) {
                        if (selectionMode) {
                            val scope = if (showRecent) null else listOfNotNull(
                                activeShelf?.name, effectiveFilter.label, model.sort.label,
                            ).joinToString(" · ")
                            SelectAllHeaderRow(displayedBooks, model, controlsHeight, scope)
                        } else {
                            Column(Modifier.onSizeChanged { controlsHeight = with(density) { it.height.toDp() } }) {
                                if (!showRecent) {
                                    ShelfActions(
                                        shelfCount = shelves.size,
                                        sort = model.sort,
                                        enabled = !model.importing,
                                        onShelves = {
                                            focusManager.clearFocus()
                                            showManageShelves = true
                                        },
                                        onSort = {
                                            focusManager.clearFocus()
                                            model.chooseSort(it)
                                        },
                                        onSelect = {
                                            focusManager.clearFocus()
                                            model.enterSelection()
                                        },
                                    )
                                    if (shelves.isNotEmpty()) {
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .padding(bottom = 5.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            LibraryFilterPill(
                                                label = "All shelves",
                                                selected = activeShelf == null,
                                                onClick = {
                                                    focusManager.clearFocus()
                                                    model.selectedShelfId = null
                                                },
                                            )
                                            shelves.forEach { shelf ->
                                                val isSelected = activeShelf?.id == shelf.id
                                                val count = shelfCounts[shelf.id] ?: 0
                                                LibraryFilterPill(
                                                    label = shelf.name,
                                                    count = count,
                                                    selected = isSelected,
                                                    contentDescription = "Shelf ${shelf.name}",
                                                    onClick = {
                                                        focusManager.clearFocus()
                                                        model.selectedShelfId = if (isSelected) null else shelf.id
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    FlowRow(
                                        Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        LibraryFilter.entries.forEach { filter ->
                                            val selectedFilter = model.activeFilter == filter
                                            LibraryFilterPill(
                                                label = filter.label,
                                                selected = selectedFilter,
                                                onClick = {
                                                    focusManager.clearFocus()
                                                    model.activeFilter = filter
                                                },
                                            )
                                        }
                                    }
                                } else if (visibleBooks.isNotEmpty()) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        TextButton(
                                            onClick = {
                                                focusManager.clearFocus()
                                                model.enterSelection()
                                            },
                                            enabled = !model.importing,
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text("Select", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                            }
                        }
                        if (!showRecent || displayedBooks.isNotEmpty() || selectionMode) {
                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.55f))
                        }
                        if (displayedBooks.isEmpty()) {
                            val (emptyTitle, emptyBody) = when {
                                quickPlayMode && visibleBooks.isNotEmpty() ->
                                    "No playable books" to "Image-only comics are hidden in Quick play. Turn off Quick play or adjust your filters."
                                query.isNotBlank() -> "No matching books" to "Try another title or author."
                                activeShelf != null && effectiveFilter == LibraryFilter.ALL ->
                                    "No books in “${activeShelf.name}”" to "Use a book’s options menu or Select mode to add books to this shelf."
                                activeShelf != null ->
                                    "No ${effectiveFilter.label.lowercase()} books in “${activeShelf.name}”" to "Try switching to All or choosing another shelf."
                                effectiveFilter == LibraryFilter.STARRED ->
                                    "No starred books" to "Tap the star beside a book to find it here."
                                effectiveFilter == LibraryFilter.UNREAD ->
                                    "No unread books" to "Newly imported books appear here before you start reading."
                                effectiveFilter == LibraryFilter.READING ->
                                    "No books in progress" to "Books you are currently reading appear here."
                                effectiveFilter == LibraryFilter.FINISHED ->
                                    "No finished books" to "Books you reach the end of or mark as finished appear here."
                                else -> "No matching books" to "Try adjusting your filters."
                            }
                            Surface(
                                Modifier.fillMaxWidth().padding(top = 18.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = colors.surfaceContainerLow,
                                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
                            ) {
                                Column(
                                    Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(emptyTitle, style = MaterialTheme.typography.titleLarge)
                                    Text(emptyBody, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                // Keep the viewport at the same index when a star moves a book above it.
                items(displayedBooks, key = { it.id }) { book ->
                    if (quickPlayMode) {
                        val subtitle = remember(
                            book.id,
                            book.format,
                            book.locator,
                            book.progress,
                            speechState,
                            readAloudPrefsVersion,
                        ) {
                            QuickPlayHelper.continueSubtitle(book, speechState, readAloudPrefs)
                        }
                        QuickPlayBookRow(
                            book = book,
                            subtitle = subtitle,
                            selectionMode = selectionMode,
                            isSelected = { model.isSelected(book.id) },
                            showRecent = showRecent,
                            actionWidth = actionWidth,
                            importing = model.importing,
                            removing = model.removing,
                            menuExpanded = menuBookId == book.id,
                            onOpen = onOpen,
                            onQuickPlay = onQuickPlayAction,
                            onToggleSelection = model::toggleSelection,
                            onToggleStar = model::setStarred,
                            onAddToLibrary = {
                                model.activeFilter = LibraryFilter.ALL
                                model.selectedShelfId = null
                                model.addToLibrary(it)
                            },
                            onOpenMenu = {
                                focusManager.clearFocus()
                                menuBookId = book.id
                            },
                            onDismissMenu = { if (menuBookId == book.id) menuBookId = null },
                            onEditDetails = {
                                menuBookId = null
                                editingBookId = book.id
                            },
                            onAssignShelves = {
                                menuBookId = null
                                assignClearSelection = false
                                assignShelvesTargetIds = setOf(book.id)
                            },
                            onSetReadingStatus = { status ->
                                menuBookId = null
                                model.setReadingStatus(book.id, status)
                            },
                        )
                    } else {
                        val assigned = if (showRecent) emptyList() else assignedShelvesByBook[book.id].orEmpty()
                        BookShelfRow(
                            book = book,
                            selectionMode = selectionMode,
                            isSelected = { model.isSelected(book.id) },
                            showRecent = showRecent,
                            actionWidth = actionWidth,
                            importing = model.importing,
                            removing = model.removing,
                            assignedShelves = assigned,
                            menuExpanded = menuBookId == book.id,
                            onOpen = onOpen,
                            onToggleSelection = model::toggleSelection,
                            onToggleStar = model::setStarred,
                            onAddToLibrary = {
                                model.activeFilter = LibraryFilter.ALL
                                model.selectedShelfId = null
                                model.addToLibrary(it)
                            },
                            onShelfClick = { shelfId ->
                                model.selectedShelfId = if (model.selectedShelfId == shelfId) null else shelfId
                            },
                            onOpenMenu = {
                                focusManager.clearFocus()
                                menuBookId = book.id
                            },
                            onDismissMenu = { if (menuBookId == book.id) menuBookId = null },
                            onEditDetails = {
                                menuBookId = null
                                editingBookId = book.id
                            },
                            onAssignShelves = {
                                menuBookId = null
                                assignClearSelection = false
                                assignShelvesTargetIds = setOf(book.id)
                            },
                            onSetReadingStatus = { status ->
                                menuBookId = null
                                model.setReadingStatus(book.id, status)
                            },
                        )
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = .45f))
                }
            }
            if (!selectionMode && speechState.bookId != null && speechState.status != SpeechStatus.IDLE) {
                NowPlayingMiniBar(
                    speechState = speechState,
                    activeBook = activeSpeechBook,
                    appearance = appearance,
                    onOpenActiveBook = {
                        when {
                            activeSpeechBook != null -> onOpen(activeSpeechBook)
                            speechState.bookId == SAMPLE_BOOK_ID -> onOpenSample()
                        }
                    },
                    onTogglePlayPause = {
                        val target = activeSpeechBook ?: Book(
                            id = speechState.bookId ?: return@NowPlayingMiniBar,
                            title = "The Lion and the Mouse",
                            author = "",
                            format = "EPUB",
                            added = 0L,
                        )
                        onQuickPlayAction(target)
                    },
                    onStop = onQuickPlayStop,
                    onDismissError = onDismissSpeechError,
                    onOpenSpeechSettings = onOpenSpeechSettings,
                    modifier = Modifier.padding(top = 6.dp, bottom = if (!showRecent && sectionBooks.isNotEmpty()) 2.dp else 8.dp),
                )
            }
            if (!selectionMode && !showRecent && sectionBooks.isNotEmpty()) {
                ImportBookCard(model.importing, onImport, Modifier.padding(vertical = 8.dp))
            } else if (selectionMode) {
                SelectionBottomBar(
                    showRecent = showRecent,
                    model = model,
                    onAssignShelves = {
                        assignClearSelection = true
                        assignShelvesTargetIds = model.selectedIdsSnapshot()
                    },
                    onRequestRemove = { confirmRemoval = true },
                )
            }
        }
    }
}

@Composable
private fun ImportBookCard(importing: Boolean, onImport: () -> Unit, modifier: Modifier) {
    ScenicActionCard(
        label = if (importing) "Importing…" else "Import book",
        onClick = onImport,
        modifier = modifier,
        busy = importing,
        prominent = true,
    )
}

@Composable
private fun SelectionCountBadge(model: LibraryModel) {
    val colors = MaterialTheme.colorScheme
    val count = model.selectedCount
    Text(
        "$count selected",
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.primaryContainer)
            .border(1.dp, colors.primary.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        color = colors.onPrimaryContainer,
        style = MaterialTheme.typography.labelLarge,
    )
}

@Composable
private fun SelectAllHeaderRow(visibleBooks: List<Book>, model: LibraryModel, height: Dp, scope: String?) {
    val deselectAll by remember(visibleBooks, model) {
        derivedStateOf {
            visibleBooks.isNotEmpty() && model.selectedCount >= visibleBooks.size &&
                visibleBooks.all { model.isSelected(it.id) }
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = height),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Select books", style = MaterialTheme.typography.titleMedium)
            if (scope != null) {
                Text(scope, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        TextButton(
            onClick = {
                if (deselectAll) model.deselectAll() else model.selectAll(visibleBooks)
            },
            enabled = !model.importing && !model.removing && visibleBooks.isNotEmpty(),
            shape = RoundedCornerShape(8.dp),
        ) { Text(if (deselectAll) "Deselect All" else "Select All") }
    }
}

@Composable
private fun SelectionBottomBar(
    showRecent: Boolean,
    model: LibraryModel,
    onAssignShelves: () -> Unit,
    onRequestRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val hasSelection by remember(model) { derivedStateOf { model.selectedCount > 0 } }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 4.dp,
    ) {
        Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = { model.exitSelection() },
                enabled = !model.removing,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.outlineVariant),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!showRecent) {
                OutlinedButton(
                    onClick = onAssignShelves,
                    enabled = hasSelection && !model.removing,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("Shelves", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            TactilePrimaryButton(
                onClick = onRequestRemove,
                enabled = hasSelection && !model.removing,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(if (model.removing) "Removing…" else "Remove", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private const val AddToLibraryLabel = "Add to library"
private val BookRowShape = RoundedCornerShape(10.dp)
private val ShelfChipShape = RoundedCornerShape(6.dp)
private val SmallButtonShape = RoundedCornerShape(8.dp)
private val BookMenuShape = RoundedCornerShape(12.dp)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun BookShelfRow(
    book: Book,
    selectionMode: Boolean,
    isSelected: () -> Boolean,
    showRecent: Boolean,
    actionWidth: Dp,
    importing: Boolean,
    removing: Boolean,
    assignedShelves: List<Shelf>,
    menuExpanded: Boolean,
    onOpen: (Book) -> Unit,
    onToggleSelection: (String) -> Unit,
    onToggleStar: (String, Boolean) -> Unit,
    onAddToLibrary: (Book) -> Unit,
    onShelfClick: (Long) -> Unit,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onEditDetails: () -> Unit,
    onAssignShelves: () -> Unit,
    onSetReadingStatus: (ReadingStatus?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selected = selectionMode && remember(isSelected) {
        derivedStateOf(structuralEqualityPolicy(), isSelected)
    }.value
    val rowShape = BookRowShape
    val rowBg = if (selected) colors.primaryContainer.copy(alpha = 0.40f) else Color.Transparent
    val rowAction = if (!selectionMode) {
        Modifier.combinedClickable(
            enabled = !importing,
            onClickLabel = "Open book",
            onLongClickLabel = "Select book",
            onLongClick = { onToggleSelection(book.id) },
            onClick = { onOpen(book) },
        )
    } else {
        Modifier.toggleable(value = selected, enabled = !removing, role = Role.Checkbox) {
            onToggleSelection(book.id)
        }
    }
    val bookStatus = ReadingStatus.of(book)
    val isManualUnread = book.readingStatus == ReadingStatus.UNREAD.name &&
        (book.lastReadAt != null || (book.progress ?: 0.0) > 0.0)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(rowShape)
            .background(rowBg)
            .then(
                if (selected) Modifier.border(1.dp, colors.primary.copy(alpha = 0.45f), rowShape)
                else Modifier
            )
            .then(rowAction)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(46.dp, 62.dp)) {
            ShelfCover(book, Modifier.fillMaxSize())
            if (bookStatus == ReadingStatus.FINISHED) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 3.dp, y = 3.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.primary)
                        .border(1.5.dp, colors.background, CircleShape)
                        .semantics { contentDescription = "Finished" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        modifier = Modifier.size(11.dp),
                        tint = colors.onPrimary,
                    )
                }
            } else if (isManualUnread) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-2).dp)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(colors.primary)
                        .border(1.5.dp, colors.background, CircleShape)
                        .semantics { contentDescription = "Marked unread" },
                )
            }
        }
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
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(Modifier.align(Alignment.CenterVertically)) {
                    BookFileDetails(book, color = colors.onSurfaceVariant)
                }
                book.progress?.let { pct ->
                    val clamped = pct.toFloat().coerceIn(0f, 1f)
                    val progressColor = if (isManualUnread) colors.onSurfaceVariant else colors.primary
                    Row(
                        Modifier.align(Alignment.CenterVertically),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            Modifier
                                .width(32.dp)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceContainerHighest),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(clamped)
                                    .clip(CircleShape)
                                    .background(progressColor),
                            )
                        }
                        Text(
                            "${(pct * 100).roundToInt()}% read",
                            color = progressColor,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            if (!showRecent && assignedShelves.isNotEmpty()) {
                FlowRow(
                    Modifier.padding(top = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val displayed = assignedShelves.take(3)
                    displayed.forEach { shelf ->
                        Text(
                            shelf.name,
                            Modifier.clip(ShelfChipShape)
                                .background(colors.surfaceContainerHigh)
                                .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.7f), ShelfChipShape)
                                .then(if (!selectionMode) Modifier.clickable { onShelfClick(shelf.id) } else Modifier)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (assignedShelves.size > displayed.size) {
                        Text(
                            "+${assignedShelves.size - displayed.size}",
                            Modifier.background(colors.surfaceContainerHighest, ShelfChipShape)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (selectionMode) {
            // Reserve the same trailing slot width without composing hidden buttons or dropdown menus.
            Box(
                Modifier.width(actionWidth).height(48.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Checkbox(checked = selected, onCheckedChange = null, enabled = !removing)
                }
            }
        } else if (showRecent) {
            OutlinedButton(
                onClick = { onAddToLibrary(book) },
                enabled = !importing,
                shape = SmallButtonShape,
                border = BorderStroke(1.dp, colors.outlineVariant),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(AddToLibraryLabel, style = MaterialTheme.typography.labelLarge)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconToggleButton(
                    checked = book.starred,
                    enabled = !importing,
                    onCheckedChange = { onToggleStar(book.id, it) },
                ) {
                    Icon(
                        imageVector = BookIcons.favorite(LocalAccent.current, book.starred),
                        contentDescription = if (book.starred) "Unstar ${book.title}" else "Star ${book.title}",
                        tint = if (book.starred) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Box {
                    IconButton(
                        onClick = onOpenMenu,
                        enabled = !importing,
                        modifier = Modifier.size(40.dp).semantics {
                            contentDescription = "Options for ${book.title}"
                        },
                    ) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (menuExpanded) {
                        DropdownMenu(
                            expanded = true,
                            onDismissRequest = onDismissMenu,
                            shape = BookMenuShape,
                            containerColor = colors.surfaceContainerLow,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                        ) {
                            DropdownMenuItem(
                                text = { Text("Edit details", style = MaterialTheme.typography.bodyMedium) },
                                onClick = onEditDetails,
                            )
                            DropdownMenuItem(
                                text = { Text("Shelves…", style = MaterialTheme.typography.bodyMedium) },
                                onClick = onAssignShelves,
                            )
                            if (bookStatus != ReadingStatus.FINISHED) {
                                DropdownMenuItem(
                                    text = { Text("Mark as finished", style = MaterialTheme.typography.bodyMedium) },
                                    onClick = { onSetReadingStatus(ReadingStatus.FINISHED) },
                                )
                            }
                            if (bookStatus != ReadingStatus.UNREAD) {
                                DropdownMenuItem(
                                    text = { Text("Mark as unread", style = MaterialTheme.typography.bodyMedium) },
                                    onClick = { onSetReadingStatus(ReadingStatus.UNREAD) },
                                )
                            }
                            if (book.readingStatus != null) {
                                DropdownMenuItem(
                                    text = { Text("Use automatic status", style = MaterialTheme.typography.bodyMedium) },
                                    onClick = { onSetReadingStatus(null) },
                                )
                            }
                        }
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
    selection: LibraryModel?,
    onOpenSample: (() -> Unit)?,
    onRestoreBackup: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val cardInk = Color(0xFFFAFBFD)
    val detail = appearance.secondary.lightBrand
    val mood = appearance.accent.mood()
    val emblem = BookIcons.accentEmblem(appearance.accent)
    val motion = rememberMotionEnabled()

    if (book == null) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.85f)),
            shadowElevation = 3.dp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
        ) {
            Column(Modifier.fillMaxWidth()) {
                // Living flat-matte theme scenic banner
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)),
                ) {
                    AnimatedThemeScene(
                        accent = appearance.accent,
                        secondary = appearance.secondary,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Row(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(14.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.34f))
                            .border(0.75.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(emblem, contentDescription = null, modifier = Modifier.size(12.dp), tint = mood.shimmerFoil)
                        Text(
                            mood.tagline,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = cardInk.copy(alpha = 0.94f),
                        )
                    }
                }
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text(
                        "Your shelf is empty",
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 21.sp,
                        ),
                        color = colors.onSurface,
                    )
                    Text(
                        "Read ebooks, comics and documents offline.",
                        Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(14.dp))
                    ImportBookCard(importing, onImport, Modifier.padding(bottom = 8.dp))
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        onOpenSample?.let {
                            val sampleInteraction = remember { MutableInteractionSource() }
                            OutlinedButton(
                                onClick = it,
                                enabled = !importing,
                                interactionSource = sampleInteraction,
                                modifier = Modifier.tactileScale(sampleInteraction, 0.97f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colors.outlineVariant),
                            ) {
                                Text("Try a sample book")
                            }
                        }
                        onRestoreBackup?.let {
                            TextButton(
                                onClick = it,
                                enabled = !importing,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Restore backup")
                            }
                        }
                    }
                }
            }
        }
    } else {
        val heroInteraction = remember { MutableInteractionSource() }
        val selected = selection?.isSelected(book.id)
        val action = if (selection != null) {
            Modifier.toggleable(
                value = selected == true,
                interactionSource = heroInteraction,
                indication = ripple(color = Color.White),
                enabled = !selection.removing,
                role = Role.Checkbox,
            ) { selection.toggleSelection(book.id) }
        } else {
            Modifier.clickable(
                interactionSource = heroInteraction,
                indication = ripple(color = Color.White),
                enabled = !importing,
                onClickLabel = "Continue reading",
            ) { onOpen(book) }
        }
        val heroShape = RoundedCornerShape(16.dp)
        val rawProgress = (book.progress ?: 0.0).toFloat().coerceIn(0f, 1f)

        Surface(
            shape = heroShape,
            color = appearance.accent.darkBrand,
            contentColor = cardInk,
            border = BorderStroke(1.dp, appearance.accent.lightBrand.copy(alpha = 0.28f)),
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp)
                .tactileScale(heroInteraction, pressedScale = 0.98f),
        ) {
            Box(Modifier.fillMaxWidth().then(action)) {
                AnimatedHeroBackdrop(
                    accent = appearance.accent,
                    secondary = appearance.secondary,
                    modifier = Modifier.matchParentSize(),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.28f))
                                .border(0.75.dp, detail.copy(alpha = 0.35f), CircleShape)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(emblem, contentDescription = null, modifier = Modifier.size(12.dp), tint = mood.shimmerFoil)
                            Text(
                                if (selection == null) "Continue reading" else "Last read",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = detail,
                            )
                        }
                        Text(
                            book.title,
                            Modifier
                                .padding(top = 2.dp)
                                .clearAndSetSemantics { contentDescription = book.title },
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 19.sp,
                                lineHeight = 23.sp,
                            ),
                            color = cardInk,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (book.author.isNotBlank()) {
                            Text(
                                book.author,
                                style = MaterialTheme.typography.bodySmall,
                                color = cardInk.copy(alpha = 0.84f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BookFileDetails(book, color = cardInk.copy(alpha = 0.74f))
                        Row(
                            Modifier.padding(top = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (book.progress != null) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    HeroProgressBar(
                                        progress = rawProgress,
                                        motion = motion,
                                        trackColor = cardInk.copy(alpha = 0.22f),
                                        fillColor = detail,
                                    )
                                    Text(
                                        "${(rawProgress * 100).roundToInt()}% read",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = cardInk.copy(alpha = 0.90f),
                                    )
                                }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected != null) {
                                    Checkbox(
                                        checked = selected,
                                        onCheckedChange = null,
                                        colors = CheckboxDefaults.colors(uncheckedColor = cardInk),
                                    )
                                } else {
                                    Icon(
                                        Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = cardInk,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    ShelfCover(book, Modifier.size(60.dp, 82.dp), heroInteraction = heroInteraction)
                }
            }
        }
    }
}

@Composable
private fun HeroProgressBar(
    progress: Float,
    motion: Boolean,
    trackColor: Color,
    fillColor: Color,
) {
    val animatedProgress = animateFloatAsState(
        targetValue = progress,
        animationSpec = if (motion) tween(durationMillis = 650) else tween(0),
        label = "heroProgress",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape)
            .background(trackColor)
            .drawBehind {
                val fraction = animatedProgress.value.coerceIn(0f, 1f)
                if (fraction > 0f) {
                    drawRect(
                        color = fillColor,
                        size = size.copy(width = size.width * fraction),
                    )
                }
            },
    )
}

@Composable
internal fun BookFileDetails(book: Book, color: Color = LocalContentColor.current) {
    val context = LocalContext.current
    val library = (context.applicationContext as BookreaderApp).library
    var sizeBytes by remember(library, book.id, book.format) { mutableStateOf(library.cachedFileSize(book)) }
    LaunchedEffect(library, book.id, book.format) {
        if (sizeBytes == null) sizeBytes = library.fileSize(book)
    }
    val label = remember(book.format, sizeBytes) {
        val size = sizeBytes?.let { Formatter.formatShortFileSize(context, it) }
        if (size == null) book.format else "${book.format}, $size"
    }
    Text(label, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun LibraryFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    count: Int? = null,
    contentDescription: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberMotionEnabled()
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    val bgColor by animateColorAsState(
        targetValue = if (selected) colors.surfaceContainerLowest else colors.surfaceContainerLow,
        animationSpec = if (motion) tween(65) else tween(0),
        label = "pillBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.8f),
        animationSpec = if (motion) tween(65) else tween(0),
        label = "pillBorder",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) colors.onSurface else colors.onSurfaceVariant,
        animationSpec = if (motion) tween(65) else tween(0),
        label = "pillText",
    )
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = shape,
        color = bgColor,
        contentColor = textColor,
        shadowElevation = if (selected) 1.dp else 0.dp,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .heightIn(min = 31.dp)
            .tactileScale(interaction, 0.96f)
            .semantics {
                this.selected = selected
                if (contentDescription != null) this.contentDescription = contentDescription
            },
    ) {
        Row(
            Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (count != null) {
                Text(
                    "$count",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) colors.primary else colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ShelfActions(
    shelfCount: Int,
    sort: LibrarySort,
    enabled: Boolean,
    onShelves: () -> Unit,
    onSort: (LibrarySort) -> Unit,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(9.dp)
    // The shorter visual rail sits inside a full-height touch row.
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().height(34.dp)
                .background(colors.surfaceContainer, shape)
                .border(.75.dp, colors.outlineVariant.copy(alpha = .7f), shape),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ShelfAction(if (shelfCount == 0) "Shelves" else "Shelves ($shelfCount)", enabled, onShelves)
            VerticalDivider(Modifier.height(14.dp), color = colors.outlineVariant)
            Box(Modifier.weight(1f)) {
                SortMenu(sort, enabled, onSort)
            }
            VerticalDivider(Modifier.height(14.dp), color = colors.outlineVariant)
            ShelfAction("Select", enabled, onSelect)
        }
    }
}

@Composable
private fun RowScope.ShelfAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun SortMenu(sort: LibrarySort, enabled: Boolean, onChoose: (LibrarySort) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val rotationState = animateFloatAsState(
        if (expanded) 180f else 0f,
        animationSpec = tween(if (rememberMotionEnabled()) 85 else 0),
        label = "sortChevron",
    )
    Box {
        TextButton(
            onClick = { expanded = true },
            enabled = enabled,
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text("Sort", style = MaterialTheme.typography.labelLarge)
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp).graphicsLayer { rotationZ = rotationState.value })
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
