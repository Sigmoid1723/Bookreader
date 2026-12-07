package com.sigmoid1723.bookreader

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeechSpeedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)
    private val prefs = ReadAloudService.settings(app)

    @Test fun speechSpeedSanitizesStepsAndFormatsCleanly() {
        assertEquals(0.5f, SpeechSpeed.sanitize(0.1f), 0.0001f)
        assertEquals(5.0f, SpeechSpeed.sanitize(9.0f), 0.0001f)
        assertEquals(1.0f, SpeechSpeed.sanitize(Float.NaN), 0.0001f)
        assertEquals(1.0f, SpeechSpeed.sanitize(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(1.1f, SpeechSpeed.sanitize(1.12f), 0.0001f)
        assertEquals(1.15f, SpeechSpeed.sanitize(1.13f), 0.0001f)
        assertEquals(4.95f, SpeechSpeed.sanitize(4.96f), 0.0001f)

        assertEquals(1.05f, SpeechSpeed.stepBy(1.0f, 1), 0.0001f)
        assertEquals(0.95f, SpeechSpeed.stepBy(1.0f, -1), 0.0001f)
        assertEquals(0.5f, SpeechSpeed.stepBy(0.5f, -1), 0.0001f)
        assertEquals(5.0f, SpeechSpeed.stepBy(5.0f, 1), 0.0001f)

        assertEquals("0.5×", SpeechSpeed.format(0.5f))
        assertEquals("0.75×", SpeechSpeed.format(0.75f))
        assertEquals("1×", SpeechSpeed.format(1.0f))
        assertEquals("1.25×", SpeechSpeed.format(1.25f))
        assertEquals("2.5×", SpeechSpeed.format(2.5f))
        assertEquals("3.05×", SpeechSpeed.format(3.05f))
        assertEquals("4×", SpeechSpeed.format(4.0f))
        assertEquals("5×", SpeechSpeed.format(5.0f))

        SpeechSpeed.PRESETS.forEach { assertTrue("Expected $it to be a preset", SpeechSpeed.isPreset(it)) }
        listOf(0.55f, 1.15f, 2.5f, 3.0f, 4.0f, 5.0f).forEach {
            assertFalse("Expected $it to be custom", SpeechSpeed.isPreset(it))
        }

        val details = ListeningEstimate.formatNotificationDetails(app, 42, 900L, 1800L, 4.0)
        assertEquals("42% · 15m left · 4×", details)
        val fineDetails = ListeningEstimate.formatNotificationDetails(app, 42, 900L, 1800L, 3.15)
        assertEquals("42% · 15m left · 3.15×", fineDetails)
    }

    @Test fun customSpeedDialogWorksFromToolbarAndFloatingPlaybackControls() {
        val file = File(app.cacheDir, "harbour.epub")
        instrumentation.context.assets.open("harbour.epub").use { source ->
            file.outputStream().use { source.copyTo(it) }
        }
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        val oldSpeed = prefs.takeIf { it.contains("speed") }?.getFloat("speed", 1f)
        val oldBookmark = prefs.getString(book.id, null)
        prefs.edit().putFloat("speed", 1f).remove(book.id).apply()
        var controller: MediaController? = null
        try {
            ActivityScenario.launch<ReaderActivity>(
                Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id),
            ).use {
                revealReaderControls(device)
                control(By.desc("Speech speed")).click()
                control(By.text("1.25×"))
                control(By.text("Custom…")).click()
                control(By.text("Custom speed"))
                device.waitForIdle()
                control(By.text("4×")).click()
                control(By.desc("Selected speed 4×"))
                control(By.desc("Increase speech speed")).click()
                control(By.desc("Selected speed 4.05×"))
                control(By.text("Apply")).click()
                await("Custom speed was not saved from toolbar") { prefs.getFloat("speed", 1f) == 4.05f }
                control(By.text("4.05×"))

                control(By.desc("Read aloud")).click()
                await("Narration did not start at custom speed") {
                    check(ReadAloudService.state.value.status != SpeechStatus.ERROR) {
                        ReadAloudService.state.value.toString()
                    }
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING
                }

                val token = SessionToken(app, ComponentName(app, ReadAloudService::class.java))
                val media = MediaController.Builder(app, token).buildAsync().get(15, TimeUnit.SECONDS)
                controller = media
                await("Media session did not apply 4.05x speed") {
                    var rate = 0f
                    instrumentation.runOnMainSync { rate = media.playbackParameters.speed }
                    kotlin.math.abs(rate - 4.05f) < 0.001f
                }

                // Pause so the short sample EPUB cannot reach EOF while interacting with the dialog.
                instrumentation.runOnMainSync { media.pause() }
                await("Narration did not pause") { ReadAloudService.state.value.status == SpeechStatus.PAUSED }

                control(By.desc("Playback controls")).click()
                control(By.desc("Speech speed")).click()
                control(By.text("Custom (4.05×)")).click()
                control(By.text("Custom speed"))
                device.waitForIdle()
                control(By.text("5×")).click()
                control(By.desc("Selected speed 5×"))
                control(By.text("Apply")).click()
                await("Floating playback custom speed was not applied (prefs=${prefs.getFloat("speed", -1f)}, state=${ReadAloudService.state.value})") {
                    var rate = 0f
                    instrumentation.runOnMainSync { rate = media.playbackParameters.speed }
                    prefs.getFloat("speed", 1f) == 5.0f && kotlin.math.abs(rate - 5.0f) < 0.001f
                }

                control(By.desc("Playback controls")).click()
                control(By.desc("Speech speed")).click()
                control(By.text("1.25×")).click()
                await("Preset speed did not restore cleanly after custom speed") {
                    var rate = 0f
                    instrumentation.runOnMainSync { rate = media.playbackParameters.speed }
                    prefs.getFloat("speed", 1f) == 1.25f && kotlin.math.abs(rate - 1.25f) < 0.001f
                }
            }
        } finally {
            instrumentation.runOnMainSync { controller?.release() }
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().apply {
                if (oldSpeed == null) remove("speed") else putFloat("speed", oldSpeed)
                if (oldBookmark == null) remove(book.id) else putString(book.id, oldBookmark)
            }.apply()
            file.delete()
        }
    }

    @Test fun landscapeSpeedMenuKeepsCustomFullyOnScreenInToolbarAndPlaybackControls() {
        val file = File(app.cacheDir, "harbour.epub")
        instrumentation.context.assets.open("harbour.epub").use { source ->
            file.outputStream().use { source.copyTo(it) }
        }
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        val oldSpeed = prefs.takeIf { it.contains("speed") }?.getFloat("speed", 1f)
        val oldBookmark = prefs.getString(book.id, null)
        prefs.edit().putFloat("speed", 1f).remove(book.id).apply()
        try {
            device.setOrientationLeft()
            SystemClock.sleep(500)
            fun assertFullyOnScreen(label: String, obj: UiObject2) {
                val bounds = obj.visibleBounds
                assertTrue(
                    "$label was clipped or off-screen in landscape: $bounds vs ${device.displayWidth}x${device.displayHeight}",
                    bounds.width() > 0 && bounds.height() > 0 &&
                        bounds.left >= 0 && bounds.top >= 0 &&
                        bounds.right <= device.displayWidth && bounds.bottom <= device.displayHeight,
                )
            }
            ActivityScenario.launch<ReaderActivity>(
                Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id),
            ).use {
                revealReaderControls(device)
                control(By.desc("Speech speed")).click()
                val toolbarCustom = control(By.text("Custom…"))
                assertFullyOnScreen("Toolbar Custom… option", toolbarCustom)
                toolbarCustom.click()
                val applyBtn = control(By.text("Apply"))
                val chip3 = control(By.text("3×"))
                assertFullyOnScreen("Landscape Custom speed 3× chip", chip3)
                assertFullyOnScreen("Landscape Custom speed Apply button", applyBtn)
                chip3.click()
                applyBtn.click()
                await("Landscape toolbar custom speed did not save") { prefs.getFloat("speed", 1f) == 3.0f }

                control(By.desc("Read aloud")).click()
                await("Narration did not start in landscape") {
                    ReadAloudService.state.value.status == SpeechStatus.PLAYING
                }
                control(By.desc("Playback controls")).click()
                control(By.desc("Speech speed")).click()
                val floatingCustom = control(By.text("Custom (3×)"))
                assertFullyOnScreen("Floating controls Custom (3×) option", floatingCustom)
                floatingCustom.click()
                val chip25 = control(By.text("2.5×"))
                val apply2 = control(By.text("Apply"))
                assertFullyOnScreen("Landscape floating Custom 2.5× chip", chip25)
                assertFullyOnScreen("Landscape floating Custom Apply button", apply2)
                chip25.click()
                apply2.click()
                await("Landscape floating custom speed did not save") { prefs.getFloat("speed", 1f) == 2.5f }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().apply {
                if (oldSpeed == null) remove("speed") else putFloat("speed", oldSpeed)
                if (oldBookmark == null) remove(book.id) else putString(book.id, oldBookmark)
            }.apply()
            device.setOrientationNatural()
            device.unfreezeRotation()
            file.delete()
        }
    }

    private fun control(selector: BySelector): UiObject2 =
        requireNotNull(device.wait(Until.findObject(selector), 10_000)) { "Missing $selector" }

    private fun await(message: String, timeoutMs: Long = 20_000L, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        fail(message)
    }
}
