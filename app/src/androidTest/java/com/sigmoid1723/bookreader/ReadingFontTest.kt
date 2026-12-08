package com.sigmoid1723.bookreader

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.WebView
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
import java.util.regex.Pattern
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReadingFontTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun epubFontsPreservePublisherDefaultSearchAndPassageInBothModes() = withBook("epub", { file ->
        ZipInputStream(instrumentation.context.assets.open("harbour.epub")).use { input ->
            ZipOutputStream(file.outputStream()).use { output ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val bytes = input.readBytes()
                    output.putNextEntry(if (entry.name == "mimetype") ZipEntry(entry) else ZipEntry(entry.name))
                    output.write(if (entry.name == "quay.xhtml") String(bytes, Charsets.UTF_8)
                        .replace("</head>", "<style>p { font-family: monospace; }</style></head>")
                        .replace("id=\"berth29\">At berth 29,", "id=\"farther-berth\">At the farther berth,")
                        .replace("<body>", "<body><p id=\"berth29\">At berth 29, (${file.name}) the tide was coming in.</p>")
                        .toByteArray() else bytes)
                    output.closeEntry()
                }
            }
        }
    }) { book ->
        for (mode in ReadingMode.entries) {
            Appearance(textMode = mode, percent = 125, theme = DisplayMode.DARK).save(app)
            resetPosition(book, lastResource = true)
            open(book).use { reader ->
                assertBerth(reader, "monospace")
                selectReadingFont(device, ReadingFont.SANS_SERIF)
                assertBerth(reader, "Noto Sans")
                await("Appearance did not persist independently") {
                    val saved = Appearance.load(app)
                    saved.font == ReadingFont.SANS_SERIF && saved.percent == 125 && saved.theme == DisplayMode.DARK
                }
            }
            open(book).use { reader ->
                assertBerth(reader, "Noto Sans")
                selectReadingFont(device, ReadingFont.SERIF)
                assertBerth(reader, "Noto Serif")
                findBerth()
                assertBerth(reader, "Noto Serif", highlight = true)
                control(By.desc("Close search")).click()
                selectReadingFont(device, ReadingFont.DEFAULT)
                assertBerth(reader, "monospace")
            }
        }
    }

    @Test fun extraOfflineFontsRenderAndPersistInBothModes() = withBook("epub", { file ->
        ZipInputStream(instrumentation.context.assets.open("harbour.epub")).use { input ->
            ZipOutputStream(file.outputStream()).use { output ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val bytes = input.readBytes()
                    output.putNextEntry(if (entry.name == "mimetype") ZipEntry(entry) else ZipEntry(entry.name))
                    output.write(if (entry.name == "quay.xhtml") String(bytes, Charsets.UTF_8)
                        .replace("id=\"berth29\">At berth 29,", "id=\"farther-berth\">At the farther berth,")
                        .replace("<body>", "<body><p id=\"berth29\">At berth 29, (${file.name}) the tide was coming in.</p>")
                        .toByteArray() else bytes)
                    output.closeEntry()
                }
            }
        }
    }) { book ->
        for (mode in ReadingMode.entries) {
            Appearance(textMode = mode, percent = 100, theme = DisplayMode.LIGHT).save(app)
            resetPosition(book, lastResource = true)
            open(book).use { reader ->
                selectReadingFont(device, ReadingFont.BOOK_SERIF)
                assertBerth(reader, "Crimson Text")
                await("Book serif did not persist") {
                    Appearance.load(app).font == ReadingFont.BOOK_SERIF
                }
            }
            open(book).use { reader ->
                assertBerth(reader, "Crimson Text")
                selectReadingFont(device, ReadingFont.HYPERLEGIBLE)
                assertBerth(reader, "Atkinson Hyperlegible")
                await("Hyperlegible did not persist") {
                    Appearance.load(app).font == ReadingFont.HYPERLEGIBLE
                }
            }
            open(book).use { reader ->
                assertBerth(reader, "Atkinson Hyperlegible")
            }
        }
    }

    @Test fun lineSpacingAndPageMarginsApplyAndPersistInBothModes() = withBook("epub", { file ->
        ZipInputStream(instrumentation.context.assets.open("harbour.epub")).use { input ->
            ZipOutputStream(file.outputStream()).use { output ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val bytes = input.readBytes()
                    output.putNextEntry(if (entry.name == "mimetype") ZipEntry(entry) else ZipEntry(entry.name))
                    output.write(if (entry.name == "quay.xhtml") String(bytes, Charsets.UTF_8)
                        .replace("</head>", "<style>p { font-family: monospace; }</style></head>")
                        .replace("id=\"berth29\">At berth 29,", "id=\"farther-berth\">At the farther berth,")
                        .replace("<body>", "<body><p id=\"berth29\">At berth 29, (${file.name}) " +
                            "the tide was coming in slowly along the stone pier while lanterns reflected on the water.</p>")
                        .toByteArray() else bytes)
                    output.closeEntry()
                }
            }
        }
    }) { book ->
        for (mode in ReadingMode.entries) {
            Appearance(textMode = mode, percent = 100, theme = DisplayMode.LIGHT).save(app)
            resetPosition(book, lastResource = true)
            val baselineLeft: Double
            open(book).use { reader ->
                assertBerth(reader, "monospace")
                baselineLeft = readBerthMetrics(reader).first
                selectTypography(device, lineSpacing = LineSpacing.WIDE, pageMargins = PageMargins.EXTRA_WIDE)
                assertBerthTypography(reader, expectedRatio = 1.8, minLeftPx = baselineLeft + 12.0)
                await("Line spacing and margins did not persist") {
                    val saved = Appearance.load(app)
                    saved.lineSpacing == LineSpacing.WIDE && saved.pageMargins == PageMargins.EXTRA_WIDE &&
                        saved.font == ReadingFont.DEFAULT && saved.percent == 100
                }
            }
            open(book).use { reader ->
                assertBerthTypography(reader, expectedRatio = 1.8, minLeftPx = baselineLeft + 12.0)
                selectTypography(device, lineSpacing = LineSpacing.COMPACT, pageMargins = PageMargins.NARROW)
                assertBerthTypography(reader, expectedRatio = 1.2, maxLeftPx = baselineLeft - 2.0)
                selectTypography(device, lineSpacing = LineSpacing.DEFAULT, pageMargins = PageMargins.STANDARD)
                assertBerth(reader, "monospace")
                await("Default typography did not restore") {
                    val saved = Appearance.load(app)
                    saved.lineSpacing == LineSpacing.DEFAULT && saved.pageMargins == PageMargins.STANDARD
                }
            }
        }
    }

    @Test fun txtFontChangesKeepTheSpokenWordHighlightAndSleepTimerInBothModes() = withBook("txt", { file ->
        file.writeText("Number ${file.nameWithoutExtension} begins here, " +
            "the morning ferry crosses the bay and the lighthouse guides the ship into the harbor, ".repeat(45) +
            "and now we are safely on the shore.\n\n漢字 नमस्ते العربية 📚")
    }) { book ->
        val prefs = ReadAloudService.settings(app)
        val originalSpeed = prefs.takeIf { it.contains("speed") }?.getFloat("speed", 1f)
        prefs.edit().putFloat("speed", 1f).apply()
        try {
            for (mode in ReadingMode.entries) {
                Appearance(textMode = mode).save(app)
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
                        selectReadingFont(device, ReadingFont.SERIF)
                        assertSpeechHighlight(reader, "Noto Serif")
                        assertTrue(speech(book, SpeechStatus.PLAYING))
                        assertEquals(SleepTimer.FIFTEEN, ReadAloudService.state.value.sleepTimer)
                        control(By.desc("Pause")).click()
                        await("Narration did not pause") { speech(book, SpeechStatus.PAUSED) }
                        val paused = ReadAloudService.state.value
                        selectReadingFont(device, ReadingFont.SANS_SERIF)
                        assertSpeechHighlight(reader, "Noto Sans", paused)
                        assertEquals(paused, ReadAloudService.state.value)
                        control(By.desc("Resume")).click()
                        await("Narration did not resume") { speech(book, SpeechStatus.PLAYING) }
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

    private fun findBerth() {
        revealReaderControls(device)
        control(By.desc("Find in book")).click()
        control(By.clazz("android.widget.EditText")).text = "At berth 29,"
        control(By.text(Pattern.compile(".*At berth 29, \\(.*", Pattern.DOTALL))).click()
    }

    private fun assertBerth(reader: ActivityScenario<ReaderActivity>, family: String, highlight: Boolean = false) {
        val search = if (highlight)
            "&& shown(layer.querySelector('[data-group=search] [data-writing-mode], .search-match div')?.getBoundingClientRect())"
        else ""
        assertRendered(reader, "EPUB berth 29 in $family with search highlight $highlight", """
            const p = doc.getElementById('berth29');
            if (!p || !fontIsApplied(doc, p, '$family')) return false;
            const range = doc.createRange();
            range.setStart(p.firstChild, 0);
            range.setEnd(p.firstChild, 12);
            return shown(range.getBoundingClientRect(), x, y) $search;
        """)
    }

    private fun readBerthMetrics(reader: ActivityScenario<ReaderActivity>): Pair<Double, Double> {
        val script = """(() => {
            const inspect = (doc) => {
                const p = doc?.getElementById('berth29');
                if (!p) return null;
                const style = doc.defaultView.getComputedStyle(p);
                const fontSize = parseFloat(style.fontSize);
                const lineHeight = parseFloat(style.lineHeight);
                const rect = p.getBoundingClientRect();
                if (!(rect.width > 0 && fontSize > 0)) return null;
                return { left: rect.left, ratio: Number.isFinite(lineHeight) ? lineHeight / fontSize : -1 };
            };
            const frames = [...document.querySelectorAll('section iframe')];
            const found = inspect(document) || frames.map(f => inspect(f.contentDocument)).find(Boolean);
            return found ? JSON.stringify(found) : 'null';
        })()"""
        var metrics: Pair<Double, Double>? = null
        await("Could not read berth 29 typography metrics") {
            reader.onActivity { activity ->
                activity.findViewById<ViewGroup>(android.R.id.content).descendants.filterIsInstance<WebView>()
                    .filter { it.isShown }.forEach { web ->
                        web.evaluateJavascript(script) { raw ->
                            val unquoted = raw?.takeIf { it != "null" && it.startsWith("\"") }
                                ?.let { runCatching { JSONObject(JSONArray("[$it]").getString(0)) }.getOrNull() }
                            if (unquoted != null) {
                                metrics = unquoted.getDouble("left") to unquoted.getDouble("ratio")
                            }
                        }
                    }
            }
            metrics != null
        }
        return requireNotNull(metrics)
    }

    private fun assertBerthTypography(
        reader: ActivityScenario<ReaderActivity>,
        expectedRatio: Double,
        minLeftPx: Double? = null,
        maxLeftPx: Double? = null,
    ) {
        val leftCheck = buildString {
            if (minLeftPx != null) append(" && left >= $minLeftPx")
            if (maxLeftPx != null) append(" && left <= $maxLeftPx")
        }
        assertRendered(
            reader,
            "EPUB berth 29 typography ratio=$expectedRatio minLeft=$minLeftPx maxLeft=$maxLeftPx",
            """
                const p = doc.getElementById('berth29');
                if (!p) return false;
                const style = doc.defaultView.getComputedStyle(p);
                const fontSize = parseFloat(style.fontSize);
                const lineHeight = parseFloat(style.lineHeight);
                if (!(fontSize > 0 && Number.isFinite(lineHeight))) return false;
                const ratio = lineHeight / fontSize;
                const left = p.getBoundingClientRect().left;
                const range = doc.createRange();
                range.setStart(p.firstChild, 0);
                range.setEnd(p.firstChild, 12);
                return Math.abs(ratio - $expectedRatio) <= 0.12 $leftCheck && shown(range.getBoundingClientRect(), x, y);
            """,
        )
    }

    private fun assertSpeechHighlight(reader: ActivityScenario<ReaderActivity>, family: String, paused: SpeechState? = null) {
        val word = paused?.passage?.let {
            val args = JSONArray().put(it.locations["cssSelector"]).put(it.text.highlight)
                .put(it.text.before.orEmpty()).put(paused.wordOffset)
            "if (!(window.bookreaderSpeechVisible?.() ?? window.bookreaderSpeech?.wordVisible(...$args))) return false;"
        }.orEmpty()
        assertRendered(reader, "Narration highlight in $family", """
            const p = doc.querySelector('p');
            if (!p?.textContent.includes('morning ferry') || !fontIsApplied(doc, p, '$family')) return false;
            $word
            return [...layer.querySelectorAll('[data-group=speech] [data-writing-mode], .speech div')]
                .some(el => shown(el.getBoundingClientRect()));
        """)
    }

    private fun assertRendered(reader: ActivityScenario<ReaderActivity>, description: String, check: String) {
        val script = """(() => {
            const shown = (r, x = 0, y = 0) => r?.width > 0 && r.right + x > 0 && r.left + x < innerWidth &&
                r.bottom + y > 0 && r.top + y < innerHeight;
            const fontIsApplied = (doc, el, family) => {
                const primary = doc.defaultView.getComputedStyle(el).fontFamily.split(',')[0].replace(/["']/g, '');
                return primary === family && (family === 'monospace' || [...doc.fonts]
                    .some(font => font.family.replace(/["']/g, '') === family && font.status === 'loaded'));
            };
            const matches = (doc, layer, x, y) => { if (!doc?.body) return false; $check };
            const frames = [...document.querySelectorAll('section iframe')];
            const matched = matches(document, document, 0, 0) || frames.some(frame => {
                const rect = frame.getBoundingClientRect();
                return matches(frame.contentDocument, frame.parentElement, rect.left, rect.top);
            });
            return matched || [document, ...frames.map(frame => frame.contentDocument)].filter(doc => doc?.body).map(doc => ({
                path: doc.location.pathname,
                family: doc.defaultView.getComputedStyle(doc.querySelector('p') || doc.body).fontFamily,
                fonts: [...doc.fonts].map(font => [font.family, font.status]),
                berth: doc.getElementById('berth29')?.getBoundingClientRect().toJSON(),
                frameTop: doc.defaultView.frameElement?.getBoundingClientRect().top,
                position: doc.defaultView.bookreaderPosition?.(),
            }));
        })()"""
        val shown = AtomicBoolean()
        val observed = ConcurrentHashMap<String, String>()
        await({ "$description in ${Appearance.load(app).textMode}. WebViews $observed" }) {
            reader.onActivity { activity ->
                activity.findViewById<ViewGroup>(android.R.id.content).descendants.filterIsInstance<WebView>()
                    .filter { it.isShown }.forEach { web ->
                        web.evaluateJavascript(script) { result ->
                            if (result == "true") shown.set(true)
                            else if (result != null) observed[web.url.orEmpty()] = result
                        }
                    }
            }
            shown.get()
        }
    }

    private fun speech(book: Book, status: SpeechStatus): Boolean = ReadAloudService.state.value.let {
        it.bookId == book.id && it.status == status && it.passage != null
    }

    private fun open(book: Book): ActivityScenario<ReaderActivity> = ActivityScenario.launch(
        Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id),
    )

    private fun resetPosition(book: Book, lastResource: Boolean = false) = runBlocking {
        val publication = app.library.open(book)
        try {
            val link = if (lastResource) publication.readingOrder.last() else publication.readingOrder.first()
            val start = requireNotNull(publication.locatorFromLink(link))
            app.library.books.savePosition(book.id, start.toJSON().toString(), 0.0)
        } finally {
            publication.close()
        }
    }

    private fun withBook(extension: String, prepare: (File) -> Unit, test: (Book) -> Unit) {
        val appearance = Appearance.load(app)
        val file = File.createTempFile("reader-font-", ".$extension", app.cacheDir)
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
