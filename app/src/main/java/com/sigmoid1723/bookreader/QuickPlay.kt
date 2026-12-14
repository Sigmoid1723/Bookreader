package com.sigmoid1723.bookreader

import android.content.SharedPreferences
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import org.json.JSONObject

internal data class QuickPlaySubtitle(
    val text: String,
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val isError: Boolean = false,
    val hasSavedSpot: Boolean = false,
)

internal object QuickPlayHelper {
    fun isQuickPlayable(book: Book): Boolean = book.format !in BookFormats.comics

    fun continueSubtitle(
        book: Book,
        speech: SpeechState,
        prefs: SharedPreferences,
    ): QuickPlaySubtitle {
        if (speech.bookId == book.id && speech.status != SpeechStatus.IDLE) {
            return when (speech.status) {
                SpeechStatus.LOADING, SpeechStatus.PREPARING -> QuickPlaySubtitle(
                    text = "Starting read-aloud…",
                    isActive = true,
                    isLoading = true,
                )
                SpeechStatus.ERROR -> QuickPlaySubtitle(
                    text = speech.message?.takeIf { it.isNotBlank() } ?: "Read-aloud unavailable",
                    isActive = true,
                    isError = true,
                )
                SpeechStatus.PLAYING -> {
                    val section = speech.sectionLabel?.takeIf { it.isNotBlank() }
                        ?: savedSectionLabel(book, prefs)
                    QuickPlaySubtitle(
                        text = if (section != null) "Playing · $section" else "Playing",
                        isActive = true,
                        isPlaying = true,
                        hasSavedSpot = true,
                    )
                }
                SpeechStatus.PAUSED, SpeechStatus.READY -> {
                    val section = speech.sectionLabel?.takeIf { it.isNotBlank() }
                        ?: savedSectionLabel(book, prefs)
                    QuickPlaySubtitle(
                        text = if (section != null) "Paused · $section" else "Paused",
                        isActive = true,
                        hasSavedSpot = true,
                    )
                }
                SpeechStatus.IDLE -> QuickPlaySubtitle("Start from beginning")
            }
        }

        val rawListening = prefs.getString(book.id, null)?.takeIf { it.isNotBlank() }
        if (rawListening != null) {
            val section = prefs.getString(ReadAloudPrefs.listeningSectionKey(book.id), null)
                ?.takeIf { it.isNotBlank() }
                ?: resolveListeningLocatorSection(book.format, rawListening)
            return QuickPlaySubtitle(
                text = if (section != null) "Continue · $section" else "Continue listening",
                hasSavedSpot = true,
            )
        }

        if (book.locator != null || (book.progress ?: 0.0) > 0.0) {
            val section = prefs.getString(ReadAloudPrefs.readingSectionKey(book.id), null)
                ?.takeIf { it.isNotBlank() }
                ?: resolveReadingLocatorSection(book)
            return QuickPlaySubtitle(
                text = if (section != null) "Continue · $section" else "Start from beginning",
                hasSavedSpot = section != null,
            )
        }

        return QuickPlaySubtitle("Start from beginning")
    }

    internal fun savedSectionLabel(book: Book, prefs: SharedPreferences): String? {
        val listeningCached = prefs.getString(ReadAloudPrefs.listeningSectionKey(book.id), null)
            ?.takeIf { it.isNotBlank() }
        if (listeningCached != null) return listeningCached
        val rawListening = prefs.getString(book.id, null)?.takeIf { it.isNotBlank() }
        if (rawListening != null) {
            resolveListeningLocatorSection(book.format, rawListening)?.let { return it }
        }
        val readingCached = prefs.getString(ReadAloudPrefs.readingSectionKey(book.id), null)
            ?.takeIf { it.isNotBlank() }
        if (readingCached != null) return readingCached
        return resolveReadingLocatorSection(book)
    }

    internal fun resolveListeningLocatorSection(format: String, raw: String): String? {
        val locator = SpeechResume.parseSavedLocator(raw) ?: return null
        if (format == "PDF") {
            return SpeechResume.pdfPage(locator)?.let { "Page $it" }
        }
        locator.title?.takeIf { it.isNotBlank() }?.let { return it }
        val pct = (locator.locations.totalProgression ?: locator.locations.progression)
            ?.let { (it.coerceIn(0.0, 1.0) * 100.0).roundToInt() }
        return pct?.let { "$it% listened" }
    }

    internal fun resolveReadingLocatorSection(book: Book): String? {
        if (book.format == "PDF") {
            val page = book.locator?.toIntOrNull()?.takeIf { it > 0 }
            if (page != null) return "Page $page"
        } else {
            val rawLocator = book.locator?.takeIf { it.isNotBlank() }
            if (rawLocator != null) {
                val title = runCatching {
                    JSONObject(rawLocator).optString("title").takeIf { it.isNotBlank() }
                }.getOrNull()
                if (title != null) return title
            }
        }
        val pct = book.progress?.takeIf { it > 0.0 }?.let { (it.coerceIn(0.0, 1.0) * 100.0).roundToInt() }
        return pct?.let { "$it% read" }
    }
}

