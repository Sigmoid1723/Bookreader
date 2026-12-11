package com.sigmoid1723.bookreader

import android.content.ContentResolver
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

internal enum class HighlightColor(
    val label: String,
    val swatch: Color,
    val tintColor: Int,
) {
    YELLOW("Yellow", Color(0xFFF2C94C), AndroidColor.rgb(245, 200, 56)),
    GREEN("Green", Color(0xFF52C47A), AndroidColor.rgb(76, 190, 114)),
    BLUE("Blue", Color(0xFF5B9CF6), AndroidColor.rgb(86, 152, 246)),
    PINK("Pink", Color(0xFFEC729C), AndroidColor.rgb(236, 108, 152)),
    PURPLE("Purple", Color(0xFFA678F0), AndroidColor.rgb(164, 116, 240));

    fun scrollFillCss(darkPage: Boolean): String {
        val alpha = if (darkPage) 0.34f else 0.36f
        return "rgba(${AndroidColor.red(tintColor)}, ${AndroidColor.green(tintColor)}, ${AndroidColor.blue(tintColor)}, $alpha)"
    }

    fun scrollNoteBorderCss(): String =
        "rgba(${AndroidColor.red(tintColor)}, ${AndroidColor.green(tintColor)}, ${AndroidColor.blue(tintColor)}, 0.9)"

    companion object {
        private const val PREF_KEY = "highlight_color"

        fun fromName(name: String?): HighlightColor =
            entries.firstOrNull { it.name == name } ?: YELLOW

        fun loadPreferred(context: Context): HighlightColor =
            fromName(Appearance.preferencesStore(context).getString(PREF_KEY, null))

        fun savePreferred(context: Context, color: HighlightColor) {
            Appearance.preferencesStore(context).edit().putString(PREF_KEY, color.name).apply()
        }
    }
}

