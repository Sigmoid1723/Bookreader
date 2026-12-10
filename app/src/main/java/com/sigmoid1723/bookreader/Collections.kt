package com.sigmoid1723.bookreader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.coroutines.launch

@Entity(tableName = "shelves")
data class Shelf(
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
)

@Entity(
    tableName = "book_shelves",
    primaryKeys = ["bookId", "shelfId"],
    foreignKeys = [
        ForeignKey(
            entity = Book::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Shelf::class,
            parentColumns = ["id"],
            childColumns = ["shelfId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["bookId"]),
        Index(value = ["shelfId"]),
    ],
)
data class BookShelf(
    val bookId: String,
    val shelfId: Long,
    val addedAt: Long = System.currentTimeMillis(),
)

enum class ReadingStatus(val label: String) {
    UNREAD("Unread"),
    READING("Reading"),
    FINISHED("Finished");

    companion object {
        const val FINISHED_THRESHOLD = 0.995

        fun fromName(name: String?): ReadingStatus? =
            entries.firstOrNull { it.name == name }

        fun of(book: Book): ReadingStatus {
            fromName(book.readingStatus)?.let { return it }
            val progress = book.progress
            if (progress != null && progress >= FINISHED_THRESHOLD) return FINISHED
            if (book.lastReadAt != null || (progress != null && progress > 0.0)) return READING
            return UNREAD
        }
    }
}

enum class LibraryFilter(val label: String) {
    ALL("All"),
    STARRED("Starred"),
    UNREAD("Unread"),
    READING("Reading"),
    FINISHED("Finished");

    fun matches(book: Book): Boolean = when (this) {
        ALL -> true
        STARRED -> book.starred
        UNREAD -> ReadingStatus.of(book) == ReadingStatus.UNREAD
        READING -> ReadingStatus.of(book) == ReadingStatus.READING
        FINISHED -> ReadingStatus.of(book) == ReadingStatus.FINISHED
    }
}

@Composable
internal fun ManageShelvesDialog(
    shelves: List<Shelf>,
    shelfCounts: Map<Long, Int>,
    selectedShelfId: Long?,
    onSelectShelf: (Long?) -> Unit,
    onCreateShelf: suspend (String) -> String?,
    onRenameShelf: suspend (Long, String) -> String?,
    onDeleteShelf: (Shelf) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var newName by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<Shelf?>(null) }
    var deleting by remember { mutableStateOf<Shelf?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submitCreate() {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || busy) return
        busy = true
        createError = null
        scope.launch {
            val err = onCreateShelf(trimmed)
            busy = false
            if (err == null) newName = "" else createError = err
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Shelves", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Group books into custom collections.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = {
                            newName = it
                            createError = null
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        label = { Text("New shelf") },
                        isError = createError != null,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitCreate() }),
                    )
                    Button(
                        onClick = { submitCreate() },
                        enabled = newName.trim().isNotEmpty() && !busy,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text("Create")
                    }
                }
                createError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
                }
                if (shelves.isEmpty()) {
                    Text(
                        "No custom shelves yet. Create one above to organize your books.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                } else {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.65f))
                    shelves.forEach { shelf ->
                        val count = shelfCounts[shelf.id] ?: 0
                        val active = selectedShelfId == shelf.id
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) colors.primaryContainer.copy(alpha = 0.65f) else colors.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                if (active) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.65f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        onSelectShelf(if (active) null else shelf.id)
                                        onDismiss()
                                    }
                                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        shelf.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (active) colors.onPrimaryContainer else colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        if (count == 1) "1 book" else "$count books",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (active) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { renaming = shelf },
                                    modifier = Modifier.size(36.dp).semantics {
                                        contentDescription = "Rename ${shelf.name}"
                                    },
                                ) {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = colors.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { deleting = shelf },
                                    modifier = Modifier.size(36.dp).semantics {
                                        contentDescription = "Delete ${shelf.name}"
                                    },
                                ) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) {
                Text("Done")
            }
        },
    )

    renaming?.let { shelf ->
        RenameShelfDialog(
            shelf = shelf,
            onRename = { newTitle -> onRenameShelf(shelf.id, newTitle) },
            onDismiss = { renaming = null },
        )
    }

    deleting?.let { shelf ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            shape = RoundedCornerShape(16.dp),
            containerColor = colors.surfaceContainerLow,
            title = { Text("Delete “${shelf.name}”?", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    "Books in this shelf will stay in your library.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteShelf(shelf)
                        deleting = null
                    },
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Delete shelf") }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }, shape = RoundedCornerShape(10.dp)) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun RenameShelfDialog(
    shelf: Shelf,
    onRename: suspend (String) -> String?,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var name by remember(shelf.id) { mutableStateOf(shelf.name) }
    var error by remember(shelf.id) { mutableStateOf<String?>(null) }
    var saving by remember(shelf.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun save() {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || saving) return
        saving = true
        error = null
        scope.launch {
            val err = onRename(trimmed)
            saving = false
            if (err == null) onDismiss() else error = err
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = { Text("Rename shelf", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    label = { Text("Shelf name") },
                    isError = error != null,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error) }
            }
        },
        confirmButton = {
            Button(
                onClick = { save() },
                enabled = name.trim().isNotEmpty() && !saving,
                shape = RoundedCornerShape(10.dp),
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) { Text("Cancel") }
        },
    )
}

