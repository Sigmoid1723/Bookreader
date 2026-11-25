package com.sigmoid1723.bookreader

import android.content.ComponentName
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.preferences.Theme

@RunWith(AndroidJUnit4::class)
class EpubFeaturesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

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

    private fun await(description: String, condition: () -> Boolean) {
        val end = android.os.SystemClock.elapsedRealtime() + 30_000
        while (android.os.SystemClock.elapsedRealtime() < end) {
            if (condition()) return
            Thread.sleep(150)
        }
        fail(description)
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

    @Test fun fullScreenSafeAreaMatchesPageInEveryTheme() {
        val original = Appearance.load(app)
        try {
            for (asset in listOf("harbour.epub", "river-survey.pdf")) {
                Appearance().save(app)
                open(fixture(asset)).use { scene ->
                    for (theme in Theme.entries) {
                        revealReaderControls(device)
                        tap("Appearance")
                        tap(theme.name.lowercase().replaceFirstChar { it.uppercase() })
                        tap("Apply")
                        control(By.text("Next"))
                        device.click(device.displayWidth / 2, device.displayHeight / 2)
                        assertTrue(device.wait(Until.gone(By.text("Library")), 5_000))

                        val expected = if (asset.endsWith(".pdf")) android.graphics.Color.WHITE else theme.backgroundColor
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
                val originalViewport = requireNotNull(viewport())
                assertNotEquals("null", originalViewport)
                control(By.clazz(WebView::class.java)).click()
                device.wait(Until.findObject(By.text("Got it")), 3_000)?.click()
                expectBars(false)
                assertFalse(device.hasObject(By.text("Library")))
                assertFalse(device.hasObject(By.text("Next")))
                assertEquals(originalViewport, viewport())

                control(By.clazz(WebView::class.java)).click()
                control(By.text("Next"))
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
                await("Missing saved wharf passage") {
                    val locator = runBlocking { app.library.books.find(book.id)?.locator } ?: return@await false
                    val highlight = JSONObject(locator).optJSONObject("text")?.optString("highlight").orEmpty()
                    val berth = Regex("At berth ([0-9]+)").find(highlight)?.groupValues?.get(1)?.toIntOrNull()
                    if (berth != null && berth in 10..18) anchor = berth
                    berth != null && berth in 10..18
                }
                tap("Appearance")
                control(By.desc("Increase font size")).click()
                tap("Sepia")
                tap("Apply")
                await("Reader did not apply font and theme") {
                    var applied = false
                    scene.onActivity {
                        val settings = it.supportFragmentManager.fragments.filterIsInstance<EpubNavigatorFragment>()
                            .firstOrNull()?.settings?.value
                        applied = settings?.theme == Theme.SEPIA && settings.fontSize == 1.25
                    }
                    applied
                }
                // Reflow may move adjacent paragraphs; the previously visible passage should remain on screen.
                visibleContent(scene, berthVisible(anchor))
            }
            open(book).use { scene ->
                visibleContent(scene, berthVisible(anchor))
            }
            assertEquals(Appearance(125, Theme.SEPIA), Appearance.load(app))
        } finally {
            original.save(app)
        }
    }

    @Test fun fixedLayoutEpubRenders() {
        open(fixture("atlas.epub")).use { scene ->
            visibleContent(scene, "document.body.innerText.includes('The north pier')")
            assertFalse(device.hasObject(By.text("Library")))
            revealReaderControls(device)
            tap("Appearance")
            control(By.text("Dark"))
            assertFalse(device.hasObject(By.text("Font size")))
            tap("Cancel")
            control(By.clazz(WebView::class.java)).click()
            device.wait(Until.findObject(By.text("Got it")), 3_000)?.click()
            assertTrue(device.wait(Until.gone(By.text("Library")), 5_000))
            device.pressBack()
            control(By.text("Library"))
        }
    }

    @Test fun appearanceFollowsTheReaderAndLibrary() {
        val original = Appearance.load(app)
        val light = Appearance(125, Theme.LIGHT)
        val dark = light.copy(theme = Theme.DARK)
        val sepia = light.copy(theme = Theme.SEPIA)
        val book = fixture("harbour.epub")
        fun expectLibraryColor(appearance: Appearance) {
            await("Library background did not match ${appearance.theme}") {
                val screen = instrumentation.uiAutomation.takeScreenshot() ?: return@await false
                try {
                    screen.getPixel(screen.width / 50, screen.height / 2) == appearance.colors.background.toArgb()
                } finally {
                    screen.recycle()
                }
            }
        }
        try {
            light.save(app)
            ActivityScenario.launch(MainActivity::class.java).use { libraryScene ->
                expectLibraryColor(light)
                tap("Appearance")
                assertFalse(device.hasObject(By.text("Font size")))
                tap("Dark")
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
                    assertEquals(Theme.DARK, navigator.settings.value.theme)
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
                tap("Sepia")
                tap("Cancel")
                assertEquals(dark, Appearance.load(app))
                tap("Appearance")
                tap("Sepia")
                tap("Apply")
                await("EPUB navigator did not apply Sepia") { navigator.settings.value.theme == Theme.SEPIA }
                expectPassage()
                tap("Library")
                expectLibraryColor(sepia)
            }
            ActivityScenario.launch(MainActivity::class.java).use { expectLibraryColor(sepia) }
            assertEquals(sepia, Appearance.load(app))
        } finally {
            original.save(app)
        }
    }

    @Test fun speechContinuesWithReaderClosedAndAcceptsMediaControls() {
        val book = fixture("harbour.epub")
        val prefs = ReadAloudService.settings(app)
        val oldSpeed = prefs.getFloat("speed", 1f)
        prefs.edit().putFloat("speed", 1f).apply()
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
                tap("Read aloud")
                control(By.desc("Increase speech speed")).click()
                tap("Read from this page")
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
            if (emulator) {
                device.wakeUp()
                device.executeShellCommand("wm dismiss-keyguard")
            }
            open(book).use {
                revealReaderControls(device)
                tap("Read aloud")
                tap("Resume listening")
                await("Saved speech did not resume") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
                control(By.text("Pause"))
                tap("Stop listening")
                await("Reader stop failed") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
            }
        } finally {
            if (emulator && !device.isScreenOn) device.wakeUp()
            instrumentation.runOnMainSync { controller?.release() }
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", oldSpeed).apply()
        }
    }
}
