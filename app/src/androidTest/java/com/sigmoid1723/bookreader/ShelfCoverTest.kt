package com.sigmoid1723.bookreader

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfCoverTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val library = app.library

    @Test fun cachesEmbeddedArtAndOpeningPagePreviews() = runBlocking {
        val fixture = asset("field-notes.epub")
        val withCover = File.createTempFile("embedded-", ".epub", app.cacheDir)
        val withoutCover = File.createTempFile("opening-", ".epub", app.cacheDir)
        val pdf = asset("river-survey.pdf").apply { appendText("\n% $name\n") }
        val txt = File.createTempFile("opening-", ".txt", app.cacheDir)
        val sources = listOf(withCover, withoutCover, pdf, txt)
        val books = mutableListOf<Book>()
        try {
            makeEpub(fixture, withCover, embedded = true)
            makeEpub(fixture, withoutCover, embedded = false)
            txt.writeBytes("\uFEFFOpening lines\nTwo more words".toByteArray(Charsets.UTF_16LE))
            for (source in sources) books += library.import(Uri.fromFile(source))
            val (embedded, opening, document, plainText) = books

            for (book in books) library.covers.cache(book)
            val reloaded = ShelfCovers(app, library)
            assertNull(reloaded.memoryCover(embedded))
            val artwork = requireNotNull(reloaded.load(embedded))
            assertSame(artwork, reloaded.memoryCover(embedded))
            assertSame(artwork, reloaded.load(embedded))
            assertEquals(Color.BLUE, artwork.getPixel(artwork.width / 2, artwork.height / 2))
            val firstPage = reloaded.load(opening)
            assertNotNull("The EPUB opening page rendered", firstPage)
            assertEquals(Color.GREEN, requireNotNull(firstPage).getPixel(firstPage.width / 2, firstPage.height / 2))
            for (book in listOf(document, plainText)) {
                val preview = requireNotNull(reloaded.load(book))
                val pixels = IntArray(preview.width * preview.height)
                preview.getPixels(pixels, 0, preview.width, 0, 0, preview.width, preview.height)
                assertTrue("${book.format} preview contains visible text",
                    pixels.any { Color.red(it) < 120 && Color.green(it) < 120 && Color.blue(it) < 120 })
            }
        } finally {
            library.removeFromShelf(books.map { it.id }.toSet())
            (sources + fixture).forEach { it.delete() }
        }
    }

    @Test fun enteringSelectionKeepsTitleDimensionsInBothTabs() {
        val books = mutableListOf<Book>()
        val sources = List(2) { File.createTempFile("Reading across the coast and through the valley ", ".txt", app.cacheDir) }
        val device = UiDevice.getInstance(instrumentation)
        fun control(label: String) = requireNotNull(device.wait(Until.findObject(By.text(label)), 15_000)) {
            "Missing '$label'."
        }
        val preferences = app.getSharedPreferences("library", 0)
        val sort = preferences.getString("sort", null)
        preferences.edit().putString("sort", LibrarySort.RECENTLY_ADDED.name).apply()
        try {
            runBlocking {
                sources.forEachIndexed { index, source ->
                    source.writeText("A sample reading for ${source.name}")
                    books += library.import(Uri.fromFile(source), imported = index == 0)
                }
                library.books.setStarred(books.first().id, true)
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                val tabs = listOf("Imported", "Recently opened")
                for ((tab, book) in tabs.zip(books)) {
                    control(tab).click()
                    val before = control(book.title).visibleBounds
                    val otherTab = tabs.single { it != tab }
                    for (useBack in listOf(false, true)) {
                        control("Select").click()
                        control("0 selected")
                        control(tab)
                        assertTrue(device.wait(Until.gone(By.text(otherTab)), 5_000))
                        assertEquals(tab, before, control(book.title).visibleBounds)
                        if (useBack) device.pressBack() else control("Cancel").click()
                        assertTrue(device.wait(Until.gone(By.text("0 selected")), 15_000))
                        control(tab)
                        control(otherTab)
                        assertEquals(tab, before, control(book.title).visibleBounds)
                    }
                }
            }
        } finally {
            preferences.edit().putString("sort", sort).apply()
            runBlocking { library.removeFromShelf(books.map { it.id }.toSet()) }
            sources.forEach { it.delete() }
        }
    }

    private fun asset(name: String) = File.createTempFile("cover-fixture-", ".${name.substringAfterLast('.')}", app.cacheDir)
        .apply {
            instrumentation.context.assets.open(name).use { input -> outputStream().use { input.copyTo(it) } }
        }

    private fun makeEpub(fixture: File, target: File, embedded: Boolean) {
        ZipFile(fixture).use { zip ->
            ZipOutputStream(target.outputStream()).use { out ->
                for (entry in zip.entries()) {
                    out.putNextEntry(if (entry.name == "mimetype") ZipEntry(entry) else ZipEntry(entry.name))
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    when (entry.name) {
                        "book.opf" -> {
                            val item = if (embedded) """<item id="image" href="cover.png" media-type="image/png" properties="cover-image"/>"""
                                else """<item id="css" href="opening.css" media-type="text/css"/>"""
                            out.write(bytes.decodeToString()
                                .replace(">field-notes</dc:identifier>", ">${target.nameWithoutExtension}</dc:identifier>")
                                .replace("</manifest>", "$item</manifest>").encodeToByteArray())
                        }
                        "one.xhtml" -> if (embedded) out.write(bytes) else out.write(bytes.decodeToString()
                            .replace("</head>", """<link rel="stylesheet" href="opening.css"/></head>""").encodeToByteArray())
                        else -> out.write(bytes)
                    }
                    out.closeEntry()
                }
                if (embedded) {
                    out.putNextEntry(ZipEntry("cover.png"))
                    val cover = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
                    try {
                        cover.eraseColor(Color.BLUE)
                        assertTrue(cover.compress(Bitmap.CompressFormat.PNG, 100, out))
                    } finally {
                        cover.recycle()
                    }
                } else {
                    out.putNextEntry(ZipEntry("opening.css"))
                    out.write("html { background: #00ff00; }".encodeToByteArray())
                }
                out.closeEntry()
            }
        }
    }
}