@Entity(
    tableName = "highlights",
    foreignKeys = [ForeignKey(
        entity = Book::class,
        parentColumns = ["id"],
        childColumns = ["bookId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [
        Index(value = ["bookId"]),
        Index(value = ["bookId", "anchor"], unique = true),
    ],
)
data class Highlight(
    val bookId: String,
    val anchor: String,
    val href: String,
    val locator: String,
    val quote: String,
    val note: String = "",
    val color: String = HighlightColor.YELLOW.name,
    val chapter: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
)

internal data class HighlightEditorState(
    val existing: Highlight?,
    val bookId: String,
    val anchor: String,
    val href: String,
    val locator: String,
    val quote: String,
    val chapter: String,
    val initialColor: HighlightColor,
    val initialNote: String,
)

internal data class PdfHighlightGeometry(
    val highlight: Highlight,
    val page: Int,
    val rects: List<RectF>,
    val startOffset: Int,
) {
    fun boundingRect(): RectF? {
        if (rects.isEmpty()) return null
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        for (rect in rects) {
            if (rect.left < left) left = rect.left
            if (rect.top < top) top = rect.top
            if (rect.right > right) right = rect.right
            if (rect.bottom > bottom) bottom = rect.bottom
        }
        return RectF(left, top, right, bottom)
    }
}

internal object PdfHighlights {
    private const val TOUCH_SLOP = 0.008f

    fun anchorFor(page: Int, range: IntRange): String =
        JSONArray(listOf("pdf", page, range.first, range.last)).toString()

    fun hrefFor(page: Int): String = "page-$page"

    fun chapterLabel(page: Int): String = "Page $page"

    fun locatorJson(selection: PdfTextSelection): String {
        val rectsArray = JSONArray()
        for (rect in selection.rects) {
            rectsArray.put(
                JSONArray().apply {
                    put(roundCoord(rect.left))
                    put(roundCoord(rect.top))
                    put(roundCoord(rect.right))
                    put(roundCoord(rect.bottom))
                }
            )
        }
        return JSONObject().apply {
            put("type", "application/pdf")
            put("href", hrefFor(selection.page))
            put("locations", JSONObject().apply {
                put("position", selection.page)
                put("highlightStart", selection.range.first)
                put("highlightEnd", selection.range.last)
                put("pdfRects", rectsArray)
            })
            put("text", JSONObject().apply {
                put("highlight", selection.text)
            })
        }.toString()
    }

    fun pageOf(highlight: Highlight): Int? {
        val json = runCatching { JSONObject(highlight.locator) }.getOrNull()
        val pos = json?.optJSONObject("locations")?.optInt("position", -1) ?: -1
        if (pos > 0) return pos
        return highlight.href.removePrefix("page-").toIntOrNull()?.takeIf { it > 0 }
    }

    fun parse(highlight: Highlight): PdfHighlightGeometry? {
        val json = runCatching { JSONObject(highlight.locator) }.getOrNull() ?: return null
        val locations = json.optJSONObject("locations") ?: return null
        val page = locations.optInt("position", -1).takeIf { it > 0 }
            ?: highlight.href.removePrefix("page-").toIntOrNull()?.takeIf { it > 0 }
            ?: return null
        val startOffset = locations.optInt("highlightStart", 0).coerceAtLeast(0)
        val rectsJson = locations.optJSONArray("pdfRects")
        val rects = mutableListOf<RectF>()
        if (rectsJson != null) {
            for (i in 0 until rectsJson.length()) {
                val r = rectsJson.optJSONArray(i) ?: continue
                if (r.length() < 4) continue
                val left = r.optDouble(0, Double.NaN).toFloat()
                val top = r.optDouble(1, Double.NaN).toFloat()
                val right = r.optDouble(2, Double.NaN).toFloat()
                val bottom = r.optDouble(3, Double.NaN).toFloat()
                if (left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() && right > left && bottom > top) {
                    rects += RectF(left, top, right, bottom)
                }
            }
        }
        return PdfHighlightGeometry(highlight, page, rects, startOffset)
    }

    fun groupByPage(highlights: List<Highlight>): Map<Int, List<PdfHighlightGeometry>> {
        if (highlights.isEmpty()) return emptyMap()
        val grouped = HashMap<Int, MutableList<PdfHighlightGeometry>>()
        for (item in highlights) {
            val geo = parse(item) ?: continue
            grouped.getOrPut(geo.page) { mutableListOf() }.add(geo)
        }
        return grouped
    }

    fun hitTest(pageHighlights: List<PdfHighlightGeometry>, x: Float, y: Float): Highlight? {
        if (pageHighlights.isEmpty()) return null
        var best: Highlight? = null
        var bestArea = Float.POSITIVE_INFINITY
        for (geo in pageHighlights) {
            val hit = geo.rects.any { rect ->
                x in (rect.left - TOUCH_SLOP)..(rect.right + TOUCH_SLOP) &&
                    y in (rect.top - TOUCH_SLOP)..(rect.bottom + TOUCH_SLOP)
            }
            if (hit) {
                val area = geo.rects.sumOf { ((it.right - it.left) * (it.bottom - it.top)).toDouble() }.toFloat()
                if (area < bestArea) {
                    bestArea = area
                    best = geo.highlight
                }
            }
        }
        return best
    }

    private fun roundCoord(value: Float): Double =
        (value.coerceIn(0f, 1f) * 100_000.0).roundToInt() / 100_000.0
}

internal enum class ExportFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
    val description: String,
) {
    MARKDOWN("Markdown (.md)", "md", "text/markdown", "Formatted headings, quotes, and notes"),
    PLAIN_TEXT("Plain text (.txt)", "txt", "text/plain", "Clean plain text for any editor"),
}

internal object NotesExporter {
    private val DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US).withZone(ZoneId.systemDefault())
    private val INVALID_FILE_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+")
    private val MULTI_SPACE = Regex("\\s+")

    // Instrumentation can intercept the SAF file picker while still writing the real exported content.
    internal var exportLauncherOverride: ((ExportFormat, String, String) -> Unit)? = null

    fun sortForReadingOrder(highlights: List<Highlight>, publication: Publication?): List<Highlight> {
        if (highlights.size <= 1) return highlights
        if (publication == null) {
            return highlights.sortedWith(
                compareBy<Highlight>(
                    { PdfHighlights.pageOf(it) ?: Int.MAX_VALUE },
                    { h ->
                        val json = runCatching { JSONObject(h.locator) }.getOrNull()
                        val start = json?.optJSONObject("locations")?.optInt("highlightStart", -1) ?: -1
                        if (start >= 0) start else Int.MAX_VALUE
                    },
                    { h -> PdfHighlights.parse(h)?.rects?.minOfOrNull { it.top } ?: Float.MAX_VALUE },
                    { it.createdAt },
                    { it.id },
                )
            )
        }
        val spineIndex = publication.readingOrder.mapIndexed { index, link ->
            link.url().removeFragment().toString() to index
        }.toMap()
        return highlights.sortedWith(
            compareBy<Highlight>(
                { h ->
                    spineIndex[h.href] ?: publication.readingOrder.indexOfFirst { link ->
                        runCatching {
                            val locator = Locator.fromJSON(JSONObject(h.locator))
                            locator != null && link.url().removeFragment().isEquivalent(locator.href.removeFragment())
                        }.getOrDefault(false)
                    }.takeIf { it >= 0 } ?: Int.MAX_VALUE
                },
                { h ->
                    val json = runCatching { JSONObject(h.locator) }.getOrNull()
                    val locations = json?.optJSONObject("locations")
                    val start = locations?.optInt("highlightStart", -1) ?: -1
                    if (start >= 0) start else Int.MAX_VALUE
                },
                { h ->
                    val json = runCatching { JSONObject(h.locator) }.getOrNull()
                    json?.optJSONObject("locations")?.optDouble("progression", 0.0) ?: 0.0
                },
                { it.createdAt },
                { it.id },
            )
        )
    }

    fun suggestedFileName(bookTitle: String, format: ExportFormat): String {
        val cleaned = bookTitle
            .replace(INVALID_FILE_CHARS, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
            .replace(' ', '-')
            .trim('-')
            .take(64)
            .ifEmpty { "book" }
        return "$cleaned-notes.${format.extension}"
    }

    fun format(
        format: ExportFormat,
        book: Book,
        highlights: List<Highlight>,
        bookmarks: List<Bookmark>,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String = when (format) {
        ExportFormat.MARKDOWN -> formatMarkdown(book, highlights, bookmarks, exportedAtMs)
        ExportFormat.PLAIN_TEXT -> formatPlainText(book, highlights, bookmarks, exportedAtMs)
    }

    fun formatMarkdown(
        book: Book,
        highlights: List<Highlight>,
        bookmarks: List<Bookmark>,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String = buildString {
        append("# ").append(book.title.trim().ifEmpty { "Untitled" }).append('\n')
        if (book.author.isNotBlank()) {
            append('*').append(book.author.trim()).append("*\n")
        }
        append('\n')
        append(summaryLine(highlights, bookmarks, exportedAtMs)).append('\n')

        if (highlights.isNotEmpty()) {
            append("\n## Highlights & Notes\n")
            var lastChapter: String? = null
            highlights.forEachIndexed { index, item ->
                val chapter = item.chapter.trim()
                if (chapter.isNotEmpty() && chapter != lastChapter) {
                    append("\n### ").append(chapter).append('\n')
                    lastChapter = chapter
                } else if (index > 0) {
                    append("\n---\n")
                }
                append('\n')
                for (line in item.quote.trim().lines()) {
                    append("> ").append(line.trimEnd()).append('\n')
                }
                append('\n')
                val colorLabel = HighlightColor.fromName(item.color).label
                append("- **Color:** ").append(colorLabel).append('\n')
                val note = item.note.trim()
                if (note.isNotEmpty()) {
                    val noteLines = note.lines()
                    append("- **Note:** ").append(noteLines.first()).append('\n')
                    for (extra in noteLines.drop(1)) {
                        append("  ").append(extra).append('\n')
                    }
                }
            }
        }

        if (bookmarks.isNotEmpty()) {
            append("\n## Bookmarks\n\n")
            for (bookmark in bookmarks) {
                append("- ").append(bookmark.label.trim()).append('\n')
            }
        }
    }

    fun formatPlainText(
        book: Book,
        highlights: List<Highlight>,
        bookmarks: List<Bookmark>,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String = buildString {
        append(book.title.trim().ifEmpty { "Untitled" }).append('\n')
        if (book.author.isNotBlank()) {
            append(book.author.trim()).append('\n')
        }
        append(summaryLine(highlights, bookmarks, exportedAtMs)).append('\n')

        if (highlights.isNotEmpty()) {
            append("\nHIGHLIGHTS & NOTES\n")
            append("==================\n")
            for (item in highlights) {
                append('\n')
                val chapter = item.chapter.trim()
                if (chapter.isNotEmpty()) {
                    append('[').append(chapter).append("]\n")
                }
                append('"').append(item.quote.trim()).append("\"\n")
                append("Color: ").append(HighlightColor.fromName(item.color).label).append('\n')
                val note = item.note.trim()
                if (note.isNotEmpty()) {
                    append("Note: ").append(note).append('\n')
                }
            }
        }

        if (bookmarks.isNotEmpty()) {
            append("\nBOOKMARKS\n")
            append("=========\n\n")
            for (bookmark in bookmarks) {
                append("- ").append(bookmark.label.trim()).append('\n')
            }
        }
    }

    private fun summaryLine(highlights: List<Highlight>, bookmarks: List<Bookmark>, exportedAtMs: Long): String {
        val date = DATE_FORMATTER.format(Instant.ofEpochMilli(exportedAtMs))
        val parts = buildList {
            add("Exported from Bookreader")
            add(date)
            if (highlights.isNotEmpty()) {
                val hWord = if (highlights.size == 1) "highlight" else "highlights"
                val notesCount = highlights.count { it.note.isNotBlank() }
                if (notesCount > 0) {
                    val nWord = if (notesCount == 1) "note" else "notes"
                    add("${highlights.size} $hWord ($notesCount $nWord)")
                } else {
                    add("${highlights.size} $hWord")
                }
            }
            if (bookmarks.isNotEmpty()) {
                val bWord = if (bookmarks.size == 1) "bookmark" else "bookmarks"
                add("${bookmarks.size} $bWord")
            }
        }
        return parts.joinToString(" · ")
    }

    fun writeToUri(resolver: ContentResolver, uri: Uri, content: String): Result<Unit> = runCatching {
        val stream = resolver.openOutputStream(uri, "wt")
            ?: resolver.openOutputStream(uri)
            ?: throw IOException("Could not open the chosen file.")
        stream.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
    }
}

@Composable
internal fun HighlightEditorDialog(
    state: HighlightEditorState,
    onSave: (color: HighlightColor, note: String) -> Unit,
    onDelete: (() -> Unit)?,
    onCopyQuote: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var selectedColor by remember(state) { mutableStateOf(state.initialColor) }
    var noteText by remember(state) { mutableStateOf(state.initialNote) }
    val isEditing = state.existing != null
    val cardShape = RoundedCornerShape(12.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                .widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outlineVariant),
            shadowElevation = 12.dp,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (isEditing) "Edit highlight" else "Highlight & note",
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                    )
                    TextButton(
                        onClick = { onCopyQuote(state.quote) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) { Text("Copy quote", style = MaterialTheme.typography.labelLarge) }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(cardShape)
                            .background(selectedColor.swatch.copy(alpha = 0.16f))
                            .border(1.dp, selectedColor.swatch.copy(alpha = 0.45f), cardShape),
                    ) {
                        Box(
                            Modifier.width(4.dp).fillMaxHeight().background(selectedColor.swatch),
                        )
                        Column(
                            Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (state.chapter.isNotBlank()) {
                                Text(
                                    state.chapter,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                state.quote,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurface,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Highlight color",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurfaceVariant,
                        )
                        Row(
                            Modifier.fillMaxWidth().selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (option in HighlightColor.entries) {
                                val active = option == selectedColor
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape)
                                        .background(option.swatch)
                                        .border(
                                            width = if (active) 2.5.dp else 1.dp,
                                            color = if (active) colors.onSurface else colors.outline.copy(alpha = 0.4f),
                                            shape = CircleShape,
                                        )
                                        .selectable(
                                            selected = active,
                                            role = Role.RadioButton,
                                            onClick = { selectedColor = option },
                                        )
                                        .semantics { contentDescription = "${option.label} highlight" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (active) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = Color(0xFF101418),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                        shape = RoundedCornerShape(10.dp),
                        label = { Text("Note (optional)") },
                        placeholder = { Text("Write a thought or reminder…") },
                        minLines = 2,
                        maxLines = 6,
                    )
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isEditing && onDelete != null) {
                        TextButton(
                            onClick = onDelete,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                        ) { Text("Delete") }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("Cancel") }
                        Button(
                            onClick = { onSave(selectedColor, noteText.trim()) },
                            modifier = Modifier.widthIn(min = 92.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("Save") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExportNotesDialog(
    highlightCount: Int,
    noteCount: Int,
    bookmarkCount: Int,
    onExportFile: (ExportFormat) -> Unit,
    onCopyAll: (ExportFormat) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var selectedFormat by remember { mutableStateOf(ExportFormat.MARKDOWN) }
    val itemShape = RoundedCornerShape(10.dp)

    val summary = buildList {
        if (highlightCount > 0) {
            val h = if (highlightCount == 1) "1 highlight" else "$highlightCount highlights"
            if (noteCount > 0) {
                val n = if (noteCount == 1) "1 note" else "$noteCount notes"
                add("$h ($n)")
            } else {
                add(h)
            }
        }
        if (bookmarkCount > 0) {
            add(if (bookmarkCount == 1) "1 bookmark" else "$bookmarkCount bookmarks")
        }
    }.joinToString(" · ")

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = { Text("Export notes", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (summary.isNotEmpty()) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (format in ExportFormat.entries) {
                        val active = format == selectedFormat
                        Row(
                            Modifier.fillMaxWidth().clip(itemShape)
                                .background(if (active) colors.primaryContainer else colors.surfaceContainer)
                                .border(
                                    if (active) 1.5.dp else 1.dp,
                                    if (active) colors.primary else colors.outlineVariant.copy(alpha = 0.7f),
                                    itemShape,
                                )
                                .selectable(active, role = Role.RadioButton, onClick = { selectedFormat = format })
                                .semantics { selected = active }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(selected = active, onClick = null)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    format.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (active) colors.onPrimaryContainer else colors.onSurface,
                                )
                                Text(
                                    format.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onCopyAll(selectedFormat) },
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Copy all") }
                Button(
                    onClick = { onExportFile(selectedFormat) },
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Save file") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) { Text("Cancel") }
        },
    )
}