@Composable
internal fun AssignShelvesDialog(
    targetBooks: List<Book>,
    shelves: List<Shelf>,
    bookShelves: Map<String, Set<Long>>,
    onCreateShelfAndGetId: suspend (String) -> Pair<Long?, String?>,
    onApply: (addShelfIds: Set<Long>, removeShelfIds: Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val targetIds = remember(targetBooks) { targetBooks.map { it.id }.toSet() }
    val initialStates = remember(targetIds, shelves, bookShelves) {
        shelves.associate { shelf ->
            val inCount = targetIds.count { shelf.id in bookShelves[it].orEmpty() }
            shelf.id to when {
                inCount == 0 -> ToggleableState.Off
                inCount == targetIds.size -> ToggleableState.On
                else -> ToggleableState.Indeterminate
            }
        }
    }
    val draftStates = remember(targetIds) {
        mutableStateMapOf<Long, ToggleableState>().apply { putAll(initialStates) }
    }
    LaunchedEffect(initialStates) {
        for ((shelfId, state) in initialStates) {
            if (shelfId !in draftStates) draftStates[shelfId] = state
        }
    }
    var newShelfName by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun createAndSelect() {
        val trimmed = newShelfName.trim()
        if (trimmed.isEmpty() || creating) return
        creating = true
        createError = null
        scope.launch {
            val (createdId, err) = onCreateShelfAndGetId(trimmed)
            creating = false
            if (createdId != null) {
                draftStates[createdId] = ToggleableState.On
                newShelfName = ""
            } else {
                createError = err ?: "Could not create shelf."
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Add to shelves", style = MaterialTheme.typography.titleLarge)
                val subtitle = if (targetBooks.size == 1) targetBooks.single().title
                else "${targetBooks.size} books selected"
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newShelfName,
                        onValueChange = {
                            newShelfName = it
                            createError = null
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        label = { Text("New shelf") },
                        isError = createError != null,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { createAndSelect() }),
                    )
                    FilledTonalIconButton(
                        onClick = { createAndSelect() },
                        enabled = newShelfName.trim().isNotEmpty() && !creating,
                        modifier = Modifier.semantics { contentDescription = "Create shelf" },
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                    }
                }
                createError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
                }
                if (shelves.isEmpty()) {
                    Text(
                        "Create a shelf above to group this book.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.65f))
                    shelves.forEach { shelf ->
                        val state = draftStates[shelf.id] ?: initialStates[shelf.id] ?: ToggleableState.Off
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.Checkbox) {
                                    draftStates[shelf.id] =
                                        if (state == ToggleableState.On) ToggleableState.Off else ToggleableState.On
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TriStateCheckbox(state = state, onClick = null)
                            Text(
                                shelf.name,
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val add = mutableSetOf<Long>()
                    val remove = mutableSetOf<Long>()
                    for (shelf in shelves) {
                        val initial = initialStates[shelf.id] ?: ToggleableState.Off
                        val current = draftStates[shelf.id] ?: initial
                        if (current != initial) {
                            when (current) {
                                ToggleableState.On -> add += shelf.id
                                ToggleableState.Off -> remove += shelf.id
                                ToggleableState.Indeterminate -> Unit
                            }
                        }
                    }
                    // Also handle shelves created during this dialog session before recomposition updated initialStates
                    for ((shelfId, current) in draftStates) {
                        if (shelfId !in initialStates && current == ToggleableState.On) add += shelfId
                    }
                    onApply(add, remove)
                    onDismiss()
                },
                shape = RoundedCornerShape(10.dp),
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) { Text("Cancel") }
        },
    )
}

@Composable
internal fun EditBookMetadataDialog(
    book: Book,
    onSave: (title: String, author: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var title by remember(book.id) { mutableStateOf(book.title) }
    var author by remember(book.id) { mutableStateOf(book.author) }
    val trimmedTitle = title.trim()
    val canSave = trimmedTitle.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Edit book details", style = MaterialTheme.typography.titleLarge)
                Text(
                    "${book.format} · Updates your library without modifying the source file.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    label = { Text("Title") },
                    isError = !canSave,
                    supportingText = if (!canSave) { { Text("Enter a book title.") } } else null,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next,
                    ),
                )
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    label = { Text("Author") },
                    placeholder = { Text("Optional") },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (canSave) {
                                onSave(trimmedTitle, author.trim())
                                onDismiss()
                            }
                        },
                    ),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (canSave) {
                        onSave(trimmedTitle, author.trim())
                        onDismiss()
                    }
                },
                enabled = canSave,
                shape = RoundedCornerShape(10.dp),
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) { Text("Cancel") }
        },
    )
}
