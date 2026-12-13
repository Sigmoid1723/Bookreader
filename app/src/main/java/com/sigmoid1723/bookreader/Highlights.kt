package com.sigmoid1723.bookreader

import android.content.ContentResolver
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.RectF
import android.net.Uri
import android.os.Parcel
import android.os.Parcelable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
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
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.html.HtmlDecorationTemplate
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

internal enum class HighlightColor(
    val label: String,
    val swatch: Color,
    val tintColor: Int,
    private val lightInkArgb: Int,
    private val darkInkArgb: Int,
) {
    YELLOW(
        "Yellow",
        Color(0xFFF2C94C),
        AndroidColor.rgb(245, 200, 56),
        AndroidColor.rgb(196, 139, 14),
        AndroidColor.rgb(242, 201, 76),
    ),
    GREEN(
        "Green",
        Color(0xFF52C47A),
        AndroidColor.rgb(76, 190, 114),
        AndroidColor.rgb(38, 143, 78),
        AndroidColor.rgb(92, 209, 134),
    ),
    BLUE(
        "Blue",
        Color(0xFF5B9CF6),
        AndroidColor.rgb(86, 152, 246),
        AndroidColor.rgb(44, 111, 212),
        AndroidColor.rgb(107, 169, 255),
    ),
    PINK(
        "Pink",
        Color(0xFFEC729C),
        AndroidColor.rgb(236, 108, 152),
        AndroidColor.rgb(199, 66, 115),
        AndroidColor.rgb(243, 131, 171),
    ),
    PURPLE(
        "Purple",
        Color(0xFFA678F0),
        AndroidColor.rgb(164, 116, 240),
        AndroidColor.rgb(121, 74, 214),
        AndroidColor.rgb(181, 141, 247),
    );

    fun inkColor(dark: Boolean): Color = Color(inkArgb(dark))

    fun inkArgb(darkPage: Boolean): Int = if (darkPage) darkInkArgb else lightInkArgb

    fun lineArgb(darkPage: Boolean): Int {
        val base = inkArgb(darkPage)
        val alpha = if (darkPage) 142 else 118
        return AndroidColor.argb(alpha, AndroidColor.red(base), AndroidColor.green(base), AndroidColor.blue(base))
    }

    fun capArgb(darkPage: Boolean): Int {
        val base = inkArgb(darkPage)
        val alpha = if (darkPage) 218 else 198
        return AndroidColor.argb(alpha, AndroidColor.red(base), AndroidColor.green(base), AndroidColor.blue(base))
    }

    fun inkCss(darkPage: Boolean): String {
        val base = inkArgb(darkPage)
        return "rgb(${AndroidColor.red(base)}, ${AndroidColor.green(base)}, ${AndroidColor.blue(base)})"
    }

    fun lineCss(darkPage: Boolean): String {
        val base = inkArgb(darkPage)
        val alpha = if (darkPage) 0.56f else 0.46f
        return "rgba(${AndroidColor.red(base)}, ${AndroidColor.green(base)}, ${AndroidColor.blue(base)}, $alpha)"
    }

    fun capCss(darkPage: Boolean): String {
        val base = inkArgb(darkPage)
        val alpha = if (darkPage) 0.86f else 0.78f
        return "rgba(${AndroidColor.red(base)}, ${AndroidColor.green(base)}, ${AndroidColor.blue(base)}, $alpha)"
    }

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

internal data class EditorialHighlightStyle(
    val ink: Int,
    val line: Int,
    val cap: Int,
    val pageBackground: Int,
    val hasNote: Boolean,
) : Decoration.Style {
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeInt(ink)
        parcel.writeInt(line)
        parcel.writeInt(cap)
        parcel.writeInt(pageBackground)
        parcel.writeInt(if (hasNote) 1 else 0)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<EditorialHighlightStyle> {
        override fun createFromParcel(parcel: Parcel): EditorialHighlightStyle = EditorialHighlightStyle(
            ink = parcel.readInt(),
            line = parcel.readInt(),
            cap = parcel.readInt(),
            pageBackground = parcel.readInt(),
            hasNote = parcel.readInt() != 0,
        )

        override fun newArray(size: Int): Array<EditorialHighlightStyle?> = arrayOfNulls(size)
    }
}

private fun argbToCssRgba(argb: Int): String {
    val r = AndroidColor.red(argb)
    val g = AndroidColor.green(argb)
    val b = AndroidColor.blue(argb)
    val a = AndroidColor.alpha(argb) / 255f
    return if (a >= 0.999f) "rgb($r, $g, $b)" else String.format(Locale.US, "rgba(%d, %d, %d, %.3f)", r, g, b, a)
}

internal fun editorialHighlightTemplate(): HtmlDecorationTemplate = HtmlDecorationTemplate(
    layout = HtmlDecorationTemplate.Layout.BOXES,
    width = HtmlDecorationTemplate.Width.WRAP,
    element = { decoration ->
        val style = decoration.style as? EditorialHighlightStyle
        val noteClass = if (style?.hasNote == true) " br-hl-note" else ""
        val cssVars = if (style != null) {
            "--br-ink:${argbToCssRgba(style.ink)};" +
                "--br-line:${argbToCssRgba(style.line)};" +
                "--br-cap:${argbToCssRgba(style.cap)};" +
                "--br-page:${argbToCssRgba(style.pageBackground)};"
        } else {
            ""
        }
        "<div class=\"br-hl$noteClass\" style=\"$cssVars\"></div>"
    },
    stylesheet = """
        .br-hl {
            box-sizing: content-box !important;
            background: transparent !important;
            padding: 0 2px !important;
            margin: -1px 0 0 -2px !important;
            border: 0 solid var(--br-line) !important;
            border-top-width: 1px !important;
            border-bottom-width: 1px !important;
            border-radius: 0 !important;
        }
        .br-hl:first-child {
            border-left: 2.5px solid var(--br-ink) !important;
            margin-left: -4.5px !important;
            border-top-left-radius: 4px !important;
            border-bottom-left-radius: 4px !important;
        }
        .br-hl:last-child {
            border-right: 1.5px solid var(--br-cap) !important;
            border-top-right-radius: 4px !important;
            border-bottom-right-radius: 4px !important;
        }
        .br-hl.br-hl-note:last-child::after {
            content: "";
            position: absolute;
            top: -3px;
            right: -3px;
            width: 6px;
            height: 6px;
            background: var(--br-ink);
            border: 1px solid var(--br-page);
            border-radius: 1px;
            transform: rotate(45deg);
            box-sizing: border-box;
            pointer-events: none;
        }
        [data-writing-mode^="vertical"].br-hl {
            padding: 2px 0 !important;
            margin: -2px 0 0 -1px !important;
            border-top-width: 0 !important;
            border-bottom-width: 0 !important;
            border-left-width: 1px !important;
            border-right-width: 1px !important;
        }
        [data-writing-mode^="vertical"].br-hl:first-child {
            border-top: 2.5px solid var(--br-ink) !important;
            margin-top: -4.5px !important;
            margin-left: -1px !important;
            border-top-left-radius: 4px !important;
            border-top-right-radius: 4px !important;
            border-bottom-left-radius: 0 !important;
        }
        [data-writing-mode^="vertical"].br-hl:last-child {
            border-bottom: 1.5px solid var(--br-cap) !important;
            border-bottom-left-radius: 4px !important;
            border-bottom-right-radius: 4px !important;
            border-top-right-radius: 0 !important;
        }
    """.trimIndent(),
)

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
    val accent = LocalAccent.current
    val dark = LocalDarkAppearance.current
    val colors = MaterialTheme.colorScheme
    var selectedColor by remember(state) { mutableStateOf(state.initialColor) }
    var noteText by remember(state) { mutableStateOf(state.initialNote) }
    val isEditing = state.existing != null
    val cardShape = RoundedCornerShape(12.dp)
    val ink = selectedColor.inkColor(dark)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                .widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, accent.lightBrand.copy(alpha = if (dark) 0.28f else 0.42f)),
            shadowElevation = 14.dp,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth()
                        .background(accent.darkBrand)
                        .readerScenery(accent.darkBrand, strength = 0.24f, placement = ScenePlacement.Header)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        if (isEditing) "Edit highlight" else "Highlight & note",
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ReaderSky(Modifier.size(22.dp))
                    OutlinedButton(
                        onClick = { onCopyQuote(state.quote) },
                        modifier = Modifier.heightIn(min = 34.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, accent.lightBrand.copy(alpha = 0.36f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.White.copy(alpha = 0.14f),
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) { Text("Copy quote", style = MaterialTheme.typography.labelLarge) }
                }
                HorizontalDivider(color = accent.lightBrand.copy(alpha = 0.28f))
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(cardShape)
                                .background(colors.surfaceContainer)
                                .border(1.dp, ink.copy(alpha = if (dark) 0.52f else 0.42f), cardShape),
                        ) {
                            Box(
                                Modifier.width(3.5.dp).fillMaxHeight().background(ink),
                            )
                            Column(
                                Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 11.dp),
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
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif),
                                    color = colors.onSurface,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (noteText.isNotBlank()) {
                            Box(
                                Modifier.align(Alignment.TopEnd)
                                    .offset(x = (-1).dp, y = (-3).dp)
                                    .size(7.dp)
                                    .graphicsLayer { rotationZ = 45f }
                                    .background(ink, RoundedCornerShape(1.dp))
                                    .border(1.dp, colors.surfaceContainerLow, RoundedCornerShape(1.dp)),
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Highlight color",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.onSurfaceVariant,
                            )
                            Text(
                                selectedColor.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = ink,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (option in HighlightColor.entries) {
                                val active = option == selectedColor
                                val optionInk = option.inkColor(dark)
                                val interaction = remember(option) { MutableInteractionSource() }
                                Box(
                                    Modifier.size(40.dp)
                                        .tactileScale(interaction, 0.92f)
                                        .clip(CircleShape)
                                        .background(if (active) colors.surfaceContainerLow else colors.surfaceContainer)
                                        .border(
                                            width = if (active) 2.dp else 1.dp,
                                            color = if (active) optionInk else colors.outlineVariant,
                                            shape = CircleShape,
                                        )
                                        .selectable(
                                            selected = active,
                                            interactionSource = interaction,
                                            indication = ripple(bounded = true),
                                            role = Role.RadioButton,
                                            onClick = { selectedColor = option },
                                        )
                                        .semantics { contentDescription = "${option.label} highlight" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        Modifier.size(if (active) 28.dp else 26.dp)
                                            .clip(CircleShape)
                                            .background(option.swatch),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (active) {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp),
                                                tint = Color(0xFF101418),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("Note (optional)") },
                        placeholder = { Text("Write a thought or reminder…") },
                        minLines = 2,
                        maxLines = 6,
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = colors.surfaceContainer,
                            focusedContainerColor = colors.surfaceContainer,
                            unfocusedBorderColor = colors.outlineVariant,
                            focusedBorderColor = colors.primary,
                        ),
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("Cancel") }
                        TactilePrimaryButton(
                            onClick = { onSave(selectedColor, noteText.trim()) },
                            modifier = Modifier.widthIn(min = 96.dp),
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
    val accent = LocalAccent.current
    val dark = LocalDarkAppearance.current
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                .widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, accent.lightBrand.copy(alpha = if (dark) 0.28f else 0.42f)),
            shadowElevation = 14.dp,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth()
                        .background(accent.darkBrand)
                        .readerScenery(accent.darkBrand, strength = 0.22f, placement = ScenePlacement.Header)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Export notes",
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ReaderSky(Modifier.size(20.dp))
                }
                HorizontalDivider(color = accent.lightBrand.copy(alpha = 0.28f))
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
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
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) { Text("Cancel") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = { onCopyAll(selectedFormat) },
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("Copy all") }
                        TactilePrimaryButton(
                            onClick = { onExportFile(selectedFormat) },
                        ) { Text("Save file") }
                    }
                }
            }
        }
    }
}
