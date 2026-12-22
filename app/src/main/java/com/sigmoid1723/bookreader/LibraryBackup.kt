package com.sigmoid1723.bookreader

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class BackupStats(
    val books: Int,
    val booksWithFiles: Int,
    val bookFilesBytes: Long,
    val shelves: Int,
    val bookmarks: Int,
    val highlights: Int,
)

internal data class BackupExportResult(
    val books: Int,
    val bookFiles: Int,
    val shelves: Int,
    val bookmarks: Int,
    val highlights: Int,
    val bytesWritten: Long,
)

internal data class BackupPreview(
    val schemaVersion: Int,
    val appVersion: String,
    val exportedAt: Long,
    val includesBookFiles: Boolean,
    val books: Int,
    val includedBookFiles: Int,
    val shelves: Int,
    val bookmarks: Int,
    val highlights: Int,
    val hasPreferences: Boolean,
)

internal data class BackupRestoreResult(
    val booksOnShelf: Int,
    val booksWaitingForFiles: Int,
    val bookFilesRestored: Int,
    val shelves: Int,
    val bookmarks: Int,
    val highlights: Int,
    val preferencesRestored: Boolean,
    val restoredAppearance: Appearance?,
    val restoredSort: LibrarySort?,
)

internal object LibraryBackup {
    internal const val SCHEMA_VERSION = 1
    internal const val MANIFEST_ENTRY = "manifest.json"
    internal const val BOOKS_PREFIX = "books/"
    internal const val ZIP_MIME_TYPE = "application/zip"
    internal val RESTORE_MIME_TYPES = arrayOf(
        "application/zip",
        "application/x-zip-compressed",
        "application/octet-stream",
    )

    private const val COPY_BUFFER_BYTES = 64 * 1024
    private const val MAX_MANIFEST_BYTES = 16L * 1024L * 1024L
    private const val MAX_BOOK_FILE_BYTES = 512L * 1024L * 1024L
    private const val PLAYBACK_X = "floating_playback_x"
    private const val PLAYBACK_Y = "floating_playback_y"

