package com.sigmoid1723.bookreader

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ListeningEstimateTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val prefs = ReadAloudService.settings(app)
    private val estimateRegex = Regex("""^(\d{1,3})% · (<1m|\d+s|\d+h \d+m|\d+h|\d+m) left(?: · ([0-9.]+×))?$""")

    @Test fun htmlScannerIgnoresMarkupAndFormatsDurations() {
        val html = """
            <html>
              <head><title>Ignored Header Title</title><style>body { color: red; }</style></head>
              <body>
                <!-- Hidden comment -->
                <script>console.log('ignored');</script>
                <p>Hello <b>world</b>&nbsp;again.</p>
                <p>Next line.</p>
              </body>
            </html>
        """.trimIndent()
        val expected = ListeningEstimate.countTextUnits("Hello world again. Next line.")
        assertEquals(expected, ListeningEstimate.countHtmlUnits(html), 0.01)

        assertEquals("45s", ListeningEstimate.formatDuration(45, allowSeconds = true))
        assertEquals("<1m", ListeningEstimate.formatDuration(45, allowSeconds = false))
        assertEquals("1m", ListeningEstimate.formatDuration(60))
        assertEquals("12m", ListeningEstimate.formatDuration(12 * 60 + 10))
        assertEquals("1h", ListeningEstimate.formatDuration(3600))
        assertEquals("2h 15m", ListeningEstimate.formatDuration(2 * 3600 + 15 * 60))

        assertEquals("00:05", formatSleepTimerCountdown(4_100L))
        assertEquals("15:00", formatSleepTimerCountdown(900_000L))
        assertEquals("1:00:00", formatSleepTimerCountdown(3_600_000L))

        val tracker = SpeechRateTracker()
        val atOneX = tracker.estimatedSeconds(9300.0, 1.0)
        val atTwoX = tracker.estimatedSeconds(9300.0, 2.0)
        assertEquals(600L, atOneX)
        assertEquals(300L, atTwoX)
        // Outliers are ignored while steady utterances gently calibrate the baseline.
        tracker.record(500.0, 100L, 1.0)
        assertEquals(ListeningEstimate.DEFAULT_UNITS_PER_SECOND, tracker.baseUnitsPerSecond, 0.001)
        tracker.record(300.0, 15_000L, 1.0)
        assertTrue(tracker.baseUnitsPerSecond > ListeningEstimate.DEFAULT_UNITS_PER_SECOND)
    }

    @Test fun epubNotificationShowsRemainingAndTotalTimeAndScalesWithSpeed() {
        val file = File(app.cacheDir, "harbour.epub")
        instrumentation.context.assets.open("harbour.epub").use { source ->
            file.outputStream().use { source.copyTo(it) }
        }
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        val oldSpeed = prefs.getFloat("speed", 1f)
        prefs.edit().remove(book.id).putFloat("speed", 1f).apply()
        val manager = app.getSystemService(NotificationManager::class.java)
        fun notificationText() = manager.activeNotifications
            .firstOrNull()?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        var controller: MediaController? = null
        try {
            ActivityScenario.launch<ReaderActivity>(
                Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id),
            ).use { scene ->
                scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START) }
                await("EPUB narration did not start") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
            }
            val token = SessionToken(app, ComponentName(app, ReadAloudService::class.java))
            val media = MediaController.Builder(app, token).buildAsync().get(15, TimeUnit.SECONDS)
            controller = media
            fun mediaText(): String? {
                var details: String? = null
                instrumentation.runOnMainSync { details = media.mediaMetadata.artist?.toString() }
                return details
            }
            var oneXRemaining = 0L
            var initialPosition = -1L
            var sessionDuration = -1L
            await("EPUB notification did not show book completion estimate and media duration") {
                val details = mediaText() ?: return@await false
                val match = estimateRegex.matchEntire(details) ?: return@await false
                val remaining = parseSeconds(match.groupValues[2])
                val speedSuffix = match.groupValues[3]
                oneXRemaining = remaining
                instrumentation.runOnMainSync {
                    sessionDuration = media.duration
                    initialPosition = media.currentPosition
                }
                remaining > 0L && speedSuffix.isEmpty() && sessionDuration > 0L &&
                    initialPosition in 0L..sessionDuration && notificationText() == details
            }
            await("Media session progress bar position did not advance during playback") {
                var currentPosition = 0L
                instrumentation.runOnMainSync { currentPosition = media.currentPosition }
                currentPosition > initialPosition && currentPosition <= sessionDuration
            }

            prefs.edit().putFloat("speed", 2f).apply()
            ReadAloudService.send(app, book.id, SpeechCommand.SPEED)
            await("EPUB notification did not shorten remaining time and show 2x speed") {
                val details = mediaText() ?: return@await false
                val match = estimateRegex.matchEntire(details) ?: return@await false
                val twoXRemaining = parseSeconds(match.groupValues[2])
                val speedSuffix = match.groupValues[3]
                twoXRemaining in 1 until oneXRemaining && speedSuffix == "2×" && notificationText() == details
            }
        } finally {
            instrumentation.runOnMainSync { controller?.release() }
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", oldSpeed).remove(book.id).apply()
            file.delete()
        }
    }

    @Test fun scannedPdfNotificationFallsBackToPercentageWithoutBogusDuration() {
        val file = File(app.cacheDir, "scan.pdf")
        instrumentation.context.assets.open("scan.pdf").use { source ->
            file.outputStream().use { source.copyTo(it) }
        }
        val book = runBlocking { app.library.import(Uri.fromFile(file)) }
        val oldSpeed = prefs.getFloat("speed", 1f)
        prefs.edit().remove(book.id).putFloat("speed", .5f).apply()
        val manager = app.getSystemService(NotificationManager::class.java)
        fun notificationText() = manager.activeNotifications
            .firstOrNull()?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        try {
            ActivityScenario.launch<ReaderActivity>(
                Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id),
            ).use { scene ->
                scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.START, PdfSpeech.locator(2)) }
                await("Scanned PDF narration did not start") { ReadAloudService.state.value.status == SpeechStatus.PLAYING }
                await("Scanned PDF notification should show percentage without bogus duration") {
                    val text = notificationText() ?: return@await false
                    Regex("""^\d{1,3}%$""").matches(text)
                }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            prefs.edit().putFloat("speed", oldSpeed).remove(book.id).apply()
            file.delete()
        }
    }

    private fun parseSeconds(token: String): Long = when {
        token == "<1m" -> 30L
        token.endsWith("s") -> token.removeSuffix("s").toLong()
        else -> {
            val hours = Regex("""(\d+)h""").find(token)?.groupValues?.get(1)?.toLong() ?: 0L
            val minutes = Regex("""(\d+)m""").find(token)?.groupValues?.get(1)?.toLong() ?: 0L
            hours * 3600L + minutes * 60L
        }
    }

    private fun await(description: String, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < end) {
            if (check()) return
            SystemClock.sleep(100)
        }
        fail("$description. Playback: ${ReadAloudService.state.value}")
    }
}