@Composable
internal fun QuickPlayBanner(
    appearance: Appearance,
    playableCount: Int,
    activeBookTitle: String?,
    speechStatus: SpeechStatus,
) {
    val cardInk = Color(0xFFFAFBFD)
    val detail = appearance.secondary.lightBrand
    val mood = appearance.accent.mood()
    val emblem = BookIcons.accentEmblem(appearance.accent)
    val bannerShape = RoundedCornerShape(14.dp)
    val statusText = when {
        activeBookTitle != null && speechStatus == SpeechStatus.PLAYING -> "Listening to $activeBookTitle"
        activeBookTitle != null && (speechStatus == SpeechStatus.LOADING || speechStatus == SpeechStatus.PREPARING) ->
            "Starting $activeBookTitle…"
        activeBookTitle != null && (speechStatus == SpeechStatus.PAUSED || speechStatus == SpeechStatus.READY) ->
            "Paused · $activeBookTitle"
        else -> "Tap play to listen without opening."
    }
    Surface(
        shape = bannerShape,
        color = appearance.accent.darkBrand,
        contentColor = cardInk,
        border = BorderStroke(1.dp, appearance.accent.lightBrand.copy(alpha = 0.28f)),
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
    ) {
        Box(Modifier.fillMaxWidth()) {
            AnimatedHeroBackdrop(
                accent = appearance.accent,
                secondary = appearance.secondary,
                modifier = Modifier.matchParentSize(),
            )
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.28f))
                            .border(0.75.dp, detail.copy(alpha = 0.35f), CircleShape)
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(emblem, contentDescription = null, modifier = Modifier.size(12.dp), tint = mood.shimmerFoil)
                        Text(
                            "Quick play",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = detail,
                        )
                    }
                    Text(
                        if (playableCount == 1) "1 playable" else "$playableCount playable",
                        style = MaterialTheme.typography.labelSmall,
                        color = cardInk.copy(alpha = 0.85f),
                    )
                }
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = cardInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val QuickPlayRowShape = RoundedCornerShape(10.dp)
private val QuickPlayMenuShape = RoundedCornerShape(12.dp)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun QuickPlayBookRow(
    book: Book,
    subtitle: QuickPlaySubtitle,
    selectionMode: Boolean,
    isSelected: () -> Boolean,
    showRecent: Boolean,
    actionWidth: Dp,
    importing: Boolean,
    removing: Boolean,
    menuExpanded: Boolean,
    onOpen: (Book) -> Unit,
    onQuickPlay: (Book) -> Unit,
    onToggleSelection: (String) -> Unit,
    onToggleStar: (String, Boolean) -> Unit,
    onAddToLibrary: (Book) -> Unit,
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
    val isActiveRow = subtitle.isActive && !subtitle.isError
    val rowBg = when {
        selected -> colors.primaryContainer.copy(alpha = 0.40f)
        isActiveRow -> colors.primaryContainer.copy(alpha = 0.30f)
        else -> Color.Transparent
    }
    val rowBorder = when {
        selected -> BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f))
        isActiveRow -> BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f))
        else -> null
    }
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

    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(QuickPlayRowShape)
            .background(rowBg)
            .then(if (rowBorder != null) Modifier.border(rowBorder, QuickPlayRowShape) else Modifier)
            .then(rowAction)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(46.dp, 62.dp)
                .then(
                    if (isActiveRow) Modifier.border(1.5.dp, colors.primary, RoundedCornerShape(6.dp))
                    else Modifier
                ),
        ) {
            ShelfCover(book, Modifier.fillMaxSize())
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
            val subtitleColor = when {
                subtitle.isError -> colors.error
                subtitle.isActive || subtitle.hasSavedSpot -> colors.primary
                else -> colors.onSurfaceVariant
            }
            Row(
                Modifier.padding(top = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (subtitle.isPlaying) {
                    AnimatedAudioWave(
                        playing = true,
                        color = subtitleColor,
                        modifier = Modifier.size(width = 14.dp, height = 12.dp),
                    )
                } else {
                    Icon(
                        painterResource(R.drawable.speaker),
                        contentDescription = null,
                        tint = subtitleColor,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    subtitle.text,
                    color = subtitleColor,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (subtitle.isActive || subtitle.hasSavedSpot) FontWeight.SemiBold else FontWeight.Medium,
                    ),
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
                                    .background(colors.primary),
                            )
                        }
                        Text(
                            "${(pct * 100).roundToInt()}% read",
                            color = colors.primary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        if (selectionMode) {
            Box(
                Modifier.width(actionWidth).height(48.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Checkbox(checked = selected, onCheckedChange = null, enabled = !removing)
                }
            }
        } else {
            val playInteraction = remember { MutableInteractionSource() }
            val playFilled = subtitle.isActive && !subtitle.isLoading && !subtitle.isError
            val playDesc = when {
                subtitle.isLoading -> "Stop loading ${book.title}"
                subtitle.isPlaying -> "Pause ${book.title}"
                subtitle.isActive && !subtitle.isError -> "Resume ${book.title}"
                else -> "Play ${book.title}"
            }
            Row(
                Modifier.width(88.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                Surface(
                    onClick = { onQuickPlay(book) },
                    enabled = !importing,
                    interactionSource = playInteraction,
                    modifier = Modifier
                        .size(44.dp)
                        .tactileScale(playInteraction, 0.93f)
                        .semantics { contentDescription = playDesc },
                    shape = CircleShape,
                    color = if (playFilled) colors.primary else colors.primaryContainer,
                    contentColor = if (playFilled) colors.onPrimary else colors.onPrimaryContainer,
                    border = if (playFilled) null else BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (subtitle.isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = colors.primary,
                            )
                        } else if (subtitle.isPlaying) {
                            Icon(
                                painterResource(R.drawable.pause),
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                            )
                        } else {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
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
                            shape = QuickPlayMenuShape,
                            containerColor = colors.surfaceContainerLow,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                        ) {
                            if (showRecent) {
                                DropdownMenuItem(
                                    text = { Text("Add to library", style = MaterialTheme.typography.bodyMedium) },
                                    onClick = {
                                        onDismissMenu()
                                        onAddToLibrary(book)
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (book.starred) "Unstar" else "Star",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    },
                                    onClick = {
                                        onDismissMenu()
                                        onToggleStar(book.id, !book.starred)
                                    },
                                )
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
}

@Composable
internal fun NowPlayingMiniBar(
    speechState: SpeechState,
    activeBook: Book?,
    appearance: Appearance,
    onOpenActiveBook: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
    onDismissError: () -> Unit,
    onOpenSpeechSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bookId = speechState.bookId ?: return
    if (speechState.status == SpeechStatus.IDLE) return

    val colors = MaterialTheme.colorScheme
    val title = activeBook?.title ?: if (bookId == SAMPLE_BOOK_ID) "The Lion and the Mouse" else "Read aloud"

    if (speechState.status == SpeechStatus.ERROR) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, colors.error.copy(alpha = 0.6f)),
            shadowElevation = 4.dp,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        speechState.message ?: "Could not start read-aloud.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (speechState.needsVoiceSetup) {
                    TextButton(
                        onClick = onOpenSpeechSettings,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Speech settings", maxLines = 1)
                    }
                }
                IconButton(
                    onClick = onDismissError,
                    modifier = Modifier.size(36.dp).semantics {
                        contentDescription = "Dismiss read-aloud error"
                    },
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        return
    }

    val cardInk = Color(0xFFFAFBFD)
    val detail = appearance.secondary.lightBrand
    val isLoading = speechState.status == SpeechStatus.LOADING || speechState.status == SpeechStatus.PREPARING
    val isPlaying = speechState.status == SpeechStatus.PLAYING
    val section = speechState.sectionLabel?.takeIf { it.isNotBlank() }
    val statusLine = when {
        isLoading -> "Opening read-aloud…"
        isPlaying && section != null -> "Playing · $section"
        isPlaying -> "Playing"
        section != null -> "Paused · $section"
        else -> "Paused"
    }
    val interaction = remember { MutableInteractionSource() }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = appearance.accent.darkBrand,
        contentColor = cardInk,
        border = BorderStroke(1.dp, appearance.accent.lightBrand.copy(alpha = 0.28f)),
        shadowElevation = 5.dp,
        modifier = modifier
            .fillMaxWidth()
            .tactileScale(interaction, 0.985f),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(color = Color.White),
                    onClickLabel = "Open $title",
                    onClick = onOpenActiveBook,
                ),
        ) {
            AnimatedHeroBackdrop(
                accent = appearance.accent,
                secondary = appearance.secondary,
                modifier = Modifier.matchParentSize(),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (activeBook != null) {
                    ShelfCover(activeBook, Modifier.size(32.dp, 44.dp))
                } else {
                    Box(
                        Modifier
                            .size(32.dp, 44.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                            .border(0.75.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.speaker),
                            contentDescription = null,
                            tint = cardInk,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = cardInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (isPlaying) {
                            AnimatedAudioWave(
                                playing = true,
                                color = detail,
                                modifier = Modifier.size(width = 14.dp, height = 12.dp),
                            )
                        }
                        Text(
                            statusLine,
                            style = MaterialTheme.typography.labelMedium,
                            color = detail,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Surface(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(40.dp).semantics {
                        contentDescription = when {
                            isLoading -> "Stop loading read aloud"
                            isPlaying -> "Pause read aloud"
                            else -> "Resume read aloud"
                        }
                    },
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.18f),
                    contentColor = cardInk,
                    border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.28f)),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(17.dp),
                                strokeWidth = 2.dp,
                                color = cardInk,
                            )
                        } else if (isPlaying) {
                            Icon(
                                painterResource(R.drawable.pause),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onStop,
                    modifier = Modifier.size(40.dp).semantics {
                        contentDescription = "Stop read aloud"
                    },
                ) {
                    Icon(
                        painterResource(R.drawable.stop),
                        contentDescription = null,
                        tint = cardInk.copy(alpha = 0.9f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