    private val VALID_BOOK_ID = Regex("^[a-zA-Z0-9_-]{1,128}$")
    private val SHA256_HEX = Regex("^[0-9a-f]{64}$")
    private val FILE_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US).withZone(ZoneId.systemDefault())
    private val DISPLAY_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US).withZone(ZoneId.systemDefault())

    // Instrumentation can supply local file URIs without invoking the external SAF DocumentsUI picker.
    internal var exportDestinationOverride: ((suggestedFileName: String, includeBookFiles: Boolean) -> Uri?)? = null
    internal var importSourceOverride: (() -> Uri?)? = null

    fun suggestedFileName(exportedAtMs: Long = System.currentTimeMillis()): String {
        val date = FILE_DATE_FORMATTER.format(Instant.ofEpochMilli(exportedAtMs))
        return "bookreader-backup-$date.zip"
    }

    fun formatExportDate(exportedAtMs: Long): String =
        if (exportedAtMs > 0L) DISPLAY_DATE_FORMATTER.format(Instant.ofEpochMilli(exportedAtMs)) else "Unknown date"

    suspend fun collectStats(library: Library): BackupStats = withContext(Dispatchers.IO) {
        val activeBooks = library.books.allActiveBooks()
        val activeIds = activeBooks.mapTo(HashSet()) { it.id }
        var filesCount = 0
        var totalBytes = 0L
        for (book in activeBooks) {
            val file = library.file(book)
            if (file.isFile) {
                filesCount += 1
                totalBytes += file.length()
            }
        }
        val shelves = library.books.allShelves()
        val bookmarks = library.books.allBookmarks().count { it.bookId in activeIds }
        val highlights = library.books.allHighlights().count { it.bookId in activeIds }
        BackupStats(
            books = activeBooks.size,
            booksWithFiles = filesCount,
            bookFilesBytes = totalBytes,
            shelves = shelves.size,
            bookmarks = bookmarks,
            highlights = highlights,
        )
    }

    suspend fun exportBackup(
        context: Context,
        library: Library,
        destinationUri: Uri,
        includeBookFiles: Boolean,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): BackupExportResult = withContext(Dispatchers.IO) {
        val snapshot = library.withShelfLock {
            val activeBooks = library.books.allActiveBooks()
            val activeIds = activeBooks.mapTo(HashSet()) { it.id }
            val shelves = library.books.allShelves()
            val shelfById = shelves.associateBy { it.id }
            val bookShelves = library.books.allBookShelves()
                .filter { it.bookId in activeIds && it.shelfId in shelfById }
            val bookmarks = library.books.allBookmarks().filter { it.bookId in activeIds }
            val highlights = library.books.allHighlights().filter { it.bookId in activeIds }
            val characters = library.books.allCharacters().filter { it.bookId in activeIds }
            ExportSnapshot(activeBooks, shelves, shelfById, bookShelves, bookmarks, highlights, characters)
        }

        val readAloudPrefs = ReadAloudService.settings(context)
        val libraryPrefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
        val appearance = Appearance.load(context)
        val highlightColor = HighlightColor.loadPreferred(context)
        val sort = LibrarySort.entries.find { it.name == libraryPrefs.getString("sort", null) }
            ?: LibrarySort.LAST_READ

        val bookFilesToWrite = mutableListOf<Pair<String, File>>()
        val booksJson = JSONArray()
        for (book in snapshot.books) {
            val file = library.file(book)
            val entryName = if (includeBookFiles && file.isFile) {
                "$BOOKS_PREFIX${book.id}.${book.format.lowercase(Locale.US)}".also {
                    bookFilesToWrite += it to file
                }
            } else {
                null
            }
            booksJson.put(JSONObject().apply {
                put("id", book.id)
                put("title", book.title)
                put("author", book.author)
                put("format", book.format)
                put("added", book.added)
                if (book.locator != null) put("locator", book.locator)
                if (book.progress != null) put("progress", book.progress)
                put("starred", book.starred)
                if (book.lastReadAt != null) put("lastReadAt", book.lastReadAt)
                put("imported", book.imported)
                if (book.readingStatus != null) put("readingStatus", book.readingStatus)
                readAloudPrefs.getString(book.id, null)?.let { put("listeningLocator", it) }
                readAloudPrefs.getString(speechVoiceKey(book.id), null)?.let { put("voice", it) }
                if (entryName != null) put("fileEntry", entryName)
            })
        }

        val shelvesJson = JSONArray()
        for (shelf in snapshot.shelves) {
            shelvesJson.put(JSONObject().apply {
                put("name", shelf.name)
                put("createdAt", shelf.createdAt)
            })
        }

        val bookShelvesJson = JSONArray()
        for (entry in snapshot.bookShelves) {
            val shelfName = snapshot.shelfById[entry.shelfId]?.name ?: continue
            bookShelvesJson.put(JSONObject().apply {
                put("bookId", entry.bookId)
                put("shelfName", shelfName)
                put("addedAt", entry.addedAt)
            })
        }

        val bookmarksJson = JSONArray()
        for (bookmark in snapshot.bookmarks) {
            bookmarksJson.put(JSONObject().apply {
                put("bookId", bookmark.bookId)
                put("anchor", bookmark.anchor)
                put("locator", bookmark.locator)
                put("label", bookmark.label)
            })
        }

        val highlightsJson = JSONArray()
        for (highlight in snapshot.highlights) {
            highlightsJson.put(JSONObject().apply {
                put("bookId", highlight.bookId)
                put("anchor", highlight.anchor)
                put("href", highlight.href)
                put("locator", highlight.locator)
                put("quote", highlight.quote)
                put("note", highlight.note)
                put("color", highlight.color)
                put("chapter", highlight.chapter)
                put("createdAt", highlight.createdAt)
                put("updatedAt", highlight.updatedAt)
            })
        }

        val charactersJson = JSONArray()
        for (character in snapshot.characters) {
            charactersJson.put(JSONObject().apply {
                put("bookId", character.bookId)
                put("canonicalKey", character.canonicalKey)
                put("displayName", character.displayName)
                put("aliases", character.aliases)
                put("genderHint", character.genderHint)
                put("dialogueCount", character.dialogueCount)
                if (character.voicePreference != null) put("voicePreference", character.voicePreference)
                put("pitchShift", character.pitchShift.toDouble())
            })
        }

        val preferencesJson = JSONObject().apply {
            put("appearance", JSONObject().apply {
                put("size", appearance.percent)
                put("theme", appearance.theme.name)
                put("invertPdfColors", appearance.invertPdfColors)
                put("textMode", appearance.textMode.name)
                put("pdfMode", appearance.pdfMode.name)
                put("accent", appearance.accent.name)
                put("secondary", appearance.secondary.name)
                put("font", appearance.font.name)
                if (appearance.customFontId != null) put("customFontId", appearance.customFontId)
                put("lineSpacing", appearance.lineSpacing.name)
                put("pageMargins", appearance.pageMargins.name)
                put("pageTone", appearance.pageTone.name)
                put("highlightColor", highlightColor.name)
            })
            put("library", JSONObject().apply {
                put("sort", sort.name)
            })
            put("readAloud", JSONObject().apply {
                put("speed", SpeechSpeed.sanitize(readAloudPrefs.getFloat("speed", SpeechSpeed.DEFAULT)).toDouble())
                put("sleepFadeOut", ReadAloudPrefs.isSleepFadeOutEnabled(context))
                put("smartResume", ReadAloudPrefs.isSmartResumeEnabled(context))
                if (readAloudPrefs.contains(PLAYBACK_X) && readAloudPrefs.contains(PLAYBACK_Y)) {
                    put("floatingPlaybackX", readAloudPrefs.getFloat(PLAYBACK_X, 0f).toDouble())
                    put("floatingPlaybackY", readAloudPrefs.getFloat(PLAYBACK_Y, 0f).toDouble())
                }
            })
        }

        val appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")

        val manifest = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("appVersion", appVersion)
            put("exportedAt", exportedAtMs)
            put("includesBookFiles", bookFilesToWrite.isNotEmpty())
            put("summary", JSONObject().apply {
                put("books", snapshot.books.size)
                put("includedBookFiles", bookFilesToWrite.size)
                put("shelves", snapshot.shelves.size)
                put("bookmarks", snapshot.bookmarks.size)
                put("highlights", snapshot.highlights.size)
            })
            put("books", booksJson)
            put("shelves", shelvesJson)
            put("bookShelves", bookShelvesJson)
            put("bookmarks", bookmarksJson)
            put("highlights", highlightsJson)
            if (charactersJson.length() > 0) put("characters", charactersJson)
            put("preferences", preferencesJson)
        }

        val manifestBytes = manifest.toString(2).toByteArray(Charsets.UTF_8)
        val rawOutput = context.contentResolver.openOutputStream(destinationUri, "wt")
            ?: context.contentResolver.openOutputStream(destinationUri)
            ?: throw IOException("Could not open the selected backup location for writing.")

        val counter = CountingOutputStream(BufferedOutputStream(rawOutput, COPY_BUFFER_BYTES))
        ZipOutputStream(counter).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifestBytes)
            zip.closeEntry()

            val buffer = ByteArray(COPY_BUFFER_BYTES)
            for ((entryName, file) in bookFilesToWrite) {
                if (!file.isFile) continue
                zip.putNextEntry(ZipEntry(entryName))
                file.inputStream().use { source ->
                    while (true) {
                        val read = source.read(buffer)
                        if (read <= 0) break
                        zip.write(buffer, 0, read)
                    }
                }
                zip.closeEntry()
            }
            zip.finish()
        }

        BackupExportResult(
            books = snapshot.books.size,
            bookFiles = bookFilesToWrite.size,
            shelves = snapshot.shelves.size,
            bookmarks = snapshot.bookmarks.size,
            highlights = snapshot.highlights.size,
            bytesWritten = counter.bytesWritten,
        )
    }

    suspend fun inspectBackup(context: Context, sourceUri: Uri): BackupPreview = withContext(Dispatchers.IO) {
        val (parsed, actualBookEntries) = readManifestAndEntryNames(context, sourceUri)
        val matchedFiles = parsed.books.count { book ->
            val expected = expectedFileEntry(book)
            expected != null && expected in actualBookEntries
        }
        BackupPreview(
            schemaVersion = parsed.schemaVersion,
            appVersion = parsed.appVersion,
            exportedAt = parsed.exportedAt,
            includesBookFiles = matchedFiles > 0,
            books = parsed.books.size,
            includedBookFiles = matchedFiles,
            shelves = parsed.shelves.size,
            bookmarks = parsed.bookmarks.size,
            highlights = parsed.highlights.size,
            hasPreferences = parsed.preferences != null,
        )
    }

    suspend fun restoreBackup(
        context: Context,
        library: Library,
        sourceUri: Uri,
        restorePreferences: Boolean = true,
    ): BackupRestoreResult = withContext(Dispatchers.IO) {
        val (parsed, actualBookEntries) = readManifestAndEntryNames(context, sourceUri)

        // Build map of expected book file entries that are actually in the archive and not yet on disk.
        val booksToExtract = LinkedHashMap<String, BackupBook>()
        for (book in parsed.books) {
            val expected = expectedFileEntry(book) ?: continue
            if (expected in actualBookEntries) {
                val target = library.file(book.toBookEntity(removed = false))
                if (!target.isFile) {
                    booksToExtract[expected] = book
                }
            }
        }

        val booksDir = library.booksDirectory()
        val stagedFiles = LinkedHashMap<BackupBook, File>()
        try {
            if (booksToExtract.isNotEmpty()) {
                booksDir.mkdirs()
                val input = context.contentResolver.openInputStream(sourceUri)
                    ?: throw IOException("Could not open the selected backup file.")
                ZipInputStream(BufferedInputStream(input, COPY_BUFFER_BYTES)).use { zip ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val book = booksToExtract[entry.name]
                        if (book != null && !entry.isDirectory && book !in stagedFiles) {
                            val temp = File.createTempFile("restore-", ".tmp", booksDir)
                            var success = false
                            try {
                                val digest = MessageDigest.getInstance("SHA-256")
                                val digestStream = DigestInputStream(zip, digest)
                                var total = 0L
                                temp.outputStream().use { out ->
                                    while (true) {
                                        val read = digestStream.read(buffer)
                                        if (read <= 0) break
                                        total += read
                                        if (total > MAX_BOOK_FILE_BYTES) {
                                            throw IOException("Backup file “${book.title}” exceeds the maximum supported size.")
                                        }
                                        out.write(buffer, 0, read)
                                    }
                                }
                                if (SHA256_HEX.matches(book.id)) {
                                    val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                                    if (actualHash != book.id) {
                                        throw IOException("Backup is damaged (checksum mismatch for “${book.title}”).")
                                    }
                                }
                                stagedFiles[book] = temp
                                success = true
                            } finally {
                                if (!success) temp.delete()
                            }
                        }
                        zip.closeEntry()
                    }
                }
            }

            var booksOnShelf = 0
            var booksWaitingForFiles = 0
            var bookFilesRestored = 0
            var restoredShelvesCount = 0
            var restoredBookmarksCount = 0
            var restoredHighlightsCount = 0

            library.withShelfLock {
                // Move verified book files into place first (content-addressed, immutable).
                for ((book, temp) in stagedFiles) {
                    val target = library.file(book.toBookEntity(removed = false))
                    if (target.isFile) {
                        temp.delete()
                    } else {
                        if (!temp.renameTo(target)) {
                            throw IOException("Could not save restored file for “${book.title}”.")
                        }
                        library.recordFileSize(book.id, target.length())
                        bookFilesRestored += 1
                    }
                }

                library.runInTransaction {
                    val restoredBookIds = HashSet<String>(parsed.books.size)
                    for (item in parsed.books) {
                        val existing = library.books.findForImport(item.id)
                        val targetFile = library.file(item.toBookEntity(removed = false))
                        val hasLocalFile = targetFile.isFile
                        val merged = Book(
                            id = item.id,
                            title = item.title,
                            author = item.author,
                            format = item.format,
                            added = item.added,
                            locator = item.locator,
                            progress = item.progress,
                            removed = !hasLocalFile,
                            starred = item.starred,
                            lastReadAt = item.lastReadAt,
                            imported = (existing?.imported == true) || item.imported,
                            readingStatus = item.readingStatus,
                        )
                        if (existing == null) {
                            library.books.insert(merged)
                        } else {
                            library.books.updateBook(merged)
                        }
                        if (existing == null || existing.title != item.title || existing.author != item.author || existing.format != item.format) {
                            library.invalidatePublication(merged)
                        }
                        restoredBookIds += item.id
                        if (hasLocalFile) booksOnShelf += 1 else booksWaitingForFiles += 1
                    }

                    val shelfIdByLowerName = HashMap<String, Long>()
                    for (shelf in parsed.shelves) {
                        val existingShelf = library.books.findShelfByName(shelf.name)
                        val localId = if (existingShelf != null) {
                            existingShelf.id
                        } else {
                            library.books.insertShelf(Shelf(name = shelf.name, createdAt = shelf.createdAt))
                        }
                        shelfIdByLowerName[shelf.name.lowercase(Locale.ROOT)] = localId
                        restoredShelvesCount += 1
                    }

                    val bookShelfEntries = mutableListOf<BookShelf>()
                    for (link in parsed.bookShelves) {
                        if (link.bookId !in restoredBookIds) continue
                        val localShelfId = shelfIdByLowerName[link.shelfName.lowercase(Locale.ROOT)]
                            ?: library.books.findShelfByName(link.shelfName)?.id
                            ?: continue
                        bookShelfEntries += BookShelf(
                            bookId = link.bookId,
                            shelfId = localShelfId,
                            addedAt = link.addedAt,
                        )
                    }
                    if (bookShelfEntries.isNotEmpty()) {
                        library.books.addBookShelves(bookShelfEntries)
                    }

                    for (bookmark in parsed.bookmarks) {
                        if (bookmark.bookId !in restoredBookIds) continue
                        val existing = library.books.findBookmark(bookmark.bookId, bookmark.anchor)
                        if (existing == null) {
                            library.books.addBookmark(
                                Bookmark(
                                    bookId = bookmark.bookId,
                                    anchor = bookmark.anchor,
                                    locator = bookmark.locator,
                                    label = bookmark.label,
                                )
                            )
                        } else {
                            library.books.updateBookmark(
                                existing.copy(locator = bookmark.locator, label = bookmark.label)
                            )
                        }
                        restoredBookmarksCount += 1
                    }

                    for (highlight in parsed.highlights) {
                        if (highlight.bookId !in restoredBookIds) continue
                        val existing = library.books.findHighlight(highlight.bookId, highlight.anchor)
                        if (existing == null) {
                            library.books.insertHighlight(
                                Highlight(
                                    bookId = highlight.bookId,
                                    anchor = highlight.anchor,
                                    href = highlight.href,
                                    locator = highlight.locator,
                                    quote = highlight.quote,
                                    note = highlight.note,
                                    color = highlight.color,
                                    chapter = highlight.chapter,
                                    createdAt = highlight.createdAt,
                                    updatedAt = highlight.updatedAt,
                                )
                            )
                        } else {
                            library.books.updateHighlight(
                                existing.copy(
                                    href = highlight.href,
                                    locator = highlight.locator,
                                    quote = highlight.quote,
                                    note = highlight.note,
                                    color = highlight.color,
                                    chapter = highlight.chapter,
                                    createdAt = highlight.createdAt,
                                    updatedAt = highlight.updatedAt,
                                )
                            )
                        }
                        restoredHighlightsCount += 1
                    }

                    for (character in parsed.characters) {
                        if (character.bookId !in restoredBookIds) continue
                        library.books.insertCharacterIfAbsent(
                            BookCharacter(
                                bookId = character.bookId,
                                canonicalKey = character.canonicalKey,
                                displayName = character.displayName,
                                aliases = character.aliases,
                                genderHint = character.genderHint,
                                dialogueCount = character.dialogueCount,
                                voicePreference = character.voicePreference,
                                pitchShift = character.pitchShift,
                            )
                        )
                    }
                }
            }

            // Restore per-book listening bookmarks & preferred voices.
            val readAloudEditor = ReadAloudService.settings(context).edit()
            var readAloudChanged = false
            for (item in parsed.books) {
                item.listeningLocator?.let { locator ->
                    readAloudEditor.putString(item.id, locator)
                    readAloudChanged = true
                }
                item.voice?.let { voice ->
                    readAloudEditor.putString(speechVoiceKey(item.id), voice)
                    readAloudChanged = true
                }
            }

            var restoredAppearance: Appearance? = null
            var restoredSort: LibrarySort? = null
            val prefsApplied = restorePreferences && parsed.preferences != null
            if (prefsApplied) {
                val prefs = requireNotNull(parsed.preferences)
                prefs.appearance?.let { restored ->
                    val validatedCustomId = restored.customFontId?.takeIf { CustomFonts.findValid(context, it) != null }
                    val safeRestored = restored.copy(customFontId = validatedCustomId)
                    safeRestored.save(context)
                    restoredAppearance = safeRestored
                }
                prefs.highlightColor?.let { color ->
                    HighlightColor.savePreferred(context, color)
                }
                prefs.sort?.let { sort ->
                    context.getSharedPreferences("library", Context.MODE_PRIVATE)
                        .edit().putString("sort", sort.name).apply()
                    restoredSort = sort
                }
                prefs.speechSpeed?.let { speed ->
                    readAloudEditor.putFloat("speed", SpeechSpeed.sanitize(speed))
                    readAloudChanged = true
                }
                prefs.sleepFadeOut?.let { fadeOut ->
                    readAloudEditor.putBoolean(ReadAloudPrefs.SLEEP_FADE_OUT, fadeOut)
                    readAloudChanged = true
                }
                prefs.smartResume?.let { smartResume ->
                    readAloudEditor.putBoolean(ReadAloudPrefs.SMART_RESUME, smartResume)
                    readAloudChanged = true
                }
                if (prefs.floatingPlaybackX != null && prefs.floatingPlaybackY != null) {
                    readAloudEditor.putFloat(PLAYBACK_X, prefs.floatingPlaybackX.coerceIn(0f, 1f))
                    readAloudEditor.putFloat(PLAYBACK_Y, prefs.floatingPlaybackY.coerceIn(0f, 1f))
                    readAloudChanged = true
                }
            }
            if (readAloudChanged) {
                readAloudEditor.apply()
            }

            BackupRestoreResult(
                booksOnShelf = booksOnShelf,
                booksWaitingForFiles = booksWaitingForFiles,
                bookFilesRestored = bookFilesRestored,
                shelves = restoredShelvesCount,
                bookmarks = restoredBookmarksCount,
                highlights = restoredHighlightsCount,
                preferencesRestored = prefsApplied,
                restoredAppearance = restoredAppearance,
                restoredSort = restoredSort,
            )
        } finally {
            // Delete any temp files that were not renamed into place.
            for (temp in stagedFiles.values) {
                if (temp.exists()) temp.delete()
            }
        }
    }

    internal fun formatExportSummary(context: Context, result: BackupExportResult): String {
        val parts = mutableListOf<String>()
        parts += plural(result.books, "book", "books") +
            if (result.bookFiles > 0) " (${plural(result.bookFiles, "file", "files")} included)" else ""
        if (result.shelves > 0) parts += plural(result.shelves, "shelf", "shelves")
        if (result.bookmarks > 0) parts += plural(result.bookmarks, "bookmark", "bookmarks")
        if (result.highlights > 0) parts += plural(result.highlights, "highlight", "highlights")
        parts += "preferences"
        val size = Formatter.formatShortFileSize(context, result.bytesWritten)
        return "Saved ${parts.joinToString(", ")} ($size)."
    }

    internal fun formatRestoreSummary(result: BackupRestoreResult): String = buildString {
        val parts = mutableListOf<String>()
        if (result.booksOnShelf > 0) parts += "${plural(result.booksOnShelf, "book", "books")} on shelf"
        if (result.bookFilesRestored > 0) parts += "${plural(result.bookFilesRestored, "book file", "book files")} unpacked"
        if (result.shelves > 0) parts += plural(result.shelves, "shelf", "shelves")
        if (result.bookmarks > 0) parts += plural(result.bookmarks, "bookmark", "bookmarks")
        if (result.highlights > 0) parts += plural(result.highlights, "highlight", "highlights")
        if (result.preferencesRestored) parts += "preferences"
        if (parts.isEmpty() && result.booksWaitingForFiles == 0) {
            append("The backup did not contain any library items to restore.")
        } else if (parts.isNotEmpty()) {
            append("Restored ${parts.joinToString(", ")}.")
        }
        if (result.booksWaitingForFiles > 0) {
            if (isNotEmpty()) append("\n\n")
            val waiting = plural(result.booksWaitingForFiles, "book", "books")
            append("Saved progress and notes for $waiting not yet on this device. Import the matching book files to add them to your shelf with everything restored.")
        }
    }

    private fun expectedFileEntry(book: BackupBook): String? =
        book.fileEntry?.takeIf { it == "$BOOKS_PREFIX${book.id}.${book.format.lowercase(Locale.US)}" }

    private fun readManifestAndEntryNames(context: Context, sourceUri: Uri): Pair<ParsedBackup, Set<String>> {
        val input = context.contentResolver.openInputStream(sourceUri)
            ?: throw IOException("Could not open the selected backup file.")
        var manifestText: String? = null
        val entryNames = HashSet<String>()
        var sawAnyEntry = false
        ZipInputStream(BufferedInputStream(input, COPY_BUFFER_BYTES)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                sawAnyEntry = true
                if (!entry.isDirectory) {
                    entryNames += entry.name
                    if (entry.name == MANIFEST_ENTRY) {
                        manifestText = readBoundedUtf8(zip, MAX_MANIFEST_BYTES)
                    }
                }
                zip.closeEntry()
            }
        }
        if (!sawAnyEntry || manifestText == null) {
            throw IOException("This file is not a valid Bookreader backup (.zip).")
        }
        val parsed = parseManifest(requireNotNull(manifestText))
        return parsed to entryNames
    }

    private fun readBoundedUtf8(input: InputStream, limitBytes: Long): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > limitBytes) {
                throw IOException("The backup manifest is too large to read safely.")
            }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun parseManifest(raw: String): ParsedBackup {
        val root = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            throw IOException("The backup manifest is damaged.")
        }
        val schemaVersion = root.optInt("schemaVersion", -1)
        if (schemaVersion < 1) {
            throw IOException("This file is not a valid Bookreader backup.")
        }
        if (schemaVersion > SCHEMA_VERSION) {
            throw IOException("This backup was created by a newer version of Bookreader. Update the app to restore it.")
        }
        val appVersion = root.optString("appVersion", "")
        val exportedAt = root.optLong("exportedAt", 0L)

        val books = mutableListOf<BackupBook>()
        val seenBookIds = HashSet<String>()
        val booksArr = root.optJSONArray("books") ?: JSONArray()
        for (i in 0 until booksArr.length()) {
            val obj = booksArr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val format = obj.optString("format", "").trim().uppercase(Locale.US)
            if (id == SAMPLE_BOOK_ID || !VALID_BOOK_ID.matches(id) || format !in BookFormats.supported) continue
            if (!seenBookIds.add(id)) continue
            val title = obj.optString("title", "").trim().ifEmpty { "Untitled" }
            val author = obj.optString("author", "").trim()
            val added = obj.optLong("added", System.currentTimeMillis())
            val locator = obj.optNullableString("locator")
            val progress = if (obj.has("progress") && !obj.isNull("progress")) {
                obj.optDouble("progress", Double.NaN).takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0)
            } else null
            val starred = obj.optBoolean("starred", false)
            val lastReadAt = if (obj.has("lastReadAt") && !obj.isNull("lastReadAt")) {
                obj.optLong("lastReadAt", -1L).takeIf { it >= 0L }
            } else null
            val imported = obj.optBoolean("imported", true)
            val readingStatus = obj.optNullableString("readingStatus")?.let { ReadingStatus.fromName(it)?.name }
            val listeningLocator = obj.optNullableString("listeningLocator")?.takeIf { isValidJsonObject(it) }
            val voice = obj.optNullableString("voice")
            val fileEntry = obj.optNullableString("fileEntry")
            books += BackupBook(
                id = id,
                title = title,
                author = author,
                format = format,
                added = added,
                locator = locator,
                progress = progress,
                starred = starred,
                lastReadAt = lastReadAt,
                imported = imported,
                readingStatus = readingStatus,
                listeningLocator = listeningLocator,
                voice = voice,
                fileEntry = fileEntry,
            )
        }

        val shelves = mutableListOf<BackupShelf>()
        val seenShelves = HashSet<String>()
        val shelvesArr = root.optJSONArray("shelves") ?: JSONArray()
        for (i in 0 until shelvesArr.length()) {
            val obj = shelvesArr.optJSONObject(i) ?: continue
            val name = obj.optString("name", "").trim()
            if (name.isEmpty()) continue
            if (!seenShelves.add(name.lowercase(Locale.ROOT))) continue
            val createdAt = obj.optLong("createdAt", System.currentTimeMillis())
            shelves += BackupShelf(name = name, createdAt = createdAt)
        }

        val bookShelves = mutableListOf<BackupBookShelf>()
        val linksArr = root.optJSONArray("bookShelves") ?: JSONArray()
        for (i in 0 until linksArr.length()) {
            val obj = linksArr.optJSONObject(i) ?: continue
            val bookId = obj.optString("bookId", "").trim()
            val shelfName = obj.optString("shelfName", "").trim()
            if (bookId !in seenBookIds || shelfName.isEmpty()) continue
            val addedAt = obj.optLong("addedAt", System.currentTimeMillis())
            bookShelves += BackupBookShelf(bookId = bookId, shelfName = shelfName, addedAt = addedAt)
        }

        val bookmarks = mutableListOf<BackupBookmark>()
        val bookmarksArr = root.optJSONArray("bookmarks") ?: JSONArray()
        for (i in 0 until bookmarksArr.length()) {
            val obj = bookmarksArr.optJSONObject(i) ?: continue
            val bookId = obj.optString("bookId", "").trim()
            val anchor = obj.optString("anchor", "").trim()
            val locator = obj.optString("locator", "")
            val label = obj.optString("label", "").trim()
            if (bookId !in seenBookIds || anchor.isEmpty() || locator.isEmpty()) continue
            bookmarks += BackupBookmark(bookId, anchor, locator, label.ifEmpty { "Bookmark" })
        }

        val highlights = mutableListOf<BackupHighlight>()
        val highlightsArr = root.optJSONArray("highlights") ?: JSONArray()
        for (i in 0 until highlightsArr.length()) {
            val obj = highlightsArr.optJSONObject(i) ?: continue
            val bookId = obj.optString("bookId", "").trim()
            val anchor = obj.optString("anchor", "").trim()
            val href = obj.optString("href", "")
            val locator = obj.optString("locator", "")
            val quote = obj.optString("quote", "")
            if (bookId !in seenBookIds || anchor.isEmpty() || locator.isEmpty() || quote.isEmpty()) continue
            val note = obj.optString("note", "")
            val color = HighlightColor.fromName(obj.optNullableString("color")).name
            val chapter = obj.optString("chapter", "")
            val createdAt = obj.optLong("createdAt", System.currentTimeMillis())
            val updatedAt = obj.optLong("updatedAt", createdAt)
            highlights += BackupHighlight(bookId, anchor, href, locator, quote, note, color, chapter, createdAt, updatedAt)
        }

        val preferences = root.optJSONObject("preferences")?.let { parsePreferences(it) }

        val characters = mutableListOf<BackupCharacter>()
        val charactersArr = root.optJSONArray("characters") ?: JSONArray()
        for (i in 0 until charactersArr.length()) {
            val obj = charactersArr.optJSONObject(i) ?: continue
            val bookId = obj.optString("bookId", "").trim()
            val canonicalKey = obj.optString("canonicalKey", "").trim()
            val displayName = obj.optString("displayName", "").trim()
            if (bookId !in seenBookIds || canonicalKey.isEmpty() || displayName.isEmpty()) continue
            characters += BackupCharacter(
                bookId = bookId,
                canonicalKey = canonicalKey,
                displayName = displayName,
                aliases = obj.optString("aliases", ""),
                genderHint = obj.optString("genderHint", VoiceGender.NEUTRAL.name),
                dialogueCount = obj.optInt("dialogueCount", 0).coerceAtLeast(0),
                voicePreference = obj.optNullableString("voicePreference"),
                pitchShift = obj.optDouble("pitchShift", 1.0).toFloat().coerceIn(0.6f, 1.5f),
            )
        }

        return ParsedBackup(
            schemaVersion = schemaVersion,
            appVersion = appVersion,
            exportedAt = exportedAt,
            books = books,
            shelves = shelves,
            bookShelves = bookShelves,
            bookmarks = bookmarks,
            highlights = highlights,
            preferences = preferences,
            characters = characters,
        )
    }

    private fun parsePreferences(obj: JSONObject): BackupPreferences {
        val appObj = obj.optJSONObject("appearance")
        val appearance = appObj?.let { a ->
            val resolvedTheme = DisplayMode.entries.find { it.name == a.optNullableString("theme") } ?: DisplayMode.LIGHT
            Appearance(
                percent = a.optInt("size", 100).coerceIn(75, 200),
                theme = resolvedTheme,
                invertPdfColors = a.optBoolean("invertPdfColors", false),
                textMode = ReadingMode.entries.find { it.name == a.optNullableString("textMode") } ?: ReadingMode.PAGED,
                pdfMode = ReadingMode.entries.find { it.name == a.optNullableString("pdfMode") } ?: ReadingMode.CONTINUOUS,
                accent = Accent.fromPreference(a.optNullableString("accent")) ?: Accent.GREEN,
                secondary = Accent.fromPreference(a.optNullableString("secondary")) ?: Accent.PURPLE,
                font = ReadingFont.entries.find { it.name == a.optNullableString("font") } ?: ReadingFont.DEFAULT,
                customFontId = a.optNullableString("customFontId"),
                lineSpacing = LineSpacing.entries.find { it.name == a.optNullableString("lineSpacing") }
                    ?: LineSpacing.DEFAULT,
                pageMargins = PageMargins.entries.find { it.name == a.optNullableString("pageMargins") }
                    ?: PageMargins.STANDARD,
                pageTone = PageTone.fromPreference(a.optNullableString("pageTone"), resolvedTheme),
            )
        }
        val highlightColor = appObj?.optNullableString("highlightColor")?.let { HighlightColor.fromName(it) }
        val sort = obj.optJSONObject("library")?.optNullableString("sort")
            ?.let { saved -> LibrarySort.entries.find { it.name == saved } }
        val speechObj = obj.optJSONObject("readAloud")
        val speed = speechObj?.takeIf { it.has("speed") && !it.isNull("speed") }
            ?.optDouble("speed", Double.NaN)
            ?.takeIf { !it.isNaN() }
            ?.toFloat()
            ?.let { SpeechSpeed.sanitize(it) }
        val sleepFadeOut = speechObj?.takeIf { it.has("sleepFadeOut") && !it.isNull("sleepFadeOut") }
            ?.optBoolean("sleepFadeOut", true)
        val smartResume = speechObj?.takeIf { it.has("smartResume") && !it.isNull("smartResume") }
            ?.optBoolean("smartResume", false)
        val floatingX = speechObj?.takeIf { it.has("floatingPlaybackX") && !it.isNull("floatingPlaybackX") }
            ?.optDouble("floatingPlaybackX", Double.NaN)
            ?.takeIf { !it.isNaN() }
            ?.toFloat()
        val floatingY = speechObj?.takeIf { it.has("floatingPlaybackY") && !it.isNull("floatingPlaybackY") }
            ?.optDouble("floatingPlaybackY", Double.NaN)
            ?.takeIf { !it.isNaN() }
            ?.toFloat()

        return BackupPreferences(
            appearance = appearance,
            highlightColor = highlightColor,
            sort = sort,
            speechSpeed = speed,
            sleepFadeOut = sleepFadeOut,
            smartResume = smartResume,
            floatingPlaybackX = floatingX,
            floatingPlaybackY = floatingY,
        )
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (has(key) && !isNull(key)) optString(key, "").takeIf { it.isNotEmpty() } else null

    private fun isValidJsonObject(raw: String): Boolean = runCatching {
        JSONObject(raw)
        true
    }.getOrDefault(false)

    private fun plural(count: Int, singular: String, plural: String): String =
        if (count == 1) "1 $singular" else "$count $plural"

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            bytesWritten += 1
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            bytesWritten += len
        }
    }

    private data class ExportSnapshot(
        val books: List<Book>,
        val shelves: List<Shelf>,
        val shelfById: Map<Long, Shelf>,
        val bookShelves: List<BookShelf>,
        val bookmarks: List<Bookmark>,
        val highlights: List<Highlight>,
        val characters: List<BookCharacter> = emptyList(),
    )

    private data class BackupBook(
        val id: String,
        val title: String,
        val author: String,
        val format: String,
        val added: Long,
        val locator: String?,
        val progress: Double?,
        val starred: Boolean,
        val lastReadAt: Long?,
        val imported: Boolean,
        val readingStatus: String?,
        val listeningLocator: String?,
        val voice: String?,
        val fileEntry: String?,
    ) {
        fun toBookEntity(removed: Boolean) = Book(
            id = id,
            title = title,
            author = author,
            format = format,
            added = added,
            locator = locator,
            progress = progress,
            removed = removed,
            starred = starred,
            lastReadAt = lastReadAt,
            imported = imported,
            readingStatus = readingStatus,
        )
    }

    private data class BackupShelf(val name: String, val createdAt: Long)

    private data class BackupBookShelf(val bookId: String, val shelfName: String, val addedAt: Long)

    private data class BackupBookmark(val bookId: String, val anchor: String, val locator: String, val label: String)

    private data class BackupHighlight(
        val bookId: String,
        val anchor: String,
        val href: String,
        val locator: String,
        val quote: String,
        val note: String,
        val color: String,
        val chapter: String,
        val createdAt: Long,
        val updatedAt: Long,
    )

    private data class BackupPreferences(
        val appearance: Appearance?,
        val highlightColor: HighlightColor?,
        val sort: LibrarySort?,
        val speechSpeed: Float?,
        val sleepFadeOut: Boolean?,
        val smartResume: Boolean?,
        val floatingPlaybackX: Float?,
        val floatingPlaybackY: Float?,
    )

    private data class BackupCharacter(
        val bookId: String,
        val canonicalKey: String,
        val displayName: String,
        val aliases: String,
        val genderHint: String,
        val dialogueCount: Int,
        val voicePreference: String?,
        val pitchShift: Float,
    )

    private data class ParsedBackup(
        val schemaVersion: Int,
        val appVersion: String,
        val exportedAt: Long,
        val books: List<BackupBook>,
        val shelves: List<BackupShelf>,
        val bookShelves: List<BackupBookShelf>,
        val bookmarks: List<BackupBookmark>,
        val highlights: List<BackupHighlight>,
        val preferences: BackupPreferences?,
        val characters: List<BackupCharacter> = emptyList(),
    )
}

