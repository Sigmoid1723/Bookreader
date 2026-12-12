package com.sigmoid1723.bookreader

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject
import androidx.test.uiautomator.UiSelector
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class PickerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun pickScannedPdfAndResumeFromOfflineShelf() {
        val name = "Bookreader-scan-${System.nanoTime()}.pdf"
        val resolver = instrumentation.targetContext.contentResolver
        val source = createDownload(name, "application/pdf", assetBytes("scan.pdf"))
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                pickDownload(name)

                // Re-importing this fixture on a phone can restore an earlier test's saved page.
                check(device.findObject(UiSelector().descriptionStartsWith("PDF page ")).waitForExists(15_000))
                revealReaderControls(device)
                val pageCounter = device.findObject(UiSelector().textMatches("[1-3] / 3"))
                check(pageCounter.waitForExists(15_000)) { "The scanned PDF did not open." }
                pageCounter.click()
                val field = device.findObject(UiSelector().className("android.widget.EditText"))
                assertTrue(field.setText("3"))
                text("Go").click()
                text("3 / 3")
                val percentage = UiSelector().packageName(instrumentation.targetContext.packageName).text("100% read")
                assertTrue(device.findObject(percentage).waitForExists(10_000))
                assertFalse(device.findObject(UiSelector().text("Previous")).exists())
                assertFalse(device.findObject(UiSelector().text("Next")).exists())
                device.pressBack()
                text("Import book")
                assertTrue(resolver.delete(source, null, null) > 0)
                openShelfBook("Scanned sample")
                check(device.findObject(UiSelector().descriptionStartsWith("PDF page ")).waitForExists(15_000))
                revealReaderControls(device)
                text("3 / 3")
                device.pressBack()
            }
        } finally {
            resolver.delete(source, null, null)
        }
    }

    @Test fun pickPlainTextAndResumeAfterSourceDeletion() {
        val app = instrumentation.targetContext.applicationContext as BookreaderApp
        val title = "Walking notes ${System.nanoTime()}"
        val name = "$title.txt"
        val firstLine = "Café <map> & नदी"
        val lastLine = "The trail ends here."
        val contents = buildString {
            append("\uFEFF$firstLine\r\n$title\r\n\r\n")
            while (length < 33_000) append("Along the trail, the river bends. ")
            append("\r\n$lastLine")
        }.toByteArray()
        val id = MessageDigest.getInstance("SHA-256").digest(contents).joinToString("") { "%02x".format(it) }
        val resolver = app.contentResolver
        val source = createDownload(name, "text/plain", contents)
        // isReadingText checks the paged navigator. A continuous reader uses a different WebView.
        val prefs = Appearance.preferencesStore(app)
        val previousMode = prefs.getString("text_mode", null)
        try {
            prefs.edit().putString("text_mode", ReadingMode.PAGED.name).apply()
            ActivityScenario.launch(MainActivity::class.java).use {
                pickDownload(name)
                text(firstLine)
                val book = requireNotNull(runBlocking { app.library.books.find(id) })
                assertEquals("TXT", book.format)
                assertEquals(title, book.title)
                assertArrayEquals(contents, app.library.file(book).readBytes())
                revealReaderControls(device)
                text("Chapters").click()
                text("Section 2").click()
                text(lastLine)
                assertTrue("The reading position did not reach Section 2", device.wait({ _: UiDevice ->
                    val locator = runBlocking { app.library.books.find(id)?.locator }
                    locator?.let { JSONObject(it).optString("href") } == "part2.xhtml"
                }, 15_000))
                device.pressBack()
                text("Import book")
                assertTrue(resolver.delete(source, null, null) > 0)
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                openShelfBook(title)
                assertTrue("The reopened reader did not display Section 2", device.wait({ _: UiDevice ->
                    isReadingText("part2.xhtml", lastLine)
                }, 20_000))
                revealReaderControls(device)
                device.pressBack()
            }
        } finally {
            prefs.edit().putString("text_mode", previousMode).commit()
            resolver.delete(source, null, null)
            runBlocking { app.library.removeFromShelf(setOf(id)) }
        }
    }

    @Test fun pickMultipleFilesKeepsValidBooksOnShelfAndReportsFailure() {
        val app = instrumentation.targetContext.applicationContext as BookreaderApp
        val suffix = System.nanoTime().toString()
        val title = "Batch notes $suffix"
        val invalidName = "Batch damaged $suffix.epub"
        val pdfName = "Batch survey $suffix.pdf"
        val txtBytes = "Walking notes for batch $suffix.".toByteArray()
        val pdfBytes = assetBytes("river-survey.pdf") + "\n% $suffix\n".toByteArray()
        val ids = listOf(txtBytes, pdfBytes).map { bytes ->
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }
        val sources = listOf(
            createDownload(invalidName, "application/epub+zip", "Damaged EPUB $suffix".toByteArray()),
            createDownload("$title.txt", "text/plain", txtBytes),
            createDownload(pdfName, "application/pdf", pdfBytes),
        )
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                text("Import book").click()
                showDownloads()
                assertTrue(text(invalidName).longClick())
                assertTrue(text("$title.txt").click())
                assertTrue(text(pdfName).click())
                val confirm = device.findObject(UiSelector().textMatches("(?i)Select|Open"))
                assertTrue("The system picker did not offer to confirm the selection.", confirm.waitForExists(15_000))
                assertTrue(confirm.click())

                text("Import results")
                val report = device.findObject(UiSelector().textContains(invalidName))
                assertTrue(report.waitForExists(15_000))
                assertTrue(report.text.contains("2 files imported."))
                text("Close").click()
                text("Import book")
                runBlocking {
                    val entries = ids.map { requireNotNull(app.library.books.find(it)) }
                    assertTrue(entries.all { it.imported && it.lastReadAt == null })
                    assertEquals(listOf("TXT", "PDF"), entries.map { it.format })
                    assertArrayEquals(txtBytes, app.library.file(entries[0]).readBytes())
                    assertArrayEquals(pdfBytes, app.library.file(entries[1]).readBytes())
                }
                openShelfBook(title)
                text("Walking notes for batch $suffix.")
                revealReaderControls(device)
                device.pressBack()
            }
        } finally {
            sources.forEach { app.contentResolver.delete(it, null, null) }
            runBlocking { app.library.removeFromShelf(ids.toSet()) }
        }
    }

    @Test fun openWithPdfResumesTheSameShelfEntry() {
        val app = instrumentation.targetContext.applicationContext as BookreaderApp
        val bytes = assetBytes("scan.pdf") + "\n% ${System.nanoTime()}\n".toByteArray()
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val source = createDownload("View-${System.nanoTime()}.pdf", "application/pdf", bytes)
        try {
            ActivityScenario.launch<MainActivity>(viewBook(source, "application/pdf")).use { scene ->
                val page = device.findObject(UiSelector().description("PDF page 1 of 3"))
                assertTrue(page.waitForExists(15_000))
                revealSilentReaderControls()
                text("1 / 3").click()
                assertTrue(device.findObject(UiSelector().className("android.widget.EditText")).setText("3"))
                text("Go").click()
                text("3 / 3")
                device.pressBack()
                text("Add to library")
                assertFalse(device.findObject(UiSelector().text("Import book")).exists())
                text("Select").click()
                text("0 selected")
                text("Cancel").click()
                scene.recreate()
                text("Add to library")
                scene.onActivity { it.startActivity(viewBook(source, "application/pdf")) }
                assertTrue(device.findObject(UiSelector().description("PDF page 3 of 3")).waitForExists(15_000))
                runBlocking {
                    val book = app.library.books.observeBooks().first().single { it.id == id }
                    assertFalse(book.imported)
                    assertEquals("3", book.locator)
                    assertArrayEquals(bytes, app.library.file(book).readBytes())
                }
                revealReaderControls(device)
                device.pressBack()
                text("Add to library").click()
                text("Starred")
                text("Import book")
                val added = requireNotNull(runBlocking { app.library.books.find(id) })
                assertTrue(added.imported)
                assertEquals("3", added.locator)
            }
        } finally {
            app.contentResolver.delete(source, null, null)
            runBlocking { app.library.removeFromShelf(setOf(id)) }
        }
    }

    @Test fun openWithMarkdownShowsChaptersAndReadableText() {
        val app = instrumentation.targetContext.applicationContext as BookreaderApp
        val title = "Travel notes ${System.nanoTime()}"
        val bytes = "# $title\n\nAt the **station**.\n\n## Departure\n\nThe train leaves.".toByteArray()
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val source = createDownload("$title.md", "text/markdown", bytes)
        try {
            ActivityScenario.launch<MainActivity>(viewBook(source, "text/markdown")).use {
                text("At the station.")
                val book = requireNotNull(runBlocking { app.library.books.find(id) })
                assertEquals("MD", book.format)
                assertEquals(title, book.title)
                assertFalse(book.imported)
                revealSilentReaderControls()
                text("Chapters").click()
                text("Departure").click()
                text("The train leaves.")
            }
        } finally {
            app.contentResolver.delete(source, null, null)
            runBlocking { app.library.removeFromShelf(setOf(id)) }
        }
    }

    @Test fun openWithEpubOpensReader() {
        val source = createDownload("View-${System.nanoTime()}.epub", "application/epub+zip",
            assetBytes("field-notes.epub"))
        try {
            ActivityScenario.launch<MainActivity>(viewBook(source, "application/epub+zip")).use {
                val passage = UiSelector().textMatches("Rain on the station roof\\.|The morning sun broke through\\.")
                assertTrue(device.findObject(passage).waitForExists(15_000))
                revealSilentReaderControls()
                text("Field Notes")
                text("Chapters")
                device.pressBack()
            }
        } finally {
            instrumentation.targetContext.contentResolver.delete(source, null, null)
        }
    }

    private fun revealSilentReaderControls() {
        assertFalse(device.findObject(UiSelector().description("Read aloud")).exists())
        assertFalse(device.findObject(UiSelector().description("Playback controls")).exists())
        revealReaderControls(device)
    }

    private fun viewBook(source: Uri, type: String) = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(source, type)
        setPackage(instrumentation.targetContext.packageName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun assetBytes(name: String) = instrumentation.context.assets.open(name).use { it.readBytes() }

    private fun createDownload(name: String, mimeType: String, bytes: ByteArray): Uri {
        val resolver = instrumentation.targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val source = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            requireNotNull(resolver.openOutputStream(source)).use { it.write(bytes) }
            resolver.update(source, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return source
        } catch (e: Exception) {
            resolver.delete(source, null, null)
            throw e
        }
    }

    private fun pickDownload(name: String) {
        text("Import book").click()
        val recent = device.findObject(UiSelector().text(name))
        if (recent.waitForExists(4_000)) {
            recent.click()
        } else {
            showDownloads()
            text(name).click()
        }
    }

    private fun showDownloads() {
        device.findObject(UiSelector().description("Show roots")).click()
        device.waitForIdle()
        val downloads = device.findObject(UiSelector().textMatches("Downloads?"))
        check(downloads.waitForExists(15_000)) { "The system picker's download folder was unavailable." }
        downloads.click()
    }

    @OptIn(ExperimentalReadiumApi::class)
    private fun isReadingText(href: String, text: String): Boolean = runBlocking(Dispatchers.Main) {
        val reader = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<ReaderActivity>().singleOrNull() ?: return@runBlocking false
        val navigator = reader.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>()
            .singleOrNull() ?: return@runBlocking false
        navigator.currentLocator.value.href.toString() == href &&
            navigator.evaluateJavascript("document.body?.innerText.trim() === ${JSONObject.quote(text)}") == "true"
    }

    private fun openShelfBook(title: String) {
        val search = device.findObject(UiSelector().description("Search library"))
        assertTrue(search.waitForExists(10_000))
        assertTrue(search.click())
        val field = device.findObject(UiSelector().className("android.widget.EditText"))
        assertTrue(field.setText(title))
        device.pressBack() // Dismiss the keyboard, keeping the query.
        val result = device.findObject(UiSelector().text(title).className("android.widget.TextView"))
        check(result.waitForExists(15_000)) { "Could not find '$title' on the library shelf." }
        assertTrue(result.click())
    }

    private fun text(label: String): UiObject {
        val target = device.findObject(UiSelector().text(label))
        check(target.waitForExists(15_000)) { "Could not find '$label' in ${device.currentPackageName}." }
        return target
    }
}
