package com.sigmoid1723.bookreader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = { Text("Bookmarks", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (bookmarks.isEmpty()) {
                    Text(
                        "No bookmarks yet.",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(bookmarks, key = { it.id }) { bookmark ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                bookmark.label,
                                Modifier.weight(1f).clickable { onOpen(bookmark) }.padding(vertical = 12.dp, horizontal = 4.dp),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurface,
                            )
                            TextButton(
                                onClick = { onDelete(bookmark) },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.semantics { contentDescription = "Remove bookmark for ${bookmark.label}" },
                            ) { Text("Remove", style = MaterialTheme.typography.labelLarge) }
                        }
                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                    }
                }
                if (message != null) {
                    Text(
                        message,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = colors.primary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onSave, enabled = !saving, shape = RoundedCornerShape(10.dp)) {
                Text("Save this spot")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) { Text("Close") }
        },
    )
}
