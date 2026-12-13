package com.sigmoid1723.bookreader

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi

class PageToneTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    @Test
    @OptIn(ExperimentalReadiumApi::class)
    fun freshInstallDefaultsToLightThemeAndLightPageTone() {
        val original = Appearance.load(app)
        val prefs = Appearance.preferencesStore(app)
        val nightConfig = Configuration(app.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        try {
            prefs.edit().clear().commit()
            val fresh = Appearance.load(app)
            assertEquals(DisplayMode.LIGHT, fresh.theme)
            assertEquals(PageTone.LIGHT, fresh.pageTone)
            assertFalse(fresh.theme.isDark(nightConfig))
            assertEquals(Theme.LIGHT, fresh.pageTheme(nightConfig))

            prefs.edit().putString("theme", "DARK").putString("page_tone", "MATCH_APP").commit()
            assertEquals(PageTone.DARK, Appearance.load(app).pageTone)

            prefs.edit().putString("theme", "LIGHT").putString("page_tone", "MATCH_APP").commit()
            assertEquals(PageTone.LIGHT, Appearance.load(app).pageTone)

            prefs.edit().putString("theme", "SYSTEM").putString("page_tone", "MATCH_APP").commit()
            assertEquals(PageTone.LIGHT, Appearance.load(app).pageTone)

            prefs.edit().putString("page_tone", "SEPIA").commit()
            assertEquals(PageTone.SEPIA, Appearance.load(app).pageTone)
        } finally {
            original.save(app)
        }
    }

    @Test
    fun sepiaPageToneAppliesAndPersistsIndependentlyOfAppThemeInBothModes() = withBook("epub", { file ->
        instrumentation.context.assets.open("harbour.epub").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
    }) { book ->
        val darkAppearance = Appearance(
            theme = DisplayMode.DARK,
            accent = Accent.TEAL,
            secondary = Accent.CRIMSON,
            pageTone = PageTone.DARK,
        )
        val expectedChrome = darkAppearance.colors(app.resources.configuration).readerBarSurface.toArgb()

        for (mode in ReadingMode.entries) {
            darkAppearance.copy(textMode = mode).save(app)
            resetPosition(book)
            open(book).use { reader ->
                assertPageBackground(reader, expectedRgb = "rgb(0, 0, 0)")
                revealReaderControls(device)
                assertChromeColor(reader, expectedChrome)

                control(By.text("Appearance")).click()
                control(By.text("Apply"))
                for (tone in PageTone.entries) {
                    findInAppearance(device, By.desc("Page tone: ${tone.label}"))
                }
                assertFalse(device.hasObject(By.text("Match app")))
                control(By.text("Cancel")).click()

                selectPageTone(device, PageTone.SEPIA)
                assertPageBackground(reader, expectedRgb = "rgb(250, 244, 232)")
                assertChromeColor(reader, expectedChrome)
                await("Warm page tone did not persist independently") {
                    val saved = Appearance.load(app)
                    saved.pageTone == PageTone.SEPIA &&
                        saved.theme == DisplayMode.DARK &&
                        saved.accent == Accent.TEAL &&
                        saved.secondary == Accent.CRIMSON
                }
            }
            open(book).use { reader ->
                assertPageBackground(reader, expectedRgb = "rgb(250, 244, 232)")
                selectPageTone(device, PageTone.LIGHT)
                assertPageBackground(reader, expectedRgb = "rgb(255, 255, 255)")
                assertChromeColor(reader, expectedChrome)
                await("Light page tone did not persist independently") {
                    val saved = Appearance.load(app)
                    saved.pageTone == PageTone.LIGHT && saved.theme == DisplayMode.DARK
                }
                selectPageTone(device, PageTone.DARK)
                assertPageBackground(reader, expectedRgb = "rgb(0, 0, 0)")
                await("Dark page tone did not restore") {
                    Appearance.load(app).pageTone == PageTone.DARK
                }
            }
        }
    }

    @Test
    @OptIn(ExperimentalReadiumApi::class)
    fun sepiaPageToneDoesNotAffectFixedLayoutEpubOrPdf() {
        val original = Appearance.load(app)
        val fixedBook = importAsset("atlas.epub")
        val pdfBook = importAsset("river-survey.pdf")
        try {
            Appearance(
                theme = DisplayMode.DARK,
                pageTone = PageTone.SEPIA,
                accent = Accent.OLIVE,
            ).save(app)

            open(fixedBook).use { reader ->
                control(By.clazz(WebView::class.java))
                reader.onActivity { activity ->
                    val navigator = activity.supportFragmentManager.fragments
                        .filterIsInstance<EpubNavigatorFragment>().single()
                    assertEquals(Theme.DARK, navigator.settings.value.theme)
                }
                revealReaderControls(device)
                control(By.text("Appearance")).click()
                control(By.text("Apply"))
                assertFalse(device.hasObject(By.text("Page tone")))
                control(By.text("Cancel")).click()
            }

            open(pdfBook).use {
                revealReaderControls(device)
                control(By.text("Appearance")).click()
                control(By.text("Invert page colors"))
                assertFalse(device.hasObject(By.text("Page tone")))
                control(By.text("Cancel")).click()
            }
        } finally {
            original.save(app)
            runBlocking { app.library.removeFromShelf(setOf(fixedBook.id, pdfBook.id)) }
        }
    }

    @Test
    fun extraAccentsApplyAndPersistFromLibrary() {
        val original = Appearance.load(app)
        fun chooseAccent(title: String, accent: Accent) {
            val option = By.desc("$title: ${accent.label}")
            repeat(6) {
                device.findObject(option)?.let { it.click(); return }
                device.findObject(By.scrollable(true))?.scroll(androidx.test.uiautomator.Direction.DOWN, .65f)
            }
            control(option).click()
        }
        try {
            Appearance(theme = DisplayMode.LIGHT, accent = Accent.GREEN, secondary = Accent.PURPLE).save(app)
            ActivityScenario.launch(MainActivity::class.java).use {
                control(By.text("Appearance")).click()
                control(By.text("Apply"))
                assertNotNull(device.wait(Until.findObject(By.desc("Primary color: ${Accent.CRIMSON.label}")), 5_000)
                    ?: run {
                        chooseAccent("Primary color", Accent.CRIMSON)
                        device.findObject(By.desc("Primary color: ${Accent.CRIMSON.label}"))
                    })
                chooseAccent("Primary color", Accent.TEAL)
                chooseAccent("Secondary color", Accent.OLIVE)
                control(By.text("Apply")).click()
                await("Extra accents did not persist") {
                    val saved = Appearance.load(app)
                    saved.accent == Accent.TEAL && saved.secondary == Accent.OLIVE
                }
            }
        } finally {
            original.save(app)
        }
    }

    @Test
    fun sepiaPageToneKeepsReadAloudHighlightAndSleepTimerOnTxt() = withBook("txt", { file ->
        file.writeText(
            "Number ${file.nameWithoutExtension} begins here, " +
                "the morning ferry crosses the bay and the lighthouse guides the ship into the harbor, ".repeat(45) +
                "and now we are safely on the shore.",
        )
    }) { book ->
        val prefs = ReadAloudService.settings(app)
        val originalSpeed = prefs.takeIf { it.contains("speed") }?.getFloat("speed", 1f)
        prefs.edit().putFloat("speed", 1f).apply()
        try {
            for (mode in ReadingMode.entries) {
                Appearance(
                    textMode = mode,
                    theme = DisplayMode.LIGHT,
                    pageTone = PageTone.LIGHT,
                    secondary = Accent.CRIMSON,
                ).save(app)
                prefs.edit().remove(book.id).apply()
                resetPosition(book)
                open(book).use { reader ->
                    try {
                        revealReaderControls(device)
                        control(By.desc("Read aloud")).click()
                        await("Narration did not start") { speech(book, SpeechStatus.PLAYING) }
                        control(By.desc("Playback controls")).click()
                        control(By.desc("Sleep timer")).click()
                        control(By.text("15 minutes")).click()
                        selectPageTone(device, PageTone.SEPIA)
                        assertPageBackground(reader, expectedRgb = "rgb(250, 244, 232)")
                        assertSpeechHighlightVisible(reader)
                        assertTrue(speech(book, SpeechStatus.PLAYING))
                        assertEquals(SleepTimer.FIFTEEN, ReadAloudService.state.value.sleepTimer)
                    } finally {
                        reader.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
                        await("Narration did not stop") { ReadAloudService.state.value.bookId != book.id }
                    }
                }
            }
        } finally {
            prefs.edit().apply {
                if (originalSpeed == null) remove("speed") else putFloat("speed", originalSpeed)
                remove(book.id)
            }.apply()
        }
    }

    private fun assertChromeColor(reader: ActivityScenario<ReaderActivity>, expectedChrome: Int) {
        await("Reader chrome did not keep expected app theme color") {
            var matched = false
            reader.onActivity { activity ->
                val bars = (activity.window.decorView as ViewGroup).descendants
                    .filterIsInstance<ComposeView>()
                    .filter { it.isShown }
                    .mapNotNull { (it.background as? ColorDrawable)?.color }
                    .toList()
                matched = bars.count { it == expectedChrome } == 2
            }
            matched
        }
    }

    private fun assertPageBackground(reader: ActivityScenario<ReaderActivity>, expectedRgb: String) {
        val script = """(() => {
            const frames = [...document.querySelectorAll('section iframe')];
            const docs = frames.length ? frames.map(f => f.contentDocument).filter(d => d?.body) : [document];
            const bgs = docs.map(d => {
                const bodyBg = d.defaultView.getComputedStyle(d.body).backgroundColor;
                const rootBg = d.defaultView.getComputedStyle(d.documentElement).backgroundColor;
                return { bodyBg, rootBg };
            });
            return JSON.stringify({
                ok: bgs.length > 0 && bgs.every(b => b.bodyBg === '$expectedRgb' || b.rootBg === '$expectedRgb'),
                bgs
            });
        })()"""
        val matched = AtomicBoolean()
        val observed = ConcurrentHashMap<String, String>()
        await({ "Expected page background $expectedRgb. Observed: $observed" }) {
            reader.onActivity { activity ->
                activity.findViewById<ViewGroup>(android.R.id.content).descendants
                    .filterIsInstance<WebView>()
                    .filter { it.isShown }
                    .forEach { web ->
                        web.evaluateJavascript(script) { raw ->
                            val clean = raw?.trim('"')?.replace("\\\"", "\"")
                            if (clean != null) {
                                observed[web.url.orEmpty()] = clean
                                if (clean.contains("\"ok\":true")) matched.set(true)
                            }
                        }
                    }
            }
            matched.get()
        }
    }

    private fun assertSpeechHighlightVisible(reader: ActivityScenario<ReaderActivity>) {
        val script = """(() => {
            const shown = r => r?.width > 0 && r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight;
            const boxes = [
                ...document.querySelectorAll('[data-group=speech] [data-writing-mode], .speech div'),
                ...[...document.querySelectorAll('section iframe')].flatMap(f =>
                    [...(f.parentElement?.querySelectorAll('.speech div') || []),
                     ...(f.contentDocument?.querySelectorAll('[data-group=speech] [data-writing-mode]') || [])])
            ];
            return boxes.some(el => shown(el.getBoundingClientRect()));
        })()"""
        val visible = AtomicBoolean()
        await("Speech highlight was not visible after Warm switch") {
            reader.onActivity { activity ->
                activity.findViewById<ViewGroup>(android.R.id.content).descendants
                    .filterIsInstance<WebView>()
                    .filter { it.isShown }
                    .forEach { web ->
                        web.evaluateJavascript(script) { result ->
                            if (result == "true") visible.set(true)
                        }
                    }
            }
            visible.get()
        }
    }

    private fun speech(book: Book, status: SpeechStatus): Boolean = ReadAloudService.state.value.let {
        it.bookId == book.id && it.status == status && it.passage != null
    }

    private fun open(book: Book): ActivityScenario<ReaderActivity> = ActivityScenario.launch(
        Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id),
    )

    private fun importAsset(name: String): Book {
        val file = File(app.cacheDir, name)
        instrumentation.context.assets.open(name).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return try {
            runBlocking { app.library.import(Uri.fromFile(file)) }
        } finally {
            file.delete()
        }
    }

    private fun resetPosition(book: Book) = runBlocking {
        val publication = app.library.open(book)
        try {
            val start = requireNotNull(publication.locatorFromLink(publication.readingOrder.first()))
            app.library.books.savePosition(book.id, start.toJSON().toString(), 0.0)
        } finally {
            publication.close()
        }
    }

    private fun withBook(extension: String, prepare: (File) -> Unit, test: (Book) -> Unit) {
        val appearance = Appearance.load(app)
        val file = File.createTempFile("page-tone-", ".$extension", app.cacheDir)
        val book = try {
            prepare(file)
            runBlocking { app.library.import(Uri.fromFile(file)) }
        } finally {
            file.delete()
        }
        try {
            test(book)
        } finally {
            appearance.save(app)
            runBlocking { app.library.removeFromShelf(setOf(book.id)) }
        }
    }

    private fun control(selector: BySelector) = requireNotNull(device.wait(Until.findObject(selector), 15_000)) {
        "Missing $selector"
    }

    private fun await(message: String, condition: () -> Boolean) = await({ message }, condition)

    private fun await(message: () -> String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        do {
            if (condition()) return
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        fail(message())
    }
}
