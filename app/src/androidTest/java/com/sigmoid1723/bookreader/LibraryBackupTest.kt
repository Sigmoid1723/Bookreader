package com.sigmoid1723.bookreader

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryBackupTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val library = app.library
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun fullBackupAndRestoreWithBookFilesAndPreferencesThroughUi() {
        PDFBoxResourceLoader.init(app)
        val tag = "bkp-${System.nanoTime()}"
        val pdfSource = File.createTempFile("backup-pdf-$tag-", ".pdf", app.cacheDir)
        val txtSource = File.createTempFile("backup-txt-$tag-", ".txt", app.cacheDir)
        val keepSource = File.createTempFile("backup-keep-$tag-", ".txt", app.cacheDir)
        val backupZip = File.createTempFile("bookreader-backup-$tag-", ".zip", app.cacheDir)

        val savedAppearance = Appearance.load(app)
        val savedHighlightColor = HighlightColor.loadPreferred(app)
        val libraryPrefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
        val savedSort = libraryPrefs.getString("sort", null)
        val readAloudPrefs = ReadAloudService.settings(app)
        val savedSpeed = readAloudPrefs.getFloat("speed", SpeechSpeed.DEFAULT)
        val savedFade = ReadAloudPrefs.isSleepFadeOutEnabled(app)
        val savedSmart = ReadAloudPrefs.isSmartResumeEnabled(app)
        val savedFloatX = if (readAloudPrefs.contains("floating_playback_x")) readAloudPrefs.getFloat("floating_playback_x", 0f) else null
        val savedFloatY = if (readAloudPrefs.contains("floating_playback_y")) readAloudPrefs.getFloat("floating_playback_y", 0f) else null

        var pdfBook: Book? = null
        var txtBook: Book? = null
        var keepBook: Book? = null
        var shelfId: Long? = null
        val shelfName = "Backup Shelf $tag"
        try {
            PDDocument().use { doc ->
                doc.documentInformation.title = "Field Guide $tag"
                doc.documentInformation.author = "Original PDF Author"
                doc.addPage(PDPage())
                doc.addPage(PDPage())
                doc.save(pdfSource)
            }
            txtSource.writeText("Opening line for $tag.\n\nSecond paragraph with memorable quote for backup verification.")
            keepSource.writeText("Local book $tag that must remain untouched during restore.")

            val importedPdf = runBlocking { library.import(Uri.fromFile(pdfSource)) }.also { pdfBook = it }
            val importedTxt = runBlocking { library.import(Uri.fromFile(txtSource)) }.also { txtBook = it }
            val pdfBytes = library.file(importedPdf).readBytes()
            val txtBytes = library.file(importedTxt).readBytes()

            val customTxtTitle = "Edited Trail Notes $tag"
            val customTxtAuthor = "K. Wanderer"
            val pdfListeningLocator = """{"href":"page","type":"application/pdf","locations":{"position":2}}"""
            val txtListeningLocator = """{"href":"part1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.4}}"""
            val txtVoice = "en-us-x-backup-voice"

            runBlocking {
                library.updateBookMetadata(importedTxt.id, customTxtTitle, customTxtAuthor)
                library.books.setStarred(importedPdf.id, true)
                library.books.savePosition(importedPdf.id, "2", 0.5)
                library.books.savePosition(importedTxt.id, """{"href":"part1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.6}}""", 0.6)
                library.setReadingStatus(importedPdf.id, ReadingStatus.FINISHED)
                val shelf = library.createShelf(shelfName)
                shelfId = shelf.id
                library.updateBooksShelves(setOf(importedPdf.id, importedTxt.id), setOf(shelf.id), emptySet())
                library.books.addBookmark(Bookmark(importedPdf.id, "page:2", "2", "Page 2 · $tag"))
                library.books.insertHighlight(
                    Highlight(
                        bookId = importedTxt.id,
                        anchor = "hl-$tag",
                        href = "part1.xhtml",
                        locator = """{"href":"part1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.2}}""",
                        quote = "memorable quote for backup verification",
                        note = "Saved note $tag",
                        color = HighlightColor.GREEN.name,
                        chapter = "Section 1",
                        createdAt = 10_000L,
                        updatedAt = 20_000L,
                    )
                )
            }

            readAloudPrefs.edit()
                .putString(importedPdf.id, pdfListeningLocator)
                .putString(importedTxt.id, txtListeningLocator)
                .putString(speechVoiceKey(importedTxt.id), txtVoice)
                .putFloat("speed", 1.75f)
                .putBoolean(ReadAloudPrefs.SLEEP_FADE_OUT, false)
                .putBoolean(ReadAloudPrefs.SMART_RESUME, true)
                .putFloat("floating_playback_x", 0.25f)
                .putFloat("floating_playback_y", 0.75f)
                .apply()

            val customAppearance = Appearance(
                percent = 135,
                theme = DisplayMode.DARK,
                invertPdfColors = true,
                textMode = ReadingMode.CONTINUOUS,
                pdfMode = ReadingMode.PAGED,
                accent = Accent.TEAL,
                secondary = Accent.CRIMSON,
                font = ReadingFont.HYPERLEGIBLE,
                lineSpacing = LineSpacing.WIDE,
                pageMargins = PageMargins.WIDE,
                pageTone = PageTone.SEPIA,
            )
            customAppearance.save(app)
            HighlightColor.savePreferred(app, HighlightColor.BLUE)
            libraryPrefs.edit().putString("sort", LibrarySort.TITLE.name).apply()

            // Export with book files included through the real Library UI.
            LibraryBackup.exportDestinationOverride = { suggested, includeFiles ->
                assertTrue(suggested.startsWith("bookreader-backup-"))
                assertTrue(suggested.endsWith(".zip"))
                assertTrue(includeFiles)
                Uri.fromFile(backupZip)
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                control(By.desc("Library options")).click()
                control(By.text("Backup & restore")).click()
                control(By.textContains("Bundles"))
                control(By.text("Include book files")).click()
                control(By.text("Export backup")).click()
                control(By.text("Backup exported"))
                control(By.text("Close")).click()
            }
            LibraryBackup.exportDestinationOverride = null

            // Inspect the generated .zip archive directly.
            val zipEntries = HashSet<String>()
            var manifestRaw: String? = null
            ZipInputStream(backupZip.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    zipEntries += entry.name
                    if (entry.name == LibraryBackup.MANIFEST_ENTRY) {
                        manifestRaw = zip.readBytes().toString(Charsets.UTF_8)
                    }
                    zip.closeEntry()
                }
            }
            assertNotNull(manifestRaw)
            assertTrue("books/${importedPdf.id}.pdf" in zipEntries)
            assertTrue("books/${importedTxt.id}.txt" in zipEntries)
            assertFalse(manifestRaw!!.contains(SAMPLE_BOOK_ID))

            // Wipe the backed-up books, files, shelf, bookmarks/highlights, and reset all preferences.
            runBlocking {
                library.removeFromShelf(setOf(importedPdf.id, importedTxt.id))
                library.file(importedPdf).delete()
                library.file(importedTxt).delete()
                shelfId?.let { library.deleteShelf(it) }
                library.books.observeBookmarks(importedPdf.id).first().forEach { library.books.deleteBookmark(it) }
                library.books.observeHighlights(importedTxt.id).first().forEach { library.books.deleteHighlight(it) }
                // Add an unrelated local book to verify non-destructive merge.
                keepBook = library.import(Uri.fromFile(keepSource))
            }
            Appearance(
                percent = 100,
                theme = DisplayMode.LIGHT,
                invertPdfColors = false,
                textMode = ReadingMode.PAGED,
                pdfMode = ReadingMode.CONTINUOUS,
                accent = Accent.GREEN,
                secondary = Accent.PURPLE,
                font = ReadingFont.DEFAULT,
                lineSpacing = LineSpacing.DEFAULT,
                pageMargins = PageMargins.STANDARD,
                pageTone = PageTone.LIGHT,
            ).save(app)
            HighlightColor.savePreferred(app, HighlightColor.YELLOW)
            libraryPrefs.edit().putString("sort", LibrarySort.LAST_READ.name).apply()
            readAloudPrefs.edit()
                .remove(importedPdf.id)
                .remove(importedTxt.id)
                .remove(speechVoiceKey(importedTxt.id))
                .putFloat("speed", 1.0f)
                .putBoolean(ReadAloudPrefs.SLEEP_FADE_OUT, true)
                .putBoolean(ReadAloudPrefs.SMART_RESUME, false)
                .putFloat("floating_playback_x", 0.9f)
                .putFloat("floating_playback_y", 0.1f)
                .apply()

            // Restore the backup through the real Library UI preview + confirmation flow.
            LibraryBackup.importSourceOverride = { Uri.fromFile(backupZip) }
            ActivityScenario.launch(MainActivity::class.java).use {
                control(By.desc("Library options")).click()
                control(By.text("Backup & restore")).click()
                scrollToControl(By.text("Choose backup file")).click()
                control(By.text("Restore backup?"))
                control(By.text("Restore app preferences"))
                control(By.text("Restore")).click()
                control(By.text("Backup restored"))
                control(By.text("Close")).click()
            }
            LibraryBackup.importSourceOverride = null

            // Verify books, files, metadata, status, shelves, bookmarks, highlights, and prefs.
            runBlocking {
                val restoredPdf = requireNotNull(library.books.find(importedPdf.id))
                val restoredTxt = requireNotNull(library.books.find(importedTxt.id))
                val kept = requireNotNull(library.books.find(requireNotNull(keepBook).id))
                assertEquals(keepBook!!.title, kept.title)

                assertTrue(library.file(restoredPdf).isFile)
                assertTrue(library.file(restoredTxt).isFile)
                assertArrayEquals(pdfBytes, library.file(restoredPdf).readBytes())
                assertArrayEquals(txtBytes, library.file(restoredTxt).readBytes())

                assertTrue(restoredPdf.starred)
                assertEquals("2", restoredPdf.locator)
                assertEquals(0.5, requireNotNull(restoredPdf.progress), 1e-6)
                assertEquals(ReadingStatus.FINISHED.name, restoredPdf.readingStatus)

                assertEquals(customTxtTitle, restoredTxt.title)
                assertEquals(customTxtAuthor, restoredTxt.author)
                assertEquals(0.6, requireNotNull(restoredTxt.progress), 1e-6)

                val restoredShelf = requireNotNull(library.books.findShelfByName(shelfName))
                shelfId = restoredShelf.id
                val links = library.books.allBookShelves().filter { it.shelfId == restoredShelf.id }.map { it.bookId }.toSet()
                assertTrue(importedPdf.id in links)
                assertTrue(importedTxt.id in links)

                val bookmarks = library.books.observeBookmarks(importedPdf.id).first()
                assertEquals(1, bookmarks.size)
                assertEquals("Page 2 · $tag", bookmarks.single().label)

                val highlights = library.books.observeHighlights(importedTxt.id).first()
                assertEquals(1, highlights.size)
                assertEquals("Saved note $tag", highlights.single().note)
                assertEquals(HighlightColor.GREEN.name, highlights.single().color)
                assertEquals("memorable quote for backup verification", highlights.single().quote)
            }

            assertEquals(pdfListeningLocator, readAloudPrefs.getString(importedPdf.id, null))
            assertEquals(txtListeningLocator, readAloudPrefs.getString(importedTxt.id, null))
            assertEquals(txtVoice, readAloudPrefs.getString(speechVoiceKey(importedTxt.id), null))
            assertEquals(customAppearance, Appearance.load(app))
            assertEquals(HighlightColor.BLUE, HighlightColor.loadPreferred(app))
            assertEquals(LibrarySort.TITLE.name, libraryPrefs.getString("sort", null))
            assertEquals(1.75f, readAloudPrefs.getFloat("speed", 0f), 1e-4f)
            assertFalse(ReadAloudPrefs.isSleepFadeOutEnabled(app))
            assertTrue(ReadAloudPrefs.isSmartResumeEnabled(app))
            assertEquals(0.25f, readAloudPrefs.getFloat("floating_playback_x", -1f), 1e-4f)
            assertEquals(0.75f, readAloudPrefs.getFloat("floating_playback_y", -1f), 1e-4f)
        } finally {
            LibraryBackup.exportDestinationOverride = null
            LibraryBackup.importSourceOverride = null
            savedAppearance.save(app)
            HighlightColor.savePreferred(app, savedHighlightColor)
            libraryPrefs.edit().putString("sort", savedSort).apply()
            readAloudPrefs.edit().apply {
                pdfBook?.let { remove(it.id); remove(speechVoiceKey(it.id)) }
                txtBook?.let { remove(it.id); remove(speechVoiceKey(it.id)) }
                putFloat("speed", savedSpeed)
                putBoolean(ReadAloudPrefs.SLEEP_FADE_OUT, savedFade)
                putBoolean(ReadAloudPrefs.SMART_RESUME, savedSmart)
                if (savedFloatX != null) putFloat("floating_playback_x", savedFloatX) else remove("floating_playback_x")
                if (savedFloatY != null) putFloat("floating_playback_y", savedFloatY) else remove("floating_playback_y")
            }.apply()
            runBlocking {
                val ids = listOfNotNull(pdfBook?.id, txtBook?.id, keepBook?.id).toSet()
                if (ids.isNotEmpty()) library.removeFromShelf(ids)
                library.books.findShelfByName(shelfName)?.let { library.deleteShelf(it.id) }
            }
            listOfNotNull(pdfBook, txtBook, keepBook).forEach { library.file(it).delete() }
            pdfSource.delete()
            txtSource.delete()
            keepSource.delete()
            backupZip.delete()
        }
    }

    @Test fun metadataOnlyBackupStagesMissingFilesAndReconnectsOnReimport() {
        val tag = "meta-${System.nanoTime()}"
        val txtSource = File.createTempFile("meta-txt-$tag-", ".txt", app.cacheDir)
        val backupZip = File.createTempFile("meta-backup-$tag-", ".zip", app.cacheDir)
        val shelfName = "Staged Shelf $tag"
        val savedAppearance = Appearance.load(app)
        var txtBook: Book? = null
        try {
            txtSource.writeText("Chapter One\n\nThis plain-text file tests metadata-only backup staging for $tag.")
            val imported = runBlocking { library.import(Uri.fromFile(txtSource)) }.also { txtBook = it }
            val customTitle = "Restored Custom Title $tag"
            val customAuthor = "S. Reconnect"
            val locator = """{"href":"part1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.72}}"""

            runBlocking {
                library.updateBookMetadata(imported.id, customTitle, customAuthor)
                library.books.setStarred(imported.id, true)
                library.books.savePosition(imported.id, locator, 0.72)
                val shelf = library.createShelf(shelfName)
                library.updateBooksShelves(setOf(imported.id), setOf(shelf.id), emptySet())
                library.books.addBookmark(Bookmark(imported.id, "bm-$tag", locator, "Key spot $tag"))
                library.books.insertHighlight(
                    Highlight(
                        bookId = imported.id,
                        anchor = "hl-$tag",
                        href = "part1.xhtml",
                        locator = locator,
                        quote = "metadata-only backup staging",
                        note = "Reconnect note $tag",
                        color = HighlightColor.PURPLE.name,
                        chapter = "Section 1",
                    )
                )
            }

            // Export metadata-only backup (no book files bundled).
            val exportResult = runBlocking {
                LibraryBackup.exportBackup(app, library, Uri.fromFile(backupZip), includeBookFiles = false)
            }
            assertEquals(0, exportResult.bookFiles)
            val entries = HashSet<String>()
            ZipInputStream(backupZip.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries += entry.name
                    zip.closeEntry()
                }
            }
            assertEquals(setOf(LibraryBackup.MANIFEST_ENTRY), entries)

            // Remove book, delete its local file & shelf, and change appearance to check restorePreferences = false.
            runBlocking {
                library.removeFromShelf(setOf(imported.id))
                library.file(imported).delete()
                library.books.findShelfByName(shelfName)?.let { library.deleteShelf(it.id) }
                library.books.observeBookmarks(imported.id).first().forEach { library.books.deleteBookmark(it) }
                library.books.observeHighlights(imported.id).first().forEach { library.books.deleteHighlight(it) }
            }
            val keepLocalAppearance = savedAppearance.copy(accent = Accent.SEPIA, theme = DisplayMode.DARK)
            keepLocalAppearance.save(app)

            val preview = runBlocking { LibraryBackup.inspectBackup(app, Uri.fromFile(backupZip)) }
            assertFalse(preview.includesBookFiles)
            assertEquals(0, preview.includedBookFiles)
            assertTrue(preview.books >= 1)

            val restoreResult = runBlocking {
                LibraryBackup.restoreBackup(app, library, Uri.fromFile(backupZip), restorePreferences = false)
            }
            assertTrue(restoreResult.booksWaitingForFiles >= 1)
            assertFalse(restoreResult.preferencesRestored)
            assertEquals(keepLocalAppearance, Appearance.load(app))

            // Book must stay off the visible shelf until its file is re-imported.
            runBlocking {
                assertNull(library.books.find(imported.id))
                val staged = requireNotNull(library.books.findForImport(imported.id))
                assertTrue(staged.removed)
                assertEquals(customTitle, staged.title)

                // Re-importing the exact file reconnects all restored metadata, progress, shelf, bookmark, and highlight.
                val reimported = library.import(Uri.fromFile(txtSource))
                assertEquals(imported.id, reimported.id)
                assertFalse(reimported.removed)
                assertEquals(customTitle, reimported.title)
                assertEquals(customAuthor, reimported.author)
                assertTrue(reimported.starred)
                assertEquals(locator, reimported.locator)
                assertEquals(0.72, requireNotNull(reimported.progress), 1e-6)

                val restoredShelf = requireNotNull(library.books.findShelfByName(shelfName))
                val shelfLinks = library.books.allBookShelves().filter { it.bookId == imported.id && it.shelfId == restoredShelf.id }
                assertEquals(1, shelfLinks.size)
                assertEquals(1, library.books.observeBookmarks(imported.id).first().size)
                val highlights = library.books.observeHighlights(imported.id).first()
                assertEquals(1, highlights.size)
                assertEquals("Reconnect note $tag", highlights.single().note)

                // Opening the re-imported TXT publication uses the restored custom title.
                val pub = library.open(reimported)
                try {
                    assertEquals(customTitle, pub.metadata.title)
                } finally {
                    pub.close()
                }
            }
        } finally {
            savedAppearance.save(app)
            runBlocking {
                txtBook?.let { library.removeFromShelf(setOf(it.id)) }
                library.books.findShelfByName(shelfName)?.let { library.deleteShelf(it.id) }
            }
            txtBook?.let { library.file(it).delete() }
            txtSource.delete()
            backupZip.delete()
        }
    }

    @Test fun rejectsInvalidBackupsAndPreservesExistingBookNotesOnMerge() {
        val tag = "safe-${System.nanoTime()}"
        val notZip = File.createTempFile("not-zip-$tag-", ".zip", app.cacheDir)
        val noManifestZip = File.createTempFile("no-manifest-$tag-", ".zip", app.cacheDir)
        val futureSchemaZip = File.createTempFile("future-$tag-", ".zip", app.cacheDir)
        val tamperedZip = File.createTempFile("tampered-$tag-", ".zip", app.cacheDir)
        val mergeZip = File.createTempFile("merge-$tag-", ".zip", app.cacheDir)
        val txtSource = File.createTempFile("merge-txt-$tag-", ".txt", app.cacheDir)
        var mergeBook: Book? = null

        try {
            // 1. Not a zip file -> rejected cleanly through UI.
            notZip.writeText("definitely not a zip")
            LibraryBackup.importSourceOverride = { Uri.fromFile(notZip) }
            ActivityScenario.launch(MainActivity::class.java).use {
                control(By.desc("Library options")).click()
                control(By.text("Backup & restore")).click()
                scrollToControl(By.text("Choose backup file")).click()
                control(By.text("Could not read backup"))
                control(By.text("Close")).click()
            }
            LibraryBackup.importSourceOverride = null

            // 2. Zip without manifest.json.
            ZipOutputStream(noManifestZip.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("other.txt"))
                zip.write("hello".toByteArray())
                zip.closeEntry()
            }
            assertThrowsIo { runBlocking { LibraryBackup.inspectBackup(app, Uri.fromFile(noManifestZip)) } }

            // 3. Future schemaVersion > SCHEMA_VERSION.
            ZipOutputStream(futureSchemaZip.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(LibraryBackup.MANIFEST_ENTRY))
                zip.write("""{"schemaVersion":99,"books":[]}""".toByteArray())
                zip.closeEntry()
            }
            val futureError = assertThrowsIo { runBlocking { LibraryBackup.inspectBackup(app, Uri.fromFile(futureSchemaZip)) } }
            assertTrue(futureError.message.orEmpty().contains("newer version", ignoreCase = true))

            // 4. Tampered book file (SHA-256 mismatch) fails atomically and leaves no partial file.
            val fakeSha = "a".repeat(64)
            val tamperedManifest = JSONObject().apply {
                put("schemaVersion", 1)
                put("exportedAt", System.currentTimeMillis())
                put("books", JSONArray().put(JSONObject().apply {
                    put("id", fakeSha)
                    put("title", "Tampered Book")
                    put("author", "")
                    put("format", "TXT")
                    put("added", 100L)
                    put("fileEntry", "books/$fakeSha.txt")
                }))
            }
            ZipOutputStream(tamperedZip.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(LibraryBackup.MANIFEST_ENTRY))
                zip.write(tamperedManifest.toString().toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("books/$fakeSha.txt"))
                zip.write("corrupted payload".toByteArray())
                zip.closeEntry()
            }
            val tamperError = assertThrowsIo {
                runBlocking { LibraryBackup.restoreBackup(app, library, Uri.fromFile(tamperedZip), restorePreferences = false) }
            }
            assertTrue(tamperError.message.orEmpty().contains("checksum", ignoreCase = true))
            assertFalse(File(library.booksDirectory(), "$fakeSha.txt").exists())
            assertNull(runBlocking { library.books.findForImport(fakeSha) })

            // 5. Updating an existing book during restore never cascade-deletes extra local bookmarks/highlights.
            txtSource.writeText("Merge safety book content $tag.")
            val book = runBlocking { library.import(Uri.fromFile(txtSource)) }.also { mergeBook = it }
            runBlocking {
                LibraryBackup.exportBackup(app, library, Uri.fromFile(mergeZip), includeBookFiles = false)
                library.books.addBookmark(Bookmark(book.id, "local-bm-$tag", "{}", "Local only bookmark"))
                library.books.insertHighlight(
                    Highlight(
                        bookId = book.id,
                        anchor = "local-hl-$tag",
                        href = "part1.xhtml",
                        locator = "{}",
                        quote = "Local only quote",
                        note = "Must survive restore",
                        color = HighlightColor.PINK.name,
                        chapter = "Section 1",
                    )
                )
                LibraryBackup.restoreBackup(app, library, Uri.fromFile(mergeZip), restorePreferences = false)
                assertNotNull(library.books.findBookmark(book.id, "local-bm-$tag"))
                assertNotNull(library.books.findHighlight(book.id, "local-hl-$tag"))
            }
        } finally {
            LibraryBackup.importSourceOverride = null
            runBlocking {
                mergeBook?.let { library.removeFromShelf(setOf(it.id)) }
            }
            mergeBook?.let { library.file(it).delete() }
            notZip.delete()
            noManifestZip.delete()
            futureSchemaZip.delete()
            tamperedZip.delete()
            mergeZip.delete()
            txtSource.delete()
        }
    }

    private fun assertThrowsIo(block: () -> Unit): IOException {
        try {
            block()
            fail("Expected IOException")
            throw AssertionError("Unreachable")
        } catch (e: IOException) {
            return e
        }
    }

    private fun scrollToControl(selector: BySelector, timeoutMs: Long = 10_000): UiObject2 {
        device.findObject(selector)?.let { return it }
        repeat(4) {
            device.findObject(By.scrollable(true))?.scroll(Direction.DOWN, 0.65f)
            device.findObject(selector)?.let { return it }
        }
        return control(selector, timeoutMs)
    }

    private fun control(selector: BySelector, timeoutMs: Long = 10_000) =
        device.wait(Until.findObject(selector), timeoutMs)
            ?: throw AssertionError("Expected UI control matching $selector within ${timeoutMs}ms").also {
                SystemClock.sleep(100)
            }
}
