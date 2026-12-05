package com.sigmoid1723.bookreader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "bookmarks",
    foreignKeys = [ForeignKey(
        entity = Book::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["bookId", "anchor"], unique = true)],
)
data class Bookmark(
    val bookId: String,
    val anchor: String,
    val locator: String,
    val label: String,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
)

@Composable
internal fun BookmarksDialog(
    bookmarks: List<Bookmark>,
    saving: Boolean,
    message: String?,
    onSave: () -> Unit,
    onOpen: (Bookmark) -> Unit,
    onDelete: (Bookmark) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bookmarks") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (bookmarks.isEmpty()) Text("No bookmarks yet.")
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(bookmarks, key = { it.id }) { bookmark ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(bookmark.label,
                                Modifier.weight(1f).clickable { onOpen(bookmark) }.padding(vertical = 14.dp),
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                            TextButton(
                                onClick = { onDelete(bookmark) },
                                modifier = Modifier.semantics { contentDescription = "Remove bookmark for ${bookmark.label}" },
                            ) { Text("Remove") }
                        }
                    }
                }
                if (message != null) Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        },
        confirmButton = { Button(onClick = onSave, enabled = !saving) { Text("Save this spot") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