@Composable
internal fun BackupAndRestoreDialog(
    stats: BackupStats?,
    busy: Boolean,
    onExport: (includeBookFiles: Boolean) -> Unit,
    onChooseRestoreFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.86f
    var includeBookFiles by remember { mutableStateOf(false) }
    val hasBookFiles = (stats?.booksWithFiles ?: 0) > 0
    if (!hasBookFiles && includeBookFiles) includeBookFiles = false

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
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
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        "Backup & restore",
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                    )
                    Text(
                        "Save or restore your library offline as a single .zip file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Export section
                    val cardShape = RoundedCornerShape(12.dp)
                    Column(
                        Modifier.fillMaxWidth().clip(cardShape)
                            .background(colors.surfaceContainer)
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), cardShape)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            "Export",
                            Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        val statsSummary = stats?.let { s ->
                            val items = buildList {
                                add(if (s.books == 1) "1 book" else "${s.books} books")
                                add(if (s.shelves == 1) "1 shelf" else "${s.shelves} shelves")
                                add(if (s.bookmarks == 1) "1 bookmark" else "${s.bookmarks} bookmarks")
                                add(if (s.highlights == 1) "1 highlight" else "${s.highlights} highlights")
                            }
                            items.joinToString(" · ")
                        } ?: "Preparing library summary…"
                        Text(
                            statsSummary,
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.primary,
                        )
                        Text(
                            "Includes metadata, reading progress, listening bookmarks, shelves, bookmarks, highlights, notes, and app preferences.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surfaceContainerLow)
                                .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                                .toggleable(
                                    value = includeBookFiles,
                                    enabled = hasBookFiles && !busy,
                                    role = Role.Checkbox,
                                    onValueChange = { includeBookFiles = it },
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Checkbox(
                                checked = includeBookFiles,
                                onCheckedChange = null,
                                enabled = hasBookFiles && !busy,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "Include book files",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (hasBookFiles) colors.onSurface else colors.onSurfaceVariant,
                                )
                                val detail = when {
                                    stats == null -> "Checking book files…"
                                    stats.booksWithFiles == 0 -> "No book files on this device."
                                    else -> {
                                        val size = Formatter.formatShortFileSize(context, stats.bookFilesBytes)
                                        val label = if (stats.booksWithFiles == 1) "1 file" else "${stats.booksWithFiles} files"
                                        "Bundles $label ($size) so books open right away on a new device."
                                    }
                                }
                                Text(
                                    detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                        ScenicActionCard(
                            label = "Export backup",
                            onClick = { onExport(includeBookFiles) },
                            enabled = !busy && stats != null,
                        ) {
                            Icon(painterResource(R.drawable.export_backup), null, Modifier.size(18.dp))
                        }
                    }

                    // Restore section
                    Column(
                        Modifier.fillMaxWidth().clip(cardShape)
                            .background(colors.surfaceContainer)
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), cardShape)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            "Restore",
                            Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Text(
                            "Choose a Bookreader .zip backup to merge books, progress, shelves, bookmarks, notes, and preferences onto this device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onChooseRestoreFile,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.outlineVariant),
                        ) {
                            Text("Choose backup file", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !busy,
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("Close") }
                }
            }
        }
    }
}

