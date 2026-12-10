package com.sigmoid1723.bookreader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

internal enum class BookmarksTab {
    BOOKMARKS,
    HIGHLIGHTS,
}

@Composable
internal fun BookmarksDialog(
    bookmarks: List<Bookmark>,
    highlights: List<Highlight>,
    supportsHighlights: Boolean,
    saving: Boolean,
    message: String?,
    onSave: () -> Unit,
    onOpen: (Bookmark) -> Unit,
    onDelete: (Bookmark) -> Unit,
    onOpenHighlight: (Highlight) -> Unit,
    onEditHighlight: (Highlight) -> Unit,
    onDeleteHighlight: (Highlight) -> Unit,
    onExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.85f
    var activeTab by remember(supportsHighlights) { mutableStateOf(BookmarksTab.BOOKMARKS) }
    var notesOnly by remember { mutableStateOf(false) }
    val hasNotes = remember(highlights) { highlights.any { it.note.isNotBlank() } }
    if (!hasNotes && notesOnly) notesOnly = false
    val visibleHighlights = remember(highlights, notesOnly) {
        if (notesOnly) highlights.filter { it.note.isNotBlank() } else highlights
    }
    val canExport = bookmarks.isNotEmpty() || highlights.isNotEmpty()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                .heightIn(max = maxHeight).widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outlineVariant),
            shadowElevation = 12.dp,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (supportsHighlights) "Bookmarks & notes" else "Bookmarks",
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                    )
                    if (canExport) {
                        OutlinedButton(
                            onClick = onExport,
                            modifier = Modifier.heightIn(min = 36.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.outlineVariant),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = colors.surfaceContainer,
                                contentColor = colors.onSurface,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text("Export", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                if (supportsHighlights) {
                    val trackShape = RoundedCornerShape(10.dp)
                    val itemShape = RoundedCornerShape(8.dp)
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                            .background(colors.surfaceContainer, trackShape)
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), trackShape)
                            .padding(3.dp).selectableGroup().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val tabs = listOf(
                            Triple(BookmarksTab.BOOKMARKS, "Bookmarks", bookmarks.size),
                            Triple(BookmarksTab.HIGHLIGHTS, "Highlights", highlights.size),
                        )
                        for ((tab, label, count) in tabs) {
                            val selected = activeTab == tab
                            Row(
                                Modifier.weight(1f).fillMaxHeight().heightIn(min = 40.dp).clip(itemShape)
                                    .background(if (selected) colors.primaryContainer else Color.Transparent)
                                    .then(if (selected) Modifier.border(1.dp, colors.primary.copy(alpha = 0.65f), itemShape) else Modifier)
                                    .selectable(selected, role = Role.Tab, onClick = { activeTab = tab })
                                    .semantics { this.selected = selected }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    label,
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) colors.onPrimaryContainer else colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (count > 0) {
                                    Text(
                                        count.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) colors.onPrimaryContainer.copy(alpha = 0.85f) else colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))

                Column(
                    Modifier.weight(1f, fill = false).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!supportsHighlights || activeTab == BookmarksTab.BOOKMARKS) {
                        if (bookmarks.isEmpty()) {
                            Text(
                                "No bookmarks yet.",
                                Modifier.padding(vertical = 8.dp),
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                                items(bookmarks, key = { it.id }) { bookmark ->
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            bookmark.label,
                                            Modifier.weight(1f).clickable { onOpen(bookmark) }
                                                .padding(vertical = 12.dp, horizontal = 4.dp),
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.onSurface,
                                        )
                                        TextButton(
                                            onClick = { onDelete(bookmark) },
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.semantics {
                                                contentDescription = "Remove bookmark for ${bookmark.label}"
                                            },
                                        ) { Text("Remove", style = MaterialTheme.typography.labelLarge) }
                                    }
                                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                }
                            }
                        }
                    } else {
                        if (hasNotes) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilterChip(
                                    selected = !notesOnly,
                                    onClick = { notesOnly = false },
                                    label = { Text("All (${highlights.size})") },
                                )
                                FilterChip(
                                    selected = notesOnly,
                                    onClick = { notesOnly = true },
                                    label = { Text("With notes (${highlights.count { it.note.isNotBlank() }})") },
                                )
                            }
                        }
                        if (visibleHighlights.isEmpty()) {
                            Text(
                                "No highlights yet. Touch and hold text on a page, then choose Highlight.",
                                Modifier.padding(vertical = 8.dp),
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            LazyColumn(
                                Modifier.heightIn(max = 360.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(visibleHighlights, key = { it.id }) { item ->
                                    HighlightListCard(
                                        highlight = item,
                                        onOpen = { onOpenHighlight(item) },
                                        onEdit = { onEditHighlight(item) },
                                        onDelete = { onDeleteHighlight(item) },
                                    )
                                }
                            }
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

                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) { Text("Close") }
                    if (!supportsHighlights || activeTab == BookmarksTab.BOOKMARKS) {
                        Button(onClick = onSave, enabled = !saving, shape = RoundedCornerShape(10.dp)) {
                            Text("Save this spot")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HighlightListCard(
    highlight: Highlight,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val color = HighlightColor.fromName(highlight.color)
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(shape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), shape),
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(color.swatch))
        Column(Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxWidth().clickable(onClick = onOpen)
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (highlight.chapter.isNotBlank()) {
                    Text(
                        highlight.chapter,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    highlight.quote,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                if (highlight.note.isNotBlank()) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceContainerHigh)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Text(
                            highlight.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onEdit,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.semantics {
                        contentDescription = "Edit highlight for ${highlight.quote.take(40)}"
                    },
                ) { Text(if (highlight.note.isBlank()) "Add note" else "Edit", style = MaterialTheme.typography.labelLarge) }
                TextButton(
                    onClick = onDelete,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.semantics {
                        contentDescription = "Remove highlight for ${highlight.quote.take(40)}"
                    },
                ) { Text("Remove", style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}
