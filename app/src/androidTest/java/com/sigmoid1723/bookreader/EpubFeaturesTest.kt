package com.sigmoid1723.bookreader

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.regex.Pattern
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.publication.Locator

@RunWith(AndroidJUnit4::class)
class EpubFeaturesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)
    private val readingPercentage = By.text(Pattern.compile("[0-9]{1,3}% read")).pkg(app.packageName)

    private fun fixture(name: String): Book {
        val local = File(app.cacheDir, name)
        instrumentation.context.assets.open(name).use { input -> local.outputStream().use { input.copyTo(it) } }
        return runBlocking { app.library.import(Uri.fromFile(local)) }
    }

    private fun open(book: Book): ActivityScenario<ReaderActivity> =
        ActivityScenario.launch(Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))

    private fun control(selector: BySelector) =
        requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Missing $selector" }

    private fun tap(label: String) = control(By.text(label)).click()

    private fun await(description: String, condition: () -> Boolean) = await({ description }, condition)

    private fun await(description: () -> String, condition: () -> Boolean) {
        val end = android.os.SystemClock.elapsedRealtime() + 30_000
        while (android.os.SystemClock.elapsedRealtime() < end) {
            if (condition()) return
            Thread.sleep(150)
        }
        fail(description())
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) view.children.forEach { yieldAll(views(it)) }
    }

    private fun visibleContent(scene: ActivityScenario<ReaderActivity>, script: String) {
        val result = AtomicBoolean(false)
        await("Expected visible EPUB content: $script") {
            scene.onActivity { activity ->
                views(activity.window.decorView).filterIsInstance<WebView>().filter { it.isShown }.forEach {
                    it.evaluateJavascript(script) { value -> if (value == "true") result.set(true) }
                }
            }
            result.get()
        }
    }

    private fun assertVerticalSwipesKeepPageStill(scene: ActivityScenario<ReaderActivity>) {
        fun verticalOffsets(): List<Int> {
            var offsets = emptyList<Int>()
            scene.onActivity { activity ->
                val bounds = Rect()
                offsets = views(activity.window.decorView).filterIsInstance<WebView>()
                    .filter { it.isShown && it.getGlobalVisibleRect(bounds) }
                    .map {
                        assertEquals(View.OVER_SCROLL_NEVER, it.overScrollMode)
                        it.scrollY
                    }.toList()
            }
            assertTrue(offsets.isNotEmpty())
            return offsets
        }

        val before = verticalOffsets()
        val x = device.displayWidth / 2
        val top = device.displayHeight / 3
        val bottom = device.displayHeight * 2 / 3
        assertTrue(device.swipe(x, bottom, x, top, 25))
        assertEquals(before, verticalOffsets())
        assertTrue(device.swipe(x, top, x, bottom, 25))
        assertEquals(before, verticalOffsets())
    }

    private fun readerContent(mode: ReadingMode, script: String) = if (mode == ReadingMode.PAGED) {
        "(() => { const frameLeft = 0, frameTop = 0; $script })()"
    } else {
        """(() => {
            for (const frame of window.document.querySelectorAll('section iframe')) {
                const document = frame.contentDocument;
                if (!document?.body) continue;
                const frameRect = frame.getBoundingClientRect();
                const frameLeft = frameRect.left, frameTop = frameRect.top;
                const result = (() => { $script })();
                if (result) return result;
            }
            return null;
        })()"""
    }

    private fun speechHighlightVisible(mode: ReadingMode): String {
        val selector = if (mode == ReadingMode.PAGED) "[data-group=speech] [data-writing-mode]" else ".speech div"
        return """Array.from(document.querySelectorAll('$selector')).some(el => {
            const r = el.getBoundingClientRect();
            return r.width > 0 && r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight;
        })"""
    }

    @Test fun fullScreenSafeAreaMatchesPageInEveryTheme() {
        val original = Appearance.load(app)
        try {
            for (asset in listOf("harbour.epub", "river-survey.pdf")) {
                Appearance().save(app)
                open(fixture(asset)).use { scene ->
                    for (theme in DisplayMode.entries) {
                        revealReaderControls(device)
                        tap("Appearance")
                        tap(theme.label)
                        tap("Apply")
                        control(readingPercentage)
                        device.click(device.displayWidth / 2, device.displayHeight / 2)
                        assertTrue(device.wait(Until.gone(By.desc("Read aloud")), 5_000))

                        val expected = if (asset.endsWith(".pdf")) android.graphics.Color.WHITE else Appearance(theme = theme).pageTheme(app.resources.configuration).backgroundColor
                        await("Fullscreen edge did not match the $theme page in $asset") {
                            var top = 0
                            scene.onActivity {
                                top = ViewCompat.getRootWindowInsets(it.window.decorView)
                                    ?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout())?.top ?: 0
                            }
                            val screen = instrumentation.uiAutomation.takeScreenshot() ?: return@await false
                            try {
                                val x = screen.width * 3 / 4
                                screen.getPixel(x, top / 2) == expected && screen.getPixel(x, top + 2) == expected
                            } finally {
                                screen.recycle()
                            }
                        }
                    }
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun fullScreenKeepsEpubPassage() {
        val original = Appearance.load(app)
        Appearance().save(app)
        fun berthVisible(id: String) = """Array.from(document.getElementById('$id')?.getClientRects() || [])
            .some(r => r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight)"""
        try {
            open(fixture("harbour.epub")).use { scene ->
                revealReaderControls(device)
                tap("Chapters")
                tap("East wharf")
                visibleContent(scene, berthVisible("berth18"))

                val navigator = AtomicReference<EpubNavigatorFragment>()
                scene.onActivity {
                    navigator.set(it.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>().single())
                }
                fun viewport() = runBlocking(Dispatchers.Main) {
                    navigator.get().evaluateJavascript("""(() => {
                        const passage = document.getElementById('berth18').getBoundingClientRect();
                        return [innerWidth, innerHeight, scrollX, scrollY, passage.x, passage.y];
                    })()""")
                }

                fun expectBars(visible: Boolean) {
                    await("System bars did not reach the expected visibility ($visible)") {
                        var reached = false
                        scene.onActivity {
                            val insets = ViewCompat.getRootWindowInsets(it.window.decorView)
                            reached = insets != null &&
                                insets.isVisible(WindowInsetsCompat.Type.statusBars()) == visible &&
                                insets.isVisible(WindowInsetsCompat.Type.navigationBars()) == visible
                        }
                        reached
                    }
                }

                expectBars(true)
                control(readingPercentage)
                assertFalse(device.hasObject(By.text("Previous")))
                assertFalse(device.hasObject(By.text("Next")))
                val originalViewport = requireNotNull(viewport())
                assertNotEquals("null", originalViewport)
                control(By.clazz(WebView::class.java)).click()
                device.wait(Until.findObject(By.text("Got it")), 3_000)?.click()
                expectBars(false)
                assertFalse(device.hasObject(By.desc("Read aloud")))
                assertFalse(device.hasObject(readingPercentage))
                assertEquals(originalViewport, viewport())

                control(By.clazz(WebView::class.java)).click()
                control(readingPercentage)
                expectBars(true)
                assertEquals(originalViewport, viewport())
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun epub2ContentsAndPassageSurviveReflowAndReopen() {
        val book = fixture("harbour.epub")
        val original = Appearance.load(app)
        Appearance().save(app)
        var anchor = 18
        fun berthVisible(number: Int) = """Array.from(document.getElementById('berth$number')?.getClientRects() || [])
            .some(r => r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight)"""
        try {
            open(book).use { scene ->
                revealReaderControls(device)
                tap("Chapters")
                tap("East wharf")
                visibleContent(scene, berthVisible(18))
                tap("Chapters")
                control(By.text("3 of 3"))
                device.pressBack()
                await("Missing saved wharf passage") {
                    val locator = runBlocking { app.library.books.find(book.id)?.locator } ?: return@await false
                    val highlight = JSONObject(locator).optJSONObject("text")?.optString("highlight").orEmpty()
                    val berth = Regex("At berth ([0-9]+)").find(highlight)?.groupValues?.get(1)?.toIntOrNull()
                    if (berth != null && berth in 10..18) anchor = berth
                    berth != null && berth in 10..18
                }
                tap("Appearance")
                control(By.desc("Increase font size")).click()
                tap("Dark")
                findInAppearance(device, By.desc("Page tone: Dark")).click()
                tap("Apply")
                await("Reader did not apply font and theme") {
                    var applied = false
                    scene.onActivity {
                        val settings = it.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>()
                            .firstOrNull()?.settings?.value
                        applied = settings?.theme == Theme.DARK && settings.fontSize == 1.25
                    }
                    applied
                }
                // Reflow may move adjacent paragraphs; the previously visible passage should remain on screen.
                visibleContent(scene, berthVisible(anchor))
            }
            open(book).use { scene ->
                visibleContent(scene, berthVisible(anchor))
            }
            assertEquals(Appearance(125, DisplayMode.DARK, pageTone = PageTone.DARK), Appearance.load(app))
        } finally {
            original.save(app)
        }
    }

    @Test fun comicArtworkRendersInBothReadingModes() {
        val prefs = Appearance.preferencesStore(app)
        val previousMode = prefs.getString("text_mode", null)
        val file = File.createTempFile("pages-", ".cbz", app.cacheDir)
        instrumentation.context.assets.open("formats/pages.cbz").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        file.delete()
        try {
            for (mode in ReadingMode.entries) {
                prefs.edit().putString("text_mode", mode.name).apply()
                open(book).use { scene ->
                    visibleContent(scene, readerContent(mode, """
                        const art = document.querySelector('img');
                        return art?.complete && art.naturalWidth === 160 && art.naturalHeight === 240
                            && art.getBoundingClientRect().width > 0;
                    """))
                    device.wait(Until.findObject(By.text("Got it")), 1_000)?.click()
                    if (!device.hasObject(By.desc("Bookmarks"))) device.pressBack()
                    control(By.desc("Bookmarks"))
                    assertFalse(device.hasObject(By.desc("Read aloud")))
                    assertFalse(device.hasObject(By.desc("Find in book")))
                }
            }
        } finally {
            prefs.edit().putString("text_mode", previousMode).commit()
            runBlocking { app.library.removeFromShelf(setOf(book.id)) }
        }
    }

    @Test fun fixedLayoutEpubRenders() {
        val original = Appearance.load(app)
        Appearance(font = ReadingFont.SANS_SERIF).save(app)
        try {
            open(fixture("atlas.epub")).use { scene ->
                visibleContent(scene, "document.body.innerText.includes('The north pier')")
                assertFalse(device.hasObject(By.desc("Read aloud")))
                revealReaderControls(device)
                tap("Appearance")
                control(By.text("Dark"))
                assertFalse(device.hasObject(By.text("Font size")))
                assertFalse(device.hasObject(By.text("Font")))
                tap("Cancel")
                control(By.clazz(WebView::class.java)).click()
                device.wait(Until.findObject(By.text("Got it")), 3_000)?.click()
                assertTrue(device.wait(Until.gone(By.desc("Read aloud")), 5_000))
                device.pressBack()
                control(By.desc("Read aloud"))
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun reflowableEpubReaches100PercentOnItsFinalScreen() {
        val original = Appearance.load(app)
        val book = fixture("harbour.epub")
        try {
            for (mode in ReadingMode.entries) {
                Appearance(textMode = mode).save(app)
                runBlocking {
                    val publication = app.library.open(book)
                    try {
                        val first = requireNotNull(publication.locatorFromLink(publication.readingOrder.first()))
                        app.library.books.savePosition(book.id, first.toJSON().toString(), null)
                    } finally {
                        publication.close()
                    }
                }
                open(book).use { scene ->
                    revealReaderControls(device)
                    tap("Chapters")
                    tap("The quay")
                    await("Progress did not update at the start of the last chapter in ${mode.label}") {
                        val saved = runBlocking { app.library.books.find(book.id) }
                        val href = saved?.locator?.let { JSONObject(it).getString("href") }
                        href == "quay.xhtml" && saved?.progress?.let { it < 1.0 } == true
                    }
                    if (mode == ReadingMode.PAGED) {
                        scene.onActivity { activity ->
                            val reader = activity.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>().single()
                            val locator = reader.currentLocator.value
                            assertTrue(reader.go(locator.copy(
                                locations = Locator.Locations(progression = 1.0), text = Locator.Text(),
                            ), animated = false))
                        }
                    } else {
                        visibleContent(scene, """(() => {
                            window.scrollTo(0, document.documentElement.scrollHeight);
                            return scrollY + innerHeight + 1 >= document.documentElement.scrollHeight;
                        })()""")
                    }
                    control(By.text("100% read"))
                    await("The library did not save 100% progress in ${mode.label}") {
                        runBlocking { app.library.books.find(book.id)?.progress == 1.0 }
                    }
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun fixedEpubScrollsAcrossPagesAndPreservesThePageWhenSwitchingModes() {
        val original = Appearance.load(app)
        val book = fixedLayoutBook()
        Appearance(font = ReadingFont.SANS_SERIF).save(app)
        try {
            open(book).use { scene ->
                revealReaderControls(device)
                tap("Appearance")
                tap("Continuous scroll")
                tap("Apply")
                visibleContent(scene, fixedPageVisible(1))
                control(By.desc("Full screen")).click()
                val x = device.displayWidth / 2
                device.swipe(x, device.displayHeight * 4 / 5, x, device.displayHeight / 5, 15)
                visibleContent(scene, fixedPageVisible(2))
                revealReaderControls(device)
                tap("Chapters")
                tap("Plate 3")
                visibleContent(scene, fixedPageVisible(3))
                control(By.text("100% read"))
                tap("Appearance")
                tap("Paged")
                tap("Apply")
                visibleContent(scene, "document.getElementById('plate3') !== null")
                control(By.text("100% read"))
                tap("Chapters")
                tap("Plate 2")
                control(By.text("67% read"))
                tap("Chapters")
                tap("Plate 3")
                control(By.text("100% read"))
                await("The library did not save 100% progress for the final plate") {
                    runBlocking { app.library.books.find(book.id)?.progress == 1.0 }
                }
                assertVerticalSwipesKeepPageStill(scene)
                tap("Appearance")
                tap("Continuous scroll")
                tap("Apply")
                visibleContent(scene, fixedPageVisible(3))
            }
            open(book).use { scene -> visibleContent(scene, fixedPageVisible(3)) }

            Appearance().save(app)
            runBlocking {
                val saved = requireNotNull(app.library.books.find(book.id))
                app.library.books.savePosition(book.id, requireNotNull(saved.locator), 2.0 / 3)
            }
            open(book).use { scene ->
                visibleContent(scene, "document.getElementById('plate3') !== null")
                revealReaderControls(device)
                control(By.text("100% read"))
                await("Reopening the last plate did not update the saved percentage") {
                    runBlocking { app.library.books.find(book.id)?.progress == 1.0 }
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun fixedEpubScrollTapsAnInternalLinkAndHighlightsTheSpokenSentence() {
        val original = Appearance.load(app)
        val book = fixedLayoutBook()
        val prefs = ReadAloudService.settings(app)
        val oldSpeed = prefs.getFloat("speed", 1f)
        val bookmark = prefs.getString(book.id, null)
        Appearance(textMode = ReadingMode.CONTINUOUS).save(app)
        prefs.edit().putFloat("speed", .5f).remove(book.id).apply()
        try {
            open(book).use { scene ->
                revealReaderControls(device)
                control(By.desc("Full screen")).click()
                tapFixedPageText(scene, 1, "#next")
                visibleContent(scene, fixedPageVisible(2))
                revealReaderControls(device)
                control(By.desc("Read aloud")).click()
                await("Narration did not start on plate two") {
                    ReadAloudService.state.value.passage?.href?.toString() == "plates/plate2.xhtml"
                }
                tapFixedPageText(scene, 2, "#sentence")
                await("Tapping fixed-layout text did not start its sentence") {
                    ReadAloudService.state.value.passage?.text?.highlight?.trim() == "The second beacon marks the harbour."
                }
                ReadAloudService.send(app, book.id, SpeechCommand.PAUSE)
                visibleContent(scene, "document.querySelectorAll('section')[1]?.querySelector('.speech div')?.offsetWidth > 0")
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", oldSpeed).putString(book.id, bookmark).apply()
            original.save(app)
        }
    }

    private fun fixedPageVisible(page: Int) = """(() => {
        const frame = document.querySelectorAll('section')[$page - 1]?.querySelector('iframe');
        if (!frame?.contentDocument?.getElementById('plate$page')) return false;
        if (frame.contentWindow.getComputedStyle(frame.contentDocument.body).paddingTop !== '120px') return false;
        const r = frame.getBoundingClientRect();
        return r.top < innerHeight && r.bottom > 0;
    })()"""

    private fun tapFixedPageText(scene: ActivityScenario<ReaderActivity>, page: Int, selector: String) {
        val point = AtomicReference<android.graphics.Point>()
        await("Missing $selector on fixed-layout page $page") {
            scene.onActivity { activity ->
                val web = views(activity.window.decorView).filterIsInstance<EpubScrollView>().single()
                val origin = IntArray(2).also(web::getLocationOnScreen)
                web.evaluateJavascript("""(() => {
                    const frame = document.querySelectorAll('section')[$page - 1]?.querySelector('iframe');
                    const element = frame?.contentDocument?.querySelector('$selector');
                    if (!element) return null;
                    const r = frame.getBoundingClientRect();
                    const target = element.getBoundingClientRect();
                    const scale = r.width / frame.clientWidth;
                    return [(r.left + (target.left + 8) * scale) * devicePixelRatio,
                        (r.top + (target.top + target.height / 2) * scale) * devicePixelRatio];
                })()""") { raw ->
                    if (raw.startsWith("[")) {
                        val xy = org.json.JSONArray(raw)
                        point.set(android.graphics.Point(origin[0] + xy.getInt(0), origin[1] + xy.getInt(1)))
                    }
                }
            }
            point.get() != null
        }
        point.get().let { assertTrue(device.click(it.x, it.y)) }
    }

    private fun fixedLayoutBook(): Book {
        val file = File(app.cacheDir, "Fixed layout scroll test.epub")
        val book = try {
            ZipOutputStream(file.outputStream()).use { zip ->
                fun entry(name: String, body: String) {
                    val bytes = body.toByteArray()
                    zip.putNextEntry(ZipEntry(name).apply {
                        if (name == "mimetype") {
                            method = ZipEntry.STORED
                            size = bytes.size.toLong()
                            crc = CRC32().apply { update(bytes) }.value
                        }
                    })
                    zip.write(bytes)
                    zip.closeEntry()
                }
                entry("mimetype", "application/epub+zip")
                entry("META-INF/container.xml", """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                    <rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>""")
                val items = (1..3).joinToString("") { """<item id="p$it" href="plates/plate$it.xhtml" media-type="application/xhtml+xml"/>""" }
                val spine = (1..3).joinToString("") { """<itemref idref="p$it"/>""" }
                val contents = (1..3).joinToString("") { """<li><a href="plates/plate$it.xhtml#plate$it">Plate $it</a></li>""" }
                entry("book.opf", """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
                    <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">fixed-scroll-fixture</dc:identifier>
                    <dc:title>Fixed layout scroll test</dc:title><dc:language>en</dc:language>
                    <meta property="rendition:layout">pre-paginated</meta></metadata>
                    <manifest>$items<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                    <item id="style" href="styles/page.css" media-type="text/css"/></manifest><spine>$spine</spine></package>""")
                entry("nav.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                    <head><title>Chapters</title></head><body><nav epub:type="toc"><ol>$contents</ol></nav></body></html>""")
                entry("styles/page.css", "body { margin: 0; padding: 120px 16px; font-size: 16px; }")
                for (number in 1..3) {
                    val extra = when (number) {
                        1 -> """<a id="next" href="plate2.xhtml#plate2">Go to plate two</a>"""
                        2 -> """<p id="sentence">The second beacon marks the harbour.</p>"""
                        else -> ""
                    }
                    entry("plates/plate$number.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml">
                        <head><title>Plate $number</title><meta name="viewport" content="width=400,height=710"/>
                        <link rel="stylesheet" href="../styles/page.css"/></head><body>
                        <p id="plate$number">The navigator watches the water flow past the lighthouse and waits for the next ship.</p>
                        $extra</body></html>""")
                }
            }
            runBlocking { app.library.import(Uri.fromFile(file)) }
        } finally { file.delete() }
        runBlocking {
            val publication = app.library.open(book)
            try {
                val first = requireNotNull(publication.locatorFromLink(publication.readingOrder.first()))
                app.library.books.savePosition(book.id, first.toJSON().toString(), null)
            } finally { publication.close() }
        }
        return book
    }

    @Test fun legacySepiaThemeBecomesSepiaAccentWithLightDisplayMode() {
        val original = Appearance.load(app)
        try {
            Appearance.preferencesStore(app).edit()
                .putString("theme", "SEPIA")
                .putInt("size", 150)
                .remove(Appearance.ACCENT_KEY)
                .commit()
            val migrated = Appearance.load(app)
            assertEquals(DisplayMode.LIGHT, migrated.theme)
            assertEquals(Accent.SEPIA, migrated.accent)
            assertEquals(150, migrated.percent)
        } finally {
            original.save(app)
        }
    }

    @Test fun systemDefaultFollowsAndroidNightModeInAnOpenBook() {
        val original = Appearance.load(app)
        val systemAppearance = Appearance(theme = DisplayMode.SYSTEM)
        val previousMode = device.executeShellCommand("cmd uimode night").substringAfterLast(':').trim()
        fun setNightMode(mode: String, night: Int) {
            device.executeShellCommand("cmd uimode night $mode")
            await("Android did not apply $mode night mode") {
                (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == night
            }
        }
        fun expectChrome(scene: ActivityScenario<ReaderActivity>, expectedChrome: Int) {
            await("Open reader chrome did not follow Android night mode") {
                var matched = false
                scene.onActivity { reader ->
                    val chrome = views(reader.window.decorView).filterIsInstance<ComposeView>()
                        .filter { it.isShown }.mapNotNull { (it.background as? ColorDrawable)?.color }.toList()
                    matched = chrome.count { it == expectedChrome } == 2
                }
                matched
            }
        }
        try {
            systemAppearance.save(app)
            setNightMode("no", Configuration.UI_MODE_NIGHT_NO)
            open(fixture("harbour.epub")).use { scene ->
                control(By.clazz(WebView::class.java))
                revealReaderControls(device)
                expectChrome(scene, systemAppearance.colors(app.resources.configuration).readerBarSurface.toArgb())
                setNightMode("yes", Configuration.UI_MODE_NIGHT_YES)
                expectChrome(scene, systemAppearance.colors(app.resources.configuration).readerBarSurface.toArgb())
                setNightMode("no", Configuration.UI_MODE_NIGHT_NO)
                expectChrome(scene, systemAppearance.colors(app.resources.configuration).readerBarSurface.toArgb())
            }
        } finally {
            device.executeShellCommand("cmd uimode night $previousMode")
            original.save(app)
        }
    }

    @Test fun appearanceFollowsTheReaderAndLibrary() {
        val original = Appearance.load(app)
        val light = Appearance(125, DisplayMode.LIGHT)
        val dark = light.copy(theme = DisplayMode.DARK, accent = Accent.CHARCOAL)
        val plum = light.copy(accent = Accent.PURPLE, secondary = Accent.BLUE)
        val book = fixture("harbour.epub")
        fun expectLibraryColor(appearance: Appearance) {
            await("Library background did not match ${appearance.theme}") {
                val screen = instrumentation.uiAutomation.takeScreenshot() ?: return@await false
                try {
                    screen.getPixel(screen.width / 50, screen.height / 2) == appearance.colors(app.resources.configuration).background.toArgb()
                } finally {
                    screen.recycle()
                }
            }
        }
        fun chooseAccent(accent: Accent, title: String = "Primary color") {
            val option = By.desc("$title: ${accent.label}")
            repeat(6) {
                device.findObject(option)?.let { it.click(); return }
                control(By.scrollable(true).pkg(app.packageName)).scroll(Direction.DOWN, .65f)
            }
            control(option).click()
        }
        try {
            light.save(app)
            ActivityScenario.launch(MainActivity::class.java).use { libraryScene ->
                expectLibraryColor(light)
                tap("Appearance")
                assertFalse(device.hasObject(By.text("Font size")))
                tap("Dark")
                chooseAccent(Accent.CHARCOAL)
                tap("Apply")
                expectLibraryColor(dark)
                assertEquals(dark, Appearance.load(app))

                libraryScene.onActivity { activity ->
                    activity.startActivity(Intent(activity, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id))
                }
                control(By.clazz(WebView::class.java))
                revealReaderControls(device)
                tap("Chapters")
                lateinit var navigator: EpubNavigatorFragment
                instrumentation.runOnMainSync {
                    val reader = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<ReaderActivity>().single()
                    navigator = reader.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>().single()
                    val chrome = views(reader.window.decorView).filterIsInstance<ComposeView>()
                        .filter { it.isShown }.mapNotNull { (it.background as? ColorDrawable)?.color }.toList()
                    val expected = dark.colors(reader.resources.configuration).readerBarSurface.toArgb()
                    assertTrue("Charcoal dark mode should tint both reader bars",
                        chrome.count { it == expected } == 2)
                    assertEquals(Theme.LIGHT, navigator.settings.value.theme)
                    assertEquals(1.25, navigator.settings.value.fontSize, .001)
                }
                fun expectPassage() = await("The wharf passage went off screen") {
                    runBlocking(Dispatchers.Main) {
                        navigator.evaluateJavascript("""Array.from(document.getElementById('berth18')?.getClientRects() || [])
                            .some(r => r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight)""") == "true"
                    }
                }
                tap("East wharf")
                expectPassage()
                tap("Appearance")
                control(By.text("Reading mode"))
                control(By.text("Font size"))
                chooseAccent(Accent.SEPIA)
                tap("Cancel")
                assertEquals(dark, Appearance.load(app))
                tap("Appearance")
                tap("Light")
                chooseAccent(Accent.PURPLE)
                chooseAccent(Accent.BLUE, "Secondary color")
                tap("Apply")
                await("EPUB navigator did not apply Light") { navigator.settings.value.theme == Theme.LIGHT }
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName)
                val expectedIcon = plum.launcherIcon
                await("Launcher did not follow the primary color") {
                    val activity = app.packageManager.queryIntentActivities(launcherIntent, 0).singleOrNull()?.activityInfo
                    activity?.targetActivity == LauncherActivity::class.java.name &&
                        activity.name == expectedIcon.component(app).className && activity.icon == expectedIcon.resource
                }
                expectPassage()
                device.pressBack()
                expectLibraryColor(plum)
            }
            ActivityScenario.launch(MainActivity::class.java).use { expectLibraryColor(plum) }
            assertEquals(plum, Appearance.load(app))
        } finally {
            original.save(app)
        }
    }

    @Test fun readAloudNotificationKeepsItsIconWhenChangingAccent() {
        val original = Appearance.load(app)
        val book = fixture("harbour.epub")
        val notifications = app.getSystemService(NotificationManager::class.java)
        fun expectOriginalIcon() {
            await("Read-aloud notification should keep its original icon") {
                notifications.activeNotifications.any {
                    val notification = it.notification
                    notification.color == android.graphics.Color.TRANSPARENT &&
                        notification.smallIcon?.resId == R.drawable.bookreader_notification
                }
            }
        }
        try {
            original.copy(accent = Accent.PURPLE).save(app)
            open(book).use { scene ->
                revealReaderControls(device)
                scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START) }
                await("Read aloud should start") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
                expectOriginalIcon()

                original.copy(accent = Accent.GREEN).save(app)
                scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PAUSE) }
                await("Read aloud should pause") { ReadAloudService.state.value.status == SpeechStatus.PAUSED }
                expectOriginalIcon()
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            original.save(app)
        }
    }

    @Test fun switchingEpubReadingModeKeepsTheChapterAndPassage() {
        val original = Appearance.load(app)
        Appearance().save(app)
        val book = fixture("harbour.epub")
        fun berthVisible(number: Int, mode: ReadingMode) = readerContent(mode, """
            const r = document.getElementById('berth$number')?.getBoundingClientRect();
            return r && r.right > 0 && r.left < innerWidth && r.bottom + frameTop > 0 && r.top + frameTop < innerHeight;
        """)
        try {
            open(book).use { scene ->
                revealReaderControls(device)
                tap("Chapters")
                tap("East wharf")
                visibleContent(scene, berthVisible(18, ReadingMode.PAGED))
                tap("Appearance")
                tap("Continuous scroll")
                tap("Apply")
                visibleContent(scene, berthVisible(18, ReadingMode.CONTINUOUS))
                tap("Chapters")
                tap("Departure")
                visibleContent(scene, readerContent(ReadingMode.CONTINUOUS, """
                    return document.location.pathname.endsWith('/start.xhtml') && frameTop === 0;
                """))
                visibleContent(scene, berthVisible(1, ReadingMode.CONTINUOUS))
                control(By.desc("Full screen")).click()
                val x = device.displayWidth / 2
                val y = device.displayHeight / 2
                assertTrue(device.swipe(x / 2, y, 3 * x / 2, y, 20))
                assertTrue(device.swipe(3 * x / 2, y, x / 2, y, 20))
                visibleContent(scene, "window.scrollY === 0 && window.bookreaderPosition?.().page === 0")
                assertTrue(device.swipe(x, y, x, y - device.displayHeight / 4, 35))
                visibleContent(scene, "window.scrollY > 0 && window.bookreaderPosition?.().page === 1")
                visibleContent(scene, """
                    (() => {
                        const chapter = document.querySelectorAll('section')[1];
                        // Rounding to device pixels can leave an exact boundary in the previous chapter.
                        window.scrollTo(0, chapter.offsetTop + 2);
                        const offset = window.scrollY - chapter.offsetTop;
                        return offset >= 0 && offset < 3 && window.bookreaderPosition?.().page === 1;
                    })()
                """)
                revealReaderControls(device)
                tap("Appearance")
                tap("Paged")
                tap("Apply")
                visibleContent(scene, berthVisible(1, ReadingMode.PAGED))
                assertVerticalSwipesKeepPageStill(scene)
                visibleContent(scene, berthVisible(1, ReadingMode.PAGED))
            }
            open(book).use { scene ->
                visibleContent(scene, berthVisible(1, ReadingMode.PAGED))
                scene.onActivity { activity ->
                    val navigator = activity.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>().single()
                    assertTrue(navigator.goForward(animated = false))
                }
                visibleContent(scene, "document.getElementById('berth1') !== null && window.scrollX > innerWidth / 2")
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun tappingTheSecondTxtSentenceStartsThereAndFollowsOntoNextScreen() =
        checkTxtSentenceTap(ReadingMode.PAGED)

    @Test fun switchingTxtReadingModeKeepsTheLineInsideALongParagraph() {
        val original = Appearance.load(app)
        Appearance(textMode = ReadingMode.CONTINUOUS).save(app)
        val file = File(app.cacheDir, "Long paragraph for reading modes.txt")
        val words = (1..350).joinToString(" ") { "Beacon-$it guides the boats along the coast." }
        val book = try {
            file.writeText(words)
            runBlocking { app.library.import(Uri.fromFile(file)) }
        } finally { file.delete() }
        val marker = """(() => {
            const node = document.querySelector('p')?.firstChild;
            if (!node) return null;
            const index = node.data.indexOf('Beacon-145');
            const range = document.createRange();
            range.setStart(node, index);
            range.setEnd(node, index + 10);
            return range.getBoundingClientRect();
        })()"""
        try {
            open(book).use { scene ->
                revealReaderControls(device)
                val visible = """
                    const r = $marker;
                    return r && r.right > 0 && r.left < innerWidth && r.bottom + frameTop > 0 && r.top + frameTop < innerHeight;
                """
                visibleContent(scene, readerContent(ReadingMode.CONTINUOUS, """
                    const markerRect = $marker;
                    if (!markerRect) return false;
                    const target = markerRect.top + frameTop + 2;
                    if (Math.abs(target) < 1) return true;
                    window.scrollBy(0, target);
                    return false;
                """))
                tap("Appearance")
                tap("Paged")
                tap("Apply")
                visibleContent(scene, readerContent(ReadingMode.PAGED, "if (scrollX <= 0) return false; $visible"))
            }
        } finally {
            original.save(app)
        }
    }

    @Test fun tappingTheSecondTxtSentenceInContinuousModeFollowsAndHighlightsIt() =
        checkTxtSentenceTap(ReadingMode.CONTINUOUS)

    private fun checkTxtSentenceTap(mode: ReadingMode) {
        val original = Appearance.load(app)
        Appearance(textMode = mode).save(app)
        val prefs = ReadAloudService.settings(app)
        val oldSpeed = prefs.getFloat("speed", 1f)
        val file = File(app.cacheDir, "Lighthouse cursor.txt")
        file.writeText("The lighthouse keeper watches the water for hours and waits for the last ship to return.\n" +
            "The captain checks the sails and the hull of the old ship.\n" + "Skip this sentence. Start with this sentence.\n" + "\n".repeat(80) +
            "Another beacon marks the entrance to the narrow channel and guides boats to the harbour.\n" +
            "The keeper records the changing tide.\n".repeat(10))
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        try {
            prefs.edit().putFloat("speed", .5f).remove(book.id).apply()
            val start = runBlocking {
                val publication = app.library.open(book)
                try { requireNotNull(publication.locatorFromLink(publication.readingOrder.first())) }
                finally { publication.close() }
            }
            runBlocking { app.library.books.savePosition(book.id, start.toJSON().toString(), null) }
            open(book).use { scene ->
                revealReaderControls(device)
                tap("Appearance")
                control(By.text("Font size"))
                control(By.text("Reading mode"))
                tap("Cancel")
                assertTrue(device.hasObject(By.text(book.title)))
                assertFalse(device.hasObject(By.text("Library")))
                visibleContent(scene, readerContent(mode, "return document.body.innerText.includes('The lighthouse keeper');"))
                if (mode == ReadingMode.PAGED) assertVerticalSwipesKeepPageStill(scene)
                control(By.desc("Read aloud")).click()
                assertTrue("Read aloud should immediately enter full screen",
                    device.wait(Until.gone(By.desc("Read aloud")), 2_000))
                await("Read aloud did not start") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
                val point = AtomicReference<android.graphics.Point>()
                await("The printed paragraph was not visible") {
                    scene.onActivity { activity ->
                        views(activity.window.decorView).filterIsInstance<WebView>().filter { it.isShown }.forEach { web ->
                            val origin = IntArray(2).also(web::getLocationOnScreen)
                            web.evaluateJavascript(readerContent(mode, """
                                const p = Array.from(document.querySelectorAll('p')).find(p => p.textContent.startsWith('Skip this'));
                                if (!p) return null;
                                const range = document.createRange(); range.setStart(p.firstChild, p.textContent.indexOf('with')); range.setEnd(p.firstChild, p.textContent.indexOf('with')+4);
                                const r = range.getClientRects()[0];
                                return [(frameLeft+r.left+8)*devicePixelRatio,(frameTop+r.top+r.height/2)*devicePixelRatio];
                            """)) { raw ->
                                if (raw.startsWith("[")) {
                                    val xy = org.json.JSONArray(raw)
                                    point.set(android.graphics.Point(origin[0]+xy.getDouble(0).toInt(), origin[1]+xy.getDouble(1).toInt()))
                                }
                            }
                        }
                    }
                    point.get() != null
                }
                point.get().let { device.click(it.x, it.y) }
                val deadline = android.os.SystemClock.elapsedRealtime() + 4_000
                while (ReadAloudService.state.value.passage?.text?.highlight?.trim() != "Start with this sentence.") {
                    assertTrue("Tap did not redirect speech: ${ReadAloudService.state.value}", android.os.SystemClock.elapsedRealtime() < deadline)
                    Thread.sleep(50)
                }
                await("Narration did not reach the next TXT screen") {
                    ReadAloudService.state.value.passage?.text?.highlight?.startsWith("Another beacon") == true
                }
                ReadAloudService.send(app, book.id, SpeechCommand.PAUSE)
                visibleContent(scene, readerContent(mode, """
                    const p = Array.from(document.querySelectorAll('p')).find(p => p.textContent.startsWith('Another beacon'));
                    const r = p?.getBoundingClientRect();
                    return r && r.right > 0 && r.left < innerWidth && r.bottom + frameTop > 0 && r.top + frameTop < innerHeight;
                """))
                visibleContent(scene, speechHighlightVisible(mode))
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", oldSpeed).apply()
            original.save(app)
            file.delete()
        }
    }

    @Test fun playbackControlsOverlayThePageAndFontChangesMoveTheSpokenPageBoundary() {
        val original = Appearance.load(app)
        val prefs = ReadAloudService.settings(app)
        val originalSpeed = prefs.getFloat("speed", 1f)
        val file = File(app.cacheDir, "Narration reflow.epub")
        val text = File(app.cacheDir, "narration-reflow.txt")
        val sentence = "At dawn the lantern on the harbour wall is visible from the deck" +
            " and the crew watch the light above the water".repeat(28) + "."
        text.writeText(sentence)
        PlainText.writePublication(text, file, Book("reflow", "Narration reflow", "", "EPUB", 0))
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        try {
            Appearance(percent = 75).save(app)
            prefs.edit().putFloat("speed", .75f).remove(book.id).apply()
            runBlocking {
                val publication = app.library.open(book)
                try {
                    val start = requireNotNull(publication.locatorFromLink(publication.readingOrder.first()))
                    app.library.books.savePosition(book.id, start.toJSON().toString(), null)
                } finally { publication.close() }
            }
            open(book).use { scene ->
                fun navigator(): EpubNavigatorFragment? {
                    var fragment: EpubNavigatorFragment? = null
                    scene.onActivity { fragment = it.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>().firstOrNull() }
                    return fragment
                }
                visibleContent(scene, "document.body.innerText.includes('At dawn the lantern')")
                val beforeReflow = requireNotNull(navigator())
                fun layout(reader: EpubNavigatorFragment): JSONObject? = runBlocking(Dispatchers.Main) {
                    reader.evaluateJavascript("""(() => {
                        const node = document.querySelector('p')?.firstChild;
                        if (!node || !innerWidth) return null;
                        const range = document.createRange();
                        const nextPage = Array.from(node.data.matchAll(/\S+/g)).find(word => {
                            range.setStart(node, word.index); range.setEnd(node, word.index + 1);
                            return scrollX + range.getBoundingClientRect().left >= innerWidth;
                        });
                        return {viewport: [innerWidth, innerHeight, scrollX, scrollY],
                            boundary: nextPage?.index ?? -1};
                    })()""")
                }?.takeIf { it.startsWith("{") }?.let(::JSONObject)
                val silentLayout = requireNotNull(layout(beforeReflow))
                revealReaderControls(device)
                control(By.desc("Read aloud")).click()
                await("Narration did not start the fixture sentence") {
                    ReadAloudService.state.value.passage?.text?.highlight == sentence
                }
                // Keep the spoken word near the start while UI automation sets up the resize.
                // Resume before applying it so the reflow still happens during active playback.
                scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PAUSE) }
                await("Narration did not pause before setting the font size") {
                    ReadAloudService.state.value.status == SpeechStatus.PAUSED
                }
                control(By.desc("Playback controls")).click()
                val originalLayout = requireNotNull(layout(beforeReflow))
                assertEquals("Playback controls repaginated the book", silentLayout.toString(), originalLayout.toString())
                device.pressBack() // Dismiss the playback menu.
                revealReaderControls(device)
                control(By.desc("Read aloud"))
                assertEquals("Showing the reader controls repaginated the book", originalLayout.toString(), layout(beforeReflow).toString())
                tap("Appearance")
                repeat(5) { control(By.desc("Increase font size")).click() }
                scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PLAY) }
                await("Narration did not resume before applying the new font size") {
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING
                }
                val beforeOffset = ReadAloudService.state.value.wordOffset
                tap("Apply")
                var reflowedLayout: JSONObject? = null
                await("The reader did not apply the new font during narration") {
                    val reader = navigator()?.takeIf { it.settings.value.fontSize == 2.0 } ?: return@await false
                    val candidate = layout(reader) ?: return@await false
                    val viewport = candidate.getJSONArray("viewport")
                    val width = viewport.getInt(0)
                    val scrollX = viewport.getInt(2)
                    if (width <= 0 || scrollX % width != 0) return@await false
                    reflowedLayout = candidate
                    true
                }
                val reflowed = requireNotNull(navigator())
                val newLayout = requireNotNull(reflowedLayout)
                val boundary = newLayout.getInt("boundary")
                val oldBoundary = originalLayout.getInt("boundary")
                assertTrue("The larger font should introduce an earlier page break", boundary > 0 &&
                    (oldBoundary < 0 || boundary < oldBoundary))
                assertEquals(0, newLayout.getJSONArray("viewport").getInt(2))
                await({
                    val state = ReadAloudService.state.value
                    "Speech started the reflow at $beforeOffset and reached ${state.wordOffset} (${state.status}), " +
                        "without advancing on page one before boundary $boundary"
                }) {
                    val state = ReadAloudService.state.value
                    state.status == SpeechStatus.PLAYING && state.passage?.text?.highlight == sentence &&
                        state.wordOffset in (beforeOffset + 1) until boundary
                }
                fun currentPage() = runBlocking(Dispatchers.Main) { reflowed.evaluateJavascript("Math.round(scrollX / innerWidth)") }
                assertEquals("The reader turned before the new page boundary", "0", currentPage())
                await("The reader did not turn at the new boundary during the same utterance") {
                    val state = ReadAloudService.state.value
                    state.passage?.text?.highlight == sentence && state.wordOffset >= boundary &&
                        currentPage() == "1"
                }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", originalSpeed).apply()
            original.save(app)
            text.delete()
            file.delete()
        }
    }

    @Test fun epubTurnsOnlyAtTheRenderedBoundaryAtLargeAndSmallFontSizes() {
        val original = Appearance.load(app)
        val prefs = ReadAloudService.settings(app)
        val originalSpeed = prefs.getFloat("speed", 1f)
        val file = File(app.cacheDir, "Sentence boundary.epub")
        val text = File(app.cacheDir, "sentence-fixture.txt")
        val clauses = listOf(
            "while the watch keeps the lantern in sight",
            "and the crew listens for the harbour bell",
            "until the tide turns along the eastern wall",
        )
        val longBlock = (1..64).joinToString(" ") { index ->
            val ending = clauses.take(1 + index % clauses.size).joinToString(" ")
            "Beacon $index guides the small ships across the quiet water and into the harbour $ending."
        }
        text.writeText((1..120).joinToString("\n") { "Entry $it. Read signal $it. Hold steady." } + "\n" + longBlock)
        PlainText.writePublication(text, file, Book("boundary", "Sentence boundary", "", "EPUB", 0))
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        val edges = mutableListOf<Int>()
        try {
            prefs.edit().putFloat("speed", 1f).apply()
            for (size in listOf(175, 75)) {
                prefs.edit().remove(book.id).apply()
                Appearance(percent = size).save(app)
                val first = runBlocking {
                    val pub = app.library.open(book)
                    try { requireNotNull(pub.locatorFromLink(pub.readingOrder.first())) }
                    finally { pub.close() }
                }
                runBlocking { app.library.books.savePosition(book.id, first.toJSON().toString(), null) }
                open(book).use { scene ->
                    visibleContent(scene, "document.body.innerText.includes('Read signal 1.')")
                    revealReaderControls(device)
                    control(By.desc("Read aloud")).click()
                    await("Engine did not start") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
                    lateinit var reader: EpubNavigatorFragment
                    scene.onActivity { reader = it.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>().single() }
                    fun js(code: String) = runBlocking(Dispatchers.Main) { reader.evaluateJavascript(code) }
                    // Ask the actual WebView which lines fit at this size. Watch scroll assignments as well
                    // as scroll events, since navigating to the existing position can look like a refresh.
                    val probe = JSONObject(js("""(() => {
                        const fullyVisible = Array.from(document.querySelectorAll('p')).filter(p => {
                            const r = document.createRange(); r.selectNodeContents(p);
                            return r.getClientRects().length && Array.from(r.getClientRects()).every(b =>
                                b.left >= 0 && b.right <= innerWidth+1 && b.top >= 0 && b.bottom <= innerHeight+1);
                        });
                        const p = fullyVisible.at(-1), node = p.firstChild, first = p.textContent.indexOf('signal');
                        const range = document.createRange(); range.setStart(node, first); range.setEnd(node,first+6);
                        const r = range.getBoundingClientRect(), el = document.scrollingElement;
                        window.pageProbe = {origin: el.scrollLeft, redundant: 0};
                        const prop = Object.getOwnPropertyDescriptor(Element.prototype,'scrollLeft');
                        Object.defineProperty(el,'scrollLeft',{configurable:true,get(){return prop.get.call(this)},set(x){
                            if (Math.abs(x-this.scrollLeft)<1) pageProbe.redundant++;
                            prop.set.call(this,x);
                        }});
                        return {n:Number(p.textContent.match(/Entry (\d+)/)[1]), x:(r.left+r.width/2)*devicePixelRatio,
                            y:(r.top+r.height/2)*devicePixelRatio};
                    })()""")!!)
                    val n = probe.getInt("n")
                    edges.add(n)
                    val origin = IntArray(2)
                    scene.onActivity { activity ->
                        views(activity.window.decorView).filterIsInstance<WebView>().first { it.isShown }.getLocationOnScreen(origin)
                    }
                    device.click(origin[0] + probe.getDouble("x").toInt(), origin[1] + probe.getDouble("y").toInt())
                    await("Tap at ${size}% did not start the middle sentence $n") {
                        ReadAloudService.state.value.passage?.text?.highlight?.trim() == "Read signal $n."
                    }
                    await("Following on-screen sentence was skipped") {
                        ReadAloudService.state.value.passage?.text?.highlight?.trim() == "Hold steady."
                    }
                    assertEquals("Navigated while speech was on screen at ${size}%", "true",
                        js("scrollX === pageProbe.origin && pageProbe.redundant === 0"))
                    await("No automatic page turn at ${size}%") {
                        js("Math.abs(scrollX - pageProbe.origin) >= innerWidth - 1") == "true"
                    }
                    assertEquals("Expected exactly one page turn", "true",
                        js("Math.abs(Math.abs(scrollX - pageProbe.origin) - innerWidth) < 2 && pageProbe.redundant === 0"))
                    // Find a naturally split sentence, with time to observe several spoken words on
                    // both sides. The same sentence need not straddle the page after a font change.
                    val splitResult = js("""(() => {
                        const node = document.querySelector('body > p:last-of-type').firstChild;
                        const range = document.createRange();
                        function pageAt(i) {
                            range.setStart(node,i); range.setEnd(node,i+1);
                            const r = range.getBoundingClientRect();
                            return Math.floor((scrollX+r.left+r.width/2)/innerWidth);
                        }
                        for (const sentence of node.data.matchAll(/Beacon [^.]+\./g)) {
                            const words = Array.from(sentence[0].matchAll(/\S+/g));
                            const first = pageAt(sentence.index);
                            const change = words.findIndex(w => pageAt(sentence.index+w.index) !== first);
                            if (first > 0 && change >= 6 && change <= 20 && change < words.length - 3) return {start:sentence.index,
                                quote:sentence[0], first, boundary:words[change].index};
                        }
                    })()""")
                    val split = JSONObject(requireNotNull(splitResult?.takeUnless { it == "null" }) {
                        "No fixture sentence crossed a rendered page at ${size}%."
                    })
                    val splitQuote = split.getString("quote")
                    val splitStart = SpeechPassage.sentenceAt(first.copyWithLocations(
                        otherLocations = mapOf("cssSelector" to "body > p:last-of-type")),
                        longBlock, split.getInt("start"), "en")!!
                    prefs.edit().putFloat("speed", .5f).apply()
                    ReadAloudService.send(app, book.id, SpeechCommand.START, splitStart)
                    fun spokenPage() = js("Math.round(scrollX/innerWidth)")?.toIntOrNull()
                    await("First part of the split sentence was off screen at ${size}%") {
                        ReadAloudService.state.value.passage?.text?.highlight == splitQuote && spokenPage() == split.getInt("first")
                    }
                    // Turn back one page without relying on fling velocity.
                    val previousPage = split.getInt("first") - 1
                    scene.onActivity { assertTrue(reader.goBackward(animated = false)) }
                    await("The manual page turn did not stick at ${size}%") { spokenPage() == previousPage }
                    val offsetAfterSwipe = ReadAloudService.state.value.wordOffset
                    await("Narration did not advance on the original page at ${size}%") {
                        val state = ReadAloudService.state.value
                        state.passage?.text?.highlight == splitQuote &&
                            state.wordOffset > offsetAfterSwipe && state.wordOffset < split.getInt("boundary")
                    }
                    assertEquals("Speech pulled the reader back before the page boundary", previousPage, spokenPage())
                    await("Reader did not turn mid-sentence at ${size}%") {
                        val state = ReadAloudService.state.value
                        state.passage?.text?.highlight == splitQuote && state.wordOffset >= split.getInt("boundary") &&
                            spokenPage() == split.getInt("first") + 1
                    }
                    ReadAloudService.send(app, book.id, SpeechCommand.STOP)
                    await("Could not stop narration") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
                    prefs.edit().putFloat("speed", 1f).apply()
                }
            }
            assertTrue("Font reflow did not change the measured page end: $edges", edges[0] < edges[1])
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", originalSpeed).apply()
            original.save(app)
            text.delete()
            file.delete()
        }
    }

    @Test fun speechClearsTheFinishedChapterHighlight() {
        val book = fixture("harbour.epub")
        val prefs = ReadAloudService.settings(app)
        val originalSpeed = prefs.getFloat("speed", 1f)
        prefs.edit().putFloat("speed", .5f).apply()
        try {
            val first = runBlocking {
                val publication = app.library.open(book)
                try { requireNotNull(publication.locatorFromLink(publication.readingOrder.first())) }
                finally { publication.close() }
            }
            runBlocking { app.library.books.savePosition(book.id, first.toJSON().toString(), null) }
            open(book).use { scene ->
                visibleContent(scene, "document.body.innerText.includes('The ferry left at dawn.')")
                lateinit var reader: EpubNavigatorFragment
                scene.onActivity {
                    reader = it.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>().single()
                    ReadAloudService.send(it, book.id, SpeechCommand.START, first)
                }
                fun hasHighlight() = runBlocking(Dispatchers.Main) {
                    reader.evaluateJavascript("""Boolean(document.querySelector('[data-group="speech"] [data-writing-mode]'))""")
                }
                await("The last sentence of chapter one was never highlighted") {
                    ReadAloudService.state.value.passage?.href == first.href && hasHighlight() == "true"
                }
                await("Speech did not reach chapter two") {
                    ReadAloudService.state.value.passage?.href.toString() == "quay.xhtml" &&
                        reader.currentLocator.value.href.toString() == "quay.xhtml"
                }
                ReadAloudService.send(app, book.id, SpeechCommand.PAUSE)
                await("Chapter two did not show the current sentence") { hasHighlight() == "true" }

                scene.onActivity { assertTrue(reader.go(first, animated = false)) }
                await("The finished sentence remained highlighted on returning to chapter one") {
                    reader.currentLocator.value.href == first.href && hasHighlight() == "false"
                }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", originalSpeed).apply()
        }
    }

    @Test fun speechCrossesChapterAndHighlightsOnReturn() {
        val book = fixture("harbour.epub")
        val prefs = ReadAloudService.settings(app)
        val originalSpeed = prefs.getFloat("speed", 1f)
        prefs.edit().putFloat("speed", .5f).remove(book.id).apply()
        try {
            val first = runBlocking {
                val publication = app.library.open(book)
                try { requireNotNull(publication.locatorFromLink(publication.readingOrder.first())) }
                finally { publication.close() }
            }
            runBlocking { app.library.books.savePosition(book.id, first.toJSON().toString(), null) }
            open(book).use { scene ->
                visibleContent(scene, "document.body.innerText.includes('The ferry left at dawn.')")
                revealReaderControls(device)
                control(By.desc("Read aloud")).click()
                await("Speech did not start") { ReadAloudService.state.value.passage?.href.toString() == "start.xhtml" }
            }
            await("Narration stopped at the chapter boundary with the reader closed") {
                ReadAloudService.state.value.passage?.href.toString() == "quay.xhtml"
            }
            open(book).use { scene ->
                visibleContent(scene, """Array.from(document.querySelectorAll('[data-group="speech"] [data-writing-mode]'))
                    .some(el => { const r = el.getBoundingClientRect();
                      return r.width > 0 && r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight; })""")
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", originalSpeed).apply()
        }
    }

    @Test fun speechContinuesWithReaderClosedAndAcceptsMediaControls() {
        val book = fixture("harbour.epub")
        val prefs = ReadAloudService.settings(app)
        val oldSpeed = prefs.getFloat("speed", 1f)
        prefs.edit().putFloat("speed", 1f).remove(book.id).apply()
        var controller: MediaController? = null
        val emulator = Build.PRODUCT.contains("sdk")
        try {
            runBlocking {
                val publication = app.library.open(app.library.file(book))
                try {
                    val start = requireNotNull(publication.locatorFromLink(publication.readingOrder[1]))
                    app.library.books.savePosition(book.id, start.toJSON().toString(), null)
                } finally {
                    publication.close()
                }
            }
            open(book).use { scene ->
                visibleContent(scene, "document.body.innerText.includes('At berth 1,')")
                revealReaderControls(device)
                control(By.desc("Speech speed")).click()
                tap("1.25×")
                control(By.desc("Read aloud")).click()
                await("Engine did not play: ${ReadAloudService.state.value}") {
                    check(ReadAloudService.state.value.status != SpeechStatus.ERROR) { ReadAloudService.state.value.toString() }
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING
                }
            }
            val token = SessionToken(app, ComponentName(app, ReadAloudService::class.java))
            val media = MediaController.Builder(app, token).buildAsync().get(15, TimeUnit.SECONDS)
            controller = media
            instrumentation.runOnMainSync {
                assertEquals(1.25f, media.playbackParameters.speed, .001f)
            }
            // A second Android audio client takes focus, as when starting another media app.
            val audio = app.getSystemService(AudioManager::class.java)
            val interruption = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setOnAudioFocusChangeListener { }
                .build()
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(interruption))
            try {
                await("Speech continued after losing audio focus") {
                    ReadAloudService.state.value.status == SpeechStatus.PAUSED
                }
            } finally {
                audio.abandonAudioFocusRequest(interruption)
            }
            instrumentation.runOnMainSync { media.play() }
            await("Speech did not resume after the interruption") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
            if (emulator) device.sleep()
            val first = prefs.getString(book.id, null)
            await("Speech did not advance after closing the reader") {
                val saved = prefs.getString(book.id, null)
                saved != null && first != saved && JSONObject(saved).getString("href") == "quay.xhtml"
            }
            instrumentation.runOnMainSync { media.pause() }
            await("System pause failed") { ReadAloudService.state.value.status == SpeechStatus.PAUSED }
            instrumentation.runOnMainSync { media.play() }
            await("System play failed") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
            instrumentation.runOnMainSync { media.stop() }
            await("System stop failed") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
            assertNotNull(prefs.getString(book.id, null))
            instrumentation.runOnMainSync { media.release() }
            controller = null
            if (emulator) {
                device.wakeUp()
                device.executeShellCommand("wm dismiss-keyguard")
            }
            open(book).use {
                revealReaderControls(device)
                control(By.desc("Read aloud").checked(false)).click()
                await("Saved speech did not resume") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
                control(By.desc("Playback controls")).click()
                control(By.desc("Pause")).click()
                await("Playback menu did not pause") { ReadAloudService.state.value.status == SpeechStatus.PAUSED }
                control(By.desc("Playback controls")).click()
                control(By.desc("Speech speed")).click()
                tap("0.75×")
                await("Playback menu did not save speech speed") { prefs.getFloat("speed", 1f) == 0.75f }
                control(By.desc("Playback controls")).click()
                control(By.desc("Resume")).click()
                await("Playback menu did not resume") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
                val resumedMedia = MediaController.Builder(app, token).buildAsync().get(15, TimeUnit.SECONDS)
                controller = resumedMedia
                instrumentation.runOnMainSync {
                    assertEquals("Resumed media did not use the selected speed", 0.75f, resumedMedia.playbackParameters.speed, .001f)
                }
                control(By.desc("Playback controls")).click()
                control(By.desc("Exit full screen")).click()
                control(By.text("Chapters"))
                assertEquals(SpeechStatus.PLAYING, ReadAloudService.state.value.status)
                assertTrue(device.wait(Until.gone(By.desc("Playback controls")), 5_000))
                control(By.desc("Pause")).click()
                await("Reader toolbar did not pause narration") {
                    ReadAloudService.state.value.status == SpeechStatus.PAUSED
                }
                control(By.desc("Resume")).click()
                await("Reader toolbar did not resume narration") {
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING
                }
                assertTrue(control(By.desc("Read aloud")).isChecked)
                control(By.desc("Full screen")).click()
                control(By.desc("Playback controls")).click()
                control(By.desc("Stop")).click()
                await("Floating Stop did not stop narration") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
                control(By.desc("Read aloud").checked(false))
                control(By.text("Chapters"))
                assertTrue(device.wait(Until.gone(By.desc("Playback controls")), 5_000))
                assertNotNull(prefs.getString(book.id, null))
            }
        } finally {
            if (emulator && !device.isScreenOn) device.wakeUp()
            instrumentation.runOnMainSync { controller?.release() }
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", oldSpeed).apply()
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun sentenceJumpsAndFloatingButtonPositionSurvivePausingAndReopening() {
        val book = fixture("harbour.epub")
        val prefs = ReadAloudService.settings(app)
        val original = prefs.all
        val positionKeys = listOf("floating_playback_x", "floating_playback_y")
        val first = "At berth 1, the tide had left a dark line on the quay."
        val second = "A gull stood on the iron ring while the harbour keeper checked the ropes."
        val third = "She set a lantern beside the painted gate and listened for the ferry."
        val paragraph = "$first $second $third"
        val start = runBlocking {
            val publication = app.library.open(book)
            try {
                val block = requireNotNull(publication.locatorFromLink(publication.readingOrder[1]))
                    .copyWithLocations(otherLocations = mapOf("cssSelector" to "#berth1"))
                requireNotNull(SpeechPassage.sentenceAt(block, paragraph, first.length + 1, "en"))
            } finally {
                publication.close()
            }
        }
        val token = SessionToken(app, ComponentName(app, ReadAloudService::class.java))
        val next = SessionCommand(SpeechCommand.NEXT_SENTENCE.name, Bundle.EMPTY)
        val previous = SessionCommand(SpeechCommand.PREVIOUS_SENTENCE.name, Bundle.EMPTY)
        fun expectPausedAt(sentence: String) {
            val match = runBlocking {
                withTimeoutOrNull(30_000) {
                    ReadAloudService.state.first {
                        it.status == SpeechStatus.PAUSED && it.passage?.text?.highlight?.trim() == sentence
                    }
                }
            }
            assertNotNull("Expected paused speech at $sentence. Actual state was ${ReadAloudService.state.value}", match)
        }

        try {
            prefs.edit().putFloat("speed", .5f).apply()
            val moved = open(book).use { reader ->
                visibleContent(reader, "document.getElementById('berth1') !== null || !!document.body.innerText")
                reader.onActivity { activity ->
                    activity.lifecycleScope.launch {
                        ReadAloudService.state.first {
                            it.bookId == book.id && it.status == SpeechStatus.PLAYING &&
                                it.passage?.text?.highlight?.trim() == second
                        }
                        ReadAloudService.send(activity, book.id, SpeechCommand.PAUSE)
                    }
                    ReadAloudService.send(activity, book.id, SpeechCommand.START, start)
                }
                expectPausedAt(second)
                val button = By.desc("Playback controls")
                val initial = control(button).visibleCenter

                val targetX = device.displayWidth * (if (initial.x < device.displayWidth / 2) 2 else 1) / 3
                val targetY = device.displayHeight * (if (initial.y < device.displayHeight / 2) 2 else 1) / 3
                assertTrue(device.swipe(initial.x, initial.y, targetX, targetY, 35))
                val center = control(button).visibleCenter
                assertTrue("Button stopped at $center instead of near the drop point",
                    kotlin.math.abs(center.x - targetX) < 50 && kotlin.math.abs(center.y - targetY) < 50)
                assertFalse(device.hasObject(By.desc("Next sentence")))

                control(button).click()
                control(By.desc("Previous sentence")).click()
                expectPausedAt(first)
                control(By.desc("Next sentence")).click()
                expectPausedAt(second)

                device.pressBack()
                val corners = listOf(1 to 1, device.displayWidth - 2 to device.displayHeight - 2)
                for ((x, y) in corners) {
                    val position = control(button).visibleCenter
                    assertTrue(device.swipe(position.x, position.y, x, y, 35))
                    val anchor = control(button).visibleCenter
                    control(button).click()
                    val previousSentence = control(By.desc("Previous sentence")).visibleCenter
                    val nextSentence = control(By.desc("Next sentence")).visibleCenter
                    val resume = control(By.desc("Resume")).visibleCenter
                    val stop = control(By.desc(app.getString(R.string.stop_narration))).visibleCenter
                    assertTrue(previousSentence.x < resume.x && resume.x < nextSentence.x && nextSentence.x < stop.x)
                    for (point in listOf(previousSentence, nextSentence, stop)) {
                        assertEquals(resume.y.toDouble(), point.y.toDouble(), 2.0)
                    }
                    // The wider dropdown opens below the top corner and above the bottom one.
                    val below = anchor.y < device.displayHeight / 2
                    assertEquals(below, resume.y > anchor.y)
                    control(By.desc("Speech speed")).click()
                    val speed = control(By.text("0.5×"))
                    assertEquals(below, speed.visibleCenter.y > anchor.y)
                    assertTrue(speed.visibleCenter.x < control(By.text("1×")).visibleCenter.x)
                    speed.click()
                    assertTrue(device.wait(Until.gone(By.text("0.5×")), 5_000))
                    assertEquals(anchor, control(button).visibleCenter)
                }
                control(button).visibleCenter
            }
            val media = MediaController.Builder(app, token).buildAsync().get(15, TimeUnit.SECONDS)
            try {
                instrumentation.runOnMainSync {
                    assertFalse(media.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
                    assertFalse(media.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
                    val buttons = media.mediaButtonPreferences
                    assertEquals(listOf(previous, next), buttons.take(2).map { it.sessionCommand })
                    assertEquals(app.getString(R.string.close_app), buttons.last().displayName.toString())
                }
            } finally {
                instrumentation.runOnMainSync { media.release() }
            }
            val notifications = app.getSystemService(NotificationManager::class.java)
            fun sentenceControls(): Array<Notification.Action>? = notifications.activeNotifications
                .firstNotNullOfOrNull { it.notification.actions?.takeIf { actions ->
                    actions.size == 4 &&
                        actions.first().title.toString() == app.getString(R.string.previous_sentence) &&
                        actions[2].title.toString() == app.getString(R.string.next_sentence) &&
                        actions.last().title.toString() == app.getString(R.string.close_app)
                } }
            await("The media notification should show sentence navigation and Close app") {
                sentenceControls() != null
            }
            val actions = requireNotNull(sentenceControls())
            actions[2].actionIntent.send()
            expectPausedAt(third)
            actions.first().actionIntent.send()
            expectPausedAt(second)
            open(book).use {
                assertEquals(moved, control(By.desc("Playback controls")).visibleCenter)
                val tasks = app.getSystemService(ActivityManager::class.java)
                assertTrue(tasks.appTasks.isNotEmpty())
                val bookmark = prefs.getString(book.id, null)
                assertNotNull(bookmark)
                val disconnected = AtomicBoolean()
                val close = MediaController.Builder(app, token)
                    .setListener(object : MediaController.Listener {
                        override fun onDisconnected(controller: MediaController) {
                            disconnected.set(true)
                        }
                    })
                    .buildAsync().get(15, TimeUnit.SECONDS)
                try {
                    device.pressHome()
                    val result = AtomicReference<ListenableFuture<SessionResult>>()
                    val command = SessionCommand(ReadAloudService.ACTION_CLOSE_APP, Bundle.EMPTY)
                    instrumentation.runOnMainSync {
                        result.set(close.sendCustomCommand(command, Bundle.EMPTY))
                    }
                    assertEquals(SessionResult.RESULT_SUCCESS, result.get().get(5, TimeUnit.SECONDS).resultCode)
                    await("Close app did not clear the media session, notification, and app task") {
                        disconnected.get() && ReadAloudService.state.value.status == SpeechStatus.IDLE &&
                            notifications.activeNotifications.isEmpty() && tasks.appTasks.isEmpty()
                    }
                } finally {
                    instrumentation.runOnMainSync { close.release() }
                }
                assertEquals(bookmark, prefs.getString(book.id, null))
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().apply {
                for (key in positionKeys + "speed") {
                    val saved = original[key] as? Float
                    if (saved == null) remove(key) else putFloat(key, saved)
                }
                val bookmark = original[book.id] as? String
                if (bookmark == null) remove(book.id) else putString(book.id, bookmark)
            }.apply()
        }
    }

    @Test fun closeNotificationActionLaunchesActivityAndStopsReadAloud() {
        val book = fixture("harbour.epub")
        val notifications = app.getSystemService(NotificationManager::class.java)
        val tasks = app.getSystemService(ActivityManager::class.java)
        fun closeAction() = notifications.activeNotifications.firstNotNullOfOrNull {
            it.notification.actions?.takeIf { actions -> actions.size > 1 }
                ?.firstOrNull { action -> action.title.toString() == app.getString(R.string.close_app) }
        }
        try {
            open(book).use { reader ->
                reader.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START) }
                await("Read aloud should start with a Close app action") {
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING && closeAction() != null
                }
                val pendingIntent = requireNotNull(closeAction()).actionIntent
                if (Build.VERSION.SDK_INT >= 31) assertTrue(pendingIntent.isActivity)
                pendingIntent.send()
                await("Close app did not stop read-aloud and remove the notification and app task") {
                    ReadAloudService.state.value.status == SpeechStatus.IDLE &&
                        notifications.activeNotifications.isEmpty() && tasks.appTasks.isEmpty()
                }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
        }
    }

    @Test fun voicePreviewPausesNarrationAndChoicePersistsForTheBook() {
        val book = fixture("harbour.epub")
        val prefs = ReadAloudService.settings(app)
        val key = speechVoiceKey(book.id)
        val oldVoice = prefs.getString(key, null)
        prefs.edit().remove(key).remove(book.id).apply()
        try {
            runBlocking {
                val publication = app.library.open(book)
                try {
                    val start = requireNotNull(publication.locatorFromLink(publication.readingOrder[1]))
                    app.library.books.savePosition(book.id, start.toJSON().toString(), null)
                } finally {
                    publication.close()
                }
            }
            val savedVoice = open(book).use { scene ->
                visibleContent(scene, "document.body.innerText.includes('At berth 1,')")
                revealReaderControls(device)
                tap("Voice")
                control(By.textContains("Recommended"))
                assertEquals(SpeechStatus.IDLE, ReadAloudService.state.value.status)
                tap("Done")
                val narration = control(By.desc("Read aloud"))
                assertTrue(narration.isCheckable)
                assertFalse(narration.isChecked)
                narration.click()
                await("Narration did not start") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
                control(By.desc("Playback controls")).click()
                tap("Voice")
                control(By.text("Read-aloud voice"))
                assertNotNull(device.wait(Until.findObject(By.textContains("Recommended")), 10_000))
                val search = control(By.clazz("android.widget.EditText"))
                search.setText("Voice 1")
                control(By.desc("Preview Voice 1"))
                assertTrue(device.wait(Until.gone(By.desc("Preview Voice 2")), 5_000))
                search.setText("")
                val firstPreview = control(By.desc("Preview Voice 1"))
                device.wait(Until.hasObject(By.desc("Preview Voice 2")), 2_000)
                val previews = device.findObjects(By.descStartsWith("Preview "))
                val alternative = previews.getOrNull(1)
                val preview = alternative ?: firstPreview
                val description = requireNotNull(preview.contentDescription)
                val name = description.removePrefix("Preview ")
                preview.click()
                await("Narration did not pause for the preview") {
                    ReadAloudService.state.value.status == SpeechStatus.PAUSED
                }
                assertNotNull(device.wait(Until.findObject(By.desc(description).enabled(true)), 25_000))
                assertFalse(device.hasObject(By.text("Could not play this voice preview.")))
                control(By.textContains(name)).click()
                await("Voice choice was incorrect") { prefs.contains(key) == (alternative != null) }
                val savedVoice = prefs.getString(key, null)
                if (alternative != null) assertNotEquals(name, savedVoice)
                assertEquals(SpeechStatus.PAUSED, ReadAloudService.state.value.status)
                control(By.desc("Playback controls")).click()
                control(By.desc("Resume")).click()
                await("Narration did not resume with the selected voice") {
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING
                }
                savedVoice
            }
            app.stopService(Intent(app, ReadAloudService::class.java))
            await("Narration did not stop") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
            open(book).use { scene ->
                visibleContent(scene, "document.body.innerText.includes('At berth 1,')")
                revealReaderControls(device)
                control(By.desc("Read aloud").checked(false)).click()
                await("Narration did not restart with the saved voice") {
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING
                }
                control(By.desc("Playback controls")).click()
                tap("Voice")
                control(By.desc("Preview Voice 1"))
                assertEquals(savedVoice, prefs.getString(key, null))
                control(By.textContains("Recommended")).click()
                await("Recommended did not clear the override") { !prefs.contains(key) }
                assertEquals(SpeechStatus.PLAYING, ReadAloudService.state.value.status)
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putString(key, oldVoice).apply()
        }
    }

    @Test fun tappingDifferentSentencesInTheFirstParagraphOfAChapterStartsThere() =
        checkEpubSentenceTap(ReadingMode.PAGED)

    @Test fun tappingDifferentEpubSentencesInContinuousModeHighlightsThem() =
        checkEpubSentenceTap(ReadingMode.CONTINUOUS)

    private fun checkEpubSentenceTap(mode: ReadingMode) {
        val book = fixture("harbour.epub")
        val prefs = ReadAloudService.settings(app)
        val oldSpeed = prefs.getFloat("speed", 1f)
        val oldBookmark = prefs.getString(book.id, null)
        val appearance = Appearance.load(app)
        try {
            prefs.edit().putFloat("speed", .5f).remove(book.id).apply()
            Appearance(textMode = mode).save(app)
            runBlocking {
                val publication = app.library.open(book)
                try {
                    val start = requireNotNull(publication.locatorFromLink(
                        publication.readingOrder[if (mode == ReadingMode.CONTINUOUS) 0 else 1]
                    ))
                    app.library.books.savePosition(book.id, start.toJSON().toString(), null)
                } finally {
                    publication.close()
                }
            }
            open(book).use { scene ->
                visibleContent(scene, readerContent(mode, "return document.getElementById('berth1')?.getBoundingClientRect().left >= 0;"))
                assertFalse(device.hasObject(By.desc("Playback controls")))
                revealReaderControls(device)
                control(By.desc("Read aloud")).click()
                if (mode == ReadingMode.CONTINUOUS) {
                    await("Narration did not start in the visible opening chapter") {
                        ReadAloudService.state.value.passage?.href?.toString() == "start.xhtml"
                    }
                }
                await("Narration did not start at berth 1") {
                    ReadAloudService.state.value.passage?.text?.highlight?.startsWith("At berth 1,") == true
                }
                control(By.desc("Playback controls"))
                visibleContent(scene, speechHighlightVisible(mode))
                for ((word, sentence) in listOf("lantern" to "She set a lantern", "stood" to "A gull stood")) {
                    val point = AtomicReference<android.graphics.Point>()
                    await("The word $word was not visible") {
                        scene.onActivity { activity ->
                            val webViews = views(activity.window.decorView).filterIsInstance<WebView>().filter { it.isShown }
                            for (web in webViews) {
                                val origin = IntArray(2).also(web::getLocationOnScreen)
                                web.evaluateJavascript(readerContent(mode, """
                                    const text = document.getElementById('berth1')?.firstChild;
                                    if (!text) return null;
                                    const start = text.data.indexOf('$word');
                                    const range = document.createRange();
                                    range.setStart(text, start);
                                    range.setEnd(text, start + 2);
                                    const r = range.getBoundingClientRect();
                                    if (r.left < 0 || r.right > innerWidth || r.top + frameTop < 0 || r.bottom + frameTop > innerHeight) return null;
                                    return [(frameLeft + r.left + r.width / 2) * devicePixelRatio, (frameTop + r.top + r.height / 2) * devicePixelRatio];
                                """)) { raw ->
                                    if (raw.startsWith("[")) {
                                        val xy = org.json.JSONArray(raw)
                                        point.set(android.graphics.Point(origin[0] + xy.getDouble(0).toInt(), origin[1] + xy.getDouble(1).toInt()))
                                    }
                                }
                            }
                        }
                        point.get() != null
                    }
                    val before = requireNotNull(ReadAloudService.state.value.passage)
                    point.get().let { assertTrue(device.click(it.x, it.y)) }
                    val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
                    while (true) {
                        val state = ReadAloudService.state.value
                        val actual = state.passage
                        if (actual != before && actual?.text?.highlight?.startsWith(sentence) == true) break
                        assertTrue("Tapping $word did not start $sentence: $state", android.os.SystemClock.elapsedRealtime() < deadline)
                        Thread.sleep(50)
                    }
                    visibleContent(scene, speechHighlightVisible(mode))
                }
                revealReaderControls(device)
                control(By.desc("Read aloud")).click()
                await("Narration did not stop") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
                assertFalse(device.hasObject(By.descStartsWith("Resume read aloud")))
                val bookmark = requireNotNull(Locator.fromJSON(JSONObject(requireNotNull(prefs.getString(book.id, null)))))
                tap("Chapters")
                if (mode == ReadingMode.CONTINUOUS) {
                    tap("East wharf")
                    visibleContent(scene, readerContent(mode, """
                        const berth18 = document.getElementById('berth18');
                        return document.location.pathname.endsWith('/quay.xhtml') &&
                            berth18 && frameTop + berth18.getBoundingClientRect().top < innerHeight;
                    """))
                } else {
                    tap("Departure")
                    visibleContent(scene, readerContent(mode, """
                        return document.location.pathname.endsWith('/start.xhtml') && frameTop === 0;
                    """))
                }
                control(By.descStartsWith("Resume read aloud from The quay")).click()
                await("Resume did not return to the saved sentence") {
                    val passage = ReadAloudService.state.value.passage
                    passage?.href == bookmark.href && passage?.text?.highlight == bookmark.text.highlight
                }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            appearance.save(app)
            prefs.edit().putFloat("speed", oldSpeed).putString(book.id, oldBookmark).apply()
        }
    }
}