@Composable
internal fun RestoreConfirmDialog(
    preview: BackupPreview,
    busy: Boolean,
    onConfirm: (restorePreferences: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var restorePreferences by remember(preview) { mutableStateOf(preview.hasPreferences) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Restore backup?", style = MaterialTheme.typography.titleLarge)
                val meta = buildList {
                    add("Exported ${LibraryBackup.formatExportDate(preview.exportedAt)}")
                    if (preview.appVersion.isNotBlank()) add("Bookreader ${preview.appVersion}")
                }.joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val cardShape = RoundedCornerShape(10.dp)
                Column(
                    Modifier.fillMaxWidth().clip(cardShape)
                        .background(colors.surfaceContainer)
                        .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), cardShape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val bookLine = buildString {
                        append(if (preview.books == 1) "1 book" else "${preview.books} books")
                        if (preview.includedBookFiles > 0) {
                            append(" (${if (preview.includedBookFiles == 1) "1 file" else "${preview.includedBookFiles} files"} included)")
                        } else if (preview.books > 0) {
                            append(" (metadata & progress only)")
                        }
                    }
                    Text(bookLine, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                    val counts = listOf(
                        if (preview.shelves == 1) "1 shelf" else "${preview.shelves} shelves",
                        if (preview.bookmarks == 1) "1 bookmark" else "${preview.bookmarks} bookmarks",
                        if (preview.highlights == 1) "1 highlight" else "${preview.highlights} highlights",
                    ).joinToString(" · ")
                    Text(counts, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Text(
                    "Existing books and notes on this device are kept. Matching books are updated with saved progress, shelves, bookmarks, and notes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                if (!preview.includesBookFiles && preview.books > 0) {
                    Text(
                        "Books not yet on this device will have their progress and notes saved and linked automatically when you re-import those files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (preview.hasPreferences) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceContainer)
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                            .toggleable(
                                value = restorePreferences,
                                enabled = !busy,
                                role = Role.Checkbox,
                                onValueChange = { restorePreferences = it },
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(checked = restorePreferences, onCheckedChange = null, enabled = !busy)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("Restore app preferences", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                            Text(
                                "Theme, accents, typography, library sort, and read-aloud settings.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(restorePreferences) },
                enabled = !busy,
                shape = RoundedCornerShape(10.dp),
            ) { Text("Restore") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
                shape = RoundedCornerShape(10.dp),
            ) { Text("Cancel") }
        },
    )
}
