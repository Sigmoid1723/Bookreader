package com.sigmoid1723.bookreader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
    val bookmarkScroll = rememberLazyListState()
    val highlightScroll = rememberLazyListState()
    val noteCount = remember(highlights) { highlights.count { it.note.isNotBlank() } }
    val hasNotes = noteCount > 0
    if (!hasNotes && notesOnly) notesOnly = false
    val visibleHighlights = remember(highlights, notesOnly) {
        if (notesOnly) highlights.filter { it.note.isNotBlank() } else highlights
    }
    val canExport = bookmarks.isNotEmpty() || highlights.isNotEmpty()
    val contentHeight = when {
        bookmarks.size > 4 || highlights.size > 1 -> 368.dp
        bookmarks.size > 2 || highlights.isNotEmpty() -> 264.dp
        bookmarks.isEmpty() -> 224.dp
        else -> 156.dp
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                .heightIn(max = maxHeight).widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                LocalAccent.current.lightBrand.copy(alpha = if (LocalDarkAppearance.current) 0.28f else 0.42f),
            ),
            shadowElevation = 14.dp,
        ) {
            Column {
                val accent = LocalAccent.current
                val secondary = LocalSecondaryAccent.current
                Row(
                    Modifier.fillMaxWidth()
                        .background(accent.darkBrand)
                        .readerScenery(accent.darkBrand, strength = 0.22f, placement = ScenePlacement.Header)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        if (supportsHighlights) "Bookmarks & notes" else "Bookmarks",
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ReaderSky(Modifier.size(20.dp))
                    if (canExport) {
                        OutlinedButton(
                            onClick = onExport,
                            modifier = Modifier.heightIn(min = 34.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, accent.lightBrand.copy(alpha = 0.36f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color.White.copy(alpha = 0.14f),
                                contentColor = Color.White,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text("Export", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                HorizontalDivider(color = accent.lightBrand.copy(alpha = 0.28f))
                if (supportsHighlights) {
                    Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) {
                        SegmentedTabs(
                            items = listOf(
                                SegmentedTabItem("Bookmarks", bookmarks.size.takeIf { it > 0 }),
                                SegmentedTabItem("Highlights", highlights.size.takeIf { it > 0 }),
                            ),
                            selectedIndex = if (activeTab == BookmarksTab.BOOKMARKS) 0 else 1,
                            onSelect = { activeTab = if (it == 0) BookmarksTab.BOOKMARKS else BookmarksTab.HIGHLIGHTS },
                        )
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))

                Column(
                    Modifier.weight(1f, fill = false).heightIn(max = contentHeight).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Keep the tabs anchored while switching, with only the active list composed.
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                        if (activeTab == BookmarksTab.BOOKMARKS) {
                            if (bookmarks.isEmpty()) {
                                Surface(
                                    Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = colors.surfaceContainer,
                                    border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
                                ) {
                                    Column(
                                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        AnimatedBookmarkIllustration(
                                            accent = accent,
                                            secondary = accent,
                                            modifier = Modifier.size(width = 104.dp, height = 72.dp),
                                        )
                                        Text(
                                            "No bookmarks yet.",
                                            color = colors.onSurface,
                                            style = MaterialTheme.typography.titleMedium,
                                            textAlign = TextAlign.Center,
                                        )
                                        Text(
                                            "Save your spot to return to any page or passage instantly.",
                                            color = colors.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(
                                    state = bookmarkScroll,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    items(bookmarks, key = { it.id }) { bookmark ->
                                        val rowShape = RoundedCornerShape(10.dp)
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .height(IntrinsicSize.Min)
                                                .clip(rowShape)
                                                .background(colors.surfaceContainer)
                                                .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), rowShape),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                Modifier
                                                    .width(3.dp)
                                                    .fillMaxHeight()
                                                    .background(colors.primary)
                                            )
                                            Text(
                                                bookmark.label,
                                                Modifier
                                                    .weight(1f)
                                                    .clickable { onOpen(bookmark) }
                                                    .padding(start = 12.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colors.onSurface,
                                            )
                                            TextButton(
                                                onClick = { onDelete(bookmark) },
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier
                                                    .padding(end = 4.dp)
                                                    .semantics {
                                                        contentDescription = "Remove bookmark for ${bookmark.label}"
                                                    },
                                            ) { Text("Remove", style = MaterialTheme.typography.labelLarge) }
                                        }
                                    }
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (hasNotes) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        HighlightFilterPill(
                                            label = "All (${highlights.size})",
                                            selected = !notesOnly,
                                            onClick = { notesOnly = false },
                                        )
                                        HighlightFilterPill(
                                            label = "With notes ($noteCount)",
                                            selected = notesOnly,
                                            onClick = { notesOnly = true },
                                        )
                                    }
                                }
                                if (visibleHighlights.isEmpty()) {
                                    Surface(
                                        Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        color = colors.surfaceContainer,
                                        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
                                    ) {
                                        Column(
                                            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            AnimatedHighlightIllustration(
                                                accent = accent,
                                                secondary = secondary,
                                                modifier = Modifier.size(width = 104.dp, height = 64.dp),
                                            )
                                            Text(
                                                "No highlights yet.",
                                                color = colors.onSurface,
                                                style = MaterialTheme.typography.titleMedium,
                                                textAlign = TextAlign.Center,
                                            )
                                            Text(
                                                "Touch and hold text on a page, then choose Highlight.",
                                                color = colors.onSurfaceVariant,
                                                style = MaterialTheme.typography.bodySmall,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    }
                                } else {
                                    LazyColumn(
                                        state = highlightScroll,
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
                        ScenicActionCard(
                            label = "Save this spot",
                            onClick = onSave,
                            modifier = Modifier.weight(1f),
                            busy = saving,
                        ) {
                            Icon(painterResource(R.drawable.bookmark_outline), null, Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HighlightFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val accent = LocalAccent.current
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier.tactileScale(interaction, 0.96f)
            .semantics { this.selected = selected },
        shape = shape,
        color = if (selected) accent.darkBrand else colors.surfaceContainer,
        contentColor = if (selected) Color.White else colors.onSurfaceVariant,
        border = BorderStroke(
            1.dp,
            if (selected) accent.lightBrand.copy(alpha = 0.42f) else colors.outlineVariant,
        ),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    val dark = LocalDarkAppearance.current
    val color = HighlightColor.fromName(highlight.color)
    val ink = color.inkColor(dark)
    val shape = RoundedCornerShape(12.dp)
    val hasNote = highlight.note.isNotBlank()
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(shape)
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), shape),
        ) {
            Box(Modifier.width(3.5.dp).fillMaxHeight().background(ink))
            Column(Modifier.weight(1f)) {
                Column(
                    Modifier.fillMaxWidth().clickable(onClick = onOpen)
                        .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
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
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif),
                        color = colors.onSurface,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (hasNote) {
                        val noteShape = RoundedCornerShape(8.dp)
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(noteShape)
                                .background(colors.surfaceContainerLow)
                                .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), noteShape),
                        ) {
                            Box(Modifier.width(2.dp).fillMaxHeight().background(ink.copy(alpha = 0.8f)))
                            Text(
                                highlight.note,
                                Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 7.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.4f))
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
                    ) { Text(if (hasNote) "Edit" else "Add note", style = MaterialTheme.typography.labelLarge) }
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
        if (hasNote) {
            Box(
                Modifier.align(Alignment.TopEnd)
                    .offset(x = (-1).dp, y = (-2.5).dp)
                    .size(6.dp)
                    .graphicsLayer { rotationZ = 45f }
                    .background(ink, RoundedCornerShape(1.dp))
                    .border(1.dp, colors.surfaceContainerLow, RoundedCornerShape(1.dp)),
            )
        }
    }
}
